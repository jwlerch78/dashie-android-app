package com.dashieapp.Dashie.halite.settings.schema

/**
 * Declarative schema for a settings page.
 * Defines the structure (sections, items, sub-screens) independently of
 * any particular renderer — consumed by both the Kotlin RecyclerView
 * renderer and (in the future) a JS/web renderer.
 */
data class SettingsPageSchema(
    val id: String,
    val title: String,
    val sections: List<SettingsSection>,
    val subScreens: Map<String, SubScreenSchema> = emptyMap(),
    /**
     * Hide the nav-bar "Done" button (which closes all of Settings). Set on
     * data-entry forms — e.g. Add / Edit Family Member — where "Done" reads
     * like a save/confirm but actually discards the form without saving
     * (D.30). Such screens carry their own explicit Save / Cancel actions.
     */
    val hideDoneButton: Boolean = false,
    /**
     * What the nav-bar "Done" DOES on this screen, when it should not close all of Settings.
     *
     * ⚖️ John, 2026-10-23, on creating a kids' team: *"There's a 'create team' button that's at the top that I
     * think needs to be selected to save the team. However, 'Done' should do the same thing. It just exited when
     * I tried to do it on the tablet."* And, from the "Who plays" sub-screen: *"clicked done for that page and it
     * closed the whole thing out instead of letting me finish the set up of the team."*
     *
     * 🔴 [hideDoneButton] WAS THE ONLY ANSWER THIS FILE HAD, AND IT IS THE WRONG ONE FOR A SCREEN WHOSE DONE HAS
     * AN OBVIOUS MEANING. Hiding the button leaves the household looking for a way to finish; D.30 chose that
     * because the Family form's Done would silently discard, and removing it was strictly better than lying.
     * This is the third option D.30 did not have: let Done MEAN something on screens where it does.
     *
     * Set it to a callback id registered in the screen's `SettingsCallbackRegistry` (a form's save), or to
     * [DONE_BACK] on a sub-screen, where "done" means *finished with this page*, not *finished with Settings*.
     * Null keeps the default: close Settings and re-open Control Center.
     *
     * ⚠️ IT DOES NOT SUPERSEDE [hideDoneButton] — a screen that sets both hides the button, because a hidden
     * button cannot be pressed. They are not alternatives to choose between; `hideDoneButton` wins.
     */
    val doneButtonAction: String? = null
) {
    companion object {
        /**
         * [doneButtonAction]'s reserved value for *"this is a sub-screen; Done goes back one level"*.
         *
         * 🔴 A RESERVED SENTINEL RATHER THAN A CALLBACK EVERY SUB-SCREEN REGISTERS, deliberately: popping the
         * back stack is the fragment's own job and needs no page-specific code, and a per-page callback would be
         * six identical registrations whose only failure mode is one page forgetting. The fragment handles this
         * value itself and never looks it up in the registry.
         */
        const val DONE_BACK = "__done_back__"
    }
}

data class SubScreenSchema(
    val title: String,
    val parent: String,
    val sections: List<SettingsSection>,
    /** If true, items are loaded at runtime (e.g. entity lists from HA) */
    val dynamic: Boolean = false,
    /** Re-read every value this often while the sub-screen is on screen (live status); 0 = only on changes. */
    val refreshEveryMs: Long = 0,
    /** Settings callback run each time the sub-screen is opened (e.g. ask for a permission the page needs). */
    val onShown: String? = null
)

/**
 * Is this sub-screen nothing but ONE picker — so that skipping straight to that picker
 * (`SchemaItem.Navigation.directPicker`) discards nothing?
 *
 * 🔴 THIS IS THE GUARD ON A SILENT-LOSS BUG, not a tidiness check. `directPicker` used to shortcut
 * unconditionally, rendering only the first [SchemaItem.Picker] and discarding every other section
 * of the sub-screen. A page that grew a second row therefore lost it with no error and no log —
 * authored, correct, in the right schema, and never built. `display-theme` hid a Dark Mode toggle
 * and the shared Event Theme section that way for the life of the feature.
 *
 * Measured on 2026-09-11 before the behaviour changed: of 18 `directPicker` targets, 17 are exactly
 * one section holding exactly one Picker and so are unaffected by construction; `display-theme` was
 * the only one losing anything.
 *
 * ⚠️ MUST be evaluated on the CONSTRUCTED schema. `sections` can include a section returned by a
 * shared fragment (`EventThemeSection.themeSection()`), which no static count of `SchemaItem.*`
 * literals in the builder can see — two separate audit scripts got this wrong on the same day, in
 * both directions.
 *
 * ⚠️ Requiring the single item to BE a Picker also closes a latent dead end: a `directPicker` row
 * pointing at a sub-screen with no Picker previously returned early and did NOTHING when tapped.
 * Now it falls through and renders the sub-screen. No current target is affected — all 17 hold a
 * Picker — so this cannot change a shipped screen.
 *
 * ⚠️ FOOTERS ARE DELIBERATELY NOT CONSIDERED. A picker-only sub-screen whose section carries a
 * footer has that footer dropped by the shortcut, before and after. Including footers here would
 * change what up to 17 currently-correct screens render, to fix a wart nobody reported.
 */
