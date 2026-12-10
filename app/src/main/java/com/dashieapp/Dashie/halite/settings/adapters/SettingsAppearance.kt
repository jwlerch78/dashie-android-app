package com.dashieapp.Dashie.halite.settings.adapters

import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema

/**
 * How a Settings page LOOKS, never what it does. [DEFAULT] is every Settings page on every device; [KIDS_CARD] is Dashie
 * Kids' Settings page behind Parents (John 10-26: "styled like the parents menu page"; mock
 * https://claude.ai/artifact/ER7ZFbPmJA4ezK45QuuaWY; KS-STRUCTURE-kids-parents-settings-20261026.md, O approved).
 *
 * ONE table, read by [SettingsAdapter] (row layouts, cell backgrounds) and BaseSettingsFragment (the page). An appearance
 * swaps layouts only: every row type keeps its ViewHolder, so the kid layouts carry the SAME view ids as the default
 * ones and every toggle, picker, interceptor and callback stays the shared code (O 10-26, condition 2: the mapping lives
 * here, not as branches through the adapter). SettingsAppearanceTest pins [DEFAULT] to today's ids (condition 1), so the
 * arm nobody is changing cannot move unnoticed.
 */
enum class SettingsAppearance { DEFAULT, KIDS_CARD }

/** The row layouts the adapter inflates. One per distinct layout file today, not one per view type. */
enum class SettingsRowKind { MENU, TOGGLE, ACTION, SECTION_HEADER, INFO, SLIDER, TEXT_INPUT, CHOICE }

object SettingsAppearanceLayouts {

    fun page(a: SettingsAppearance): Int = when (a) {
        SettingsAppearance.DEFAULT -> R.layout.fragment_settings_list
        SettingsAppearance.KIDS_CARD -> R.layout.fragment_kids_settings_list
    }

    /**
     * A kind with no kid layout keeps the default one rather than a copy - i.e. it draws in the FAMILY look. That fallback
     * once hid an Action row on the Kids page (D-535), so the Kids page reports any such row: [unstyledRows].
     */
    fun row(a: SettingsAppearance, kind: SettingsRowKind): Int = when (a) {
        SettingsAppearance.DEFAULT -> DEFAULT_ROWS.getValue(kind)
        SettingsAppearance.KIDS_CARD -> KIDS_ROWS[kind] ?: DEFAULT_ROWS.getValue(kind)
    }

    /**
     * The row kinds [item] can draw as: SchemaSettingsFragment.mapSchemaItem's SchemaItem -> SettingsItem, then
     * SettingsAdapter's layout per view type. Exhaustive with no `else`, so a new SchemaItem does not compile until it
     * is placed here. ⚠️ It restates those two maps' OUTCOME: a change INSIDE an existing branch there is not caught here.
     */
    fun rowKinds(item: SchemaItem): Set<SettingsRowKind> = when (item) {
        is SchemaItem.Toggle -> setOf(SettingsRowKind.TOGGLE)
        is SchemaItem.Navigation, is SchemaItem.Picker -> setOf(SettingsRowKind.MENU)
        is SchemaItem.Slider -> setOf(SettingsRowKind.SLIDER)
        is SchemaItem.Info -> setOf(SettingsRowKind.INFO, SettingsRowKind.MENU)   // Info, or ValueDisplay once it has a value
        is SchemaItem.Action -> setOf(SettingsRowKind.ACTION)
        is SchemaItem.TextInput -> setOf(if (item.dialogMode) SettingsRowKind.MENU else SettingsRowKind.TEXT_INPUT)
        is SchemaItem.Choice -> setOf(SettingsRowKind.CHOICE)
    }

    /** "<row id>:<kind>" for each row of [schema] that [a] would draw with the DEFAULT layout. Empty for DEFAULT itself. */
    fun unstyledRows(a: SettingsAppearance, schema: SettingsPageSchema): List<String> {
        if (a == SettingsAppearance.DEFAULT) return emptyList()
        val own = KIDS_ROWS.keys
        val rows = schema.sections.flatMap { s -> s.items.flatMap { i -> rowKinds(i).map { "${i.id}:$it" to it } } }
        val chrome = schema.sections.flatMap { s ->
            listOfNotNull(s.header?.let { "header:$it" to SettingsRowKind.SECTION_HEADER }, s.footer?.let { "footer:${s.header}" to SettingsRowKind.INFO })
        }
        return (rows + chrome).filter { it.second !in own }.map { it.first }
    }

    fun cell(a: SettingsAppearance, position: SettingsAdapter.SectionPosition): Int = when (a) {
        SettingsAppearance.DEFAULT -> DEFAULT_CELLS.getValue(position)
        SettingsAppearance.KIDS_CARD -> KIDS_CELLS.getValue(position)
    }

    internal val DEFAULT_ROWS = mapOf(
        SettingsRowKind.MENU to R.layout.item_settings_menu,
        SettingsRowKind.TOGGLE to R.layout.item_settings_toggle,
        SettingsRowKind.ACTION to R.layout.item_settings_action,
        SettingsRowKind.SECTION_HEADER to R.layout.item_settings_section_header,
        SettingsRowKind.INFO to R.layout.item_settings_info,
        SettingsRowKind.SLIDER to R.layout.item_settings_slider,
        SettingsRowKind.TEXT_INPUT to R.layout.item_settings_text_input,
        SettingsRowKind.CHOICE to R.layout.item_settings_choice,
    )
    private val KIDS_ROWS = mapOf(
        SettingsRowKind.MENU to R.layout.item_kids_settings_menu,
        SettingsRowKind.TOGGLE to R.layout.item_kids_settings_toggle,
        SettingsRowKind.SECTION_HEADER to R.layout.item_kids_settings_section_header,
        SettingsRowKind.INFO to R.layout.item_kids_settings_info,
        SettingsRowKind.CHOICE to R.layout.item_kids_settings_choice,
    )

    internal val DEFAULT_CELLS = mapOf(
        SettingsAdapter.SectionPosition.SINGLE to R.drawable.settings_cell_bg_single,
        SettingsAdapter.SectionPosition.TOP to R.drawable.settings_cell_bg_top,
        SettingsAdapter.SectionPosition.MIDDLE to R.drawable.settings_cell_bg_middle,
        SettingsAdapter.SectionPosition.BOTTOM to R.drawable.settings_cell_bg_bottom,
    )
    private val KIDS_CELLS = mapOf(
        SettingsAdapter.SectionPosition.SINGLE to R.drawable.kids_settings_cell_single,
        SettingsAdapter.SectionPosition.TOP to R.drawable.kids_settings_cell_top,
        SettingsAdapter.SectionPosition.MIDDLE to R.drawable.kids_settings_cell_middle,
        SettingsAdapter.SectionPosition.BOTTOM to R.drawable.kids_settings_cell_bottom,
    )
}
