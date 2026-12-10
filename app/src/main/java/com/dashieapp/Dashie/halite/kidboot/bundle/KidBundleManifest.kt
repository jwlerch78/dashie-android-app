package com.dashieapp.Dashie.halite.kidboot.bundle

import org.json.JSONObject

/**
 * The kid page's downloaded bundle, as described by its SIGNED manifest (dashieapp_staging
 * `.reference/build-plans/20260929_KID_PAGE_DOWNLOADED_BUNDLE.md` §1-§3). Produced by `scripts/kid-bundle/` at
 * deploy time; this is the Kotlin half of that contract, pinned by a golden fixture the JS build generates
 * (KidBundleTest). Parsed only AFTER [KidBundleSignature] has verified the bytes.
 *
 * Every file is served at its ORIGINAL path, byte for byte what the network page serves at that deploy; the
 * device stores it under its sha256.
 */
data class KidBundleManifest(
    /** Monotonic per deploy (the commit time, seconds). Newer replaces older. */
    val version: Long,
    val gitSha: String,
    /** The dashboard origin this bundle belongs to. Must equal the device's own origin. */
    val origin: String,
    /** The page the layer loads: `/kid/index.html`. */
    val entry: String,
    /** The KidLayer bridge contract the page needs; used only if ≤ [KidBundle.NATIVE_API]. */
    val nativeApi: Int,
    /** The handover state's version (js/shared/kid-tablet/kid-handover-version.js). */
    val handoverVersion: Int,
    /** DataCache's schema (its IndexedDB version) the page was built against. */
    val cacheSchema: Int,
    /** A device drops any bundle older than this: the kill switch (it lands at the NEXT manifest check). */
    val minBundleVersion: Long,
    val files: List<KidBundleFile>,
) {
    private val byPath = files.associateBy { it.path }

    fun file(path: String): KidBundleFile? = byPath[path]

    val totalBytes: Long get() = files.sumOf { it.size }

    sealed class Parsed {
        data class Ok(val manifest: KidBundleManifest) : Parsed()
        data class Bad(val reason: String) : Parsed()
    }

    companion object {
        const val FORMAT = 1
        /**
         * A sanity bound on a manifest WE signed ourselves (parsed only after [KidBundleSignature] verified it), so it guards
         * against our own build going wrong, not a hostile input. Well clear of today's Dashie Kids set: 1,576 files once the
         * vendored Twemoji SVGs joined it (KS 10-26; it was 1000, and the APK refused its own set). The web side reads THIS
         * line (dashieapp_staging kids-asset-legs.mjs leg ⑮), so a set that outgrows it reds the build, not the device.
         */
        const val MAX_FILES = 4000
        private val SHA256 = Regex("^[0-9a-f]{64}$")
        private val PATH = Regex("^/[A-Za-z0-9._\\-/@]+$")

        /** The MIME types a bundle may carry. Anything else is refused: the server answers only for these. */
        val ALLOWED_MIME = setOf(
            "text/html", "text/javascript", "text/css", "application/json",
            "image/svg+xml", "image/png", "image/jpeg", "image/webp", "image/gif", "font/woff2", "font/woff",
        )

        /** Validate everything, or refuse the whole manifest. Never throws. */
        fun parse(json: String): Parsed = try {
            val o = JSONObject(json)
            val format = o.getInt("format")
            if (format != FORMAT) {
                Parsed.Bad("format $format, this APK reads $FORMAT")
            } else {
                val arr = o.getJSONArray("files")
                val files = (0 until arr.length()).map { i ->
                    val f = arr.getJSONObject(i)
                    KidBundleFile(f.getString("path"), f.getString("sha256"), f.getLong("size"), f.getString("mime"))
                }
                val m = KidBundleManifest(
                    version = o.getLong("version"),
                    gitSha = o.getString("gitSha"),
                    origin = o.getString("origin"),
                    entry = o.getString("entry"),
                    nativeApi = o.getInt("nativeApi"),
                    handoverVersion = o.getInt("handoverVersion"),
                    cacheSchema = o.getInt("cacheSchema"),
                    minBundleVersion = o.getLong("minBundleVersion"),
                    files = files,
                )
                validate(m)?.let { Parsed.Bad(it) } ?: Parsed.Ok(m)
            }
        } catch (e: Exception) {
            Parsed.Bad("unparseable: ${e.message}")
        }

        private fun validate(m: KidBundleManifest): String? {
            if (m.version <= 0) return "version ${m.version}"
            if (!m.origin.startsWith("https://") && !m.origin.startsWith("http://")) return "origin '${m.origin}'"
            if (m.files.isEmpty()) return "no files"
            if (m.files.size > MAX_FILES) return "${m.files.size} files (max $MAX_FILES)"
            if (m.files.map { it.path }.toSet().size != m.files.size) return "duplicate paths"
            for (f in m.files) {
                if (!PATH.matches(f.path) || f.path.contains("..") || f.path.contains("//")) return "bad path '${f.path}'"
                if (!SHA256.matches(f.sha256)) return "bad sha256 for ${f.path}"
                if (f.size < 0) return "bad size for ${f.path}"
                if (f.mime !in ALLOWED_MIME) return "mime '${f.mime}' not allowed for ${f.path}"
            }
            if (m.files.none { it.path == m.entry }) return "entry ${m.entry} is not in the file list"
            return null
        }
    }
}

data class KidBundleFile(val path: String, val sha256: String, val size: Long, val mime: String)

/** Constants shared by the bundle pieces. */
object KidBundle {
    /**
     * The KidLayer bridge contract THIS APK provides (KidLayerBridge: mark, painted, abandon). A bundle whose
     * `nativeApi` is higher needs a newer APK and is not used. Bump when KidLayerBridge gains a method; the JS
     * side is `KID_LAYER_NATIVE_API` in js/kid-entry/kid-layer-support.js.
     */
    const val NATIVE_API = 1

    /** Where the manifest lives on the device's own dashboard origin. Never hard-coded to one environment. */
    const val MANIFEST_PATH = "/kid/bundle/manifest.json"
}
