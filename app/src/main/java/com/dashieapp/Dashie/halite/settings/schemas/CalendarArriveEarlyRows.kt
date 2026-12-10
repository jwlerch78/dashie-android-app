package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.data.CalendarInfo
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection

/**
 * The "Arrive Early" section of a youth calendar's detail screen — games and practices set separately.
 *
 * John, 2026-11-18: "I think we should set it different for games and practices" ("e.g. 15 min early for practice but
 * 60 early for a game"); unset = games 30 / practices 15. Plan: dashieapp_staging
 * .reference/build-plans/20261118_TEAM_SETUP_AND_ARRIVE_EARLY_PLAN.md, Part B.
 * Extracted out of CalendarPageSchema.kt (758 lines, over the 600 max) before the second row went in.
 *
 * ⚠️ The defaults shown here are LABELS, not values: an unset row stores nothing, and the web rules
 * (drive-rules.js `arrivalTarget` for games, arrive-early-kind.js for practices) turn "nothing" into 30 / 15.
 * The practice row is drawn only when the loaded JS can store a practice value ([CalendarInfo.arriveEarlyKinds]);
 * on an older web build its write would land on the GAME value.
 */
internal object CalendarArriveEarlyRows {
    const val GAME_DEFAULT_MIN = 30
    const val PRACTICE_DEFAULT_MIN = 15

    fun label(minutes: Int?, default: Int): String = when (minutes) {
        null -> "${words(default)} (default)"
        0 -> "At start time"
        else -> words(minutes)
    }

    /** "45 min", "1 hour", "1 hr 30 min" — the same words as the web's minutes-label.js. */
    fun words(m: Int): String {
        val h = m / 60
        val r = m % 60
        return when {
            h == 0 -> "$r min"
            r == 0 -> if (h == 1) "1 hour" else "$h hours"
            else -> "$h hr $r min"
        }
    }

    fun section(calendar: CalendarInfo): SettingsSection {
        val items = mutableListOf<SchemaItem>(
            SchemaItem.Navigation(
                id = "calendar_arrive_early",
                label = if (calendar.arriveEarlyKinds) "Games" else "Arrive early",
                navigateTo = "ext:edit_arrive_early:${calendar.prefixedId}",
                displayValue = label(calendar.arriveEarly, GAME_DEFAULT_MIN)
            )
        )
        if (calendar.arriveEarlyKinds) {
            items.add(
                SchemaItem.Navigation(
                    id = "calendar_arrive_early_practice",
                    label = "Practices",
                    navigateTo = "ext:edit_arrive_early_practice:${calendar.prefixedId}",
                    displayValue = label(calendar.arriveEarlyPractice, PRACTICE_DEFAULT_MIN)
                )
            )
        }
        return SettingsSection(
            header = "Arrive Early",
            footer = "How early to be at this calendar's games and practices. Used to work out the drive time and " +
                "when to leave. An arrive-by time in the event itself always wins.",
            items = items
        )
    }
}