fun SubScreenSchema.isPickerOnly(): Boolean {
    if (sections.size != 1) return false
    val items = sections.first().items
    return items.size == 1 && items.first() is SchemaItem.Picker
}

data class SettingsSection(
    val header: String? = null,
    val footer: String? = null,
    val items: List<SchemaItem>,
    val visibleWhen: Condition? = null
)

/**
 * Declarative item definition — describes *what* a setting is, not *how*
 * it renders.  The renderer maps these to [SettingsItem] view types.
 */
sealed class SchemaItem {
    abstract val id: String
    abstract val label: String
    abstract val visibleWhen: Condition?
    abstract val enabledWhen: Condition?

    data class Toggle(
        override val id: String,
        override val label: String,
        val settingKey: String,
        val defaultValue: Boolean = false,
        val sublabel: String? = null,
        /** Dynamic sublabel resolved from value provider (overrides sublabel if set) */
        val sublabelKey: String? = null,
        val onChanged: String? = null,
        override val visibleWhen: Condition? = null,
        override val enabledWhen: Condition? = null
    ) : SchemaItem()

    data class Navigation(
        override val id: String,
        override val label: String,
        val navigateTo: String,
        val sublabel: String? = null,
        /** Static display value */
        val displayValue: String? = null,
        /** Setting key whose value is shown as the display value */
        val displayValueKey: String? = null,
        /** When true, skip the sub-screen and navigate directly to the picker inside it */
        val directPicker: Boolean = false,
        /** Optional color dot shown to the left of the label (hex color, e.g. "#FF6B6B") */
        val colorDot: String? = null,
        /** Optional avatar image URL — when set, shows circular avatar instead of color dot */
        val avatarUrl: String? = null,
        /** When non-null, show checkmark (✓) instead of chevron. True = checked, false = unchecked. */
        val checked: Boolean? = null,
        override val visibleWhen: Condition? = null,
        override val enabledWhen: Condition? = null
    ) : SchemaItem()

    /**
     * Two or three mutually exclusive choices drawn ON the row as a segmented control: one tap, no sub-screen (KIDCAL3,
     * KS 2026-11-18, O ruling (b): "the inline 3-way row"). For a short, always-visible choice per row (Shown / Only
     * <kid>'s / Hidden); a longer list stays a [Picker]. Writes [SchemaPickerOption.value] through
     * SettingsValueProvider.setString(settingKey), like a Picker. Only value + label of each option are drawn.
     */
    data class Choice(
        override val id: String,
        override val label: String,
        val settingKey: String,
        val options: List<SchemaPickerOption>,
        val sublabel: String? = null,
        val onChanged: String? = null,
        override val visibleWhen: Condition? = null,
        override val enabledWhen: Condition? = null
    ) : SchemaItem() {
        init { require(options.size in 2..MAX_OPTIONS) { "Choice '$id' takes 2..$MAX_OPTIONS options, got ${options.size}" } }
        companion object { const val MAX_OPTIONS = 3 }
    }

    data class Picker(
        override val id: String,
        override val label: String,
        val settingKey: String,
        val options: List<SchemaPickerOption>,
        val onChanged: String? = null,
        val sublabel: String? = null,
        /** Section headers for grouped pickers: list of (title, optionIndex) pairs */
        val sectionHeaders: List<Pair<String, Int>>? = null,
        /** Optional lead-in shown at the top of the picker sub-screen (after the
         *  first section header, before the options): a description Info line and
         *  a primary (orange-block) action row that invokes [leadingActionCallback]
         *  — e.g. the Voice & AI explainer + "Dashie Details & Setup" button. */
        val leadingDescription: String? = null,
        val leadingActionId: String? = null,
        val leadingActionLabel: String? = null,
        val leadingActionCallback: String? = null,
        /** Placeholder for the inline custom-input row (should state the accepted range) */
        val customInputPlaceholder: String? = null,
        /**
         * Overrides the collapsed row's display text with a live value from the valueProvider,
         * the way [Navigation.displayValueKey] does. A picker's label is otherwise pinned to the
         * matched option's STATIC text, which can't express a runtime fact — e.g. WHICH local
         * engine "My own AI" currently resolves to. Blank/absent → falls back to the option
         * label, so pickers that don't set this are unaffected. Does not change what's stored:
         * the picker dialog still lists (and writes) `options`.
         */
        val displayValueKey: String? = null,
        /**
         * Optional boolean value key: when true, this row's resolved label wears the
         * household "(Default)" suffix ([VoiceInheritState.decorate]).
         *
         * 🔴 Lives HERE, not in the wiring, because the fragment is the only layer that has
         * the resolved label — the wiring would have to rebuild the entire option list to
         * learn it, which is a second copy of a non-trivial call. Null for every row that
         * does not participate, so existing pickers render exactly as before.
         */
        val inheritKey: String? = null,
        /**
         * Key yielding "local" / "cloud" to tag the row with the console's colored badge.
         * Anything else (or blank) → no badge. See [ValueBadge].
         */
        val badgeKey: String? = null,
        override val visibleWhen: Condition? = null,
        override val enabledWhen: Condition? = null
    ) : SchemaItem()

