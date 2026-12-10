package com.dashieapp.Dashie.halite.orientation

import android.app.Activity
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.sidebar.SidebarStripView

/**
 * The portrait bottom bar's PAGE buttons, built from the strip's own list (A, John 11-16).
 *
 * 🔴 There is no second list here. One button per [SidebarStripView.PAGE_VIEWS] entry, in that order; each one
 * copies its strip button's visibility, active indicator, badge and icon, and a tap is the strip button's
 * `performClick()` - the same delegation the five hand-written buttons used (all five were pure delegation,
 * checked 11-16 before they were deleted). So a page added to the strip appears in portrait with no edit here.
 * The bug this replaces: the bar kept its own list of 5, and Sports, Smart Home and Weather never showed.
 *
 * Markers: `BOTTOMBAR: N page buttons [ids]` once at build; `DROP: BOTTOMBAR <id>` (once per id) when the strip
 * has no icon to copy, so a missing picture is loud, never a blank square.
 */
class BottomBarViewButtons(
    private val activity: Activity,
    container: ViewGroup,
    private val onTap: (stripButtonId: Int) -> Unit,
) {
    class Page(
        val view: SidebarStripView.Companion.PageView,
        val button: FrameLayout,
        val icon: ImageView,
        val badge: ImageView,
        val indicator: View,
    )

    val pages: List<Page>
    private val dropped = mutableSetOf<String>()

    init {
        val inflater = LayoutInflater.from(container.context)
        pages = SidebarStripView.PAGE_VIEWS.map { pv ->
            val button = inflater.inflate(R.layout.bottom_bar_view_button, container, false) as FrameLayout
            container.addView(button)
            button.setOnClickListener { onTap(pv.button) }
            Page(pv, button, button.findViewById(R.id.bottomBarPageIcon),
                button.findViewById(R.id.bottomBarPageBadge), button.findViewById(R.id.bottomBarPageIndicator))
        }
        pages.firstOrNull()?.let { first ->   // the first page sits flush against the spacer, as before
            (first.button.layoutParams as? ViewGroup.MarginLayoutParams)?.marginStart = 0
        }
        copyIcons()
        Log.i(TAG, "BOTTOMBAR: ${pages.size} page buttons ${pages.map { it.view.id }}")
    }

    val buttons: List<FrameLayout> get() = pages.map { it.button }
    val icons: List<ImageView> get() = pages.map { it.icon }
    val indicators: List<View> get() = pages.map { it.indicator }

    /** Copy every page's visibility, active indicator, badge and icon from the strip. */
    fun sync() {
        for (p in pages) {
            p.button.visibility = activity.findViewById<View>(p.view.button)?.visibility ?: View.GONE
            p.indicator.visibility = activity.findViewById<View>(p.view.indicator)?.visibility ?: View.GONE
            p.badge.visibility = if (p.view.badge == View.NO_ID) View.GONE
                else activity.findViewById<View>(p.view.badge)?.visibility ?: View.GONE
        }
        copyIcons()   // the strip swaps the house icon between Home Assistant and Smart Home
    }

    /** Show the indicator on [activeViewId]'s page only (the live active-view hook). */
    fun setActive(activeViewId: String?) {
        for (p in pages) p.indicator.visibility = if (p.view.id == activeViewId) View.VISIBLE else View.GONE
    }

    private fun copyIcons() {
        for (p in pages) {
            val src = activity.findViewById<ImageView>(p.view.icon)
            p.icon.contentDescription = src?.contentDescription
            val drawable = src?.drawable?.let { copyOf(it) }
            if (drawable == null) {
                if (dropped.add(p.view.id)) {
                    Log.w(TAG, "DROP: BOTTOMBAR ${p.view.id} - the strip has no icon to copy; its portrait button has no picture")
                }
                continue
            }
            p.icon.setImageDrawable(drawable)
        }
    }

    /**
     * A drawable for the bar's own ImageView (one drawable must not sit in two views). A resource drawable clones
     * through its ConstantState; a CUSTOM one has none (the Week button's CalendarDayCountDrawable, which draws the
     * day count) and is drawn into a bitmap at icon size instead - re-taken on every sync, so the number follows.
     * The bar's tint is a colour filter on the ImageView (SRC_IN), so a bitmap's alpha takes it like a vector.
     */
    private fun copyOf(d: android.graphics.drawable.Drawable): android.graphics.drawable.Drawable? {
        d.constantState?.newDrawable()?.mutate()?.let { return it }
        val px = (ICON_DP * activity.resources.displayMetrics.density).toInt().coerceAtLeast(1)
        val w = if (d.intrinsicWidth > 0) d.intrinsicWidth else px
        val h = if (d.intrinsicHeight > 0) d.intrinsicHeight else px
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val old = android.graphics.Rect(d.bounds)
        d.setBounds(0, 0, w, h); d.draw(android.graphics.Canvas(bmp)); d.bounds = old
        return android.graphics.drawable.BitmapDrawable(activity.resources, bmp)
    }

    private companion object {
        const val TAG = "BottomBarController"
        const val ICON_DP = 30f   // bottom_bar_view_button.xml's icon size
    }
}
