package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection
import com.dashieapp.Dashie.halite.settings.schema.wiring.YouthTeamEditState

/**
 * The youth team's color screen for a D-pad (John, 2026-09-14: "We need a color picker on the d-pad selection UI";
 * O -79 approved `staging 8f5a47d7d`). Its own file so [SportsYouthSchema] stays under 300 lines (O's condition 3).
 * Routes and field names live on [SportsYouthSchema]; the palette on [YouthTeamColors].
 */
object SportsYouthColorSchema {

    /** A pick: `ext:youth_pick_color:<field>:<hex>`; a blank hex is "None" (Second color only). */
    data class PickColor(val field: String, val hex: String)

    /** The draft key a color field writes — the same setter the typed code uses, so JS stays the only validator. */
    fun keyFor(field: String): String =
        if (field == SportsYouthSchema.FIELD_SECOND) YouthTeamEditState.KEY_ALTERNATE_COLOR else YouthTeamEditState.KEY_COLOR

    fun parsePickColor(target: String): PickColor? {
        if (!target.startsWith(SportsYouthSchema.NAV_PICK_COLOR_PREFIX)) return null
        val rest = target.removePrefix(SportsYouthSchema.NAV_PICK_COLOR_PREFIX)
        val field = rest.substringBefore(':', missingDelimiterValue = "")
        if (field != SportsYouthSchema.FIELD_MAIN && field != SportsYouthSchema.FIELD_SECOND) return null
        return PickColor(field, rest.substringAfter(':'))
    }

    /** What the Team screen row reads: the palette name, the raw hex, "None" (Second) or "Not set" (Main). */
    fun display(hex: String, field: String): String = when {
        hex.isBlank() -> if (field == SportsYouthSchema.FIELD_SECOND) "None" else "Not set"
        else -> YouthTeamColors.nameOf(hex) ?: hex
    }

    /**
     * The palette, one row per named color with its dot, the current one checked. A current hex that is NOT in the
     * palette checks "Other color…" and shows it there — the screen never reads as "nothing chosen" for a set color.
     */
    fun createColorScreen(field: String, current: String): SettingsPageSchema {
        val isSecond = field == SportsYouthSchema.FIELD_SECOND
        val inPalette = YouthTeamColors.nameOf(current) != null
        val custom = current.isNotBlank() && !inPalette
        val rows = buildList {
            if (isSecond) add(SchemaItem.Navigation(id = "youth_color_none", label = "None",
                navigateTo = SportsYouthSchema.NAV_PICK_COLOR_PREFIX + field + ":", checked = current.isBlank()))
            YouthTeamColors.PALETTE.forEach { c ->
                add(SchemaItem.Navigation(id = "youth_color_" + c.hex.removePrefix("#").lowercase(), label = c.name,
                    navigateTo = SportsYouthSchema.NAV_PICK_COLOR_PREFIX + field + ":" + c.hex, colorDot = c.hex,
                    checked = c.hex.equals(current, ignoreCase = true)))
            }
            add(SchemaItem.Navigation(id = "youth_color_other", label = "Other color…", navigateTo = SportsYouthSchema.NAV_COLOR_OTHER_PREFIX + field,
                displayValue = current.takeIf { custom }, colorDot = current.takeIf { custom && SportsYouthSchema.HEX.matches(it) }, checked = custom))
        }
        return SettingsPageSchema(
            id = "sports_youth_color",
            title = if (isSecond) "Second color" else "Main color",
            // A sub-screen of the team editor: Done returns to the team rather than closing Settings. Picking a
            // swatch already pops on its own (D.19), so Done is the way back for someone who opened this screen
            // and decided to keep what was there.
            doneButtonAction = SettingsPageSchema.DONE_BACK,
            sections = listOf(SettingsSection(footer = "Other color… takes a code like #1E88E5.", items = rows))
        )
    }
}
