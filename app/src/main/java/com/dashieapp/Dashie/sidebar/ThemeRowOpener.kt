package com.dashieapp.Dashie.sidebar

import android.util.Log
import android.view.View
import com.dashieapp.Dashie.R

/**
 * The hamburger submenu's **Theme** row.
 *
 * ## Why it exists (John, 2026-10-18, verbatim)
 * *"I'd like to put the theme changing option back into the submenu instead of have it come from the header.
 * It's not discoverable there… We can actually leave the header theme changer in place as a second way to
 * change it, but I think it needs to be accessible from the submenu from the hamburger menu."* Asked which
 * theme surface he meant, he answered: **"The game-day holiday chooser."** So this opens
 * [EventThemePopout.bindChooser] — the same chooser [EventThemeHeaderChooser] opens from the header banner,
 * which **stays** (he asked for a second way in, not a move). O approved the structure 2026-10-18.
 *
 * ## 🔴 Why it does not simply restore the row that was removed
 * A row like this existed and came out in `a75e5043` once the header banner could open the chooser. Two
 * things make this an addition rather than a revert:
 *
 *  1. **The chooser is ALPHA-ONLY and fails closed.** [EventThemeHeaderChooser.open] refuses unless
 *     `AlphaSurfaces.sports` (`grantsAlphaAccess`), so a row that only opened the chooser would be a row
 *     whose tap is REFUSED on every non-alpha household — the dead control HamburgerPopout's own KDoc was
 *     written about. ⇒ [open] falls through to **Settings → Display → Theme** when the chooser is not
 *     allowed. Alpha gets the event chooser; everyone else gets the theme picker; the row is never dead.
 *     That is the same destination the chooser's own "Change default theme" row reaches, through the same
 *     one launcher (`StateCallbacks.openThemeSettings`), so there is no second deep link.
 *  2. **The one-tap toggle is NOT rebuilt.** The old row turned today's theme off in one tap when a single
 *     team played, and switched it back when it was already off — `EventThemeState.rowTap`/`RowTap`/
 *     `rowLabel`. Those were deleted after the row was (measured 2026-10-18: 0 occurrences, against a
 *     control of 15 on the same file). Rebuilding them would mean re-deriving John's 09-13 product calls
 *     from a diff, so this row **always opens the chooser**, which already carries "No theme today".
 *     O ruled this arm: it declines to rebuild something already gone, it does not drop live behavior.
 *
 * Markers: `THEMEROW: chooser opened …` / `THEMEROW: not alpha → settings display-theme` /
 * `DROP: THEMEROW …`. Every refusal says which half declined, because the two mean different things: no
 * popout manager is a wiring fault, while "not alpha" is the designed fallback.
 */
