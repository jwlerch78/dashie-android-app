package com.dashieapp.Dashie.halite.kidboot.bundle

import android.util.Log
import com.dashieapp.Dashie.download.ModelInstaller
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Stages the next kid bundle (plan §1.2, §1.4a, §3.4). Runs on a background thread after `dashboard-visible`,
 * only on a kid tablet with the layer enabled, never during a boot's critical path.
 *
 *   off-file (unsigned; can only switch OFF) → manifest (`?t=` so it always reaches the origin) → signature,
 *   origin (§2) → record the LIVE versions the next boot's skew check compares against → kill switch → stage
 *   only the files whose sha256 neither the pending nor the active set holds, each fetched as
 *   `<path>?v=<sha prefix>` through [ModelInstaller] with the sha256 REQUIRED.
 *
 * Every refusal is a `DROP: KIDBUNDLE …` (standing rule 2) and leaves the active set untouched, except the
 * signed kill switch, which removes it. The off-file only DEACTIVATES (plan §3.4).
 */
class KidBundleUpdater(
    private val store: KidBundleStore,
    private val signature: KidBundleSignature,
    private val live: LiveVersions,
    private val fetchText: (String) -> String? = ::httpGet,
    /** Returns null when installed, else the reason (ModelInstaller's, including what arrived on a mismatch). */
    private val install: (url: String, dest: File, sha256: String) -> String? = { url, dest, sha ->
        when (val r = ModelInstaller.install(url, dest, sha, tag = "KidBundle", minBytes = 0L, describeRejected = true, requestHeaders = DOWNLOAD_HEADERS)) {
            is ModelInstaller.Result.Installed -> null
            is ModelInstaller.Result.Failed -> r.reason
        }
    },
    private val fetchOff: (String) -> HttpAnswer? = ::httpGetWithStatus,
    private val drop: (String) -> Unit = { Log.w(TAG, "DROP: KIDBUNDLE $it") },
) {
    /** What the latest manifest said about the live dashboard; the next boot compares its bundle to these. */
    interface LiveVersions {
        fun record(version: Long, handoverVersion: Int, cacheSchema: Int, minBundleVersion: Long)
    }

    data class HttpAnswer(val code: Int, val body: String?)

    sealed class OffCheck {
        /** Exactly `{"off": true, "origin": <this device's origin>}`. */
        object Off : OffCheck()
        /** A 404: no off-file. Clears an earlier deactivation. */
        object Absent : OffCheck()
        /** Anything else: NOT off, and no state change. [loud] when it looks like someone's failed off-file. */
        data class Unknown(val loud: String?) : OffCheck()
    }

    /** One pass. Returns a short outcome for the boot log. */
    fun run(origin: String, now: Long = System.currentTimeMillis()): String {
        if (!signature.hasKeyFor(origin)) return "no pinned key for $origin (network path by design)"

        var note = ""
        when (val off = classifyOff(fetchOff("$origin$OFF_PATH?t=$now"), origin)) {
            is OffCheck.Off -> {
                store.deactivate()
                return "off-file in force: bundle deactivated (kept on disk)"
            }
            is OffCheck.Absent -> if (store.isOff) { store.reactivate(); note = " (off-file gone: reactivated)" }
            is OffCheck.Unknown -> off.loud?.let { drop("off-file ignored: $it") }
        }

        val envelope = fetchText("$origin${KidBundle.MANIFEST_PATH}?t=$now")
            ?: return fail("manifest fetch failed$note")
        val m = when (val v = signature.verify(envelope, origin)) {
            is KidBundleSignature.Verified.Rejected -> return fail("manifest rejected: ${v.reason}$note")
            is KidBundleSignature.Verified.Ok -> v.manifest
        }
        live.record(m.version, m.handoverVersion, m.cacheSchema, m.minBundleVersion)

        val activeVersion = store.activeVersion(signature, origin)
        if (activeVersion != null && activeVersion < m.minBundleVersion) {
            store.dropActive()
            drop("kill switch: active v=$activeVersion < minBundleVersion ${m.minBundleVersion}, removed")
        }
        if (m.version < m.minBundleVersion) return "bundles switched off (v=${m.version} < min ${m.minBundleVersion})$note"
        if (m.nativeApi > KidBundle.NATIVE_API) return fail("v=${m.version} needs nativeApi ${m.nativeApi}, this APK has ${KidBundle.NATIVE_API}")
        if (activeVersion != null && activeVersion >= m.version) return "up to date v=$activeVersion$note"

        val dir = store.beginPending()
        var downloaded = 0
        var reused = 0
        var kept = 0
        for (f in m.files) {
            val dest = File(dir, f.sha256)
            if (dest.isFile && dest.length() == f.size) { kept += 1; continue } // verified on an earlier attempt
            val local = store.activeCopyOf(f.sha256)
            if (local != null) {
                store.copyInto(local, dest)
                reused += 1
                continue
            }
            val why = install("$origin${f.path}?v=${f.sha256.take(SHA_PREFIX)}", dest, f.sha256)
            if (why != null) {
                // Not activated; the files verified so far are kept for the next attempt.
                return fail("v=${m.version}: ${f.path} did not install: ${why.take(REASON_MAX)}")
            }
            downloaded += 1
        }
        store.completePending(envelope)
        return "staged v=${m.version} files=${m.files.size} downloaded=$downloaded reused=$reused kept=$kept$note"
    }

    private fun fail(reason: String): String {
        drop(reason)
        return "failed: $reason"
    }

    companion object {
        private const val TAG = "KidBundleUpdater"
        const val SHA_PREFIX = 16
        const val OFF_PATH = "/kid/bundle/off.json"

        /**
         * 🔴 The wildcard Accept header is load-bearing. With no Accept header (OkHttp's default), or one accepting text/html,
         * Cloudflare injects its Web Analytics `<script>` into every HTML file on staging, so both HTML files in
         * the bundle arrived as bytes nobody signed (Fire, 2026-09-30: the same wrong sha on two boots 40 min
         * apart; reproduced by curl). With the wildcard the edge returns the committed bytes. If the edge ever changes
         * that rule, the sha256 check refuses loudly and nothing is staged: it cannot fail open.
         * ⚠️ John turned Cloudflare Web Analytics OFF later on 2026-09-30, so staging no longer needs this, and
         * nothing live fails if it is removed. KEEP IT: any edge that content-negotiates HTML (a proxy, a CDN
         * feature, a re-enabled zone setting) brings the bug back. The only guard left is
         * KidBundleTest.theRealDownloadGetsSignedBytesFromAnEdgeThatRewritesHtml, whose server reproduces the
         * behaviour on purpose.
         */
        val DOWNLOAD_HEADERS = mapOf("Accept" to "*/*")
        private const val REASON_MAX = 600

        /**
         * Pure. The BODY decides, never the status (O, 2026-09-30): a captive portal answers 200 with HTML for any
         * URL, and reading that as "off" would switch bundles off exactly where the network path is unreachable.
         * Quiet: no answer, a non-2xx, a body that is not JSON. Loud: a JSON object that is not exactly the
         * sentinel — that is someone's off-file that failed, and they need to see why.
         */
        fun classifyOff(a: HttpAnswer?, origin: String): OffCheck {
            if (a == null) return OffCheck.Unknown(null)
            if (a.code == 404) return OffCheck.Absent
            if (a.code !in 200..299) return OffCheck.Unknown(null)
            val body = a.body?.trim().orEmpty()
            if (!body.startsWith("{")) return OffCheck.Unknown(null) // HTML, text: not an off-file
            val o = try { JSONObject(body) } catch (e: Exception) {
                return OffCheck.Unknown("not valid JSON (${e.message?.take(80)})")
            }
            val keys = o.keys().asSequence().toSet()
            return when {
                o.opt("off") != true -> OffCheck.Unknown("\"off\" is ${o.opt("off")}, not true")
                o.optString("origin") != origin -> OffCheck.Unknown("origin ${o.optString("origin")} != device $origin")
                keys != setOf("off", "origin") -> OffCheck.Unknown("unexpected keys ${keys - setOf("off", "origin")}")
                else -> OffCheck.Off
            }
        }

        private val http by lazy {
            OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        }

        private fun httpGet(url: String): String? = httpGetWithStatus(url)?.takeIf { it.code in 200..299 }?.body

        /** The real fetch (internal so a deliberately badly-behaved server can test it). Null = no usable answer. */
        internal fun httpGetWithStatus(url: String): HttpAnswer? = try {
            http.newCall(Request.Builder().url(url).header("Cache-Control", "no-cache").build()).execute().use { r ->
                HttpAnswer(r.code, if (r.isSuccessful) r.body?.string() else null)
            }
        } catch (_: Exception) {
            null
        }
    }
}
