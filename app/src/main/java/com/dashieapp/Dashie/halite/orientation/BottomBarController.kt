package com.dashieapp.Dashie.halite.orientation

import android.app.Activity
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.theming.NativeThemeManager

/**
 * Thin view controller for the portrait bottom bar (`bottom_bar.xml`).
 *
 * Phase 1 scope: the bottom bar acts as a *view mirror* of the existing
 * landscape sidebar.
 *  - Click handlers forward to the corresponding `sidebarBtn*` views via
 *    [View.performClick] — this reuses every click handler
 *    `NativeSidebarController.wireButtonClicks` already installed
 *    (volume popout, hamburger popout, view switch, etc.) without
 *    duplicating that wiring graph.
 *  - Button visibility, active-view indicator, and the HA sign-in badge
 *    are synced from the sidebar in [syncFromSidebar], which the
 *    portrait layout manager invokes whenever the bar becomes visible.
 *
 * Note: `performClick()` invokes the click handler regardless of the
 * source view's visibility, so it works even though the sidebar is GONE
 * in portrait mode. This is intentional — the underlying sidebar logic
 * (NativeSidebarController) keeps its in-memory state, we just route
 * clicks to it.
 *
 * A future refactor could pull the sidebar's controller surface behind
 * an interface and wire the bottom bar directly. For Phase 1 the
 * delegate-via-performClick approach keeps the diff small and avoids
 * touching the 1545-line NativeSidebarController.
 */
