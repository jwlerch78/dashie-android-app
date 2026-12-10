package com.dashieapp.Dashie.halite.widgets

import android.util.Log
import com.dashieapp.Dashie.halite.HaliteComponentRegistry
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * Native surfaces the PAGE asked for, cleared when a new top-level page starts (board D-264, BW 2026-10-14).
 *
 * The bug: a family dashboard registers its rotator strip (`setRotatorBarBounds slot_004`). John switched the tablet to
 * Kid, the page reloaded, and the strip came back drawn over the kid menu's Sports tile. Not "survived": on page start
 * [NativeWidgetVisibilityGate.onTopLevelNavigationStarted] HIDES every registered view, then the new page's
 * `setUiMode(FULL)` RE-SHOWS every FULL_ONLY view still registered, including the old page's strip. Only JS
 * `removeRotatorBar` removed it, and a reload never runs JS teardown, so a JS unload handler would never fix this.
 *
 * What is cleared, and what re-creates it on the next page (a clear with no re-creator would be a new bug):
 *  - rotator bars ([HaliteComponentRegistry.rotatorBarControllers]): re-registered by the new page's layout render
 *    (layout-canvas.js `setRotatorBarBounds`) for every rotating slot it has.
 *  - the calendar re-auth pill's slot bounds: re-sent after every layout render (layout-canvas.js
 *    `_reportReauthPillBounds`). The broken-account COUNT is kept, so a live "reconnect" prompt comes back on any page
 *    with a calendar slot.
 * Deliberately NOT cleared:
 *  - the widget hint and menu overlays: OVERLAY_FULL_ONLY, which the gate hides on navigation and never force-shows,
 *    so they can't reappear on their own;
 *  - the rotator pause indicator: nothing shows it any more (rotator-menu.js D.43);
 *  - the Kotlin widget controllers (photos / weather): app singletons the new page re-binds, none observed stale.
 */
object PageOwnedOverlays {
    private const val TAG = "PageOwnedOverlays"

    /** Call from EVERY onPageLoadStarted body (MainWebViewBootstrap and MainWebViewRecreation). */
    fun clearOnNavigation(registry: HaliteComponentRegistry?) {
        if (registry == null) {
            PersistentLog.warn("PAGELOAD", "DROP: page-owned overlays NOT cleared - registry null")
            return
        }
        val rotators = clearRotatorBars(registry.rotatorBarControllers) { it.remove() }
        registry.calendarReauthOverlayManager.clearAllBounds()
        val line = "page-owned overlays cleared rotators=${rotators.joinToString(",").ifEmpty { "none" }} reauthBounds=cleared"
        Log.i(TAG, line)
        PersistentLog.info("PAGELOAD", line)
    }

    /** Removes and forgets every controller; returns the slot ids it cleared. Pure, for the unit test. */
    fun <T> clearRotatorBars(controllers: MutableMap<String, T>, remove: (T) -> Unit): List<String> {
        val ids = controllers.keys.toList()
        controllers.values.toList().forEach(remove)
        controllers.clear()
        return ids
    }
}
