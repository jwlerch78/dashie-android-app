package com.dashieapp.Dashie.halite.settings.schema

import android.content.Context
import android.text.InputType
import com.dashieapp.Dashie.halite.settings.items.PickerOption
import com.dashieapp.Dashie.halite.settings.items.SettingsItem

/**
 * Schema sections → the flat [SettingsItem] list the settings adapter draws. Extracted from [SchemaSettingsFragment]
 * (KS 11-21, O approved: the fv merge took that file to 819 lines against an 800 budget). The bodies are MOVED,
 * not rewritten: the only change is that the fragment's fields arrive as constructor arguments.
 *
 * The three things it reads, and why each one matters:
 *  - [valueProvider]: every value a row shows (toggle state, picker label, slider value, info text);
 *  - [conditionEvaluator]: which sections and rows are visible, and whether each row is enabled;
 *  - [context]: the fragment's CURRENT context. It is a lambda because a fragment's context changes as it attaches
 *    and detaches. It may be null for labels (they fall back to plain text, as before), and it must be present for an
 *    Info row's warning color (it threw when absent before, through requireContext(), and still does).
 *
 * ⚠️ The three PickerOption mappings (here, PickerSubScreenFragment via [SchemaNavigation], and the directPicker
 * shortcut) are NOT shared on purpose: the directPicker one omits customInputUnit, so sharing them would change
 * behaviour. That divergence is a suspected defect, sent to O for BUGS (KS 11-21).
 */
