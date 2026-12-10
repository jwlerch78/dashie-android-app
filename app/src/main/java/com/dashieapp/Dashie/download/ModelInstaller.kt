package com.dashieapp.Dashie.download

import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * The one place a downloaded model becomes an installed model.
 *
 * ## Why this is shared rather than copied (O's v1 seam ruling, 2026-08-04)
 *
 * On-device STT needs an OTA model download, and [com.dashieapp.Dashie.wakeword.models
 * .WakeWordModelManager] already had one. Writing a second copy of *download → verify → install*
 * is the seam rule's exact target, and the rule bites **at authorship** — a follow-up "unify
 * later" is how two downloaders drift into disagreeing about what "installed" means.
 *
 * ## 🔴 The invariant this type exists to enforce: a partial file is NEVER loadable
 *
 * Every download lands in `<dest>.part`, is verified there, and only then is **renamed** into
 * place. So the destination path's existence IS the "installed and verified" signal, by
 * construction rather than by a check a caller could forget. That matters because the STT lane
 * gates on presence: if a half-written model could occupy the real path, the picker would offer a
 * broken engine — John's *present-but-broken* state, which his standing principle says must not
 * exist. The option does not exist, or it works.
 *
 * ## ⚠️ [expectedSha256] is nullable, and a null is LOUD
 *
 * Measured 2026-08-04 before adopting: `WakeWordModelManager` had **no checksum at all** — its
 * entire integrity check was `tempFile.length() < 1000` — and its manifest has no digest field to
 * supply one (confirmed on the live wire: `{"manifest_version":8,…}`, no hash). So requiring a
 * digest here would have blocked the wake-word path on a *server-side* manifest change.
 *
 * Rather than weaken the contract silently or block on someone else's schema, a caller that
 * supplies no digest gets a **loud `DROP:` naming itself**. The STT caller always supplies one.
 * The wake-word gap becomes *visible* instead of inherited — it converts an existing unmeasured
 * hole into a logged one, and the manifest can gain a `sha256` later with no change here.
 */
object ModelInstaller {

    private const val TAG = "ModelInstaller"

    /**
     * Log sink, injectable so this stays unit-testable without a device.
     *
     * `android.util.Log` throws "not mocked" on the plain-JVM test path (`isReturnDefaultValues`
     * is not set), and the invariant here — *an unverified file never reaches the destination* —
     * is exactly the kind that must be pinned by tests rather than by a device run.
     *
     * ⚠️ Defaults to the REAL logger, deliberately. `LeaseMarkers` took the same shape with a
     * **no-op** default and production silently emitted nothing until a device run caught it —
     * its own KDoc records that miss. Defaulting to real means a caller who wires nothing still
     * gets the loud `DROP:` this class promises.
     */
    @JvmStatic
    var logger: (Char, String) -> Unit = { level, msg ->
        if (level == 'W') Log.w(TAG, msg) else Log.i(TAG, msg)
    }

    /** Bytes below which a "download" is certainly an error page, not a model. */
    private const val MIN_PLAUSIBLE_BYTES = 1000L

    sealed class Result {
        /** Verified and renamed into place. */
        object Installed : Result()
        /**
         * Nothing was installed and the destination is untouched.
         * @param reason short, greppable, already logged as a `DROP:`.
         */
        data class Failed(val reason: String) : Result()
    }

    private val http = OkHttpClient.Builder().build()

