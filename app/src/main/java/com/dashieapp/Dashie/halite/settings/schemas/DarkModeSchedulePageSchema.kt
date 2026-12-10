package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection

/**
 * Display → Light/Dark Mode (John 2026-11-16: "formatted identically to the sleep / wake interface, but simpler").
 * Sleep / Wake's non-advanced layout, minus everything that is about the screen going off: a switch, then a Schedule
 * section with the two times, greyed while the switch is off. The times are Sleep's own list (TimeOptions).
 * No sublabels (John stripped subtext from these surfaces, 2026-09-11).
 */
object DarkModeSchedulePageSchema {

    const val PAGE_ID = "dark_schedule"
    const val ROUTE = "ext:dark_schedule_page"
    const val ON_CHANGED = "notifyDarkScheduleChanged"

    private val isEnabled = Condition.IsTrue("display.darkScheduleEnabled")

    fun create() = SettingsPageSchema(
        id = PAGE_ID,
        title = "Light/Dark Mode",
        sections = listOf(
            SettingsSection(
                items = listOf(
                    SchemaItem.Toggle(
                        id = "dark_schedule_enabled",
                        label = "Light/Dark Mode",
                        settingKey = "display.darkScheduleEnabled",
                        defaultValue = false,
                        onChanged = ON_CHANGED
                    )
                )
            ),
            SettingsSection(
                header = "Schedule",
                items = listOf(
                    SchemaItem.Picker(
                        id = "dark_schedule_dark_at",
                        label = "Dark Time",
                        settingKey = "display.darkScheduleDarkAt",
                        options = TimeOptions.halfHours(),
                        onChanged = ON_CHANGED,
                        enabledWhen = isEnabled
                    ),
                    SchemaItem.Picker(
                        id = "dark_schedule_light_at",
                        label = "Light Time",
                        settingKey = "display.darkScheduleLightAt",
                        options = TimeOptions.halfHours(),
                        onChanged = ON_CHANGED,
                        enabledWhen = isEnabled
                    )
                )
            )
        ),
        subScreens = emptyMap()
    )
}
