package com.dashieapp.Dashie.sidebar

import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.util.TypedValue
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import com.dashieapp.Dashie.R

/**
 * Manages the sidebar strip UI — a 69dp vertical bar with icon buttons.
 *
 * Buttons (bottom-to-top): Music, Camera, Volume, Brightness, Hamburger.
 * Above those (when 2+ views enabled): divider + view switcher buttons (HA, Calendar Week,
 * Calendar, Chores, Rewards, Location — Week appears on d-pad devices only).
 * Music and Camera buttons are conditionally visible based on feature state.
 * View switcher buttons are conditionally visible based on enabled views.
 */
class SidebarStripView(
    private val root: FrameLayout
) {
    companion object {
        /** Room for the kid menu's "Menu" label (12sp text + its 3dp margin). */
        private const val KID_MENU_LABEL_DP = 18f

        /** One page button: its view id (the token JS mints and the strip shows/hides by), and the
         *  strip's button / icon / active-indicator / optional badge view ids. */
        data class PageView(
            val id: String,
            @androidx.annotation.IdRes val button: Int,
            @androidx.annotation.IdRes val icon: Int,
            @androidx.annotation.IdRes val indicator: Int,
            @androidx.annotation.IdRes val badge: Int = View.NO_ID,
        )

        /**
         * 🔴 THE page buttons - ONE list (A, John 11-16). The strip's maps below AND the portrait bottom bar
         * (halite/orientation/BottomBarViewButtons) are both built from it, so a page added here shows in
         * landscape AND portrait. Before this the bottom bar kept its own hand list of 5, and Sports (09-20),
         * Smart Home (10-14) and Weather (10-20) were each added to the strip only - three pages that could
         * never appear in portrait. Order = sidebar_strip.xml's layout order (the bottom bar draws in it).
         * ⚠️ A THIRD copy still lives in NativeSidebarController's `viewButtons` (click wiring) - not yet
         * folded in; see the D-row. Add a page HERE and there until it is.
         */
        val PAGE_VIEWS: List<PageView> = listOf(
            PageView("calendar", R.id.sidebarBtnViewCalendar, R.id.sidebarIconViewCalendar, R.id.sidebarActiveIndicatorViewCalendar),
            PageView("calendar-week", R.id.sidebarBtnViewCalendarWeek, R.id.sidebarIconViewCalendarWeek, R.id.sidebarActiveIndicatorViewCalendarWeek),
            PageView("chores", R.id.sidebarBtnViewChores, R.id.sidebarIconViewChores, R.id.sidebarActiveIndicatorViewChores),
            PageView("rewards", R.id.sidebarBtnViewRewards, R.id.sidebarIconViewRewards, R.id.sidebarActiveIndicatorViewRewards),
            PageView("location", R.id.sidebarBtnViewLocation, R.id.sidebarIconViewLocation, R.id.sidebarActiveIndicatorViewLocation),
            PageView("sports", R.id.sidebarBtnViewSports, R.id.sidebarIconViewSports, R.id.sidebarActiveIndicatorViewSports),
            PageView("weather", R.id.sidebarBtnViewWeather, R.id.sidebarIconViewWeather, R.id.sidebarActiveIndicatorViewWeather),
            PageView("smart-home", R.id.sidebarBtnViewSmartHome, R.id.sidebarIconViewSmartHome, R.id.sidebarActiveIndicatorViewSmartHome),
            PageView("home", R.id.sidebarBtnViewHomeAssistant, R.id.sidebarIconViewHomeAssistant,
                R.id.sidebarActiveIndicatorViewHomeAssistant, badge = R.id.sidebarBadgeHaWarning),
        )
    }

    // ── Views ────────────────────────────────────────────────────────

    val stripRoot: FrameLayout = root.findViewById(R.id.sidebarStripRoot)
    val backdrop: View = root.findViewById(R.id.sidebarBackdrop)
    val panel: View = root.findViewById(R.id.sidebarStripPanel)

    val btnMusic: FrameLayout = root.findViewById(R.id.sidebarBtnMusic)
    val btnCamera: FrameLayout = root.findViewById(R.id.sidebarBtnCamera)
    val btnVolume: FrameLayout = root.findViewById(R.id.sidebarBtnVolume)
    val btnBrightness: FrameLayout = root.findViewById(R.id.sidebarBtnBrightness)
    val btnHamburger: FrameLayout = root.findViewById(R.id.sidebarBtnHamburger)
    /** Kid tablet (plan §7b): "My stuff" and the person switcher. GONE unless [setKidTabletChrome] (true). */
    val btnKidMenu: FrameLayout = root.findViewById(R.id.sidebarBtnKidMenu)
    /** Dashie Kids only: Home above Menu (John 10-20). GONE unless [setKidTabletChrome] (true) AND KidsSurfaceGate.kidHomeButton. */
    val btnKidHome: FrameLayout = root.findViewById(R.id.sidebarBtnKidHome)
    val btnKidSwitcher: FrameLayout = root.findViewById(R.id.sidebarBtnKidSwitcher)
    /** The acting kid's name under the switcher (John, 2026-10-07); tapping it opens the switcher too. */
    val kidSwitcherName: android.widget.TextView = root.findViewById(R.id.sidebarKidSwitcherName)
    private val kidSwitcherIcon: ImageView = root.findViewById(R.id.sidebarIconKidSwitcher)
    private val kidSwitcherInitial: android.widget.TextView = root.findViewById(R.id.sidebarKidSwitcherInitial)
    private val kidMenuLabel: android.widget.TextView = root.findViewById(R.id.sidebarLabelKidMenu)
    private val kidHomeLabel: android.widget.TextView = root.findViewById(R.id.sidebarLabelKidHome)
    /** R5: the clock + weather at the top of the kid strip (KidSidebarClock.kt). */
    internal val kidClock = KidSidebarClock(root)

    val iconVolume: ImageView = root.findViewById(R.id.sidebarIconVolume)

    // ── View switcher buttons ────────────────────────────────────────

    val btnViewHomeAssistant: FrameLayout = root.findViewById(R.id.sidebarBtnViewHomeAssistant)
    val btnViewCalendar: FrameLayout = root.findViewById(R.id.sidebarBtnViewCalendar)

    /** The WEEK half of the Month/Week pair (John's release item 3). Shown only on d-pad
     *  devices — and that gate is NOT here: JS mints the `calendar-week` view id only for a
     *  TV device type, and this button appears for the same reason every other one does,
     *  because that id arrived in [setEnabledViewButtons]. Nothing in this class knows what
     *  a view MODE is; the ids are opaque tokens JS both mints and interprets. */
    val btnViewCalendarWeek: FrameLayout = root.findViewById(R.id.sidebarBtnViewCalendarWeek)
    val btnViewChores: FrameLayout = root.findViewById(R.id.sidebarBtnViewChores)
    val btnViewRewards: FrameLayout = root.findViewById(R.id.sidebarBtnViewRewards)
    val btnViewLocation: FrameLayout = root.findViewById(R.id.sidebarBtnViewLocation)
    val btnViewSports: FrameLayout = root.findViewById(R.id.sidebarBtnViewSports)
    val btnViewWeather: FrameLayout = root.findViewById(R.id.sidebarBtnViewWeather)
    /** The Smart Home widget's own button (HC 10-14): a tablet without HA, JS mode `own_button`. */
    val btnViewSmartHome: FrameLayout = root.findViewById(R.id.sidebarBtnViewSmartHome)
    private val viewSwitcherDivider: View = root.findViewById(R.id.sidebarViewSwitcherDivider)
    /** Sign-in required warning badge on the HA icon. Visibility is driven
     *  by [setHaNeedsLogin] from NativeSidebarController. */
    private val badgeHaWarning: ImageView = root.findViewById(R.id.sidebarBadgeHaWarning)

    /**
     * Show or hide the amber warning triangle on the Home Assistant icon.
     * Returns the new visibility state for callers that want to use it
     * elsewhere (e.g. to override the click handler).
     */
    fun setHaNeedsLogin(needsLogin: Boolean) {
        badgeHaWarning.visibility = if (needsLogin) View.VISIBLE else View.GONE
    }

    /** Whether the HA warning badge is currently visible. Read by the
     *  click handler in NativeSidebarController to decide between the
     *  default view-switch and the HA login prompt. */
    val haNeedsLogin: Boolean
        get() = badgeHaWarning.visibility == View.VISIBLE

    /**
     * The "home" button's picture (John 10-14: "use the same icon that we have on iOS instead of the HA logo"). In
     * `replace_ha` the Smart Home widget holds "home" (sidebar-calendar-pair.js rotationViewIds), so the button shows
     * the Smart Home mark and reads "Smart Home"; otherwise the HA logo. ONLY the picture and the label change: the
     * button, its view id and the sign-in badge above it stay, so a tap while HA needs a login still opens the HA login.
     */
    fun setHomeShowsSmartHome(smartHome: Boolean) {
        val icon = viewIconMap["home"]
            ?: return android.util.Log.w("SidebarStrip", "DROP: no \"home\" icon in viewIconMap - the house button keeps its picture").let { }
        icon.setImageResource(if (smartHome) R.drawable.ic_sidebar_smart_home else R.drawable.ic_sidebar_home_assistant)
        icon.contentDescription = if (smartHome) "Smart Home" else "Home Assistant"
    }

    // The three per-page maps are built from [PAGE_VIEWS], the ONE list of page buttons.
    private val viewButtonMap: Map<String, FrameLayout> =
        PAGE_VIEWS.associate { it.id to root.findViewById<FrameLayout>(it.button) }

    private val viewIconMap: Map<String, ImageView> =
        PAGE_VIEWS.associate { it.id to root.findViewById<ImageView>(it.icon) }

    private val viewActiveIndicatorMap: Map<String, View> =
        PAGE_VIEWS.associate { it.id to root.findViewById<View>(it.indicator) }

    private val allIcons: List<ImageView> = listOf(
        root.findViewById(R.id.sidebarIconMusic),
        root.findViewById(R.id.sidebarIconCamera),
        root.findViewById(R.id.sidebarIconVolume),
        root.findViewById(R.id.sidebarIconBrightness),
        root.findViewById(R.id.sidebarIconHamburger),
        root.findViewById(R.id.sidebarIconKidMenu),
        root.findViewById(R.id.sidebarIconKidHome),
        // NOT sidebarIconKidSwitcher: it is white on its colored circle (paintKidSwitcher), never theme-tinted.
        root.findViewById(R.id.sidebarIconViewHomeAssistant),
        root.findViewById(R.id.sidebarIconViewCalendar),
        root.findViewById(R.id.sidebarIconViewCalendarWeek),
        root.findViewById(R.id.sidebarIconViewChores),
        root.findViewById(R.id.sidebarIconViewRewards),
        root.findViewById(R.id.sidebarIconViewLocation),
        // 🔴 Sports MUST be here. This list is what applyTheme() paints with the PorterDuff
        // filter, and it is the only one of the eight enumerations NOT keyed by view id — it
        // sits among the five control icons, so it reads as unrelated plumbing. Omit Sports and
        // it is the single glyph that never gets recoloured: black strokes on a dark strip,
        // invisible, while touch, d-pad, click and the active indicator all still pass.
        root.findViewById(R.id.sidebarIconViewSports),
        // Weather (WE 10-20): the same reason as Sports - left out, it is the one glyph never recolored.
        root.findViewById(R.id.sidebarIconViewWeather),
        // Smart Home: the same reason as Sports above - left out, it is the one glyph never recolored.
        root.findViewById(R.id.sidebarIconViewSmartHome)
    )

    /**
     * The Week button's icon: the calendar outline with the number of days shown inside it (John,
     * 2026-09-13). Set on the SAME ImageView the rest of this class themes and sizes, so [applyTheme]'s
     * colour filter and [applyIconSize] reach it exactly as they reach every other icon.
     */
    private val calendarWeekIcon: ImageView = root.findViewById(R.id.sidebarIconViewCalendarWeek)
    private val calendarDayCountDrawable = CalendarDayCountDrawable(root.context).also {
        calendarWeekIcon.setImageDrawable(it)
    }

    init {
        setWeekDayCount(CalendarDayCountDrawable.DEFAULT_DAY_COUNT)
        root.findViewById<ImageView>(R.id.sidebarIconKidSwitcher).colorFilter =
            PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
    }

    /** The theme accent: the switcher's circle until JS says who is acting. */
    private var kidAccent: Int = 0xFFF28C28.toInt()
    /** Who is acting, from DashieNative.setKidSidebarPerson (contract row 190); null = not known yet. */
    private var kidPerson: KidSidebarPerson? = null

    /**
     * The kid person switcher's circle. With an acting kid it is THEIR color with their initial (John,
     * 2026-10-07: "use the kid's avatar in the top left (their color and initial) with their name written
     * below it"); before JS has said who, the theme accent with the generic person icon (2026-09-28).
     * Color, initial and ink all come from JS (kid-avatar.js): nothing is derived here.
     */
    private fun paintKidSwitcher(accent: Int) {
        kidAccent = accent
        val person = kidPerson
        btnKidSwitcher.background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x33FFFFFF),
            android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(person?.color ?: accent)
            },
            null
        )
        if (person != null) {
            kidSwitcherInitial.text = person.initial
            kidSwitcherInitial.setTextColor(person.ink)
            kidSwitcherInitial.visibility = View.VISIBLE
            kidSwitcherIcon.visibility = View.GONE
            btnKidSwitcher.contentDescription = "${person.name}. Switch person"
        } else {
            kidSwitcherInitial.visibility = View.GONE
            kidSwitcherIcon.visibility = View.VISIBLE
            btnKidSwitcher.contentDescription = "Switch person"
        }
        kidSwitcherName.text = person?.name ?: ""
        kidSwitcherName.visibility = if (kidChromeOn && !person?.name.isNullOrEmpty()) View.VISIBLE else View.GONE
    }

    /** Show who is acting (null restores the generic icon). Main thread. */
    fun setKidPerson(person: KidSidebarPerson?) {
        kidPerson = person
        paintKidSwitcher(kidAccent)
    }

    /**
     * The number the Week icon shows — the days displayed the last time the N-day view was selected.
     * Today the Week button only ever selects 7 ([CalendarDayCountDrawable.DEFAULT_DAY_COUNT]) and the
     * value is not persisted (John's OK); the future "press again to change the number of days" sets it.
     */
    fun setWeekDayCount(days: Int) {
        calendarDayCountDrawable.dayCount = days
        calendarWeekIcon.contentDescription = "${calendarDayCountDrawable.dayCount}-day view"
    }

    // ── Theme colors (from webapp via DashieNative.setSidebarThemeColors) ──────

    /** Themed strip backdrop (parsed from --bg-primary). When set, [setPinnedBackground]
     *  uses it for the pinned state instead of the static drawables. Null until JS
     *  has pushed a theme color. */
    private var themedBackdropColor: Int? = null

    /**
     * The dark-mode state [themedBackdropColor] was pushed under — board row 226.
     *
     * 🔴 A colour carries no record of the mode it was chosen for, and that is the whole defect.
     * [setPinnedBackground] used to let a pushed colour outrank `isDarkMode` unconditionally, so
     * a colour pushed under LIGHT kept painting the pinned strip after the user switched to DARK.
     * Stamping the mode at push time is what lets the paint path ask whether the two still agree.
     *
     * Null whenever [themedBackdropColor] is null.
     */
    private var themedBackdropColorMode: Boolean? = null

    /** Accent color (--accent-secondary equivalent, reserved for future use) */
    fun setAccentColor(colorHex: String) {
        // Reserved for future use
    }

    /** Primary color (--accent-primary equivalent) — used for the active view indicator bar */
    fun setPrimaryColor(colorHex: String) {
        try {
            val color = Color.parseColor(colorHex)
            viewActiveIndicatorMap.values.forEach { it.setBackgroundColor(color) }
        } catch (e: IllegalArgumentException) {
            android.util.Log.w("SidebarStrip", "Invalid primary color: $colorHex")
        }
    }

    /** Backdrop color (--bg-primary equivalent). Painted on the pinned panel so the strip
     *  tracks per-theme widget background instead of the static near-black/near-white
     *  drawables. Overlay (unpinned) mode keeps its translucent drawable so floating
     *  sidebar doesn't block content underneath.
     *
     *  Uses a GradientDrawable with 10dp corner radius to preserve the rounded-corner
     *  shape from bg_sidebar_strip.xml (a flat setBackgroundColor would lose the
     *  rounding). */
    fun setBackdropColor(color: Int, isDarkMode: Boolean) {
        themedBackdropColor = color
        // Row 226 — stamp the mode this colour was chosen for. Without it the paint path cannot
        // tell a colour that is CURRENT from one whose pusher stopped running (kiosk, where the
        // WebView is Home Assistant and the Dashie theme JS never fires again).
        themedBackdropColorMode = isDarkMode
        val density = root.resources.displayMetrics.density
        panel.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = 10f * density
            setColor(color)
        }
    }

    /** Read the themed backdrop color (null when JS hasn't pushed one). Used by
     *  NativeSidebarController.currentBackdropColor() to keep the separate
     *  sidebarBackgroundStrip view in sync with the panel. */
    fun getThemedBackdropColor(): Int? = themedBackdropColor

    /** Drop any pushed theme color so the strip reverts to its neutral static
     *  drawables. Called on sign-out — a kiosk HA user with no Dashie account
     *  shouldn't keep the previously-logged-in account's theme on the strip. */
    fun clearThemedColors(pinned: Boolean, isDarkMode: Boolean) {
        themedBackdropColor = null
        themedBackdropColorMode = null
        setPinnedBackground(pinned, isDarkMode)
    }

    /** Theme the focused-state highlight on every sidebar icon button. The static
     *  bg_sidebar_button drawable hardcodes #FF9500 orange for focus fill +
     *  stroke; replace each button's background with a themed RippleDrawable.
     *
     *  Iterates known button references directly rather than walking the panel
     *  tree by constantState — RippleDrawable's wrapping confuses constantState
     *  equality and the walker silently no-ops. Direct refs are exhaustive
     *  (every button in sidebar_strip.xml has a field on this class) and
     *  cheaper. */
    fun applyButtonHighlightTheme(accent: Int) {
        val buttons = listOf(
            btnMusic, btnCamera, btnVolume, btnBrightness, btnHamburger, btnKidHome, btnKidMenu,
            btnViewCalendarWeek, btnViewCalendar, btnViewChores, btnViewRewards, btnViewLocation,
            btnViewSports, btnViewWeather, btnViewSmartHome, btnViewHomeAssistant
        )
        // New drawable instance per button — sharing a single RippleDrawable
        // would make focus state on one button highlight all of them.
        buttons.forEach { it.background = makeThemedSidebarButtonBg(accent) }
        paintKidSwitcher(accent)
    }

    private fun makeThemedSidebarButtonBg(accent: Int): android.graphics.drawable.RippleDrawable {
        val density = root.resources.displayMetrics.density
        val focusedFill = (accent and 0x00FFFFFF) or (0x33 shl 24)  // ~20% alpha
        val rippleAlpha = (accent and 0x00FFFFFF) or (0x30 shl 24)
        val selector = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 6f * density
                setColor(focusedFill)
                setStroke((2f * density).toInt(), accent)
            })
            addState(intArrayOf(), android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 6f * density
                setColor(android.graphics.Color.TRANSPARENT)
            })
        }
        return android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(rippleAlpha),
            selector,
            null
        )
    }

    // ── Strip width ─────────────────────────────────────────────────

    /**
     * Apply a size multiplier to the strip panel width.
     * Base width is 69dp (XML default); multiplier scales proportionally so the
     * strip stays visually balanced with the icon multiplier.
     */
    fun applyStripWidth(multiplier: Float) {
        val baseDp = 69f
        val widthPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, baseDp * multiplier, root.resources.displayMetrics
        ).toInt()
        panel.layoutParams = panel.layoutParams?.apply { width = widthPx }
        panel.requestLayout()
    }

    // ── Vertical spacing ────────────────────────────────────────────

    /** Multiplier applied to button height and inter-button margin. Read by setEnabledViewButtons. */
    private var spacingMultiplier: Float = 1f

    /**
     * Apply a size multiplier to button height (base 50dp) and vertical gap (base 8dp)
     * between buttons. Keeps icons packed tightly on devices with smaller strips (TV,
     * Fire tablet-class). First visible button retains 0 top margin (handled in
     * setEnabledViewButtons and explicit no-margin in XML for the top of each section).
     */
    fun applyButtonSpacing(multiplier: Float) {
        spacingMultiplier = multiplier
        val buttonHeightPx = dp(50f * multiplier * kidScale)
        val marginPx = dp(8f * multiplier)
        val dividerMarginPx = dp(10f * multiplier)

        // All buttons (view switcher + control strip)
        val allButtons = listOf(
            btnViewCalendarWeek, btnViewCalendar, btnViewChores, btnViewRewards, btnViewLocation,
            btnViewSports, btnViewWeather, btnViewSmartHome, btnViewHomeAssistant,
            // NOT btnKidSwitcher: a fixed 56dp circle (sidebar_strip.xml); scaling its height alone makes an oval.
            btnMusic, btnCamera, btnVolume, btnBrightness, btnHamburger, btnKidHome, btnKidMenu
        )
        allButtons.forEach { btn ->
            val lp = btn.layoutParams as? android.view.ViewGroup.MarginLayoutParams ?: return@forEach
            lp.height = buttonHeightPx
            // Preserve existing top margin behavior: 0 for first-in-section (set by XML
            // or setEnabledViewButtons), scaled-8dp for others. We detect "non-zero" to
            // avoid stomping intentional zero margins.
            if (lp.topMargin > 0) lp.topMargin = marginPx
            btn.layoutParams = lp
        }
        // The kid menu button also holds its "Menu" label under the icon (John, 2026-10-07): taller by the label,
        // or the label overlaps the icon (Fire vc341, measured: "Menu" printed across the icon's bottom row).
        // Home carries its "Home" label the same way.
        listOf(btnKidMenu, btnKidHome).forEach { b ->
            (b.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { lp ->
                lp.height = buttonHeightPx + dp(KID_MENU_LABEL_DP)
                b.layoutParams = lp
            }
        }

        // Divider below view switcher
        (viewSwitcherDivider.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { lp ->
            lp.bottomMargin = dividerMarginPx
            viewSwitcherDivider.layoutParams = lp
        }
    }


    private fun dp(value: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value, root.resources.displayMetrics
    ).toInt()

    // ── Icon sizing ─────────────────────────────────────────────────

    /**
     * Apply a size multiplier to control icons (music, camera, volume, brightness, hamburger).
     * View switcher icons get a 10% boost on top of this for visual prominence.
     * Base size is 30dp; multiplier scales proportionally.
     */
    fun applyIconSize(multiplier: Float) {
        iconMultiplier = multiplier
        val baseDp = 30f * kidScale
        val controlIcons = listOf(
            root.findViewById<ImageView>(R.id.sidebarIconMusic),
            root.findViewById<ImageView>(R.id.sidebarIconCamera),
            root.findViewById<ImageView>(R.id.sidebarIconVolume),
            root.findViewById<ImageView>(R.id.sidebarIconBrightness),
            root.findViewById<ImageView>(R.id.sidebarIconHamburger),
            root.findViewById<ImageView>(R.id.sidebarIconKidMenu),
            root.findViewById<ImageView>(R.id.sidebarIconKidHome)
        )
        val viewIcons = viewIconMap.values.toList()

        val sizePx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, baseDp * multiplier, root.resources.displayMetrics
        ).toInt()
        val viewSizePx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, baseDp * multiplier * 1.2f, root.resources.displayMetrics
        ).toInt()

        controlIcons.forEach { icon ->
            icon?.layoutParams = icon?.layoutParams?.apply { width = sizePx; height = sizePx }
            icon?.requestLayout()
        }
        viewIcons.forEach { icon ->
            icon.layoutParams = icon.layoutParams.apply { width = viewSizePx; height = viewSizePx }
            icon.requestLayout()
        }
    }

    // ── Button visibility ────────────────────────────────────────────

    fun setMusicVisible(visible: Boolean) {
        btnMusic.visibility = if (visible) View.VISIBLE else View.GONE
    }

    /** The camera strip's own wish; a kid tablet overrides it (cameras open from My stuff instead). */
    private var cameraWanted = false
    private var kidChromeOn = false

    fun setCameraVisible(visible: Boolean) {
        cameraWanted = visible
        btnCamera.visibility = if (visible && !kidChromeOn) View.VISIBLE else View.GONE
    }

    // ── Volume icon state ────────────────────────────────────────────

    fun updateVolumeIcon(isMuted: Boolean) {
        iconVolume.setImageResource(
            if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_up
        )
    }

    // ── Theme / Dark mode support ────────────────────────────────────

    fun applyTheme(isDarkMode: Boolean) {
        val iconTint = if (isDarkMode) 0xFFFFFFFF.toInt() else 0xFF212121.toInt()
        val filter: ColorFilter = PorterDuffColorFilter(iconTint, PorterDuff.Mode.SRC_IN)
        allIcons.forEach { it.colorFilter = filter }
        // The kid labels ("Menu", the kid's name) read in the same color as the icons above them.
        kidMenuLabel.setTextColor(iconTint)
        kidHomeLabel.setTextColor(iconTint)
        kidSwitcherName.setTextColor(iconTint)
        kidClock.tint(iconTint)
    }

    fun setPinnedBackground(pinned: Boolean, isDarkMode: Boolean) {
        // Pinned + themed color present: paint themed color with the SAME 10dp
        // rounded corners as bg_sidebar_strip.xml (a flat setBackgroundColor
        // would drop the rounding).
        // Overlay always uses the translucent drawable so floating sidebar
        // doesn't block content underneath.
        // 🔴 ROW 226 — the pushed colour may only outrank `isDarkMode` while it AGREES with it.
        //
        // This used to be `if (pinned && themed != null) { paint(themed); return }`, so a colour
        // pushed under LIGHT went on painting the pinned strip after the user switched to DARK,
        // and `isDarkMode` — correctly computed and correctly passed in by
        // `NativeSidebarController.onToggleDarkMode` — was discarded by the callee.
        //
        // It explains every case John reported (2026-09-09, `.41`, kiosk):
        //   • icons re-themed        — `applyTheme` has no such early return
        //   • UNPINNED re-themed     — `pinned` false, so the branch could not fire
        //   • PINNED stayed light    — the branch fired and the mode was thrown away
        //   • only in KIOSK          — in widgets mode the web app re-pushes `--bg-primary` on a
        //     theme change, so a FRESH colour arrives and MASKS the defect. In kiosk the WebView
        //     is Home Assistant, nothing re-pushes, and the cached light value stands forever.
        //
        // 📌 The mode check is kept even though the caller now also clears the colour when its
        // pusher is gone (`!showsDashboard` → `clearThemedColors`). Belt and braces deliberately:
        // the clear fixes the case we know about, this fixes **any** surface that stops
        // re-pushing — and the bare early return was wrong even with a fresh colour, which is
        // what made it a trap rather than a bug.
        val themed = themedBackdropColor
        val themedMatchesMode = themedBackdropColorMode == isDarkMode
        if (pinned && themed != null && themedMatchesMode) {
            val density = root.resources.displayMetrics.density
            panel.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(themed)
            }
            return
        }
        if (pinned && themed != null) {
            // Standing rule 2 — falling back to the static drawable because the pushed colour is
            // stale is a decision worth seeing; silently painting the right thing hides that a
            // theme pusher stopped answering.
            android.util.Log.i(
                "SidebarStrip",
                "themed backdrop IGNORED — pushed under isDarkMode=$themedBackdropColorMode, now $isDarkMode; " +
                "using the mode drawable (row 226)"
            )
        }
        panel.setBackgroundResource(
            if (pinned) {
                if (isDarkMode) R.drawable.bg_sidebar_strip else R.drawable.bg_sidebar_strip_light
            } else {
                if (isDarkMode) R.drawable.bg_sidebar_strip_overlay else R.drawable.bg_sidebar_strip_overlay_light
            }
        )
    }

    // ── Backdrop for overlay (unpinned) mode ─────────────────────────

    fun showBackdrop() {
        backdrop.visibility = View.VISIBLE
    }

    fun hideBackdrop() {
        backdrop.visibility = View.GONE
    }

    // ── View switcher visibility / active state ───────────────────────

    /**
     * Show or hide the view switcher section (divider + buttons).
     * Called by NativeSidebarController when enabled views are updated.
     * @param enabledViewIds List of view IDs to show (e.g. ["calendar", "chores"]).
     *                       If fewer than 2, the entire section is hidden.
     */
    /**
     * Kid tablet chrome (plan §7b, John's ruling 13): on a kid-tablet DEVICE the hamburger is replaced
     * by "My stuff" and the person switcher, for WHOEVER is acting. Device-keyed on purpose; see
     * KidTabletDeviceGate. Off everywhere else, which is today's strip exactly.
     */
    fun setKidTabletChrome(on: Boolean) {
        kidChromeOn = on
        // Kid strip = the person switcher + My stuff, nothing else (John, 2026-10-04: "simplify the sidebar to
        // menu and the avatar at the top left ... nav to flow through the main menu"). Cameras moved to a My
        // stuff tile (DashieNative.openCameras); the view buttons are emptied by KidTabletGate.STRIP_VIEWS.
        btnCamera.visibility = if (!on && cameraWanted) View.VISIBLE else View.GONE
        btnHamburger.visibility = if (on) View.GONE else View.VISIBLE
        btnKidMenu.visibility = if (on) View.VISIBLE else View.GONE
        btnKidHome.visibility = if (on && com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate.kidHomeButton()) View.VISIBLE else View.GONE
        btnKidSwitcher.visibility = if (on) View.VISIBLE else View.GONE
        kidClock.setOn(on)
        kidSwitcherName.visibility = if (on && !kidPerson?.name.isNullOrEmpty()) View.VISIBLE else View.GONE
        // No volume or brightness for a kid (John, 2026-09-28). Both are always shown otherwise.
        btnVolume.visibility = if (on) View.GONE else View.VISIBLE
        btnBrightness.visibility = if (on) View.GONE else View.VISIBLE
        // Kid mode (John, 2026-09-28): the controls sit CENTERED in the strip, clear of the Amazon nav bar
        // at the bottom edge (the flex spacer that pushes them down goes, a bottom spacer balances the top
        // one), and they are larger. Re-applied with the last multipliers so the order of calls can't undo it.
        kidScale = if (on) KidTabletGate.KID_CONTROL_SCALE else 1f
        root.findViewById<View>(R.id.sidebarStripFlexSpacer).visibility = if (on) View.GONE else View.VISIBLE
        root.findViewById<View>(R.id.sidebarStripKidBottomSpacer).visibility = if (on) View.VISIBLE else View.GONE
        root.findViewById<View>(R.id.sidebarStripKidBalance).visibility = if (on) View.VISIBLE else View.GONE
        root.findViewById<View>(R.id.sidebarStripKidTopBalance).visibility = if (on) View.VISIBLE else View.GONE
        if (on && !kidBalanceWired) {
            kidBalanceWired = true
            root.findViewById<View>(R.id.sidebarStripScrollContent).addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> balanceKidTopBlock() }
        }
        applyButtonSpacing(spacingMultiplier)
        applyIconSize(iconMultiplier)
    }

    private var kidBalanceWired = false

    /**
     * Menu centres on the WHOLE bar (John 10-15), with the avatar at the BOTTOM of the strip (John 10-20: "put the
     * winston/user avatar to the bottom left of the sidebar and vertically center the menu icon"). The top block (clock,
     * weather icon, temperature) and the bottom block (avatar + name + the column's bottom padding) rarely match, so the
     * lighter end gets a Space making up the difference ([kidBalances]) and the two weight-1 spacers then split what is
     * left evenly around Menu. Re-measured after every layout (the weather arrives late; the name comes and goes);
     * posted, so it never changes a size inside the layout pass that reported it.
     */
    internal fun balanceKidTopBlock() {
        val topBalance = root.findViewById<View>(R.id.sidebarStripKidTopBalance)
        val bottomBalance = root.findViewById<View>(R.id.sidebarStripKidBalance)
        val content = root.findViewById<View>(R.id.sidebarStripScrollContent)
        val (wantTop, wantBottom) = if (!kidChromeOn) 0 to 0 else {
            val topBlock = listOf(R.id.sidebarKidClock, R.id.sidebarKidWeatherIcon, R.id.sidebarKidWeather)
                .map { root.findViewById<View>(it) }.filter { it.visibility == View.VISIBLE }.maxOfOrNull { it.bottom } ?: 0
            val switcher = root.findViewById<View>(R.id.sidebarBtnKidSwitcher)
            val switcherTop = switcher.top - ((switcher.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.topMargin ?: 0)
            // The centred group (Home + Menu in Dashie Kids, Menu alone elsewhere): its first button's top margin sits
            // between the spacer above and the group, pushing it down by half of it: count it on top.
            val first = if (btnKidHome.visibility == View.VISIBLE) btnKidHome else btnKidMenu
            val menuTopMargin = (first.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.topMargin ?: 0
            kidBalances(topBlock + menuTopMargin, content.height - switcherTop)
        }
        if (topBalance.layoutParams.height == wantTop && bottomBalance.layoutParams.height == wantBottom) return
        // The main looper, not View.post: a View.post on a strip not yet attached waits for attach, and this must
        // also run for a strip measured before it is shown.
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            topBalance.layoutParams = topBalance.layoutParams.apply { height = wantTop }
            bottomBalance.layoutParams = bottomBalance.layoutParams.apply { height = wantBottom }
        }
    }

    /** 1f normally; [KidTabletGate.KID_CONTROL_SCALE] on a kid tablet. Folded into button + icon sizes. */
    private var kidScale = 1f
    private var iconMultiplier = 1f

    fun setEnabledViewButtons(enabledViewIds: List<String>) {
        val showSwitcher = enabledViewIds.size >= 2
        val scaledMarginPx = dp(8f * spacingMultiplier)
        // The zero top margin belongs to the TOP-MOST enabled button in the LAYOUT, not the first id in
        // JS's list: the two orders can disagree across web/APK versions (John moved Week below Month,
        // 2026-09-13), and a list-order rule would put the margin on the wrong row for that window.
        val firstInLayout = viewButtonsInLayoutOrder().firstOrNull { it.first in enabledViewIds }?.first
            ?: enabledViewIds.firstOrNull()
        viewButtonMap.forEach { (viewId, btn) ->
            // Clear top margin on first visible button so centering is symmetric
            if (showSwitcher && viewId in enabledViewIds) {
                val isFirstVisible = firstInLayout == viewId
                val params = btn.layoutParams as? android.view.ViewGroup.MarginLayoutParams
                params?.topMargin = if (isFirstVisible) 0 else scaledMarginPx
                btn.layoutParams = params
                btn.visibility = View.VISIBLE
            } else {
                btn.visibility = View.GONE
            }
        }
        viewSwitcherDivider.visibility = if (showSwitcher) View.VISIBLE else View.GONE
    }

    /** The view buttons as (viewId, button), in the order sidebar_strip.xml lays them out. */
    private fun viewButtonsInLayoutOrder(): List<Pair<String, FrameLayout>> {
        val section = root.findViewById<android.view.ViewGroup>(R.id.sidebarViewSwitcherSection) ?: return emptyList()
        val idByButton = viewButtonMap.entries.associate { (id, btn) -> btn to id }
        return (0 until section.childCount).mapNotNull { i ->
            val btn = section.getChildAt(i) as? FrameLayout ?: return@mapNotNull null
            idByButton[btn]?.let { it to btn }
        }
    }

    /**
     * Highlight the active view button (current view).
     * Active button shows the indicator bar; all icons remain fully opaque.
     */
    fun setActiveViewButton(activeViewId: String?) {
        viewButtonMap.forEach { (viewId, btn) ->
            if (btn.visibility != View.VISIBLE) return@forEach
            val indicator = viewActiveIndicatorMap[viewId]
            indicator?.visibility = if (viewId == activeViewId) View.VISIBLE else View.GONE
        }
    }

    // ── Clickable buttons list (for D-pad navigation) ────────────────

    fun getVisibleButtons(): List<View> {
        // Order MUST match the visual XML layout order (top-to-bottom) so d-pad
        // up/down navigation follows what the user sees. Home Assistant is the
        // last view button in the layout, not the first.
        // 🔴 btnViewCalendarWeek sits immediately AFTER btnViewCalendar here because that is
        // where it sits in sidebar_strip.xml — Week BELOW Month, John 2026-09-13 (superseding
        // his 2026-09-11 "Week above Month"). Omitting it would have been INVISIBLE in review and
        // broken on the only devices that can see it: the Month/Week pair renders on d-pad devices
        // ONLY, so a button missing from this list is a button d-pad up/down skips. Getting the
        // ORDER wrong is the quieter version of the same bug — so SidebarStripOrderTest now pins
        // this list against the XML order instead of leaving it to this comment.
        val viewBtns = listOf(
            btnViewCalendar, btnViewCalendarWeek, btnViewChores, btnViewRewards, btnViewLocation,
            btnViewSports, btnViewWeather, btnViewSmartHome, btnViewHomeAssistant
        ).filter { it.visibility == View.VISIBLE }
        // John 10-20: the kid person switcher is the LAST thing in the strip, below My stuff (R5 had it above); Home
        // (Dashie Kids) sits above Menu.
        val controlBtns = listOf(btnMusic, btnCamera, btnVolume, btnBrightness, btnHamburger, btnKidHome, btnKidMenu, btnKidSwitcher)
            .filter { it.visibility == View.VISIBLE }
        return viewBtns + controlBtns
    }

    /**
     * Stop a MOUSE click on the strip from also reaching the WebView underneath.
     *
     * ## D-003b (GitHub #3, gohamstergo) — measured, not reasoned
     *
     * gohamstergo, 09-05: *"When clicking (via USB mouse) on buttons on the Dashie
     * sidebar, it seems to click-through and interact with the HA Dashboard
     * beneath"* — and *"i just armed my house alarm when sending diagnostics XD."*
     *
     * 🔑 **A mouse click here never travels the TOUCH channel at all.** An
     * on-device dispatch probe (Fire TV Stick 4K Max, Fire OS / Android 7.1.2)
     * recorded, for one click at raw(75,701):
     *
     * ```
     * GENERIC panel     BTN_PRESS MOUSE btn=1 clickable=true
     * GENERIC backdrop  BTN_PRESS MOUSE btn=1 clickable=true
     * GENERIC stripRoot BTN_PRESS MOUSE btn=1 clickable=false
     * GENERIC WEBVIEW   BTN_PRESS MOUSE btn=1 clickable=true
     * ```
     *
     * **Not one `TOUCH … DOWN` line anywhere** — on any view. The mouse delivers
     * `ACTION_BUTTON_PRESS` through [View.onGenericMotionEvent], and generic-motion
     * pointer events are offered to every view in the chain rather than being
     * consumed by the first one that handles them.
     *
     * ⚠️ **Which is why `android:clickable="true"` did not fix this** (`b1fec641`,
     * kept — it closes a real but SEPARATE hole where the strip's dead zones
     * consumed no TOUCH). `clickable` governs `onTouchEvent`; it has no bearing on
     * this channel. The probe line above proves it directly: `backdrop` is
     * `clickable=true` and passes `BTN_PRESS` straight through anyway.
     *
     * It is also why a finger never reproduces it (touch channel, consumed
     * correctly) and why `input mouse tap` could not reproduce it on the Fire
     * tablet on 09-24 — that synthesises touch-path events, so that negative was
     * structurally incapable of finding this.
     *
     * ## What this consumes, and what it deliberately does not
     *
     * Only `ACTION_BUTTON_PRESS`/`ACTION_BUTTON_RELEASE` — the events that
     * ACTUATE something underneath. Hover (`HOVER_ENTER`/`HOVER_EXIT`/
     * `HOVER_MOVE`) and scroll are left alone: hover reaching HA is harmless (it
     * highlights, it does not arm an alarm), and swallowing scroll would break
     * the wheel over the strip on short screens where the icon column scrolls.
     */
    fun consumeMouseButtonsOverStrip() = panel.consumeMouseButtonPresses()
}

/**
 * The kid strip's two balances, (top, bottom), so Menu sits on the bar's middle: [topBlock] is the top block's bottom
 * edge (it includes the column's top padding); [bottomBlock] is everything from the avatar's top margin to the column's
 * bottom edge (avatar, name, bottom padding). Whichever end is lighter gets the difference; the other gets 0. Pure.
 */
internal fun kidBalances(topBlock: Int, bottomBlock: Int): Pair<Int, Int> =
    (bottomBlock - topBlock).coerceAtLeast(0) to (topBlock - bottomBlock).coerceAtLeast(0)
