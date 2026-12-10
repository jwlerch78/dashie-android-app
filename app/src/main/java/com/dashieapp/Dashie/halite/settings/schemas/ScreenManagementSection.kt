package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection

/**
 * Display → "Screen Management": Sleep Mode, Screensaver, Wake Mode.
 *
 * Moved out of [DisplayPageSchema] unchanged (A, 2026-11-16) because that file was at 790 of its 800-line budget
 * and this section is about to gain a row (Light/Dark Mode). A pure move: the rows, ids, targets and conditions are
 * byte-identical; only [DisplayPageSchema.advancedVisible] went from private to internal so this file can read it.
 */
object ScreenManagementSection {

    fun section() = SettingsSection(
        header = "Screen Management",
        items = listOf(
            SchemaItem.Navigation(
                id = "sleep_mode",
                label = "Sleep Mode",
                navigateTo = "ext:sleep_page",
                displayValueKey = "display.sleepSummary"
            ),
            // Light/Dark Mode (John 11-16: "put light/dark down below sleep schedule and call it Light/Dark mode").
            SchemaItem.Navigation(
                id = "dark_schedule",
                label = "Light/Dark Mode",
                navigateTo = DarkModeSchedulePageSchema.ROUTE,
                displayValueKey = "display.darkScheduleSummary"
            ),
            SchemaItem.Navigation(
                id = "screensaver",
                label = "Screensaver",
                navigateTo = "ext:screensaver_page",
                displayValueKey = "display.screensaverSummary"
            ),
            SchemaItem.Navigation(
                id = "wake_mode",
                label = "Wake Mode",
                navigateTo = "ext:wake_mode_page",
                displayValueKey = "display.wakeModeSummary",
                visibleWhen = DisplayPageSchema.advancedVisible
            )
        )
    )
}
