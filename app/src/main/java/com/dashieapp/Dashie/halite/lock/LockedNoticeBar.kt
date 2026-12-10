package com.dashieapp.Dashie.halite.lock

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast

/**
 * The "you can't leave" message when a swipe for the nav bar is blocked (ImmersiveModeController.onNavBarBlocked).
 *
 * Kid lock → a full-width BAR along the bottom edge, where the swipe came from, in large text (John 10-13: the normal
 * toast "is small and hard to read. We probably need a slightly different format"; he picked the bottom bar over a
 * centered card). It fades after [SHOW_MS] or on a tap; a second block while it is up restarts the timer instead of
 * stacking. The dashboard's Lock to app keeps its toast. What it SAYS is [LockedToast] - this file is only how.
 *
 * Marker: `LOCKNOTICE: bar shown` / `LOCKNOTICE: toast shown`.
 */
object LockedNoticeBar {
    private const val TAG = "LockedNotice"
    internal const val SHOW_MS = 4_000L
    private const val FADE_MS = 200L
    private const val TEXT_SP = 20f
    private val VIEW_TAG = Any()
    /** The one bar's pending fade (one bar at a time), so a re-show restarts it instead of stacking. */
    private var pendingHide: Runnable? = null

    /** Show the message for whichever lock blocked the swipe. Call on the UI thread. */
    fun show(activity: Activity, kidLocked: Boolean, parentsAsksPin: Boolean) {
        val text = LockedToast.text(kidLocked, parentsAsksPin)
        if (!LockedToast.useBar(kidLocked)) {
            Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
            Log.i(TAG, "LOCKNOTICE: toast shown")
            return
        }
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        if (root == null) {
            // Never a silent no-op: fall back to the toast.
            Log.w(TAG, "DROP: LOCKNOTICE no content view - showing the toast instead")
            Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
            return
        }
        val bar = root.findViewWithTag<TextView>(VIEW_TAG) ?: newBar(activity).also { root.addView(it) }
        bar.text = "🔒  $text"
        pendingHide?.let { bar.removeCallbacks(it) }
        bar.animate().cancel()
        bar.alpha = 0f
        bar.visibility = View.VISIBLE
        bar.bringToFront()
        bar.animate().alpha(1f).setDuration(FADE_MS).start()
        val hide = Runnable { hide(root, bar) }
        pendingHide = hide
        bar.postDelayed(hide, SHOW_MS)
        Log.i(TAG, "LOCKNOTICE: bar shown")
    }

    private fun hide(root: ViewGroup, bar: View) {
        pendingHide?.let { bar.removeCallbacks(it) }
        pendingHide = null
        bar.animate().alpha(0f).setDuration(FADE_MS).withEndAction { root.removeView(bar) }.start()
    }

    private fun newBar(activity: Activity): TextView {
        fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics).toInt()
        return TextView(activity).apply {
            tag = VIEW_TAG
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT_SP)
            setLineSpacing(0f, 1.15f)
            setPadding(dp(24), dp(18), dp(24), dp(18))
            gravity = Gravity.CENTER_VERTICAL
            // A scrim, not a theme color: it has to read over any dashboard, light or dark, like the toast it replaces.
            background = GradientDrawable().apply { setColor(Color.argb(235, 20, 20, 24)) }
            elevation = dp(8).toFloat()
            isClickable = true
            setOnClickListener { (parent as? ViewGroup)?.let { p -> hide(p, this) } }
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        }
    }
}