    /**
     * Download [url] and install it at [destination], atomically.
     *
     * @param expectedSha256 lowercase hex digest. **Null means unverified** and logs a loud DROP —
     *   see the class KDoc; it is tolerated only because the wake-word manifest cannot supply one.
     * @param tag caller identity, so a failure names who was downloading what.
     * @param onProgress optional `(bytesSoFar, totalBytes)`; totalBytes is -1 when unknown.
     * @param shouldAbort polled once per 64 KB chunk; returning true abandons the transfer as a
     *   [Result.Failed] ("aborted by caller") with the `.part` file deleted. This is how a user
     *   cancel reaches a transfer already in flight — nothing here interrupts a thread.
     * @param minBytes below this a download is taken for an error page. Models keep the 1000 B default; the
     *   kid bundle passes 0, because a stylesheet can be tiny and its REQUIRED sha256 already rules out an
     *   error page.
     * @param describeRejected on a sha256 mismatch, put WHAT ARRIVED in the reason: its size, the response
     *   headers that say who answered (CDN cache status, server, age, content-type) and its first bytes as
     *   printable text. The kid bundle asks for it: a body that matched no committed version (Fire, 2026-09-30)
     *   was deleted here before anyone could see it. Models leave it off (binary).
     * @param requestHeaders extra request headers. The kid bundle sends the wildcard Accept (see KidBundleUpdater.DOWNLOAD_HEADERS): Cloudflare injects its
     *   Web Analytics beacon into HTML when a request has no Accept header (OkHttp's default) or accepts
     *   text/html, which made the staged chores widget match no committed version (measured 2026-09-30).
     */
    fun install(
        url: String,
        destination: File,
        expectedSha256: String?,
        tag: String,
        onProgress: ((Long, Long) -> Unit)? = null,
        shouldAbort: (() -> Boolean)? = null,
        minBytes: Long = MIN_PLAUSIBLE_BYTES,
        describeRejected: Boolean = false,
        requestHeaders: Map<String, String> = emptyMap(),
    ): Result {
        if (url.isBlank()) return fail(tag, "empty url — nothing to download")

        if (expectedSha256 == null) {
            // [unexpected] on purpose: every NEW caller should pin a digest. This fires for the
            // wake-word path until its manifest carries one, which is the point — the gap is
            // visible in the log rather than invisible in the code.
            logger('W', "DROP: [unexpected] $tag supplied NO sha256 — installing UNVERIFIED from " +
                "$url. A substituted or truncated file would be accepted. Pin a digest.")
        }

        destination.parentFile?.mkdirs()
        val part = File(destination.parentFile, destination.name + ".part")
        part.delete()

        var answeredBy = ""
        try {
            val req = Request.Builder().url(url).apply { requestHeaders.forEach { (k, v) -> header(k, v) } }.build()
            val response = http.newCall(req).execute()
            response.use { r ->
                if (!r.isSuccessful) return fail(tag, "HTTP ${r.code} from $url")
                if (describeRejected) {
                    val sent = (r.networkResponse?.request ?: r.request).headers
                    answeredBy = WHO_ANSWERED.mapNotNull { h -> r.header(h)?.let { "$h=$it" } }.joinToString(" ") +
                        " | sent: " + sent.names().filter { it.lowercase() in SENT_SHOWN }.joinToString(" ") { "$it=${sent[it]}" }
                }
                val body = r.body ?: return fail(tag, "empty body from $url")
                val total = body.contentLength()
                var soFar = 0L
                body.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (shouldAbort?.invoke() == true) {
                                part.delete()
                                return fail(tag, "aborted by caller after $soFar bytes")
                            }
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            soFar += n
                            onProgress?.invoke(soFar, total)
                        }
                    }
                }
            }

            if (part.length() < minBytes) {
                part.delete()
                return fail(tag, "downloaded only ${part.length()} bytes — an error page, not a model")
            }

            if (expectedSha256 != null) {
                val got = sha256(part)
                if (!got.equals(expectedSha256, ignoreCase = true)) {
                    val seen = if (describeRejected) " | received ${part.length()} B, $answeredBy, starts: ${printablePrefix(part)}" else ""
                    part.delete()
                    // 🔴 NOT a retryable network error. A digest mismatch means the bytes are not
                    // the artefact we pinned — a truncation, a captive portal, or a substitution.
                    // Retrying would just re-fetch the same wrong file, so it says so.
                    return fail(tag, "sha256 MISMATCH — expected $expectedSha256 got $got. " +
                        "This is a wrong/substituted file, not a transient failure; not retrying$seen")
                }
            }

            // Atomic-ish: the rename is what makes it installed. Nothing before this line is
            // reachable by a reader of [destination].
            destination.delete()
            if (!part.renameTo(destination)) {
                part.delete()
                return fail(tag, "could not rename .part into place at ${destination.name}")
            }

            logger('I', "$tag installed ${destination.name} (${destination.length()} bytes)" +
                if (expectedSha256 == null) " [UNVERIFIED]" else " [sha256 ok]")
            return Result.Installed

        } catch (e: Exception) {
            part.delete()
            return fail(tag, "download failed: ${e.message}")
        }
    }

    /** Response headers that identify who answered: enough to tell a CDN rewrite from a challenge page. */
    private val WHO_ANSWERED = listOf("content-type", "content-length", "cf-cache-status", "cf-ray", "age", "server", "x-vercel-cache", "x-vercel-id")

    /** The request headers worth showing beside a rejected body (the discriminator may be on the request side). */
    private val SENT_SHOWN = setOf("accept", "accept-encoding", "user-agent", "cache-control")

    /** The first bytes of a rejected body as printable ASCII (anything else as '.'). */
    internal fun printablePrefix(f: File, max: Int = 160): String {
        val buf = ByteArray(max)
        val n = f.inputStream().use { input ->
            var got = 0
            while (got < max) { val r = input.read(buf, got, max - got); if (r <= 0) break; got += r }
            got
        }
        val bytes = buf.copyOf(n)
        return bytes.joinToString("") { b -> val c = b.toInt() and 0xff; if (c in 32..126) c.toChar().toString() else "." }
    }

    private fun fail(tag: String, reason: String): Result.Failed {
        logger('W', "DROP: $tag — $reason")
        return Result.Failed(reason)
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
