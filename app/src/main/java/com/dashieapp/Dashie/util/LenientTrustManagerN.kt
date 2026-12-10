package com.dashieapp.Dashie.util

import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import java.net.Socket
import java.security.KeyStore
import java.security.cert.X509Certificate
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

/**
 * API 24+ half of the LAN-tolerant TLS policy used by
 * [LocalHostsTrustingHttpClient].
 *
 * 🔴 **THE REASON THIS FILE EXISTS: every reference to
 * `X509ExtendedTrustManager` in the app lives here, and nowhere else.**
 *
 * `javax.net.ssl.X509ExtendedTrustManager` is `since="24"` — read out of the
 * SDK's own `platforms/android-36/data/api-versions.xml`, not assumed. Our
 * `minSdk` is 23, so on an Android 6.0 device that type does not exist, a class
 * whose SUPERTYPE cannot be resolved cannot be loaded, and the failure lands
 * wherever the class is first touched.
 *
 * It used to be touched from `LocalHostsTrustingHttpClient.installAsDefault()`,
 * which `MainActivity.onCreate` calls unconditionally (`MainActivity.kt:307`)
 * — so **100% of API 23 devices died on launch, on a shipped release**:
 * orange splash, then "Unfortunately, Dashie has stopped".
 * Board [D-077], GitHub `dashie-android-app` #10 (`mrphawks`, 09-17).
 *
 * Isolating the types in their own file is what makes the guard real rather
 * than decorative: an API 23 process never loads this class at all, because its
 * only caller is behind `SDK_INT >= N`. A `SDK_INT` check that still left these
 * types in the calling class's signatures would be a guard on paper only.
 */
@RequiresApi(Build.VERSION_CODES.N)
internal object LenientTrustManagerN {
    private const val TAG = "LocalHostsHttpClient"

    /**
     * Returns the lenient trust manager as the API-1 supertype, so the caller
     * never names an API 24 type. Deliberate — see the class doc.
     */
    fun create(): X509TrustManager = LocalLenientTrustManager(platformTrustManager())

    private fun platformTrustManager(): X509ExtendedTrustManager {
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(null as KeyStore?)
        return tmf.trustManagers.first { it is X509ExtendedTrustManager } as X509ExtendedTrustManager
    }

    /**
     * X509ExtendedTrustManager that delegates to the platform default for
     * non-local hosts and unconditionally accepts for local hosts.
     *
     * Hostname is inferred from the SSLSession's peer host (set by OkHttp
     * before the handshake). For socket-based overloads we can't easily get
     * the destination host, so we fall back to delegating.
     */
    private class LocalLenientTrustManager(
        private val delegate: X509ExtendedTrustManager
    ) : X509ExtendedTrustManager() {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            delegate.checkClientTrusted(chain, authType)

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) =
            delegate.checkClientTrusted(chain, authType, socket)

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) =
            delegate.checkClientTrusted(chain, authType, engine)

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            // No host info — delegate strictly. Local-host bypass happens in
            // the engine/socket overloads which OkHttp uses in practice.
            delegate.checkServerTrusted(chain, authType)
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) {
            try {
                delegate.checkServerTrusted(chain, authType, socket)
            } catch (e: Exception) {
                val sslSocket = socket as? SSLSocket
                // session is the post-handshake session; during the handshake
                // (which is when we're called) only handshakeSession is set.
                // Fall back to the socket's InetAddress so we still get the IP
                // even when the SSL session has no peerHost recorded.
                val host = sslSocket?.handshakeSession?.peerHost
                    ?: sslSocket?.session?.peerHost
                    ?: sslSocket?.inetAddress?.hostAddress
                if (LocalNetworkHostnames.isTrustedHost(host)) {
                    Log.i(TAG, "🔓 Accepting self-signed cert for trusted host: $host")
                } else {
                    Log.w(TAG, "❌ Strict cert validation failed for host: $host — ${e.message}")
                    throw e
                }
            }
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) {
            try {
                delegate.checkServerTrusted(chain, authType, engine)
            } catch (e: Exception) {
                val host = engine?.handshakeSession?.peerHost
                    ?: engine?.session?.peerHost
                    ?: engine?.peerHost
                if (LocalNetworkHostnames.isTrustedHost(host)) {
                    Log.i(TAG, "🔓 Accepting self-signed cert for trusted host: $host")
                } else {
                    Log.w(TAG, "❌ Strict cert validation failed for host: $host — ${e.message}")
                    throw e
                }
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = delegate.acceptedIssuers
    }
}
