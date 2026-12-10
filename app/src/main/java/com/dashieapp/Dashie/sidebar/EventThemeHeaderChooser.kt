package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import com.dashieapp.Dashie.R

/**
 * The Event Theme chooser opened from the header's game-day banner (John via Y, 2026-09-13; joint A/Y
 * structure approved by O), as a modal directly BELOW the banner. The webapp calls
 * `DashieNative.openEventThemeChooser({left, top, width, height, dpr})` on a tap or D-pad select.
 *
 * Uses the chooser's layout, rows and web calls ([EventThemePopout.bindChooser]); since the hamburger row was
 * removed (a75e5043) this is the only native route to the chooser. Split out of `NativeSidebarController` to
 * keep that file inside its size budget.
 *
 * Always opens the chooser, even with one team — the banner is a modal, not the hamburger's one-tap toggle —
 * and never auto-hides: the household is choosing with a remote.
 */
class EventThemeHeaderChooser(
    private val activity: Activity,
    private val popoutManager: () -> SidebarPopoutManager?,
    private val state: () -> EventThemeState?,
    private val popout: EventThemePopout,
    private val applyTheme: (View) -> Unit,
    private val onPicked: () -> Unit,
    private val openThemeSettings: () -> Boolean = { false },
    private val allowed: () -> Boolean = { false },
    /** The painted occasion birthday, for the "Clear birthday theme" row (John, 2026-10-08). */
    private val occasion: () -> EventThemeOccasion? = { null },
    /** Today's holiday, for the holiday row (John, 2026-11-18). */
    private val holiday: () -> EventThemeHoliday? = { null },
) {
    companion object {
        private const val TAG = "EventThemeHeader"

        /**
         * What `DashieNative.getEventThemeChooserVersion()` reports (contract row 133). 2 = [open] accepts NO state and
         * the chooser always carries "Change default theme". Absent on vc233–235, which the web reads as 1.
         */
        // 3 (John, 2026-11-18: "Yes - open for everyone"): the chooser opens for EVERY household, not only sports alpha,
        // now that it carries today's holiday and birthday rows. The web shows a non-alpha household the header entry only
        // at 3+, because a v2 APK refuses that open (event-theme-header-trigger.js ALL_HOUSEHOLDS_CHOOSER_VERSION).
        const val VERSION = 3
    }

    fun open(anchorJson: String) {
        // Release gate (O -3d, 2026-09-14): Event Theme is alpha-only, and old JS can still send a payload and call
        // this. [allowed] is AlphaSurfaces.sports; it defaults CLOSED, so a caller that forgets it hides the chooser.
        if (!allowed()) {
            Log.w(TAG, "DROP: EVENTTHEME chooser refused - not an alpha account (web asked anyway)")
            return
        }
        // Null = no followed team plays in the next 7 days. Since version 2 that still opens the chooser, with only
        // "Change default theme" under the title "Theme" (John via O -33, 2026-09-14: the header entry is always present).
        val current = state()
        val birthday = occasion()
        val anchor = EventThemeAnchor.fromJson(anchorJson) ?: return
        val webView = activity.findViewById<View>(R.id.dashboardWebView)
        if (webView == null) {
            Log.w(TAG, "DROP: EVENTTHEME header tap but no dashboard WebView - chooser not opened")
            return
        }
        val webViewAt = IntArray(2)
        webView.getLocationInWindow(webViewAt)
        val rect = anchor.toWindowRect(webViewAt[0], webViewAt[1])
        val contentView = popoutManager()?.showPopoutBelowRect(
            R.layout.popout_event_theme,
            rect,
            EventThemePopout.HEADER_POPOUT_ID,
            scale = SidebarScaling.effectiveMultiplier(activity),
            beforeMeasure = { view -> popout.bindChooser(view, current, occasion = birthday, onChangeTheme = ::changeDefaultTheme, holiday = holiday(), onPicked = onPicked) }
        ) ?: return
        applyTheme(contentView)
        // The proof line O asked for: css + px + WebView offset + where the popout actually landed.
        contentView.post {
            val lp = contentView.layoutParams as? FrameLayout.LayoutParams
            Log.i(TAG, "EVENTTHEME: chooser opened from header with ${current?.choices?.size ?: 0} teams " +
                "(painted=${current?.current?.teamKey ?: if (current == null) "no teams" else "off today"}) " +
                "birthday=${birthday?.family ?: "none"} header css=${anchor.describe()} px=$rect " +
                "webViewAt=${webViewAt[0]},${webViewAt[1]} popoutTop=${lp?.topMargin} popoutH=${contentView.height} " +
                "scale=${contentView.scaleY}")
        }
    }

    /** The chooser's "Change default theme": Settings → Display → Theme, through the web bridge's PIN-gated launcher. */
    private fun changeDefaultTheme() {
        if (openThemeSettings()) Log.i(TAG, "EVENTTHEME: change default theme → settings display-theme")
        else Log.w(TAG, "DROP: EVENTTHEME change default theme tapped but Settings did not open (no bridge launcher)")
    }

    /**
     * The dismiss path for [EventThemePopout.HEADER_POPOUT_ID]: focus goes back to the dashboard WebView,
     * where the web's layout canvas still holds the header as its focused slot (O's condition) — not to a
     * sidebar strip button, which is where every strip-opened popout returns it.
     */
    fun returnFocusToWebView() {
        val webView = activity.findViewById<View>(R.id.dashboardWebView)
        if (webView == null) {
            Log.w(TAG, "DROP: EVENTTHEME chooser dismissed but no dashboard WebView to return focus to")
            return
        }
        webView.requestFocus()
        Log.i(TAG, "EVENTTHEME: chooser dismissed, focus returned to the dashboard WebView (hasFocus=${webView.hasFocus()})")
    }
}
