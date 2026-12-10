package com.dashieapp.Dashie.halite.screensaver

import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Controller for the photo slideshow.
 * Manages photo rotation, timing, and shuffle logic.
 */
class PhotoSlideshow(
    private val view: PhotoSlideshowView,
    private val prefs: ScreensaverPreferences
) {
    companion object {
        private const val TAG = "PhotoSlideshow"
        // How many recently-shown streaming photos to keep so previous()
        // can step back through them.
        private const val MAX_STREAM_HISTORY = 60

        /**
         * How long to wait before skipping PAST a photo that failed to load.
         *
         * Deliberately much shorter than `slideshowInterval`: one bad photo in a good library should
         * not leave the user staring at a blank frame for the full interval. This delay was never the
         * defect — [MAX_STREAM_LOAD_FAILURES] / the absence of any cap was.
         */
        private const val FAILED_LOAD_RETRY_MS = 500L

        /**
         * Give-up bound for STREAMING sources, which have no finite candidate list to exhaust (the
         * fetcher keeps producing new photos), so the bound has to be a constant. The static path
         * uses `photos.size` instead — try every photo exactly once — so a long library with a few
         * evicted files is never abandoned while good photos remain.
         */
        private const val MAX_STREAM_LOAD_FAILURES = 20
    }

    private val handler = Handler(Looper.getMainLooper())
    private val coroutineScope = CoroutineScope(Dispatchers.Main + Job())

    private var photos: List<PhotoItem> = emptyList()
    private var shuffledIndices: List<Int> = emptyList()
    private var currentIndex = 0
    private var isRunning = false
    private var autoAdvanceEnabled = true
    private var loadJob: Job? = null
    private var lastDisplayedPhoto: PhotoItem? = null

    // Streaming-mode navigation history. Streaming sources (Immich, HA
    // Media, Unsplash) only expose a forward fetcher, so we keep a buffer
    // of shown photos to make previous() actually step back instead of
    // fetching yet another fresh photo.
    private val streamHistory = mutableListOf<PhotoItem>()
    private var streamHistoryPos = -1

    /**
     * True in explorer mode ([loadPhotos]), where we hold a real, pre-validated list AND a real
     * position in it, so next/previous should WALK THAT LIST.
     *
     * 🔴 WHY THIS EXISTS. [next] and [previous] checked `fetchNextPhoto != null` first and took the
     * streaming branch whenever a fetcher was set - and the full-screen explorer sets one (so it can
     * download fresh photos when the cached list points at evicted files). Every real source sets
     * `fetchNextPhoto`, so in the explorer the streaming branch ALWAYS won and the list it had just
     * built, plus the `startAt` index it had just computed, were dead code.
     *
     * The user-visible result was that BACK NEVER WORKED: the explorer builds a fresh PhotoSlideshow,
     * so `streamHistory` is empty, `seedStreamHistory()` seeds it with the one photo on screen at
     * position 0, and `streamBack()` then hits `streamHistoryPos <= 0` and logs "staying put". There
     * was nothing behind the photo you opened on, by construction. (John, 2026-10-23: "when i go full
     * screen on a photo it isn't letting me go back to the last photo".) Forward had the mirror
     * problem - it fetched a fresh photo from the source instead of the next one in the list on screen.
     */
    private var preferStaticNavigation = false

    /** Consecutive failed loads. Reset by any successful display, and by every (re)load of a list. */
    private var consecutiveLoadFailures = 0

    /**
     * The one rule for "that photo did not load", shared by both display paths.
     *
     * 🔴 WHY THIS EXISTS. Both paths used to do the same thing inline — `handler.postDelayed({
     * advanceToNext() }, 500)` — with **no failure counter anywhere in the class**. Skipping fast past
     * ONE bad photo is right; the defect was that nothing bounded it. When EVERY photo in the list
     * fails, the slideshow cycles the whole list with no delay, forever.
     *
     * Measured on John's Mio 2026-10-23 (a stale 8-photo Immich index whose cache files had been
     * evicted): advances at 15:49:39.748 -> 40.251 -> 40.760 -> 41.264 -> 41.771 -> 42.276 -> 42.780,
     * i.e. ~505 ms apart, ≈2 Hz, indefinitely, each one logging `File does not exist`.
     *
     * 🔑 THE SECOND HARM IS THE EXPENSIVE ONE: at ~6 log lines/s this FLOODS the 256 KiB logcat ring
     * and destroys the evidence of everything else happening on that device. It had already rolled
     * past every PhotoSourceFactory / PhotoWidgetController / SettingsSyncNotifier line, so a grep for
     * an unrelated bug (the D-452 source switch) came back EMPTY — and the natural reading of that
     * emptiness, "the switch never fired", is false and sends the next person into the wrong handler.
     * A bug that erases its own context, and everyone else's, costs more than its symptom.
     *
     * Stopping with an empty state is also the honest signal: "these photos could not be loaded" tells
     * the user something, where a blank widget spinning silently tells them nothing. Recovery is
     * already covered — a reconfigure, a re-sync or the next screensaver activation reloads the list,
     * and every (re)load resets the counter.
     */
    private fun onPhotoLoadFailed() {
        consecutiveLoadFailures++
        // Streaming has no list to exhaust; the static path gives every photo exactly one try.
        val limit = if (fetchNextPhoto != null) MAX_STREAM_LOAD_FAILURES else photos.size.coerceAtLeast(1)
        if (consecutiveLoadFailures >= limit) {
            Log.w(TAG, "DROP: $consecutiveLoadFailures consecutive photo load failures (limit=$limit) — " +
                "stopping the slideshow instead of spinning at ${1000 / FAILED_LOAD_RETRY_MS} Hz")
            isRunning = false
            handler.removeCallbacks(advanceRunnable)
            loadJob?.cancel()
            // NOT stop(): that clears the view, and the empty state is the point.
            view.showEmptyState("Photos unavailable\n\nThese photos could not be loaded.\nCheck the photo source in Settings → Photos")
            return
        }
        Log.w(TAG, "Failed to load photo ($consecutiveLoadFailures/$limit) — skipping to next")
        handler.postDelayed({ if (isRunning) advanceToNext() }, FAILED_LOAD_RETRY_MS)
    }

    /**
     * Walk the static list rather than stream?
     *
     * Requires `photos.size > 1`: the explorer filters out photos whose files are gone, so when the
     * cache has been evicted the list can collapse to just the one photo passed in - and stepping
     * around a 1-item list is a no-op. Streaming is the useful behaviour THERE, which is the case
     * `fetchNextPhoto` was wired for in the first place. So this keeps that and fixes the rest.
     */
    private fun useStaticNavigation(): Boolean = preferStaticNavigation && photos.size > 1

    /**
     * Callback invoked when the slideshow advances to a new photo.
     * Parameter is the current index (0-based position in the photo list).
     * Use this to trigger prefetching of additional photos.
     */
    var onPhotoAdvanced: ((Int) -> Unit)? = null

    /**
     * Callback invoked when a photo is successfully displayed.
     * Parameter is the photo ID. Use this to mark photos as "shown" for safe eviction.
     */
    var onPhotoDisplayed: ((String) -> Unit)? = null

    /**
     * Callback to fetch the next photo dynamically (for streaming sources like HA Media).
     * When set, the slideshow will call this instead of cycling through its internal list.
     * The callback should return the next PhotoItem to display, or null if none available.
     */
    var fetchNextPhoto: (suspend () -> PhotoItem?)? = null

    private val advanceRunnable = Runnable {
        if (isRunning) {
            advanceToNext()
        }
    }

    /**
     * Start the slideshow with the given photos.
     */
    fun start(photoList: List<PhotoItem>) {
        Log.i(TAG, "Starting slideshow with ${photoList.size} photos")

        photos = photoList
        currentIndex = 0
        autoAdvanceEnabled = true
        preferStaticNavigation = false
        consecutiveLoadFailures = 0

        if (photos.isEmpty()) {
            view.showEmptyState()
            return
        }

        // Shuffle if enabled
        if (prefs.slideshowShuffle) {
            shuffledIndices = photos.indices.shuffled()
        } else {
            shuffledIndices = photos.indices.toList()
        }

        isRunning = true
        showCurrentPhoto(isFirst = true)
    }

    /**
     * Load photos without auto-advancing (for manual explorer mode).
     * Displays the photo at startAt index immediately.
     */
    fun loadPhotos(photoList: List<PhotoItem>, shuffle: Boolean = false, startAt: Int = 0) {
        Log.i(TAG, "Loading ${photoList.size} photos (explorer mode, startAt=$startAt)")

        photos = photoList
        preferStaticNavigation = true
        consecutiveLoadFailures = 0
        if (photos.isEmpty()) {
            view.showEmptyState()
            return
        }

        shuffledIndices = if (shuffle) photos.indices.shuffled() else photos.indices.toList()
        currentIndex = startAt.coerceIn(0, photos.size - 1)

        // Show the starting photo — isRunning must be true for showCurrentPhoto/next/previous
        // to work, but we cancel auto-advance scheduling after each display
        isRunning = true
        autoAdvanceEnabled = false
        showCurrentPhoto(isFirst = true)
    }

    /**
     * Display [photo] now and carry on from it.
     *
     * The screensaver -> photo-widget handoff. The two run SEPARATE PhotoSlideshow instances over
     * the same photo pool, each with its own `photos.indices.shuffled()` order and its own advance
     * timer, so they cannot agree on a photo by construction - the screensaver would be showing one
     * picture, you'd wake the device, and the widget would be showing an unrelated one. (John,
     * 2026-10-23: "the screensaver photo is not synced to the photo widget's photo".)
     *
     * ⚠️ `onPhotoAdvanced` LOOKS like the hook for this - it is declared, it is invoked on every
     * advance, and it has NO CONSUMERS anywhere in the tree. It could not have served: it passes
     * `currentIndex`, which is a position in THIS instance's private shuffle and means nothing in
     * the other one. Photo identity is the only thing the two can agree on, so this takes a
     * PhotoItem.
     *
     * Re-anchors the static position when this photo is in our own list, so a later next/previous
     * steps from what the user is actually looking at rather than from wherever we had got to.
     */
    fun showHandedOffPhoto(photo: PhotoItem) {
        if (!isRunning) return
        if (lastDisplayedPhoto?.id == photo.id) return   // already showing it - no flicker
        handler.removeCallbacks(advanceRunnable)
        val idx = photos.indexOfFirst { it.id == photo.id }
        if (idx >= 0) {
            val pos = shuffledIndices.indexOf(idx)
            if (pos >= 0) currentIndex = pos
        }
        Log.i(TAG, "showHandedOffPhoto: ${photo.filename} (inOurList=${idx >= 0}, currentIndex=$currentIndex)")
        loadJob?.cancel()
        loadJob = coroutineScope.launch { showStreamingPhoto(photo, addToHistory = true) }
    }

    /**
     * Stop the slideshow.
     */
    fun stop() {
        Log.i(TAG, "Stopping slideshow")
        isRunning = false
        handler.removeCallbacks(advanceRunnable)
        loadJob?.cancel()
        view.clear()
    }

    /**
     * Pause the slideshow (keep state, stop advancing).
     */
    fun pause() {
        isRunning = false
        handler.removeCallbacks(advanceRunnable)
    }

    /**
     * Resume the slideshow from current position.
     */
    fun resume() {
        if (photos.isEmpty()) return
        isRunning = true
        scheduleNextAdvance()
    }

    /**
     * Reload photos (call when files change).
     */
    fun reloadPhotos(photoList: List<PhotoItem>) {
        Log.d(TAG, "Reloading photos: ${photoList.size}")

        val wasRunning = isRunning
        pause()

        // Remember the photo currently on screen so we can keep showing it
        // after the shuffle order is rebuilt. Without this, currentIndex
        // would point into the freshly-shuffled order at an unrelated photo
        // and next/previous would jump instead of stepping from what the
        // user is actually viewing.
        val displayedPhotoId = lastDisplayedPhoto?.id

        photos = photoList
        // 🔴 DO NOT set preferStaticNavigation here. This is a RE-load of an existing slideshow's
        // list (PhotoSourceFactory calls it after a background sync enriches metadata, on the
        // SCREENSAVER's and the widget's slideshows), so it must PRESERVE whichever navigation mode
        // the instance is already in. `loadPhotos` is the explorer's entry point and the only place
        // static navigation is chosen.
        //
        // It was set to `true` here from 1fd5ee248 until 2026-10-23, unintentionally: `loadPhotos`
        // and `reloadPhotos` share the exact line pair `photos = photoList` / `if (photos.isEmpty())`,
        // and the edit that added the flag to loadPhotos matched BOTH. Effect, which is why this
        // comment is longer than the fix: after the first background sync the screensaver's manual
        // next/previous silently switched from streaming to walking the cached list, disabling the
        // fetch-a-fresh-photo-on-demand behaviour that exists precisely for an evicted cache — the
        // Immich case. Caught by reading reloadPhotos while bounding the failure path, not by a test.
        consecutiveLoadFailures = 0
        if (photos.isEmpty()) {
            view.showEmptyState()
            return
        }

        // Reshuffle if enabled
        if (prefs.slideshowShuffle) {
            shuffledIndices = photos.indices.shuffled()
        } else {
            shuffledIndices = photos.indices.toList()
        }

        // Re-anchor currentIndex on the currently-displayed photo's position
        // in the new shuffle order. Falls back to 0 if that photo is gone
        // (e.g. removed during the sync) or nothing was displayed yet.
        val beforeReanchor = currentIndex
        currentIndex = displayedPhotoId
            ?.let { id -> photos.indexOfFirst { it.id == id } }
            ?.takeIf { it >= 0 }
            ?.let { actual -> shuffledIndices.indexOf(actual) }
            ?.takeIf { it >= 0 }
            ?: 0
        Log.d(TAG, "reloadPhotos: re-anchored currentIndex $beforeReanchor -> " +
            "$currentIndex (displayedPhotoId=$displayedPhotoId, photos=${photos.size}, " +
            "shuffle=${prefs.slideshowShuffle})")

        if (wasRunning) {
            resume()
        }
    }

    /**
     * Get the full list of photos in this slideshow.
     */
    fun getPhotos(): List<PhotoItem> = photos

    /**
     * Get the current photo being displayed.
     * Uses lastDisplayedPhoto (set on successful display) to avoid returning
     * a photo that's still loading after an auto-advance.
     */
    fun getCurrentPhoto(): PhotoItem? {
        // Prefer the last successfully displayed photo over currentIndex,
        // since currentIndex advances before the photo finishes loading
        lastDisplayedPhoto?.let { return it }
        if (photos.isEmpty()) return null
        val actualIndex = shuffledIndices.getOrNull(currentIndex) ?: return null
        return photos.getOrNull(actualIndex)
    }

    /**
     * Manually advance to the next photo.
     * In streaming mode (fetchNextPhoto set), step forward through the
     * history buffer if the user has gone back, otherwise pull a fresh
     * photo from the source.
     * In static-list mode, cycles through the internal list as before.
     */
    fun next() {
        // Cancel any pending auto-advance so it can't fire mid-load and add
        // an extra increment on top of this manual navigation.
        handler.removeCallbacks(advanceRunnable)
        if (fetchNextPhoto != null && !useStaticNavigation()) {
            streamForward(); return
        }
        if (photos.isEmpty()) return
        val from = currentIndex
        currentIndex = (currentIndex + 1) % photos.size
        Log.d(TAG, "next(): currentIndex $from -> $currentIndex " +
            "(photos=${photos.size}, shuffle=${prefs.slideshowShuffle})")
        showCurrentPhoto(isFirst = false)
    }

    /**
     * Manually go to the previous photo.
     * In streaming mode, step back through the history buffer of
     * recently-shown photos (streaming sources only expose a forward
     * fetcher, so without the buffer "previous" would just fetch another
     * fresh photo). In static-list mode, decrement the index.
     */
    fun previous() {
        // Cancel any pending auto-advance so it can't fire mid-load and add
        // an extra increment on top of this manual navigation.
        handler.removeCallbacks(advanceRunnable)
        if (fetchNextPhoto != null && !useStaticNavigation()) {
            streamBack(); return
        }
        if (photos.isEmpty()) return
        val from = currentIndex
        currentIndex = if (currentIndex > 0) currentIndex - 1 else photos.size - 1
        Log.d(TAG, "previous(): currentIndex $from -> $currentIndex " +
            "(photos=${photos.size}, shuffle=${prefs.slideshowShuffle})")
        showCurrentPhoto(isFirst = false)
    }

    /**
     * Seed the streaming history with the photo currently on screen so the
     * first previous() has somewhere to step back to. The photos shown via
     * the static bootstrap-cache path before streaming kicks in aren't
     * otherwise in the buffer.
     */
    private fun seedStreamHistory() {
        if (streamHistory.isEmpty()) {
            lastDisplayedPhoto?.let {
                streamHistory.add(it)
                streamHistoryPos = 0
                Log.d(TAG, "seedStreamHistory: seeded with ${it.filename}")
            }
        }
    }

    /**
     * Streaming-mode "next": re-show the next photo in the history buffer
     * if the user has stepped back, otherwise fetch a fresh photo from the
     * source and append it to the buffer. Also used by auto-advance.
     */
    private fun streamForward() {
        seedStreamHistory()
        // Behind the tip of history → re-show an already-seen photo.
        if (streamHistoryPos in 0 until streamHistory.lastIndex) {
            streamHistoryPos++
            val photo = streamHistory[streamHistoryPos]
            Log.d(TAG, "streamForward: history $streamHistoryPos/${streamHistory.lastIndex} ${photo.filename}")
            loadJob?.cancel()
            loadJob = coroutineScope.launch { showStreamingPhoto(photo, addToHistory = false) }
            return
        }
        // At the tip → pull a fresh photo from the source.
        val fetcher = fetchNextPhoto ?: return
        loadJob?.cancel()
        loadJob = coroutineScope.launch {
            val next = fetcher()
            if (next != null) {
                Log.d(TAG, "streamForward: fetched fresh ${next.filename}")
                showStreamingPhoto(next, addToHistory = true)
            } else {
                Log.w(TAG, "streamForward: no streaming photo available")
                scheduleNextAdvance()
            }
        }
    }

    /**
     * Streaming-mode "previous": step back through the history buffer.
     * No-op (keeps the current photo) when already at the oldest entry.
     */
    private fun streamBack() {
        seedStreamHistory()
        if (streamHistoryPos <= 0) {
            Log.d(TAG, "streamBack: at oldest history entry (pos=$streamHistoryPos) — staying put")
            scheduleNextAdvance()
            return
        }
        streamHistoryPos--
        val photo = streamHistory[streamHistoryPos]
        Log.d(TAG, "streamBack: history $streamHistoryPos/${streamHistory.lastIndex} ${photo.filename}")
        loadJob?.cancel()
        loadJob = coroutineScope.launch { showStreamingPhoto(photo, addToHistory = false) }
    }

    /**
     * Show the current photo.
     */
    private fun showCurrentPhoto(isFirst: Boolean) {
        if (!isRunning || photos.isEmpty()) return

        val actualIndex = shuffledIndices.getOrNull(currentIndex) ?: return
        val photo = photos.getOrNull(actualIndex) ?: return

        Log.d(TAG, "showCurrentPhoto: currentIndex=$currentIndex actualIndex=$actualIndex " +
            "id=${photo.id} file=${photo.filename} (${currentIndex + 1}/${photos.size})")

        // Determine transition type
        val transition = if (isFirst) {
            PhotoSlideshowView.TransitionType.NONE
        } else {
            when (prefs.slideshowTransition) {
                ScreensaverPreferences.TRANSITION_FADE -> PhotoSlideshowView.TransitionType.FADE
                ScreensaverPreferences.TRANSITION_SLIDE -> PhotoSlideshowView.TransitionType.SLIDE
                else -> PhotoSlideshowView.TransitionType.NONE
            }
        }

        // Load and display photo
        loadJob?.cancel()
        loadJob = coroutineScope.launch {
            val success = view.showPhoto(photo, transition)
            if (success && isRunning) {
                consecutiveLoadFailures = 0
                lastDisplayedPhoto = photo
                // Notify that this photo was displayed (for safe eviction tracking)
                onPhotoDisplayed?.invoke(photo.id)
                scheduleNextAdvance()
            } else if (!success) {
                onPhotoLoadFailed()
            }
        }
    }

    /**
     * Advance to the next photo automatically.
     */
    private fun advanceToNext() {
        if (!isRunning) return

        // Streaming mode — advance forward (steps through history first if
        // the user swiped back, then fetches fresh at the tip).
        if (fetchNextPhoto != null) {
            streamForward()
            return
        }

        // Static list mode (local photos)
        if (photos.isEmpty()) return

        val from = currentIndex
        currentIndex = (currentIndex + 1) % photos.size
        Log.d(TAG, "advanceToNext (auto-advance): currentIndex $from -> $currentIndex")

        // Reshuffle when we've shown all photos
        if (currentIndex == 0 && prefs.slideshowShuffle) {
            shuffledIndices = photos.indices.shuffled()
            Log.d(TAG, "advanceToNext: reshuffled photos for new cycle")
        }

        // Notify listener that we advanced (for prefetching more photos)
        onPhotoAdvanced?.invoke(currentIndex)

        showCurrentPhoto(isFirst = false)
    }

    /**
     * Show a photo from streaming source (HA Media).
     */
    private suspend fun showStreamingPhoto(photo: PhotoItem, addToHistory: Boolean) {
        if (!isRunning) return

        if (addToHistory) {
            streamHistory.add(photo)
            if (streamHistory.size > MAX_STREAM_HISTORY) streamHistory.removeAt(0)
            streamHistoryPos = streamHistory.lastIndex
        }

        Log.d(TAG, "showStreamingPhoto: ${photo.filename} " +
            "(historyPos=$streamHistoryPos/${streamHistory.lastIndex}, addToHistory=$addToHistory)")

        // Determine transition type
        val transition = when (prefs.slideshowTransition) {
            ScreensaverPreferences.TRANSITION_FADE -> PhotoSlideshowView.TransitionType.FADE
            ScreensaverPreferences.TRANSITION_SLIDE -> PhotoSlideshowView.TransitionType.SLIDE
            else -> PhotoSlideshowView.TransitionType.NONE
        }

        val success = view.showPhoto(photo, transition)
        if (success && isRunning) {
            consecutiveLoadFailures = 0
            lastDisplayedPhoto = photo
            // Notify that this photo was displayed (for safe eviction tracking)
            onPhotoDisplayed?.invoke(photo.id)
            scheduleNextAdvance()
        } else if (!success) {
            onPhotoLoadFailed()
        }
    }

    /**
     * Schedule the next automatic advance.
     */
    private fun scheduleNextAdvance() {
        handler.removeCallbacks(advanceRunnable)
        if (!autoAdvanceEnabled) return
        // Schedule if running AND either:
        // - We're in streaming mode (fetchNextPhoto is set), OR
        // - We have more than 1 photo in the static list
        val isStreamingMode = fetchNextPhoto != null
        if (isRunning && (isStreamingMode || photos.size > 1)) {
            val interval = prefs.slideshowInterval * 1000L
            handler.postDelayed(advanceRunnable, interval)
        }
    }

    /**
     * Check if slideshow is currently running.
     */
    fun isPlaying(): Boolean = isRunning

    /**
     * Get total photo count.
     */
    fun getPhotoCount(): Int = photos.size
}
