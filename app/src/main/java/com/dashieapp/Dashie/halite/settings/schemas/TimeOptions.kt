package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.SchemaPickerOption

/**
 * The half-hour time list ("HH:mm" values, "7:30 PM" labels) behind every daily-schedule picker: Sleep / Wake and
 * Light/Dark Mode. One list, so the two pages cannot offer different times (moved out of SleepPageSchema, A 11-16).
 */
object TimeOptions {

    fun halfHours(): List<SchemaPickerOption> {
        val options = mutableListOf<SchemaPickerOption>()
        for (h in 0 until 24) {
            for (m in listOf(0, 30)) {
                val value = "${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}"
                val period = if (h < 12) "AM" else "PM"
                val displayH = when {
                    h == 0 -> 12
                    h > 12 -> h - 12
                    else -> h
                }
                val label = "$displayH:${m.toString().padStart(2, '0')} $period"
                options.add(SchemaPickerOption(value, label))
            }
        }
        return options
    }
}
