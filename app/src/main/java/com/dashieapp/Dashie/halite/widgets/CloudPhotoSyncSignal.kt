package com.dashieapp.Dashie.halite.widgets

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * When the Dashie Cloud photo loops should look again — the push half of photo freshness.
 *
 * Polling was the only mechanism (John 2026-10-02, rejecting a slower poll: "too slow for photos to
 * show up … especially when it's the user's first set of photos"). The cheap moments to look are the
 * ones where we KNOW an upload is likely or has happened, so loops wait on this instead of a bare
 * delay():
 *
 * - [expectUploads] — someone opened the upload flow on THIS device (the TV's QR pairing). For
 *   [EXPECT_WINDOW_MS] the loops look every [EXPECT_POLL_MS], so a first photo shows in seconds.
 * - [photoLibraryChanged] — the library changed somewhere else. Wakes every loop now. Today nothing
 *   calls it from JS: the server already broadcasts `photo_library` on every photo write and the
 *   webapp already consumes it (photo-service.js), but the relay to native needs a bridge method and
 *   DashieJSBridge.kt is at its line ceiling (A, 2026-10-02 — pending the approved bridge split).
 *
 * Process-wide on purpose: the widget and the screensaver each run their own source, and an upload
 * should wake both.
 */
object CloudPhotoSyncSignal {

    private const val TAG = "CloudPhotoSyncSignal"
    const val EXPECT_WINDOW_MS = 10L * 60 * 1000
    const val EXPECT_POLL_MS = 10_000L

    // A generation counter, not an event stream: a signal that lands while a loop is mid-sync must
    // still be seen when it next waits, and a SharedFlow without replay would drop it.
    private val generation = MutableStateFlow(0L)

    /** Read this BEFORE a sync; pass it to [await] after, so nothing raised during the sync is lost. */
    fun currentGeneration(): Long = generation.value

    @Volatile private var expectUntilMs = 0L

    fun expectUploads(reason: String) {
        expectUntilMs = System.currentTimeMillis() + EXPECT_WINDOW_MS
        Log.i(TAG, "PHOTO_EXPECT_UPLOAD: reason=$reason window=${EXPECT_WINDOW_MS / 60_000}min")
        generation.value = generation.value + 1
    }

    fun photoLibraryChanged(reason: String) {
        Log.i(TAG, "PHOTO_LIBRARY_CHANGED: reason=$reason")
        generation.value = generation.value + 1
    }

    fun isExpectingUploads(): Boolean = System.currentTimeMillis() < expectUntilMs

    /**
     * Suspend for [normalMs] — or [EXPECT_POLL_MS] while an upload is expected — returning early
     * (true) if a signal was raised since [sinceGeneration]. False means the wait simply ran out.
     */
    suspend fun await(normalMs: Long, sinceGeneration: Long): Boolean {
        val wait = if (isExpectingUploads()) minOf(normalMs, EXPECT_POLL_MS) else normalMs
        return withTimeoutOrNull(wait) { generation.first { it != sinceGeneration } } != null
    }
}
