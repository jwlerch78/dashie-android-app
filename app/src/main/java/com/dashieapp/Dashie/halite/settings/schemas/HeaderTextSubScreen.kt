package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.preferences.DisplayPreferences
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SchemaPickerOption
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection
import com.dashieapp.Dashie.halite.settings.schema.SubScreenSchema

/**
 * Settings → Display → **Header text** — what the dashboard header says.
 *
 * John, 2026-10-01: *"a setting/dropdown on the theme page for the 'Header text' that can be:
 * Event & holiday / Family name only / Custom. Custom is a free text field that shows only when
 * custom is selected. This goes under animation level … and only in full mode (same as
 * animations)."*
 *
 * ── WHY THIS IS ITS OWN FILE AND NOT A `private fun` IN DisplayPageSchema ────────────────────
 * Not style. `DisplayPageSchema.kt` was **712 lines against `file-size-gate.gradle`'s
 * `DEFAULT_BUDGET` of 800** when this was written, and it is not in the baseline. A picker plus
 * this file's comment density spends most of that headroom and leaves the next person to pay it.
 * `SportsCardBuilder` was extracted from `ControlCenterStateProvider` for exactly this gate.
 *
 * ── THE IDS LIVE IN DisplayPreferences, DELIBERATELY ─────────────────────────────────────────
 * [HEADER_TEXT_MODE_IDS] IS `DisplayPreferences.HEADER_TEXT_MODES` — the same list object, not a
 * copy. The rows below are built FROM it, so a mode the picker can offer is always a mode
 * `DisplayPreferences.headerTextMode` will accept. Re-typing the three literals beside their
 * labels is the hand-mirror that ships a row nobody can select: the setter coerces an unknown id
 * to the default, so a drifted picker row would select, write, and silently revert.
 *
 * ⚠️ The LABELS here are deliberately NOT shared with the console or iOS. Only the persisted ids
 * must agree across runtimes — contract #16's rule, which CL's `check-header-text-options.mjs`
 * is cloned from. That gate reads `DisplayPreferences.kt`'s `const val`s, which are where the
 * literals actually are; pointing it at this file would read a reference and match nothing.
 */
internal object HeaderTextSubScreen {

    /** The canonical ids, shared with the preference that stores them. Not a second list. */
    val HEADER_TEXT_MODE_IDS: List<String> = DisplayPreferences.HEADER_TEXT_MODES

    /** Label per id. Kept beside the ids so adding a mode without a label fails to compile. */
    private val LABELS: Map<String, String> = mapOf(
        DisplayPreferences.HEADER_TEXT_EVENT_HOLIDAY to "Event & holiday",
        DisplayPreferences.HEADER_TEXT_FAMILY_NAME to "Family name only",
        DisplayPreferences.HEADER_TEXT_CUSTOM to "Custom"
    )

    /**
     * The collapsed row's label for a stored id — "Event & holiday", not `event_holiday`.
     * Registered as `display.headerTextModeDisplay` in `DisplaySettingsWiring`, the same shape
     * `animationLevelDisplay` uses.
     */
    fun labelFor(id: String): String = LABELS[id] ?: LABELS.getValue(DisplayPreferences.DEFAULT_HEADER_TEXT_MODE)

    fun subScreen() = SubScreenSchema(
        title = "Header Text",
        parent = "display",
        sections = listOf(
            SettingsSection(
                items = listOf(
                    SchemaItem.Picker(
                        id = "header_text_mode_picker",
                        label = "Header Text",
                        settingKey = "display.headerTextMode",
                        // Built from the canonical list, so the picker cannot offer an id the
                        // preference would reject. An id with no label is a compile error
                        // (getValue), not a blank row.
                        options = HEADER_TEXT_MODE_IDS.map {
                            SchemaPickerOption(it, LABELS.getValue(it))
                        }
                        // No `onChanged`: these keys auto-sync via SettingsSyncNotifier (option
                        // (A)). See the note at the Header Text row in DisplayPageSchema.
                    )
                )
            )
        )
    )
}
