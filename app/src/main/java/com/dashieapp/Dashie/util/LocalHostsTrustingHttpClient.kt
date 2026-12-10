package com.dashieapp.Dashie.util

import android.os.Build
import android.util.Log
import okhttp3.OkHttpClient
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * OkHttp client factory for code paths that target user-configured local
 * network hosts (Home Assistant). Accepts self-signed certs *only* when the
 * destination host matches `LocalNetworkHostnames.isLocalHost`. For public
 * hostnames the connection is closed before any data is exchanged (the
 * TrustManager still accepts to allow handshake completion, but the
 * HostnameVerifier rejects so no HTTP request is sent).
 *
 * **Do not use this for general-purpose HTTPS** (Supabase, Google APIs, etc.)
 * — use the default `OkHttpClient.Builder()` there so you get full cert
 * chain validation.
 *
 * Usage:
 *   val client = LocalHostsTrustingHttpClient.builder()
 *       .connectTimeout(10, TimeUnit.SECONDS)
 *       .build()
 */
object LocalHostsTrustingHttpClient {
    private const val TAG = "LocalHostsHttpClient"

    /**
     * 🔴 **API 23 BOOT GUARD — [D-077], GitHub `dashie-android-app` #10 (`mrphawks`).**
     *
     * The lenient trust manager extends an API 24 type (`since="24"`, read out
     * of the SDK's own `api-versions.xml`). `minSdk` is 23, so on Android 6.0
     * that class cannot be loaded — and it was loaded from `installAsDefault()`,
     * which `MainActivity.onCreate` calls unconditionally (`MainActivity.kt:307`).
     * Every API 23 device crashed on launch, on a shipped release.
     *
     * Those types now live in [LenientTrustManagerN] — a separate file — so an
     * API 23 process never loads them. Keeping them in this file behind an
     * `SDK_INT` check would have been a guard on paper only: the types would
     * still sit in this class's own signatures.
     *
     * John chose the guard over raising `minSdk` (GitHub #10, 09-18:
     * *"One of the classes I'm using for https needs Android 7. Need to add a
     * guard for it"*), which keeps the advertised floor true.
     */
    private fun newTrustManager(): X509TrustManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            LenientTrustManagerN.create()
        } else {
            LegacyStrictTrustManager(platformX509TrustManager())
        }

    /**
     * API 23 fallback. **It is strict — it does NOT do the local-host bypass**,
     * and that is a capability loss stated here rather than discovered later.
     *
     * Below API 24 a trust manager only gets `checkServerTrusted(chain, authType)`:
     * no `Socket`, no `SSLEngine`, therefore **no peer host**. The bypass exists
     * precisely to key off the host, so without one we cannot tell a configured
     * LAN box from the open internet, and accepting blindly would make every
     * HTTPS connection on those devices untrusted. We refuse instead.
     *
     * ⇒ On Android 6.0, a local Home Assistant with a **self-signed** cert over
     * `https://` will not connect. Plain `http://` on the LAN is unaffected, and
     * so is a LAN host with a real CA-signed cert (the hostname verifier still
     * accepts a mismatched name for trusted hosts). Booting with that gap beats
     * not booting at all, which is what these devices did before.
     *
     * The refusal is loud (`DROP:`) so it reaches a diagnostics upload instead
     * of being a silent connection failure.
     */
    private class LegacyStrictTrustManager(
        private val delegate: X509TrustManager
    ) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            delegate.checkClientTrusted(chain, authType)

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            try {
                delegate.checkServerTrusted(chain, authType)
            } catch (e: Exception) {
                Log.w(
                    TAG,
                    "DROP: legacy-tls-no-host — strict cert validation failed and API " +
                        "${Build.VERSION.SDK_INT} (< 24) gives us no peer host to match " +
                        "against LocalNetworkHostnames, so the local-host bypass cannot " +
                        "run. Self-signed LAN HTTPS is unsupported on Android 6.0 — use " +
                        "http:// for a local Home Assistant. (${e.message})"
                )
                throw e
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = delegate.acceptedIssuers
    }

    /** Platform default as the API-1 interface — safe on every level we ship. */
    private fun platformX509TrustManager(): X509TrustManager {
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(null as KeyStore?)
        return tmf.trustManagers.first { it is X509TrustManager } as X509TrustManager
    }

    private fun buildSslSocketFactory(trustManager: X509TrustManager): SSLSocketFactory {
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf(trustManager), SecureRandom())
        return ctx.socketFactory
    }

    // Capture the platform default at class-init time, BEFORE anything
    // calls installAsDefault() and replaces it with our verifier. Without
    // this snapshot, the public-host branch below would call back into
    // ourselves once installed as default → infinite recursion → crash.
    private val platformHostnameVerifier: HostnameVerifier =
        HttpsURLConnection.getDefaultHostnameVerifier()

    private val hostnameVerifier = HostnameVerifier { hostname, session ->
        // For local hosts, accept any (or no) hostname match. For public
        // hosts, fall back to the platform default verifier so we don't
        // weaken cert→hostname binding on the open internet.
        if (LocalNetworkHostnames.isTrustedHost(hostname)) {
            true
        } else {
            platformHostnameVerifier.verify(hostname, session)
        }
    }

    fun builder(): OkHttpClient.Builder {
        val tm = newTrustManager()
        return OkHttpClient.Builder()
            .sslSocketFactory(buildSslSocketFactory(tm), tm)
            .hostnameVerifier(hostnameVerifier)
    }

    // Lazily-built singletons reused by every HttpURLConnection caller.
    private val httpsSocketFactory: SSLSocketFactory by lazy {
        buildSslSocketFactory(newTrustManager())
    }

    /**
     * Apply the same lenient-for-local-hosts SSL + hostname policy to an
     * `HttpURLConnection`. No-op for plain HTTP connections. Call right
     * after `url.openConnection()` and before any read/write.
     *
     * Usually unnecessary if `installAsDefault()` has been called — that
     * sets the same policy as the process-wide default for every
     * `HttpsURLConnection` in the JVM.
     */
    fun applyTo(connection: java.net.URLConnection?) {
        if (connection is HttpsURLConnection) {
            connection.sslSocketFactory = httpsSocketFactory
            connection.hostnameVerifier = hostnameVerifier
        }
    }

    @Volatile private var defaultInstalled = false

    /**
     * Install the lenient-for-local-hosts policy as the process-wide
     * default for every `HttpsURLConnection`. Idempotent — safe to call
     * multiple times. Should be called once at app startup so legacy code
     * paths (`url.openConnection() as HttpURLConnection`) get the same
     * SSL handling without per-site `applyTo()` edits.
     *
     * Public hosts still get full cert chain validation and hostname
     * matching (the trust manager and hostname verifier both delegate to
     * the platform default for non-local hosts).
     */
    fun installAsDefault() {
        if (defaultInstalled) return
        synchronized(this) {
            if (defaultInstalled) return
            try {
                HttpsURLConnection.setDefaultSSLSocketFactory(httpsSocketFactory)
                HttpsURLConnection.setDefaultHostnameVerifier(hostnameVerifier)
                defaultInstalled = true
                android.util.Log.i(TAG, "🔧 Installed LAN-tolerant SSL policy as HttpsURLConnection default")
            } catch (e: Throwable) {
                android.util.Log.e(TAG, "Failed to install default SSL policy", e)
            }
        }
    }
}
