package com.dashieapp.Dashie.halite.settings.pages.display

import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.schema.HaliteSettingsValueProvider
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection
import com.dashieapp.Dashie.sidebar.EventThemePopout
import com.dashieapp.Dashie.sidebar.TodayThemeOption
import com.dashieapp.Dashie.sidebar.TodayThemeOptions
import com.dashieapp.Dashie.sidebar.TodayThemeSnapshot
import com.dashieapp.Dashie.sidebar.TodayThemeStore
import java.util.Collections
import java.util.WeakHashMap

/**
 * Display → Theme's **Now showing** section and its **Change today's theme** screen (A, John 2026-11-18).
 *
 * ⚖️ John, 11-18, on the mock-ups: "I think Option A is good. Instead of 'use Default just for today' and 'bring back
 * Thanksgiving' let's have a 'Change today's theme' and call up the options that are typically available from the
 * theme changer in the submenu on the main dashboard." And, asked how a holiday joins that list: "Holiday row + one
 * 'off'" — every theme that can show today is a row, and "No theme today" always means the household's own theme.
 *
 * 🔴 THE ROWS ARE THE DASHBOARD CHOOSER'S ROWS: [TodayThemeOptions.build], the same list
 * [EventThemePopout.bindChooser] draws, and every tap goes through [EventThemePopout.act] — the same calls into the
 * webapp. Settings decides nothing and keeps no copy of the outcome: the web repaints and pushes a fresh theme payload,
 * [TodayThemeStore] hears it, and the open screens redraw.
 *
 * Reachable for EVERY household. The dashboard's chooser is alpha-only (AlphaSurfaces.sports, and the hamburger's
 * Theme row falls through to this Settings page off alpha), but holiday themes are not, so this is where a non-alpha
 * household changes today's holiday.
 */
object ThemeTodayPage {

    const val ROUTE = "ext:theme_today"
    private const val NAV_PICK = "ext:theme_today_pick:"
    /** Display's Theme row: what is ON SCREEN, not only the household's pick (the confusion John named, 11-18). */
    const val KEY_ROW_VALUE = "display.themeNowDisplay"
    private const val KEY_STORED_DISPLAY = "display.themeDisplay"
    private const val TAG = "ThemeToday"

    /**
     * Theme's first section, or null when nothing automatic is eligible today (the screen is then exactly as before).
     * Built at schema-build time from [TodayThemeStore]; the Display schema provider re-runs on every refresh.
     */
    fun nowSection(storedName: String?): SettingsSection? {
        val s = TodayThemeStore.snapshot
        if (!TodayThemeOptions.hasAny(s)) return null
        val now = TodayThemeOptions.now(s)
        val yours = storedName?.takeIf { it.isNotBlank() } ?: "Your theme"
        return SettingsSection(header = "Now showing", items = listOf(
            SchemaItem.Info(
                id = "theme_now", label = now?.name ?: yours,
                staticValue = now?.let { "${it.kind} · yours is $yours" } ?: "Your theme",
            ),
            SchemaItem.Navigation(id = "theme_today", label = "Change today’s theme", navigateTo = ROUTE),
        ))
    }

    fun registerKeys(vp: HaliteSettingsValueProvider) {
        vp.registerReadOnlyString(KEY_ROW_VALUE) {
            val stored = vp.getString(KEY_STORED_DISPLAY)
            TodayThemeOptions.now(TodayThemeStore.snapshot)?.let { "${it.name} · today" } ?: stored
        }
    }

    /** The list, one row per option, with the chooser's check marks. */
    fun schema(): SettingsPageSchema {
        val s = TodayThemeStore.snapshot
        val options = TodayThemeOptions.build(s)
        val sections = mutableListOf<SettingsSection>()
        if (options.isEmpty()) {
            sections += SettingsSection(items = listOf(SchemaItem.Info(id = "theme_today_none", label = "Nothing automatic today",
                staticValue = "Your theme shows")))
        } else {
            sections += SettingsSection(items = options.mapIndexed { i, o -> row(i, o) })
        }
        return SettingsPageSchema(id = "theme_today", title = "Today’s theme", sections = sections, subScreens = emptyMap())
    }

    private fun row(i: Int, o: TodayThemeOption): SchemaItem = when (o) {
        is TodayThemeOption.Team -> SchemaItem.Navigation(id = "theme_today_$i", label = o.label, navigateTo = "$NAV_PICK$i",
            sublabel = o.choice.kickoffLabel ?: "Game day", colorDot = o.choice.color, checked = o.checked)
        is TodayThemeOption.Holiday -> SchemaItem.Navigation(id = "theme_today_$i", label = o.label, navigateTo = "$NAV_PICK$i",
            sublabel = EventThemePopout.HOLIDAY_SUBLABEL, colorDot = o.holiday.color, checked = o.checked)
        is TodayThemeOption.NoTheme -> SchemaItem.Navigation(id = "theme_today_$i", label = o.label, navigateTo = "$NAV_PICK$i",
            sublabel = "Your own theme for the rest of today", checked = o.checked)
        is TodayThemeOption.ClearBirthday -> SchemaItem.Navigation(id = "theme_today_$i", label = o.label, navigateTo = "$NAV_PICK$i")
    }

    /** A tap on one of this screen's rows. Re-reads the list so the index cannot point at a row a payload just moved. */
    internal fun pick(target: String): Boolean {
        if (!target.startsWith(NAV_PICK)) return false
        val i = target.removePrefix(NAV_PICK).toIntOrNull()
        val option = i?.let { TodayThemeOptions.build(TodayThemeStore.snapshot).getOrNull(it) }
        if (option == null) {
            Log.w(TAG, "DROP: THEMETODAY settings row $target no longer in today's list - nothing sent")
            return true
        }
        Log.i(TAG, "THEMETODAY: settings picked ${option::class.simpleName} '${option.label}'")
        EventThemePopout { SettingsActivity.webViewProvider?.invoke() }.act(option)
        return true
    }
}

private val watching: MutableSet<SettingsActivity> = Collections.newSetFromMap(WeakHashMap())

/** Redraw this activity's open Settings screens whenever today's theme changes; once per activity, until it is destroyed. */
internal fun SettingsActivity.watchTodayTheme() {
    if (!watching.add(this)) return
    // Theme → Automatic → Holiday themes shows On/Off from HolidayThemesState.view, which was read only once that page
    // had been opened (it moved off Display, 11-18). Read it once here so the row has its value on the way in.
    HolidayThemesState.call("state()") { runOnUiThread { if (!isDestroyed) supportFragmentManager.fragments.filterIsInstance<SchemaSettingsFragment>().filter { it.isAdded }.forEach { it.refresh() } } }
    val listener: (TodayThemeSnapshot) -> Unit = { _ ->
        runOnUiThread {
            if (!isDestroyed) supportFragmentManager.fragments.filterIsInstance<SchemaSettingsFragment>().filter { it.isAdded }.forEach { it.refresh() }
        }
    }
    TodayThemeStore.addListener(listener)
    lifecycle.addObserver(LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_DESTROY) { TodayThemeStore.removeListener(listener); watching.remove(this) }
    })
}

/** Display → Theme → Change today's theme. */
fun SettingsActivity.createThemeTodayFragment(): SchemaSettingsFragment {
    watchTodayTheme()
    return SchemaSettingsFragment.create(
        schemaProvider = ThemeTodayPage::schema,
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target -> ThemeTodayPage.pick(target) },
    )
}
