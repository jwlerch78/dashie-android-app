package com.dashieapp.Dashie.halite.kidboot.bundle

import java.io.File
import java.security.MessageDigest

/**
 * The kid bundle on disk: `<root>/active/` and `<root>/pending/`, each holding the signed envelope
 * (`manifest.json`, stored verbatim so it is re-verified on every read) and `files/<sha256>` (content-addressed:
 * a file is its hash, so an unchanged file is shared between bundles and never downloaded twice).
 *
 * TWO-PHASE (plan §1.2, the WakeWordModelManager model): a download only ever writes `pending/`; a `COMPLETE`
 * marker, written last, makes it eligible; [activatePending] swaps it in at the START of a boot, before anything
 * is served. So a session never changes code under itself, and a half-downloaded set is never used.
 */
class KidBundleStore(private val root: File) {

    private val active = File(root, "active")
    private val pending = File(root, "pending")

    data class Loaded(val manifest: KidBundleManifest, val filesDir: File)

    sealed class Read {
        data class Ok(val loaded: Loaded) : Read()
        data class None(val reason: String) : Read()
    }

    /**
     * Boot start: a complete pending set replaces the active one. An incomplete one is never activated, but its
     * files are KEPT: each is named by its sha256 and was verified when written, so the next attempt fetches
     * only what is missing (CL's rehearsal, 2026-09-30: one bad file used to throw away ~105 good ones).
     */
    fun activatePending(): String? {
        if (!pending.exists()) return null
        if (!File(pending, COMPLETE).exists()) return null
        active.deleteRecursively()
        return if (pending.renameTo(active)) "activated" else {
            pending.deleteRecursively()
            "could not activate the pending set (rename failed); discarded"
        }
    }

    /** The active set, its envelope re-verified. Files are NOT hashed here: see [verifyFiles]. */
    fun readActive(signature: KidBundleSignature, origin: String): Read = read(active, signature, origin)

    fun activeVersion(signature: KidBundleSignature, origin: String): Long? =
        (readActive(signature, origin) as? Read.Ok)?.loaded?.manifest?.version

    /** Every file present with its size and sha256, or the first reason it is not. Background thread. */
    fun verifyFiles(loaded: Loaded): String? {
        for (f in loaded.manifest.files) {
            val file = File(loaded.filesDir, f.sha256)
            if (!file.isFile) return "missing ${f.path}"
            if (file.length() != f.size) return "size of ${f.path}: ${file.length()} != ${f.size}"
            if (sha256(file) != f.sha256) return "sha256 of ${f.path} does not match"
        }
        return null
    }

    fun dropActive() { active.deleteRecursively() }

    // ── staging a new set (KidBundleUpdater) ─────────────────────────────────────────────────

    /** The pending directory, its verified files kept (see [activatePending]); never eligible until completed. */
    fun beginPending(): File {
        File(pending, COMPLETE).delete()
        File(pending, MANIFEST).delete()
        File(pending, FILES).mkdirs()
        return File(pending, FILES)
    }

    /** The active set's copy of this content, if it has one (an unchanged file across deploys). */
    fun activeCopyOf(sha256: String): File? = File(File(active, FILES), sha256).takeIf { it.isFile }

    /** Copy [from] to [dest] through a temp file and a rename, so an interrupted copy never leaves a named file. */
    fun copyInto(from: File, dest: File) {
        val tmp = File(dest.parentFile, dest.name + ".copy")
        from.copyTo(tmp, overwrite = true)
        if (!tmp.renameTo(dest)) { tmp.delete(); error("could not rename ${tmp.name}") }
    }

    // ── the off switch (plan §3.4): DEACTIVATE, never delete ────────────────────────────────────

    /** An off-file is in force: nothing is served, and the files stay so switching back on costs nothing. */
    fun deactivate() { root.mkdirs(); File(root, OFF).writeText("off") }

    fun reactivate() { File(root, OFF).delete() }

    val isOff: Boolean get() = File(root, OFF).exists()

    /** The last step of staging: store the envelope, then the marker. Nothing before this is eligible. */
    fun completePending(envelope: String) {
        File(pending, MANIFEST).writeText(envelope)
        File(pending, COMPLETE).writeText("ok")
    }


    private fun read(dir: File, signature: KidBundleSignature, origin: String): Read {
        val env = File(dir, MANIFEST)
        if (!env.isFile) return Read.None("no bundle")
        return when (val v = signature.verify(env.readText(), origin)) {
            is KidBundleSignature.Verified.Rejected -> Read.None("stored manifest rejected: ${v.reason}")
            is KidBundleSignature.Verified.Ok -> Read.Ok(Loaded(v.manifest, File(dir, FILES)))
        }
    }

    companion object {
        const val DIR = "kid-bundle"
        private const val MANIFEST = "manifest.json"
        private const val FILES = "files"
        private const val COMPLETE = "COMPLETE"
        private const val OFF = "OFF"

        fun sha256(f: File): String {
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
}