class BottomBarController(
    private val activity: Activity,
    private val isDarkModeProvider: () -> Boolean = { false }
) {

    private val barRoot: FrameLayout? = activity.findViewById(R.id.bottomBarRoot)
    private val barPanel: View? = activity.findViewById(R.id.bottomBarPanel)

    private val btnMusic: FrameLayout? = activity.findViewById(R.id.bottomBarBtnMusic)
    private val btnCamera: FrameLayout? = activity.findViewById(R.id.bottomBarBtnCamera)
    private val btnVolume: FrameLayout? = activity.findViewById(R.id.bottomBarBtnVolume)
    private val btnBrightness: FrameLayout? = activity.findViewById(R.id.bottomBarBtnBrightness)
    private val btnHamburger: FrameLayout? = activity.findViewById(R.id.bottomBarBtnHamburger)
    /** Kid tablet (plan §7b): mirror the sidebar's "My stuff" and person switcher. */
    private val btnKidMenu: FrameLayout? = activity.findViewById(R.id.bottomBarBtnKidMenu)
    private val btnKidHome: FrameLayout? = activity.findViewById(R.id.bottomBarBtnKidHome)
    private val btnKidSwitcher: FrameLayout? = activity.findViewById(R.id.bottomBarBtnKidSwitcher)
    // R5: the kid clock + weather, mirrored from the strip's (sidebar/KidSidebarClock.kt).
    private val kidClockGroup: View? = activity.findViewById(R.id.bottomBarKidClockGroup)
    private val kidClock: android.widget.TextView? = activity.findViewById(R.id.bottomBarKidClock)
    private val kidWeather: android.widget.TextView? = activity.findViewById(R.id.bottomBarKidWeather)
    // S2: the acting kid's initial over the switcher circle, mirrored from the strip's (SidebarStripView.paintKidSwitcher).
    private val kidSwitcherInitial: android.widget.TextView? = activity.findViewById(R.id.bottomBarKidSwitcherInitial)
    private val kidSwitcherIcon: ImageView? = activity.findViewById(R.id.bottomBarIconKidSwitcher)

    private val iconVolume: ImageView? = activity.findViewById(R.id.bottomBarIconVolume)

    /** The PAGE buttons: one per strip page, built from the strip's own list (BottomBarViewButtons). No
     *  page is named in this class - every list below that used to name five of them takes them from here. */
    private val pageButtons: BottomBarViewButtons? =
        activity.findViewById<android.view.ViewGroup>(R.id.bottomBarViewButtons)
            ?.let { BottomBarViewButtons(activity, it) { stripId -> delegateClick(stripId) } }
            ?: null.also { Log.w(TAG, "DROP: BOTTOMBAR no bottomBarViewButtons container - portrait shows no page buttons") }

    /** Every ImageView in the bar — used for tint application. */
    private val allIcons: List<ImageView> = listOfNotNull<ImageView>(
        activity.findViewById(R.id.bottomBarIconHamburger),
        activity.findViewById(R.id.bottomBarIconKidMenu),
        activity.findViewById(R.id.bottomBarIconKidHome),
        // NOT bottomBarIconKidSwitcher: white on its colored circle (applyThemeFromPalette).
        activity.findViewById(R.id.bottomBarIconBrightness),
        activity.findViewById(R.id.bottomBarIconVolume),
        activity.findViewById(R.id.bottomBarIconCamera),
        activity.findViewById(R.id.bottomBarIconMusic),
    ) + pageButtons?.icons.orEmpty()

    /** Every active-indicator strip on the page buttons. */
    private val activeIndicators: List<View> = pageButtons?.indicators.orEmpty()

    private val themeListener: () -> Unit = { applyThemeFromPalette() }

    fun initialize() {
        wireClickDelegations()
        // Apply current dark-mode tint immediately so icons (especially
        // ic_brightness, which has fillColor=#000 baked in) don't render
        // black-on-black before the first theme push.
        applyDarkModeTint(isDarkModeProvider())
        // Also try the palette right away in case it's already populated
        // from a prior session.
        applyThemeFromPalette()
        // Subscribe to live theme updates from the central palette.
        NativeThemeManager.addListener(themeListener)
    }

    fun destroy() {
        NativeThemeManager.removeListener(themeListener)
    }

    /** Toggle the bar's root visibility. */
    fun setVisible(visible: Boolean) {
        barRoot?.visibility = if (visible) View.VISIBLE else View.GONE
    }

    /**
     * Re-apply icon tint when the dark-mode flag flips. Mirrors
     * SidebarStripView.applyTheme — both sources of tint are the same
     * dark-mode pref so the bottom bar matches the sidebar exactly.
     */
    fun onDarkModeChanged(isDarkMode: Boolean) {
        applyDarkModeTint(isDarkMode)
        // Panel background may also be theme-dependent — re-pull palette.
        applyThemeFromPalette()
    }

    private fun applyDarkModeTint(isDarkMode: Boolean) {
        val iconTint = if (isDarkMode) 0xFFFFFFFF.toInt() else 0xFF212121.toInt()
        val filter: ColorFilter = PorterDuffColorFilter(iconTint, PorterDuff.Mode.SRC_IN)
        allIcons.forEach { it.colorFilter = filter }
    }

    /**
     * Apply the central palette to the panel background + active
     * indicators. Mirrors NativeSidebarController.setThemeColors's
     * sidebar-side updates so the two bars look identical.
     *
     * Called from [initialize] for the first paint and from the
     * [NativeThemeManager] listener for live updates.
     */
    private fun applyThemeFromPalette() {
        val tm = NativeThemeManager
        // Panel background — same source the sidebar's setBackdropColor uses
        // (--bg-primary). When null (no theme pushed yet) we leave the XML
        // bg_sidebar_strip drawable in place.
        tm.getBgPrimary()?.let { color ->
            val density = activity.resources.displayMetrics.density
            barPanel?.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(color)
            }
        }
        // Bar root backdrop — paint the area BEHIND the panel (the 8dp
        // side margins + the area between the panel's rounded corners
        // and the screen edges) with the grid-gap color. Mirrors the
        // sidebar's sidebarBackgroundStrip pattern so the colored
        // "land" extends behind the bar instead of showing the
        // WebView's content underneath.
        val backdrop = tm.getGridGap() ?: tm.getBgPrimary()
        backdrop?.let { color ->
            barRoot?.setBackgroundColor(color)
        }
        // Active indicator color — same source the sidebar uses
        // (--accent-primary).
        tm.getAccentPrimary()?.let { color ->
            activeIndicators.forEach { it.setBackgroundColor(color) }
        }
        // Kid person switcher: a colored circle, white icon (John, 2026-09-28). Twin of
        // SidebarStripView.paintKidSwitcher, painted from the same accent the strip uses.
        activity.findViewById<ImageView>(R.id.bottomBarIconKidSwitcher)?.colorFilter =
            PorterDuffColorFilter(0xFFFFFFFF.toInt(), PorterDuff.Mode.SRC_IN)
        tm.getAccentSecondary()?.let { color ->
            btnKidSwitcher?.background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF),
                android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(color)
                },
                null
            )
        }
    }

    /**
     * Set the active-view indicator strip directly. Mirrors the sidebar's
     * setActiveViewButton — used by the active-view callback hook so the
     * bottom bar's indicator updates in real time when the user changes
     * widgets (rather than waiting for the next syncFromSidebar pass).
     */
    fun setActiveView(activeViewId: String?) {
        pageButtons?.setActive(activeViewId)
    }

    /**
     * Mirror the kid chrome the strip shows — the weather line under the clock (R5) and the acting kid's initial in
     * their color (S2) — onto this bar. The strip is the one source (it holds what JS pushed); nothing is re-derived.
     * Called from [syncFromSidebar] AND directly when a push lands (NativeSidebarController.onKidChromeChanged), the
     * same shape as [setActiveView], so a late push reaches a visible bar without waiting for a layout apply (S2, KS-R10).
     */
    fun syncKidChrome() {
        activity.findViewById<android.widget.TextView>(R.id.sidebarKidWeather)?.let { src ->
            kidWeather?.text = src.text
            kidWeather?.visibility = src.visibility
            kidWeather?.setTextColor(src.currentTextColor)
            kidClock?.setTextColor(src.currentTextColor)
        }
        val srcInitial = activity.findViewById<android.widget.TextView>(R.id.sidebarKidSwitcherInitial) ?: return
        val known = srcInitial.visibility == View.VISIBLE
        kidSwitcherInitial?.text = srcInitial.text
        kidSwitcherInitial?.setTextColor(srcInitial.currentTextColor)
        kidSwitcherInitial?.visibility = if (known) View.VISIBLE else View.GONE
        kidSwitcherIcon?.visibility = if (known) View.GONE else View.VISIBLE
        val srcBtn = activity.findViewById<View>(R.id.sidebarBtnKidSwitcher)
        btnKidSwitcher?.contentDescription = srcBtn?.contentDescription
        // Only a KNOWN person's circle is copied (their color); before that the bar keeps the theme accent it paints.
        if (known) srcBtn?.background?.constantState?.newDrawable()?.mutate()?.let { btnKidSwitcher?.background = it }
    }

    /**
     * Sync visibility / active state from the sidebar.
     *
     * ⚠️ What calls it (corrected 10-19, O's amendment to S2): ONE caller, PortraitLayoutManager's layout apply
     * (`PortraitLayoutManager.kt` `bottomBar.syncFromSidebar()`). This comment used to add "and whenever the
     * sidebar's state may have changed" — that was intent, never behavior, and it hid that a kid person/weather
     * push arriving after the apply never reached the bar until the next rotation (KS-R10). Pushes that must reach
     * the bar in real time have their own direct path: [setActiveView] (active view) and [syncKidChrome] (kid
     * person + weather, via NativeSidebarController.onKidChromeChanged). Anything else changes on the next apply only.
     */
    fun syncFromSidebar() {
        // Mirror visibility for system controls (music / camera are
        // conditionally enabled; volume / brightness / hamburger are
        // always visible in the sidebar).
        copyVisibility(R.id.sidebarBtnMusic, btnMusic)
        copyVisibility(R.id.sidebarBtnCamera, btnCamera)
        // Kid tablet: the hamburger is no longer always visible — on a kid-tablet device it is
        // replaced by the two kid buttons (SidebarStripView.setKidTabletChrome), so mirror all three.
        copyVisibility(R.id.sidebarBtnHamburger, btnHamburger)
        copyVisibility(R.id.sidebarBtnKidMenu, btnKidMenu)
        copyVisibility(R.id.sidebarBtnKidHome, btnKidHome)
        copyVisibility(R.id.sidebarBtnKidSwitcher, btnKidSwitcher)
        // R5: the clock shows with the kid chrome; the weather line copies the strip's text and visibility.
        copyVisibility(R.id.sidebarKidClock, kidClockGroup)
        syncKidChrome()
        // Volume and brightness are hidden on a kid tablet (SidebarStripView.setKidTabletChrome).
        copyVisibility(R.id.sidebarBtnVolume, btnVolume)
        copyVisibility(R.id.sidebarBtnBrightness, btnBrightness)

        // Mirror every page button: visibility, active indicator, badge (HA sign-in), icon.
        pageButtons?.sync()

        // Mirror volume icon (muted ↔ unmuted).
        val sidebarVolumeIcon = activity.findViewById<ImageView>(R.id.sidebarIconVolume)
        sidebarVolumeIcon?.drawable?.let { iconVolume?.setImageDrawable(it.constantState?.newDrawable()) }
    }

    private fun wireClickDelegations() {
        // System controls — performClick() fires the sidebar's installed
        // click handler regardless of the sidebar's current visibility.
        btnMusic?.setOnClickListener { delegateClick(R.id.sidebarBtnMusic) }
        btnCamera?.setOnClickListener { delegateClick(R.id.sidebarBtnCamera) }
        btnVolume?.setOnClickListener { delegateClick(R.id.sidebarBtnVolume) }
        btnBrightness?.setOnClickListener { delegateClick(R.id.sidebarBtnBrightness) }
        btnHamburger?.setOnClickListener { delegateClick(R.id.sidebarBtnHamburger) }
        btnKidMenu?.setOnClickListener { delegateClick(R.id.sidebarBtnKidMenu) }
        btnKidHome?.setOnClickListener { delegateClick(R.id.sidebarBtnKidHome) }
        btnKidSwitcher?.setOnClickListener { delegateClick(R.id.sidebarBtnKidSwitcher) }
        // Page buttons delegate the same way; BottomBarViewButtons wires them at build.
    }

    private fun delegateClick(sidebarBtnId: Int) {
        val target = activity.findViewById<View>(sidebarBtnId)
        if (target == null) {
            Log.w(TAG, "Sidebar button $sidebarBtnId not found — click dropped")
            return
        }
        target.performClick()
    }

    private fun copyVisibility(sourceId: Int, target: View?) {
        val source = activity.findViewById<View>(sourceId) ?: return
        target?.visibility = source.visibility
    }

    // ── D-pad navigation (TV / portrait) ─────────────────────────────
    // The bottom bar is the portrait equivalent of the sidebar. JS focuses it
    // (DashieNative.focusBottomBar) when the user presses DOWN at the bottom
    // widget row; ◄/► move between buttons; ▲ / BACK return to the dashboard;
    // CENTER activates (reusing the sidebar click delegation, so popouts open
    // and are then d-pad-navigated by NativeSidebarController's popout handler).
    // Mirrors the sidebar's idle-highlight timeout so the focus ring fades.
    private val dpadHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var highlightTimeoutRunnable: Runnable? = null

    /** Visible, focusable buttons in left-to-right visual order. */
    private fun visibleButtons(): List<FrameLayout> =
        (listOfNotNull(btnHamburger, btnKidHome, btnKidMenu, btnBrightness, btnVolume, btnCamera, btnMusic) +
            pageButtons?.buttons.orEmpty() +   // the strip's pages, in its order
            listOfNotNull(btnKidSwitcher)      // the RIGHT end of the bar since 2026-09-28
        ).filter { it.visibility == View.VISIBLE }

    /** True when a bottom-bar button currently holds focus. */
    val hasFocus: Boolean
        get() = visibleButtons().any { it.isFocused }

    /** Entry point from DashieNative.focusBottomBar() — focus the first button. */
    fun focusBottomBar() {
        val buttons = visibleButtons()
        if (buttons.isEmpty()) return
        buttons.first().requestFocus()
        startHighlightTimeout()
        Log.d(TAG, "Bottom bar focused via d-pad")
    }

    /** Returns true if the key was consumed. Called when the bar has focus. */
    fun handleDpadKey(keyCode: Int): Boolean {
        val buttons = visibleButtons()
        if (buttons.isEmpty()) return false
        val current = buttons.indexOfFirst { it.isFocused }
        if (current < 0) return false
        return when (keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                val next = if (current <= 0) buttons.size - 1 else current - 1
                buttons[next].requestFocus(); startHighlightTimeout(); true
            }
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val next = if (current >= buttons.size - 1) 0 else current + 1
                buttons[next].requestFocus(); startHighlightTimeout(); true
            }
            android.view.KeyEvent.KEYCODE_DPAD_UP,
            android.view.KeyEvent.KEYCODE_BACK -> { returnFocusToDashboard(); true }
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> true  // nothing below the bar
            android.view.KeyEvent.KEYCODE_DPAD_CENTER,
            android.view.KeyEvent.KEYCODE_ENTER -> {
                buttons[current].performClick(); startHighlightTimeout(); true
            }
            else -> false
        }
    }

    /** Clear bar focus and hand it back to the JS dashboard (last focused slot). */
    private fun returnFocusToDashboard() {
        cancelHighlightTimeout()
        visibleButtons().forEach { it.clearFocus() }
        val webView = activity.findViewById<android.webkit.WebView>(R.id.dashboardWebView)
        webView?.requestFocus()
        webView?.evaluateJavascript(
            // BUNDLE-EXEMPT: LayoutCanvasInputHandler_restoreFocusFromBottomBar — layout canvas is the full-mode dashboard; kiosk shows HA
            "if (typeof window.LayoutCanvasInputHandler_restoreFocusFromBottomBar === 'function') " +
                "window.LayoutCanvasInputHandler_restoreFocusFromBottomBar();",
            null
        )
        Log.d(TAG, "Bottom bar yielded focus back to dashboard")
    }

    private fun startHighlightTimeout() {
        cancelHighlightTimeout()
        val r = Runnable { if (hasFocus) returnFocusToDashboard() }
        highlightTimeoutRunnable = r
        dpadHandler.postDelayed(r, HIGHLIGHT_TIMEOUT_MS)
    }

    private fun cancelHighlightTimeout() {
        highlightTimeoutRunnable?.let { dpadHandler.removeCallbacks(it) }
        highlightTimeoutRunnable = null
    }

    companion object {
        private const val TAG = "BottomBarController"
        // Mirror SELECTION_TIMEOUT / the sidebar highlight timeout (20s).
        private const val HIGHLIGHT_TIMEOUT_MS = 20_000L
    }
}