internal class SchemaItemMapper(
    private val valueProvider: SettingsValueProvider,
    private val conditionEvaluator: ConditionEvaluator,
    private val context: () -> Context?,
) {

    /**
     * Converts schema sections into a flat list of [SettingsItem] for the adapter.
     * Evaluates visibility conditions and resolves display values from preferences.
     */
    fun buildItemList(sections: List<SettingsSection>): List<SettingsItem> {
        val items = mutableListOf<SettingsItem>()

        for (section in sections) {
            // Check section-level visibility
            if (!conditionEvaluator.evaluate(section.visibleWhen)) continue

            // Section header
            if (section.header != null) {
                items.add(SettingsItem.SectionHeader(
                    id = "header_${section.header}",
                    title = section.header
                ))
            }

            // Section items
            for (schemaItem in section.items) {
                if (!conditionEvaluator.evaluate(schemaItem.visibleWhen)) continue

                val isEnabled = conditionEvaluator.evaluate(schemaItem.enabledWhen)
                val settingsItem = mapSchemaItem(schemaItem, isEnabled)
                if (settingsItem != null) {
                    items.add(settingsItem)
                }
            }

            // Section footer
            if (section.footer != null) {
                items.add(SettingsItem.Info(
                    id = "footer_${section.header ?: section.hashCode()}",
                    text = section.footer
                ))
            }
        }

        return items
    }

    /**
     * Maps a [SchemaItem] to a [SettingsItem] for the adapter.
     */
    fun mapSchemaItem(schemaItem: SchemaItem, isEnabled: Boolean): SettingsItem? {
        return when (schemaItem) {
            is SchemaItem.Toggle -> SettingsItem.Toggle(
                id = schemaItem.id,
                label = schemaItem.label,
                isChecked = valueProvider.getBoolean(schemaItem.settingKey),
                isEnabled = isEnabled,
                sublabel = schemaItem.sublabelKey?.let { valueProvider.getString(it) }
                    ?: schemaItem.sublabel
            )

            is SchemaItem.Navigation -> {
                val displayValue = schemaItem.displayValue
                    ?: schemaItem.displayValueKey?.let { valueProvider.getString(it) }
                SettingsItem.Navigation(
                    id = schemaItem.id,
                    label = schemaItem.label,
                    value = displayValue,
                    sublabel = schemaItem.sublabel,
                    colorDot = schemaItem.colorDot,
                    avatarUrl = schemaItem.avatarUrl,
                    checked = schemaItem.checked
                )
            }

            is SchemaItem.Picker -> {
                val currentValue = valueProvider.getString(schemaItem.settingKey) ?: ""
                val selectedOption = schemaItem.options.find { it.value == currentValue }
                // A live override wins over the option's static label (see Picker.displayValueKey).
                // Blank → fall back, so pickers that don't set the key render exactly as before.
                val liveLabel = schemaItem.displayValueKey
                    ?.let { valueProvider.getString(it) }
                    ?.takeIf { it.isNotBlank() }
                // The household "(Default)" suffix, applied HERE because this is the only
                // point that holds the resolved label. The convention itself lives once, in
                // VoiceInheritState.decorate — a second spelling of it is how two surfaces
                // come to describe one relationship differently (CONTRACTS #149).
                val baseLabel = com.dashieapp.Dashie.halite.preferences.VoiceInheritState.decorate(
                    (liveLabel ?: selectedOption?.label ?: currentValue).toString(),
                    schemaItem.inheritKey?.let { valueProvider.getBoolean(it) } == true
                )
                val customLabel: CharSequence = if (selectedOption?.isCustomInput == true &&
                    selectedOption.customInputSettingKey != null) {
                    val custom = valueProvider.getString(selectedOption.customInputSettingKey) ?: ""
                    val ctx = context()
                    if (custom.isNotEmpty() && ctx != null) {
                        buildCustomValueLabel(ctx, baseLabel, custom, selectedOption.customInputUnit)
                    } else baseLabel
                } else baseLabel
                val badge = schemaItem.badgeKey
                    ?.let { ValueBadge.from(valueProvider.getString(it)) }
                val badgeCtx = context()
                val displayLabel: CharSequence =
                    if (badge != null && badgeCtx != null)
                        buildBadgedValueLabel(badgeCtx, customLabel, badge)
                    else customLabel
                SettingsItem.Picker(
                    id = schemaItem.id,
                    label = schemaItem.label,
                    selectedValue = currentValue,
                    displayValue = displayLabel,
                    sublabel = schemaItem.sublabel,
                    options = schemaItem.options.map {
                PickerOption(
                    value = it.value,
                    label = it.label,
                    sublabel = it.sublabel,
                    enabled = it.enabled,
                    isCustomInput = it.isCustomInput,
                    customInputSettingKey = it.customInputSettingKey,
                    customInputTitle = it.customInputTitle,
                    customInputHint = it.customInputHint,
                    customInputUnit = it.customInputUnit,
                    colorSwatch = it.colorSwatch,
                    onDisabledTap = it.onDisabledTap,
                    actionLabel = it.actionLabel
                )
            },
                    isEnabled = isEnabled
                )
            }

            is SchemaItem.Choice -> SettingsItem.Choice(
                id = schemaItem.id,
                label = schemaItem.label,
                options = schemaItem.options.map { it.value to it.label },
                selected = valueProvider.getString(schemaItem.settingKey),
                isEnabled = isEnabled,
                sublabel = schemaItem.sublabel
            )

            is SchemaItem.Slider -> SettingsItem.Slider(
                id = schemaItem.id,
                label = schemaItem.label,
                value = valueProvider.getInt(schemaItem.settingKey),
                min = schemaItem.min,
                max = schemaItem.max,
                step = schemaItem.step,
                unit = schemaItem.unit,
                isEnabled = isEnabled
            )

            is SchemaItem.Info -> {
                val value = schemaItem.staticValue
                    ?: schemaItem.valueKey?.let { valueProvider.getString(it) }
                if (value != null) {
                    val warningColor = if (schemaItem.valueColorKey != null && valueProvider.getBoolean(schemaItem.valueColorKey)) {
                        // Was requireContext(): absent context throws IllegalStateException, as before.
                        val ctx = checkNotNull(context()) { "SchemaItemMapper: no context for ${schemaItem.id}'s warning color" }
                        androidx.core.content.ContextCompat.getColor(ctx, com.dashieapp.Dashie.R.color.dashie_orange)
                    } else null
                    SettingsItem.ValueDisplay(
                        id = schemaItem.id,
                        label = schemaItem.label,
                        value = value,
                        valueColor = warningColor
                    )
                } else {
                    SettingsItem.Info(
                        id = schemaItem.id,
                        text = schemaItem.label
                    )
                }
            }

            is SchemaItem.Action -> SettingsItem.Action(
                id = schemaItem.id,
                label = schemaItem.label,
                isDanger = schemaItem.destructive,
                isEnabled = isEnabled
            )

            is SchemaItem.TextInput -> {
                if (schemaItem.dialogMode) {
                    // Clickable row with current value + edit chevron; tap
                    // opens a dialog input. See handleTextInputDialogClick.
                    SettingsItem.Navigation(
                        id = schemaItem.id,
                        label = schemaItem.label,
                        // A displayValueKey (friendly-decoded label) wins on the collapsed row;
                        // blank falls back to the raw stored value. The edit dialog still uses
                        // settingKey. (punch #3)
                        value = schemaItem.displayValueKey?.let { valueProvider.getString(it) }
                            ?.takeIf { it.isNotBlank() }
                            ?: valueProvider.getString(schemaItem.settingKey) ?: "",
                        sublabel = schemaItem.sublabel
                    )
                } else {
                    val inputType = when (schemaItem.inputType) {
                        "number" -> InputType.TYPE_CLASS_NUMBER
                        "url" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                        "password" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                        "multiline" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                        else -> InputType.TYPE_CLASS_TEXT
                    }
                    SettingsItem.TextInput(
                        id = schemaItem.id,
                        label = schemaItem.label,
                        value = valueProvider.getString(schemaItem.settingKey) ?: "",
                        placeholder = schemaItem.placeholder,
                        inputType = inputType,
                        isEnabled = isEnabled,
                        sublabel = schemaItem.sublabel
                    )
                }
            }
        }
    }
}
