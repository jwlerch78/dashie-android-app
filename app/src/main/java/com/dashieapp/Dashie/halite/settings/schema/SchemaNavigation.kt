package com.dashieapp.Dashie.halite.settings.schema

import android.util.Log
import com.dashieapp.Dashie.halite.settings.items.PickerOption

/**
 * The picker fragments a schema page opens on a tap. Extracted from [SchemaSettingsFragment] (KS 11-21, O approved:
 * the fv merge took that file to 819 lines against an 800 budget). The bodies are MOVED, not rewritten; the fragment
 * still does the navigating, so what is pushed and under which back-stack tag is unchanged.
 *
 * ⚠️ The two PickerOption mappings below differ ON PURPOSE in this change: the directPicker one has never passed
 * customInputUnit and still does not. Sharing them would change behaviour; it is a suspected defect sent to O (BUGS).
 */
internal object SchemaNavigation {
    private const val TAG = "SchemaSettings"

    /** What a `directPicker` row does. */
    sealed class DirectPicker {
        /** Not a directPicker row, or its sub-screen is more than the picker: navigate to the sub-screen as usual. */
        object NotTaken : DirectPicker()
        /** The shortcut applies but the sub-screen holds no Picker: nothing opens (as before). */
        object TakenEmpty : DirectPicker()
        /** Open [fragment] under back-stack [tag]. */
        data class Taken(val fragment: PickerSubScreenFragment, val tag: String) : DirectPicker()
    }

    /**
     * directPicker: skip the sub-screen and go straight to the picker inside it.
     *
     * 🔴 ONLY WHEN THE PICKER IS THE WHOLE SUB-SCREEN. This used to shortcut unconditionally,
     * taking the FIRST Picker and discarding everything else on the page — so a sub-screen that
     * grew a second row lost it SILENTLY, with the row correct, in the right schema, on the
     * right page, and never built. `display-theme` carried a Dark Mode toggle and the shared
     * EventThemeSection that way; neither had ever rendered. Found by John on a Samsung.
     *
     * Keying on ITEM COUNT makes the swallow structurally impossible instead of fixed once: a
     * sub-screen that later gains a row stops shortcutting on its own rather than eating it.
     * Measured before changing it — 18 `directPicker` targets, 17 of them exactly one section
     * with exactly one Picker, so they take the identical branch they took before.
     *
     * ⚠️ FOOTERS ARE DELIBERATELY NOT PART OF THE CONDITION. A picker-only sub-screen whose
     * section carries a footer has that footer dropped by the shortcut today, and still does.
     * Including footers here would change what up to 17 currently-correct screens render, to
     * fix a wart nobody has reported. Narrow beats tidy.
     *
     * ⚠️ Evaluated on the CONSTRUCTED schema, not on source shape: `sections` may include a
     * section returned by a shared fragment (`EventThemeSection.themeSection()`), which a
     * static count of `SchemaItem.*` literals cannot see. Runtime is the only place this is
     * knowable.
     * The predicate lives on the schema (`SubScreenSchema.isPickerOnly`) so it is unit-testable
     * without a fragment, an Activity or Robolectric — see SubScreenSchemaPickerOnlyTest.
     * When it is NotTaken the caller FALLS THROUGH to the ordinary sub-screen navigation;
     * deliberately not a second navigation call, so both paths stay one code path.
     */
    fun directPicker(
        schemaItem: SchemaItem.Navigation,
        schema: SettingsPageSchema,
        valueProvider: SettingsValueProvider,
        callbackRegistry: SettingsCallbackRegistry,
        onDismiss: () -> Unit,
    ): DirectPicker {
        val targetId = schemaItem.navigateTo
        val shortcutSubScreen = if (schemaItem.directPicker) schema.subScreens[targetId] else null
        val takeShortcut = shortcutSubScreen?.isPickerOnly() == true

        if (shortcutSubScreen != null && !takeShortcut) {
            Log.d(TAG, "directPicker NOT taken for $targetId — " +
                "${shortcutSubScreen.sections.size} section(s), " +
                "${shortcutSubScreen.sections.flatMap { it.items }.size} item(s); " +
                "rendering the full sub-screen so nothing is discarded")
        }
        if (!takeShortcut) return DirectPicker.NotTaken

        val subScreen = shortcutSubScreen!!
        val pickerItem = subScreen.sections.flatMap { it.items }
            .filterIsInstance<SchemaItem.Picker>().firstOrNull() ?: return DirectPicker.TakenEmpty
        val pickerFragment = PickerSubScreenFragment.create(
            title = subScreen.title,
            settingKey = pickerItem.settingKey,
            options = pickerItem.options.map {
                PickerOption(
                    value = it.value,
                    label = it.label,
                    sublabel = it.sublabel,
                    enabled = it.enabled,
                    isCustomInput = it.isCustomInput,
                    customInputSettingKey = it.customInputSettingKey,
                    customInputTitle = it.customInputTitle,
                    customInputHint = it.customInputHint,
                    colorSwatch = it.colorSwatch,
                    onDisabledTap = it.onDisabledTap,
                    actionLabel = it.actionLabel
                )
            },
            valueProvider = valueProvider,
            callbackRegistry = callbackRegistry,
            onChanged = pickerItem.onChanged,
            onDismiss = onDismiss,
            sectionHeaders = pickerItem.sectionHeaders,
            // directPicker pickers (family Role / Color) are entered with
            // one tap and should return with one tap — selecting an option
            // navigates straight back, so the user never has to reach for
            // the global "Done" (which would close Settings — D.19).
            autoPopOnSelect = true,
            customInputPlaceholder = pickerItem.customInputPlaceholder
        )
        return DirectPicker.Taken(pickerFragment, "picker_${pickerItem.id}")
    }

    /** The checkmark sub-screen a Picker ROW opens (handlePickerClick). */
    fun pickerFragment(
        schemaItem: SchemaItem.Picker,
        valueProvider: SettingsValueProvider,
        callbackRegistry: SettingsCallbackRegistry,
        onDismiss: () -> Unit,
    ): PickerSubScreenFragment = PickerSubScreenFragment.create(
        title = schemaItem.label,
        settingKey = schemaItem.settingKey,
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
        valueProvider = valueProvider,
        callbackRegistry = callbackRegistry,
        onChanged = schemaItem.onChanged,
        onDismiss = onDismiss,
        sectionHeaders = schemaItem.sectionHeaders,
        customInputPlaceholder = schemaItem.customInputPlaceholder,
        leadingDescription = schemaItem.leadingDescription,
        leadingActionId = schemaItem.leadingActionId,
        leadingActionLabel = schemaItem.leadingActionLabel,
        leadingActionCallback = schemaItem.leadingActionCallback
    )
}
