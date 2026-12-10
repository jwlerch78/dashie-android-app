package com.dashieapp.Dashie.sidebar

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.webkit.WebView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.dashieapp.Dashie.R
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * The Event Theme chooser (opened from the header's game-day banner): its rows and the two calls into the webapp.
 * Thread A s196; structure approved by O on `staging 1e3a8b4c6`, drawn in mock-up `76e84b79`.
 *
 * ── WHAT THIS DOES NOT DO: DECIDE ──
 * Native issues "choose this team today" / "no theme today" and nothing else. The web controller
 * (`game-day-controller.js`) owns the override, re-evaluates, repaints, and pushes a fresh payload —
 * which is how this row learns the outcome. There is no native copy of the override to disagree with.
 *
 * ── THE JS CALLS ARE LITERAL ON PURPOSE ──
 * `lint:bridge-members` greps Kotlin for `dashieGameDay.<member>(` and checks each name against the
 * facade in `core-initializer.js`. An alias (`var g = window.dashieGameDay; g.chooseToday(…)`) or an
 * interpolated member name would be invisible to it, so neither is used.
 *
 * BUNDLE-EXEMPT: dashieGameDay — full-mode only. The kiosk bundle ships no game-day code (0 `GAMEDAY`
 * in kiosk-shell/kiosk-services, measured 2026-09-13), so its payload never carries `gameDay`, the
 * row never shows, and neither call is reachable there.
 */
class EventThemePopout(private val webViewProvider: () -> WebView?) {

    companion object {
        private const val TAG = "EventThemePopout"

        /** The result string both scripts return when the web bundle predates the facade. */
        const val RESULT_MISSING = "missing"

        /** Popout id of the chooser opened from the header banner — dismiss returns focus to the WebView. */
        const val HEADER_POPOUT_ID = "eventThemeHeader"

        /** The chooser's title while teams are listed, and when there are none (John, 2026-09-14). */
        const val TITLE_TEAMS = "Event Theme"
        const val TITLE_NO_TEAMS = "Theme"

        /** The holiday row's second line, where a team row shows its kickoff. */
        const val HOLIDAY_SUBLABEL = "Holiday"

        fun chooseJs(teamKey: String): String =
            "(function(){ if (!window.dashieGameDay || typeof window.dashieGameDay.chooseToday !== 'function') " +
                "return '$RESULT_MISSING'; return String(window.dashieGameDay.chooseToday(${JSONObject.quote(teamKey)})); })()"

        /**
         * "Clear birthday theme" (John, 2026-10-08). Literal `dashieOccasion.clearToday(` for `lint:bridge-members`, as above.
         * BUNDLE-EXEMPT: dashieOccasion — full-mode only; the kiosk payload never carries `occasion`, so the row never shows.
         */
        fun clearBirthdayJs(): String =
            "(function(){ if (!window.dashieOccasion || typeof window.dashieOccasion.clearToday !== 'function') " +
                "return '$RESULT_MISSING'; return String(window.dashieOccasion.clearToday()); })()"

        /** The result prefix when [turnOffJs] had to use the game-day-only call (an APK newer than the cached JS). */
        const val RESULT_FALLBACK = "fallback:"

        /**
         * "No theme today". Since John's 11-18 ruling it means the household's own theme, holidays included, so it calls
         * `window.dashieThemeToday.noThemeToday()` (js/ui/themes/theme-today.js; contract row 280). 🔴 A NEW APK CAN SIT ON
         * OLD CACHED JS (the Cloudflare edge + the device's own cache), so the facade is feature-detected and the old
         * game-day-only call is the fallback, reported with [RESULT_FALLBACK] so [run] logs it as a DROP, never silently.
         * Both member names stay LITERAL for `lint:bridge-members`.
         *
         * BUNDLE-EXEMPT: dashieThemeToday — full-mode only. Both calls ([turnOffJs], [chooseHolidayJs]) run only from
         * the "No theme today" / holiday rows, and `TodayThemeOptions.build` adds those only when the snapshot carries
         * a team or a holiday (`TodayThemeOptions.kt:63-65`). That snapshot's ONLY writer is
         * `NativeSidebarController.kt:1771`, fed from the web's `setThemeColors` payload — and the kiosk bundles never
         * send it: `setThemeColors` 0, `gameDay` 0, `dashieThemeToday` 0 across all four built bundles, with
         * `js/ui/theme-applier.js` (gameDay 67, holiday 65, setThemeColors 3) as the positive control that the grep
         * finds them where they exist. Theming is shimmed out of kiosk entirely
         * (`kiosk-overlay/esbuild-kiosk-shims.js:64`, "kiosk is always dark"). So in kiosk the chooser can still OPEN
         * on v3, but holds only "Change default theme" — these rows are unreachable because their INPUT never arrives,
         * which is a reading, not a mode inference. Absent anyway, [turnOffJs] falls back with a [RESULT_FALLBACK] DROP
         * and [chooseHolidayJs] returns [RESULT_MISSING]; neither is ever silent.
         */
        fun turnOffJs(): String =
            "(function(){ if (window.dashieThemeToday && typeof window.dashieThemeToday.noThemeToday === 'function') " +
                "return String(window.dashieThemeToday.noThemeToday()); " +
                "if (!window.dashieGameDay || typeof window.dashieGameDay.turnOffToday !== 'function') " +
                "return '$RESULT_MISSING'; return '$RESULT_FALLBACK' + String(window.dashieGameDay.turnOffToday()); })()"

        /** The holiday row: today's holiday, over a game day if one is painted (theme-today.js chooseHoliday). */
        fun chooseHolidayJs(): String =
            "(function(){ if (!window.dashieThemeToday || typeof window.dashieThemeToday.chooseHoliday !== 'function') " +
                "return '$RESULT_MISSING'; return String(window.dashieThemeToday.chooseHoliday()); })()"

        /** The stripe's share of the chip's width (`@dimen/event_theme_chip`, the same value the row XML lays out). */
        const val STRIPE_FRACTION = 0.25f

        /**
         * A rounded team-colour chip. An unparseable or absent colour leaves the chip transparent
         * rather than guessing one — the label still names the team.
         *
         * With a parseable [alternateHex] (the team's second colour, Y `fddfccfaa`) the chip is the fill plus a
         * LEFT stripe in that colour (John, 2026-09-14: "the secondary color stripe on the left side"; O -79
         * `staging 0b007d14b`). Absent or null keeps today's single drawable exactly, so an older web bundle
         * changes nothing; unparseable is a `DROP:` and no stripe, never a guessed colour.
         */
        fun paintChip(chip: View, colorHex: String?, alternateHex: String? = null) {
            val density = chip.resources.displayMetrics.density
            val parsed = colorHex?.let { runCatching { Color.parseColor(it) }.getOrNull() }
            if (colorHex != null && parsed == null) {
                Log.w(TAG, "DROP: EVENTTHEME chip colour '$colorHex' unparseable - chip left blank")
            }
            val radius = 6f * density
            val fill = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                setColor(parsed ?: Color.TRANSPARENT)
            }
            val stripeColor = alternateHex?.let { runCatching { Color.parseColor(it) }.getOrNull() }
            if (alternateHex != null && stripeColor == null) {
                Log.w(TAG, "DROP: EVENTTHEME chip alternate colour '$alternateHex' unparseable - no stripe")
            }
            if (stripeColor == null) {
                chip.background = fill
                return
            }
            val stripe = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                // Left corners follow the chip's rounding; the inner (right) edge is square against the fill.
                cornerRadii = floatArrayOf(radius, radius, 0f, 0f, 0f, 0f, radius, radius)
                setColor(stripeColor)
            }
            val chipPx = chip.resources.getDimensionPixelSize(R.dimen.event_theme_chip)
            chip.background = LayerDrawable(arrayOf(fill, stripe)).apply {
                setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
                setLayerWidth(1, (chipPx * STRIPE_FRACTION).roundToInt().coerceAtLeast(1))
            }
        }
    }

    /** Today off: the chooser's "No theme today" (today-only on the web side, even after A4). */
    fun turnOffToday() = run(turnOffJs(), "turn-off", null)

    /** Today's birthday theme off — TODAY only on the web side; an annual birthday stays armed for next year. */
    fun clearBirthdayToday() = run(clearBirthdayJs(), "clear-birthday", null)

    /** A team: a chooser row. Since A4 the web keeps a future team's pick until the morning after its game. */
    fun choose(teamKey: String) = run(chooseJs(teamKey), "choose", teamKey)

    /** Today's holiday row (John 11-18). */
    fun chooseHoliday() = run(chooseHolidayJs(), "choose-holiday", null)

    /** One option's tap, for any surface that renders [TodayThemeOptions] (this chooser, and Settings). */
    fun act(option: TodayThemeOption) {
        when (option) {
            is TodayThemeOption.Team -> if (option.checked) Log.i(TAG, "EVENTTHEME: chose the team already painted (${option.choice.teamKey}) - nothing to do") else choose(option.choice.teamKey)
            is TodayThemeOption.Holiday -> if (option.checked) Log.i(TAG, "THEMETODAY: chose the holiday already painted (${option.holiday.family}) - nothing to do") else chooseHoliday()
            is TodayThemeOption.NoTheme -> if (option.checked) Log.i(TAG, "THEMETODAY: No theme today already chosen - nothing to do") else turnOffToday()
            is TodayThemeOption.ClearBirthday -> clearBirthdayToday()
        }
    }

    /**
     * Fill the chooser. Call BEFORE the popout is themed: `applyPopoutTheme` walks the tree that
     * exists when it runs, so rows added afterwards would keep the XML's hard-coded colours.
     * Exactly one row carries the check: the painted team, or "No theme today" while today is off.
     *
     * @param onPicked dismisses the popout; called before the JS so the menu never lingers over the
     *   repaint it caused.
     */
    fun bindChooser(
        content: View,
        state: EventThemeState?,
        occasion: EventThemeOccasion? = null,
        onChangeTheme: (() -> Unit)? = null,
        holiday: EventThemeHoliday? = null,
        onPicked: () -> Unit,
    ) {
        val list = content.findViewById<LinearLayout>(R.id.popoutEventThemeChoices)
        list.removeAllViews()
        val inflater = LayoutInflater.from(content.context)
        // ONE list with Settings → Theme → Change today's theme (TodayThemeOptions; John 11-18).
        val options = TodayThemeOptions.build(TodayThemeSnapshot(state, occasion, holiday))
        val teams = options.filterIsInstance<TodayThemeOption.Team>()
        val off = options.filterIsInstance<TodayThemeOption.NoTheme>().firstOrNull()
        // No teams (version 2): the title is "Theme". "No theme today" and its divider show only when there is something
        // to turn off: a team, or (since 11-18) today's holiday. "Change default theme" is always there.
        content.findViewById<TextView>(R.id.popoutEventThemeTitle).text = if (teams.isEmpty()) TITLE_NO_TEAMS else TITLE_TEAMS
        val offRows = if (off == null) View.GONE else View.VISIBLE
        content.findViewById<View>(R.id.popoutEventThemeOff).visibility = offRows
        content.findViewById<View>(R.id.popoutEventThemeOffDivider).visibility = offRows
        content.findViewById<ImageView>(R.id.popoutEventThemeOffCheck).visibility =
            if (off?.checked == true) View.VISIBLE else View.GONE
        options.forEach { option ->
            val (label, sub, chip, alt) = when (option) {
                is TodayThemeOption.Team -> listOf(option.choice.label, option.choice.kickoffLabel, option.choice.color, option.choice.alternateColor)
                is TodayThemeOption.Holiday -> listOf(option.holiday.name, HOLIDAY_SUBLABEL, option.holiday.color, null)
                else -> return@forEach
            }
            val row = inflater.inflate(R.layout.popout_event_theme_row, list, false)
            row.findViewById<TextView>(R.id.eventThemeRowLabel).text = label
            row.findViewById<TextView>(R.id.eventThemeRowKickoff).apply {
                text = sub.orEmpty()
                visibility = if (sub != null) View.VISIBLE else View.GONE
            }
            row.findViewById<ImageView>(R.id.eventThemeRowCheck).visibility =
                if (option.checked) View.VISIBLE else View.GONE
            paintChip(row.findViewById(R.id.eventThemeRowChip), chip, alt)
            row.setOnClickListener {
                onPicked()
                act(option)
            }
            list.addView(row)
        }
        content.findViewById<View>(R.id.popoutEventThemeOff).setOnClickListener {
            onPicked()
            off?.let(::act) ?: turnOffToday()
        }
        // "Clear birthday theme" — only while an occasion birthday is painted (John, 2026-10-08). Hidden otherwise, so a
        // hand-picked Birthday theme (nothing to clear today) never offers a row that would do nothing.
        content.findViewById<View>(R.id.popoutEventThemeClearBirthday).apply {
            visibility = if (occasion != null) View.VISIBLE else View.GONE
            setOnClickListener {
                onPicked()
                clearBirthdayToday()
            }
        }
        val changeTheme = content.findViewById<View>(R.id.popoutEventThemeChangeTheme)
        changeTheme.setOnClickListener {
            onPicked()
            if (onChangeTheme != null) onChangeTheme()
            else Log.w(TAG, "DROP: EVENTTHEME change default theme tapped but this chooser has no Settings route")
        }
        (list.getChildAt(0) ?: changeTheme).let { first -> first.post { first.requestFocus() } }
    }

    private fun run(js: String, what: String, teamKey: String?) {
        val webView = webViewProvider()
        if (webView == null) {
            Log.w(TAG, "DROP: EVENTTHEME $what team=${teamKey ?: "-"} - no dashboard WebView")
            return
        }
        Log.i(TAG, "EVENTTHEME: $what team=${teamKey ?: "-"} requested")
        webView.evaluateJavascript(js) { raw ->
            when (val result = raw?.trim('"')) {
                RESULT_MISSING -> Log.w(TAG, "DROP: EVENTTHEME $what - the web facade is absent (web bundle predates the control)")
                "true" -> Log.i(TAG, "EVENTTHEME: $what applied team=${teamKey ?: "-"}")
                "${RESULT_FALLBACK}true", "${RESULT_FALLBACK}false" -> Log.w(TAG, "DROP: THEMETODAY $what - window.dashieThemeToday is absent " +
                    "(JS older than this APK), so only the game day was turned off; a holiday still paints. Result '$result'")
                else -> Log.w(TAG, "EVENTTHEME: $what returned '$result' team=${teamKey ?: "-"} - the web declined; see GAMEDAY lines")
            }
        }
    }
}
