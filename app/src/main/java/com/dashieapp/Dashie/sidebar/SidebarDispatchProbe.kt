package com.dashieapp.Dashie.sidebar

import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * ⚠️ TEMPORARY DIAGNOSTIC for D-003b (GitHub #3, gohamstergo). Delete once the
 * mechanism is identified.
 *
 * ## The question it answers, and why nothing else could
 *
 * With a physical mouse, clicks on the native sidebar reach Home Assistant's
 * document underneath — measured 2026-09-25 on a Fire TV Stick 4K Max: 21
 * `pointerdown`s at screen x 65–77 while `sidebarStripRoot` read `V`, on a build
 * where `sidebarStripPanel` was confirmed `clickable` in `dumpsys`.
 *
 * Five mechanisms are already eliminated: z-order (sidebar is later in
 * `activity_main.xml` AND has higher elevation), missing `clickable` (fixed in
 * `b1fec641`, bug persists), the hover/generic-motion path (every `pointermove`
 * sample landed while the sidebar was DOWN, and there are no
 * `onGenericMotionEvent`/`onHoverEvent` overrides in the tree), a separate window
 * (`dumpsys window` shows exactly one Dashie window, `ty=1`), and upstream
 * interception (no `onInterceptTouchEvent` in the main hierarchy).
 *
 * 🔑 **Everything still alive splits on ONE binary, which this probe reads:**
 *  - **panel logs it AND the WebView logs it** → the panel RECEIVED the event and
 *    did not consume it. A consumption bug, and `clickable` failing to consume
 *    means something stranger than a missing attribute.
 *  - **panel silent, WebView logs it** → the panel NEVER RECEIVED it. Hit-testing
 *    skipped it: a geometry/bounds problem, not a consumption one.
 *
 * ## Why it is safe
 *
 * Every listener returns `false`, so the event continues exactly as it would have.
 * This changes observation only, never dispatch — which matters, because a probe
 * that consumed would "fix" the bug it is trying to watch and report a clean run.
 *
 * ## Reading it
 *
 * `adb logcat -s DashieD003B` — or grep the persistent log for `D003B`. One mouse
 * click on the strip emits one line per view that saw it, in dispatch order.
 */
object SidebarDispatchProbe {

    private const val TAG = "DashieD003B"

    /** Only DOWN/UP and hover ENTER/EXIT are logged; MOVE would flood. */
    private fun interesting(a: Int): Boolean = when (a) {
        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP,
        MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_EXIT,
        MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE -> true
        else -> false
    }

    private fun actionName(a: Int): String = when (a) {
        MotionEvent.ACTION_DOWN -> "DOWN"
        MotionEvent.ACTION_UP -> "UP"
        MotionEvent.ACTION_HOVER_ENTER -> "HOVER_ENTER"
        MotionEvent.ACTION_HOVER_EXIT -> "HOVER_EXIT"
        MotionEvent.ACTION_BUTTON_PRESS -> "BTN_PRESS"
        MotionEvent.ACTION_BUTTON_RELEASE -> "BTN_RELEASE"
        else -> "a$a"
    }

    private fun sourceName(s: Int): String = buildString {
        if (s and android.view.InputDevice.SOURCE_MOUSE == android.view.InputDevice.SOURCE_MOUSE) append("MOUSE ")
        if (s and android.view.InputDevice.SOURCE_TOUCHSCREEN == android.view.InputDevice.SOURCE_TOUCHSCREEN) append("TOUCH ")
        if (s and android.view.InputDevice.SOURCE_STYLUS == android.view.InputDevice.SOURCE_STYLUS) append("STYLUS ")
        if (isEmpty()) append("src0x${Integer.toHexString(s)}")
    }.trim()

    private fun log(label: String, v: View, e: MotionEvent, channel: String) {
        if (!interesting(e.actionMasked)) return
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        val line = "$channel $label ${actionName(e.actionMasked)} " +
            "raw(${e.rawX.toInt()},${e.rawY.toInt()}) local(${e.x.toInt()},${e.y.toInt()}) " +
            "${sourceName(e.source)} btn=${e.buttonState} " +
            "vis=${if (v.visibility == View.VISIBLE) "V" else "G"} " +
            "clickable=${v.isClickable} bounds=[${loc[0]},${loc[1]} ${v.width}x${v.height}]"
        android.util.Log.w(TAG, line)
        PersistentLog.warn("D003B", line)
    }

    /**
     * Attach non-consuming listeners to every view in the suspect chain.
     *
     * @param activityRoot the activity's root, used to reach `dashboardWebView` —
     *        the view UNDERNEATH. Its line is the load-bearing one: if it logs a
     *        DOWN that the panel also logged, both saw it and nobody consumed.
     */
    fun attach(strip: SidebarStripView, activityRoot: FrameLayout) {
        val targets = mutableListOf<Pair<String, View>>(
            "stripRoot" to strip.stripRoot,
            "backdrop" to strip.backdrop,
            "panel" to strip.panel,
            "btnHamburger" to strip.btnHamburger
        )
        activityRoot.findViewById<View>(R.id.dashboardWebView)?.let {
            targets.add("WEBVIEW" to it)
        }

        targets.forEach { (label, v) ->
            v.setOnTouchListener { view, e -> log(label, view, e, "TOUCH"); false }
            v.setOnHoverListener { view, e -> log(label, view, e, "HOVER"); false }
            v.setOnGenericMotionListener { view, e -> log(label, view, e, "GENERIC"); false }
        }
        PersistentLog.warn("D003B", "probe attached to ${targets.size} views: " +
            targets.joinToString(",") { it.first })
        android.util.Log.w(TAG, "probe attached to ${targets.map { it.first }}")
    }
}
