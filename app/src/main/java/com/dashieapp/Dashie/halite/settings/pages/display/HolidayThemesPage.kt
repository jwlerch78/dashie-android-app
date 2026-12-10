package com.dashieapp.Dashie.halite.settings.pages.display

import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.HaliteSettingsValueProvider
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment
import com.dashieapp.Dashie.halite.settings.schema.SettingsCallbackRegistry
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection

/**
 * Display → Theme → **Holiday themes** (A, John 2026-11-16; mock-up approved the same day).
 *
 * Laid out as John approved it: the master switch, the calendar the household's Location picks (read-only — John:
 * "Region should be based on the location set in preferences, location"), this year's Overlaps (only when there are
 * any; John chose "Option 3": a shipped ranking plus the household's own answer per pair), then every holiday with its
 * dates and On/Off, each opening a small dialog (HolidayThemesDialogs). "Reset to defaults" last.
 *
 * The rows are built from [HolidayThemesState.view] on every refresh, so after any write the screen shows exactly what
 * the dashboard's resolver now says. Before the first read answers, the page says it is reading, never a blank list.
 */
object HolidayThemesPage {

    const val ROUTE = "ext:holiday_themes_page"
    const val KEY_ENABLED = "holidayThemes.enabledView"
    const val KEY_SUMMARY = "display.holidayThemesSummary"
    private const val ACTION_RESET = "holidayThemesResetAll"
    private const val NAV_HOLIDAY = "ext:holiday_theme:"
    private const val NAV_OVERLAP = "ext:holiday_overlap:"

    private val isOn = Condition.IsTrue(KEY_ENABLED)

    /** Display's row, under Theme. Signed-in only: the kiosk shell has no holiday controller to read or write. */
    fun displayRow() = SchemaItem.Navigation(
        id = "holiday_themes",
        label = "Holiday themes",
        navigateTo = ROUTE,
        displayValueKey = KEY_SUMMARY,
        visibleWhen = Condition.IsTrue("account.isLinked")
    )

    fun schema(): SettingsPageSchema {
        val v = HolidayThemesState.view
        val sections = mutableListOf<SettingsSection>()
        if (v == null) {
            sections += SettingsSection(items = listOf(SchemaItem.Info(id = "holiday_loading", label = "Reading the holiday calendar…")))
            return SettingsPageSchema(id = "holiday_themes", title = "Holiday themes", sections = sections, subScreens = emptyMap())
        }
        sections += SettingsSection(items = listOf(
            SchemaItem.Toggle(id = "holiday_enabled", label = "Automatic holiday themes", settingKey = KEY_ENABLED),
            SchemaItem.Info(id = "holiday_calendar", label = "Holiday calendar",
                staticValue = v.countryName?.let { "$it · from Location" } ?: "None for your Location yet (US and Canada)"),
        ))
        if (v.country == null) return SettingsPageSchema(id = "holiday_themes", title = "Holiday themes", sections = sections, subScreens = emptyMap())
        if (v.overlaps.isNotEmpty()) {
            sections += SettingsSection(header = "Overlaps", items = v.overlaps.map { o ->
                SchemaItem.Navigation(
                    id = "holiday_overlap_${o.a}_${o.b}", label = "${o.aName} and ${o.bName}", navigateTo = "$NAV_OVERLAP${o.a}|${o.b}",
                    sublabel = "${o.from} – ${o.to}", displayValue = if (o.winner == o.a) o.aName else o.bName, enabledWhen = isOn
                )
            })
        }
        sections += SettingsSection(header = "Holidays", items = v.holidays.map { h ->
            SchemaItem.Navigation(
                id = "holiday_${h.id}", label = h.name, navigateTo = "$NAV_HOLIDAY${h.id}",
                sublabel = listOfNotNull(h.start?.let { s -> "$s – ${h.end}" }, "theme coming soon".takeIf { !h.themeReady }).joinToString("  ·  "),
                displayValue = if (h.on) "On" else "Off", enabledWhen = isOn
            )
        })
        sections += SettingsSection(items = listOf(SchemaItem.Action(id = "holiday_reset", label = "Reset to defaults", action = ACTION_RESET, enabledWhen = isOn)))
        return SettingsPageSchema(id = "holiday_themes", title = "Holiday themes", sections = sections, subScreens = emptyMap())
    }

    fun registerKeys(vp: HaliteSettingsValueProvider) {
        vp.registerBoolean(KEY_ENABLED, getter = { HolidayThemesState.view?.enabled ?: false }, setter = { })
        vp.registerString(KEY_SUMMARY, getter = { HolidayThemesState.view?.let { if (it.enabled) "On" else "Off" } ?: "" }, setter = { })
    }

    fun registerCallbacks(registry: SettingsCallbackRegistry, context: android.content.Context) {
        registry.register(ACTION_RESET) {
            val activity = context as? SettingsActivity ?: return@register
            HolidayThemesState.call("resetAll()") { activity.refreshHolidayThemes() }
        }
    }

    /** The page's own taps: one holiday's dialog, or one overlap's chooser. */
    internal fun SettingsActivity.holidayNavigation(target: String): Boolean = when {
        target.startsWith(NAV_HOLIDAY) -> {
            HolidayThemesState.view?.holidays?.firstOrNull { it.id == target.removePrefix(NAV_HOLIDAY) }
                ?.let { HolidayThemesDialogs.showHoliday(this, it) { refreshHolidayThemes() } }
            true
        }
        target.startsWith(NAV_OVERLAP) -> {
            val (a, b) = target.removePrefix(NAV_OVERLAP).split("|").let { it[0] to it.getOrElse(1) { "" } }
            HolidayThemesState.view?.overlaps?.firstOrNull { it.a == a && it.b == b }
                ?.let { HolidayThemesDialogs.showOverlap(this, it) { refreshHolidayThemes() } }
            true
        }
        else -> false
    }
}

/** Re-render the Holiday themes page (and the Theme page's summary) from the latest state. */
internal fun SettingsActivity.refreshHolidayThemes() = runOnUiThread {
    supportFragmentManager.fragments.filterIsInstance<SchemaSettingsFragment>().filter { it.isAdded }.forEach { it.refresh() }
}

/** The page: read the state on the way in, then rebuild the rows from it after every write. */
fun SettingsActivity.createHolidayThemesFragment(): SchemaSettingsFragment {
    HolidayThemesState.call("state()") { refreshHolidayThemes() }
    return SchemaSettingsFragment.create(
        schemaProvider = HolidayThemesPage::schema,
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target -> with(HolidayThemesPage) { holidayNavigation(target) } },
        toggleCallback = { key, value ->
            if (key == HolidayThemesPage.KEY_ENABLED) HolidayThemesState.call("setEnabled($value)") { refreshHolidayThemes() }
        }
    )
}
