package com.dashieapp.Dashie.halite.kidboot

import android.util.Log
import com.dashieapp.Dashie.halite.diagnostics.BootPerf

/**
 * Runs MainActivity's deferred-init block (registry-deferred-init, Control Center, sidebar, …) either as it
 * always has — posted to the main looper right after `loadInitialUrl` — or POSTPONED until a release event.
 *
 * Why: CL measured (Fire, 2026-09-29) that the WebView's first document request waits 2.0-3.1 s behind the
 * main thread, and that this block is ~850 ms of that, near-constant. A WebView also DRAWS on the main
 * thread, so the kid fast layer's first frame cannot reach the screen while the block runs. Postponing it
 * is O's experiment and the kid layer's lever at once — scoped by configuration ([KidBootPreferences.postponeScope]),
 * not by kid-layer code, so it can be widened to every device if it pays.
 *
 * Release events: the main WebView's first page start ([RELEASE_PAGE_STARTED], when no kid layer is up), the
 * kid layer's first paint or its abandonment, or the cap. Whichever comes first runs the block exactly once,
 * and the mark names it, so a cap-released boot can be told apart from a genuinely released one.
 *
 * Main thread only: [submit] and [release] are called on it, and the block runs on it.
 */
class DeferredInitGate(
    private val postpone: Boolean,
    private val capMs: Long,
    private val post: (Runnable) -> Unit,
    private val postDelayed: (Runnable, Long) -> Unit,
    private val mark: (String) -> Unit = { BootPerf.mark(it) },
) {
    private var pending: (() -> Unit)? = null
    private var ran = false

    val isPostponing: Boolean get() = postpone

    /** Hand over the block. Not postponing: posted exactly as before this gate existed. */
    fun submit(block: () -> Unit) {
        if (ran || pending != null) {
            Log.w(TAG, "DROP: KIDBOOT deferred block submitted twice - the second is ignored")
            return
        }
        if (!postpone) {
            pending = block
            post(Runnable { runOnce(RELEASE_NOT_POSTPONED) })
            return
        }
        pending = block
        mark("deferred-block:postponed cap=${capMs}ms")
        postDelayed(Runnable { runOnce(RELEASE_CAP) }, capMs)
    }

    /** A release event. Runs the block now if it is still held; otherwise a no-op. */
    fun release(reason: String) {
        if (!postpone) return
        runOnce(reason)
    }

    private fun runOnce(reason: String) {
        val block = pending ?: return
        if (ran) return
        ran = true
        pending = null
        mark("deferred-block:run reason=$reason")
        block()
    }

    companion object {
        private const val TAG = "DeferredInitGate"
        const val RELEASE_NOT_POSTPONED = "not-postponed"
        const val RELEASE_CAP = "cap"
        const val RELEASE_PAGE_STARTED = "page-started"
        const val RELEASE_KID_PAINTED = "kid-painted"
        const val RELEASE_KID_ABANDONED = "kid-abandoned"
    }
}
