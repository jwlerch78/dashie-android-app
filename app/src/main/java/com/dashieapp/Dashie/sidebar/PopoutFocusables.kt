package com.dashieapp.Dashie.sidebar

import android.view.View
import android.view.ViewGroup

/**
 * The rows a D-pad can land on inside a popout, in tree order.
 *
 * Popouts are decorView children that Android's spatial focus search does not reliably traverse, so
 * D-pad is walked by hand over this list. ONE walk, shared by the popout handler in
 * `NativeSidebarController` and by [SidebarFlyout] — moved here from the controller (A, 2026-10-20)
 * so the flyout did not need a second copy of it.
 */
internal fun collectPopoutFocusables(view: View, out: MutableList<View>) {
    if (view.visibility != View.VISIBLE) return
    if (view is ViewGroup) {
        if (view.isFocusable && view.isClickable) {
            // Interactive container (menu item row) — add as focusable unit.
            // Don't recurse into children; the container is the click target.
            out.add(view)
        } else {
            // Non-interactive container (ScrollView, wrapper LinearLayout) —
            // recurse into children even if focusable (ScrollView is focusable
            // by default for scroll-by-d-pad, but we want its children).
            for (i in 0 until view.childCount) {
                collectPopoutFocusables(view.getChildAt(i), out)
            }
        }
    } else if (view.isFocusable) {
        // Leaf view (TextView, ImageView, etc.) that's focusable
        out.add(view)
    }
}
