package com.dashieapp.Dashie.halite.settings.pages.display

import android.content.Context
import com.dashieapp.Dashie.halite.darkschedule.DarkModeScheduleController
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.preferences.DarkModeSchedulePreferences
import com.dashieapp.Dashie.halite.preferences.DisplayPreferences
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment
import com.dashieapp.Dashie.halite.settings.schema.SettingsCallbackRegistry
import com.dashieapp.Dashie.halite.settings.schema.HaliteSettingsValueProvider
import com.dashieapp.Dashie.halite.settings.schema.wiring.DisplaySettingsWiring
import com.dashieapp.Dashie.halite.settings.schemas.DarkModeSchedulePageSchema

/**
 * Light/Dark Mode's settings wiring, in one place (A, John 2026-11-16): its keys, the Display row's summary, the
 * change callback and the page fragment. Its own file so the shared wiring files (two of them past their size
 * budget) gain a call line each, not a feature.
 */
object DarkModeSchedulePage {

    fun registerKeys(vp: HaliteSettingsValueProvider, context: Context) {
        val p = DarkModeSchedulePreferences(context)
        vp.registerBoolean("display.darkScheduleEnabled", getter = { p.enabled }, setter = { p.enabled = it })
        vp.registerString("display.darkScheduleDarkAt", getter = { p.darkAt }, setter = { p.darkAt = it })
        vp.registerString("display.darkScheduleLightAt", getter = { p.lightAt }, setter = { p.lightAt = it })
        // The Display row: "7:00 PM / 7:00 AM", or "Manual" when no schedule runs (John 11-18: "Manual" not "Off") — Sleep Mode's clock format.
        vp.registerString("display.darkScheduleSummary",
            getter = {
                if (!p.enabled) "Manual" else {
                    val use24 = DisplayPreferences(context).use24HourClock
                    "${DisplaySettingsWiring.formatClockTime(p.darkAt, use24)} / ${DisplaySettingsWiring.formatClockTime(p.lightAt, use24)}"
                }
            },
            setter = { })
    }

    /** A change applies at once (a forced recompute), not at the next boundary: the parent just chose these times. */
    fun registerCallbacks(registry: SettingsCallbackRegistry) {
        registry.register(DarkModeSchedulePageSchema.ON_CHANGED) {
            if (DarkModeScheduleController.isBound()) DarkModeScheduleController.recompute("settings")
            else PersistentLog.warn("DarkSchedule", "DROP: DARKSCHED settings change before bind - the dashboard's next resume applies it")
        }
    }
}

/** The Light/Dark Mode page (`ext:dark_schedule_page`): standard schema rows only, like Sleep / Wake. */
fun SettingsActivity.createDarkScheduleFragment(): SchemaSettingsFragment =
    SchemaSettingsFragment.create(
        schemaProvider = DarkModeSchedulePageSchema::create,
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry
    )
