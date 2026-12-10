package com.dashieapp.Dashie.halite.screensaver

import android.util.Log
import java.io.File

/**
 * On-disk store for Dashie Cloud photos, keyed by photo id and bounded by BYTES.
 *
 * Why (thread DB F15, 2026-10-06): the slideshow kept 8 photos and DELETED the oldest file, so any
 * library over 8 photos was re-downloaded on every pass — ~5,000 full-size GETs/day per device,
 * 527 GB/month of prod egress (~$28 of a $79 Supabase invoice).
 *
 * Bounded by bytes, not count: the slideshow walks the library IN ORDER, and an evict-oldest cache
 * smaller than the library misses on every single slide. 150 MB holds every current household's
 * whole library (prod, 2026-10-06: full photos avg 0.56 MB, max 1.9 MB; largest library 71 MB,
 * median 3.8 MB). Re-argue the cap from those numbers, not from feel.
 */
internal class SupabasePhotoDiskCache(
    private val dir: File,
    private val maxBytes: Long = MAX_BYTES
) {
    companion object {
        private const val TAG = "SupabasePhotoSource"
        const val MAX_BYTES = 150L * 1024 * 1024
        private val EXTENSIONS = setOf("jpg", "png", "webp", "heic")
    }

    /** The cached file for [id], or null. A hit refreshes its age, so trim() drops least-recently-shown first. */
    fun get(id: String): File? {
        val file = EXTENSIONS.asSequence()
            .map { File(dir, "$id.$it") }
            .firstOrNull { it.isFile && it.length() > 0 }
            ?: return null
        file.setLastModified(System.currentTimeMillis())
        return file
    }

    /**
     * Store [bytes] for [id], then trim to the byte cap without touching [keep] (photos on screen).
     * Written to a `.part` file and renamed, so a write killed halfway never reads back as a hit.
     */
    fun put(id: String, extension: String, bytes: ByteArray, keep: Set<String>): File {
        dir.mkdirs()
        val file = File(dir, "$id.$extension")
        val part = File(dir, "$id.$extension.part")
        part.writeBytes(bytes)
        if (!part.renameTo(file)) {
            file.delete()
            part.renameTo(file)
        }
        trim(keep + id)
        return file
    }

    fun files(): List<File> =
        dir.listFiles()?.filter { it.isFile && it.length() > 0 && it.extension in EXTENSIONS }.orEmpty()

    /** Delete least-recently-used photos until the cache is under the byte cap. Never deletes [keep]. */
    fun trim(keep: Set<String>) {
        val all = files()
        var total = all.sumOf { it.length() }
        if (total <= maxBytes) return
        for (file in all.sortedBy { it.lastModified() }) {
            if (total <= maxBytes) break
            if (file.nameWithoutExtension in keep) continue
            total -= file.length()
            file.delete()
            Log.i(TAG, "PHOTO_DISK_TRIM: ${file.name}")
        }
    }

    /** Delete photos that are no longer in the library. */
    fun retainOnly(ids: Set<String>) {
        files().filter { it.nameWithoutExtension !in ids }.forEach { it.delete() }
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }
}