class ThemeRowOpener(
    private val popoutManager: () -> SidebarPopoutManager?,
    /** The strip's hamburger button and panel — landscape anchor. Lambdas so this file needs no strip type. */
    private val stripAnchor: () -> View?,
    private val stripPanel: () -> View?,
    private val isPortrait: () -> Boolean,
    private val bottomBarAnchor: (Int) -> View?,
    private val bottomBarPanel: () -> View?,
    private val state: () -> EventThemeState?,
    private val occasion: () -> EventThemeOccasion?,
    /** Today's holiday, for the holiday row (John, 2026-11-18). */
    private val holiday: () -> EventThemeHoliday? = { null },
    private val popout: EventThemePopout,
    private val applyTheme: (View) -> Unit,
    private val applyScale: (View) -> Unit,
    private val onPicked: () -> Unit,
    private val allowed: () -> Boolean,
    private val openThemeSettings: () -> Boolean,
    private val onOpened: () -> Unit = {},
) {
    companion object {
        private const val TAG = "ThemeRowOpener"

        /** Not [EventThemePopout.HEADER_POPOUT_ID]: dismiss must return focus to the STRIP, as every other
         *  strip-opened popout does — the header id is the one that returns focus to the WebView. */
        const val POPOUT_ID = "eventTheme"

        /** The chooser as a flyout beside the hamburger's Theme row (John, 10-20). */
        const val FLYOUT_ID = "eventThemeFlyout"
    }

    /** The row's tap. Never throws; always logs which route it took. */
    fun open() {
        // The designed fallback, not a failure: the chooser is alpha-only, the theme picker is not.
        if (!allowed()) {
            if (openThemeSettings()) Log.i(TAG, "THEMEROW: not alpha → settings display-theme")
            else Log.w(TAG, "DROP: THEMEROW not alpha and Settings did not open (no bridge launcher) - nothing happened")
            return
        }

        val manager = popoutManager()
        if (manager == null) {
            Log.w(TAG, "DROP: THEMEROW no popout manager - chooser not opened")
            return
        }
        val current = state()
        // 🔴 Rows are bound BEFORE the popout is measured. Bound after, the chooser is placed for its
        // empty height and clips — the `0bf3c7a8` defect, and the reason both openers take this lambda.
        val bind: (View) -> Unit = { view ->
            popout.bindChooser(view, current, occasion = occasion(), onChangeTheme = ::changeDefaultTheme, holiday = holiday(), onPicked = onPicked)
        }

        // John, 2026-10-20: "open it up as a separate menu to the right instead of using that submenu space
        // again" — a flyout beside the Theme row, the hamburger staying open. A pick still closes everything:
        // onPicked dismisses the hamburger, which takes its flyout with it. No room ⇒ today's replace, below.
        val row = manager.activeContentView?.takeIf { manager.currentPopoutId == HamburgerPopout.POPOUT_ID }
            ?.findViewById<View>(R.id.popoutItemTheme)
        if (row == null) {
            // Rule 2: this skip was SILENT and hid the 10-20 defect (the menu was closed before this ran).
            Log.w(TAG, "DROP: THEMEROW no open hamburger (open=${manager.currentPopoutId}) to put a flyout " +
                "beside - replacing the submenu instead")
        } else {
            when (val r = manager.openFlyout(R.layout.popout_event_theme, row, FLYOUT_ID, bind)) {
                is SidebarFlyout.Result.Opened -> {
                    applyTheme(r.view)
                    applyScale(r.view)
                    r.view.viewTreeObserver.addOnGlobalLayoutListener(
                        object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                            override fun onGlobalLayout() {
                                r.view.viewTreeObserver.removeOnGlobalLayoutListener(this)
                                manager.flyout.reposition()
                            }
                        }
                    )
                    Log.i(TAG, "THEMEROW: flyout opened with ${current?.choices?.size ?: 0} teams " +
                        "beside the hamburger (portrait=${isPortrait()})")
                    onOpened()
                    return
                }
                SidebarFlyout.Result.Closed -> {
                    Log.i(TAG, "THEMEROW: flyout closed - Theme row activated again")
                    return
                }
                SidebarFlyout.Result.NoRoom ->
                    Log.i(TAG, "THEMEROW: no room for a flyout (portrait=${isPortrait()}) - replacing the submenu as before")
            }
        }

        val portrait = isPortrait()
        val anchor = (if (portrait) bottomBarAnchor(R.id.bottomBarBtnHamburger) else null) ?: stripAnchor()
        val panel = (if (portrait) bottomBarPanel() else null) ?: stripPanel()
        if (anchor == null || panel == null) {
            Log.w(TAG, "DROP: THEMEROW no anchor/panel (portrait=$portrait) - chooser not opened")
            return
        }
        val align = if (portrait) SidebarPopoutManager.Alignment.ABOVE_ANCHOR_START
                    else SidebarPopoutManager.Alignment.BOTTOM

        val contentView = manager.togglePopout(
            R.layout.popout_event_theme,
            anchor,
            panel,
            POPOUT_ID,
            alignment = align,
            beforeMeasure = bind,
        ) ?: return
        // Theme and scale AFTER the rows exist: both walk the tree that is there when they run.
        applyTheme(contentView)
        applyScale(contentView)
        contentView.viewTreeObserver.addOnGlobalLayoutListener(
            object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    contentView.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    manager.repositionActivePopout()
                }
            }
        )
        Log.i(TAG, "THEMEROW: chooser opened with ${current?.choices?.size ?: 0} teams " +
            "(painted=${current?.current?.teamKey ?: if (current == null) "no teams" else "off today"}) " +
            "birthday=${occasion()?.family ?: "none"} portrait=$portrait")
        onOpened()
    }

    /** The chooser's "Change default theme" row — the same launcher the header chooser uses. */
    private fun changeDefaultTheme() {
        if (openThemeSettings()) Log.i(TAG, "THEMEROW: change default theme → settings display-theme")
        else Log.w(TAG, "DROP: THEMEROW change default theme tapped but Settings did not open (no bridge launcher)")
    }
}