    data class Slider(
        override val id: String,
        override val label: String,
        val settingKey: String,
        val min: Int,
        val max: Int,
        val step: Int = 1,
        val unit: String? = null,
        val onChanged: String? = null,
        override val visibleWhen: Condition? = null,
        override val enabledWhen: Condition? = null
    ) : SchemaItem()

    data class Info(
        override val id: String,
        override val label: String,
        /** Setting key whose value is displayed (read-only) */
        val valueKey: String? = null,
        val staticValue: String? = null,
        /** Setting key for optional value color (Int color value, null = default) */
        val valueColorKey: String? = null,
        override val visibleWhen: Condition? = null,
        override val enabledWhen: Condition? = null
    ) : SchemaItem()

    data class Action(
        override val id: String,
        override val label: String,
        val action: String,
        val destructive: Boolean = false,
        override val visibleWhen: Condition? = null,
        override val enabledWhen: Condition? = null
    ) : SchemaItem()

    data class TextInput(
        override val id: String,
        override val label: String,
        val settingKey: String,
        val placeholder: String? = null,
        val inputType: String = "text",
        /** Optional hint text rendered beneath the input field. */
        val sublabel: String? = null,
        /**
         * When true, the item is rendered as a clickable row showing the
         * current value + edit icon (like a Navigation item); tapping it
         * opens a pop-up dialog with a text field. Avoids the inline-
         * EditText path where the on-screen keyboard can cover the input.
         */
        val dialogMode: Boolean = false,
        val dialogTitle: String? = null,
        /** Optional computed key whose value is SHOWN on the collapsed row instead of the raw
         *  [settingKey] (the edit dialog still reads/writes [settingKey]). Blank → falls back to
         *  the raw value. Lets a free-text row display a friendly-decoded label, e.g. the TTS
         *  voice row showing "Amy (fast)" for a stored `en_US-amy-low` (punch #3). dialogMode only. */
        val displayValueKey: String? = null,
        val onChanged: String? = null,
        override val visibleWhen: Condition? = null,
        override val enabledWhen: Condition? = null
    ) : SchemaItem()
}

data class SchemaPickerOption(
    val value: String,
    val label: String,
    val sublabel: String? = null,
    val enabled: Boolean = true,
    val isCustomInput: Boolean = false,
    // When isCustomInput is true and these are set, tapping the option opens
    // a number-entry dialog that writes to customInputSettingKey (instead of
    // showing an inline text input below the list).
    val customInputSettingKey: String? = null,
    val customInputTitle: String? = null,
    val customInputHint: String? = null,
    // Unit suffix appended to the custom value when displayed (e.g. "pt" → "120pt").
    val customInputUnit: String? = null,
    // Optional hex color — when set, the picker row shows a circular swatch
    // to the left of the label (e.g. the family member color picker — D.38).
    val colorSwatch: String? = null,
    // Callback name invoked when this option is tapped while DISABLED. Instead of
    // an inert no-op, the grayed row routes the tap to the named callback so it
    // can explain why it's unavailable (e.g. Cloud/Hybrid presets without an
    // account/credits → cloud-activation dialog). See SettingsItem.onDisabledTap.
    val onDisabledTap: String? = null,
    // Right-aligned action button on a disabled row (e.g. "Download" on an
    // on-device model that isn't installed). See SettingsItem.Checkmark.actionLabel.
    val actionLabel: String? = null
)

/**
 * Conditions for controlling visibility and enabled state of sections/items.
 * Evaluated at render time against the current settings values.
 */
sealed class Condition {
    data class Equals(val key: String, val value: Any) : Condition()
    data class NotEquals(val key: String, val value: Any) : Condition()
    data class IsTrue(val key: String) : Condition()
    data class IsFalse(val key: String) : Condition()
    data class And(val conditions: List<Condition>) : Condition()
    data class Or(val conditions: List<Condition>) : Condition()
    /** True when [condition] is false (HC 11-13: lets a row reuse a shared condition instead of re-deriving its inverse). */
    data class Not(val condition: Condition) : Condition()
    /** Always evaluates to false — hides an item unconditionally. */
    data object Never : Condition()
}
