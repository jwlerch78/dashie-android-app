package com.dashieapp.Dashie.halite.settings.adapters

import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.settings.adapters.SettingsAdapter.SectionPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * SettingsAppearance.kt (KS-STRUCTURE-kids-parents-settings-20261026.md; O 10-26 conditions 1 and 2). The KIDS_CARD arm
 * is Dashie Kids' Settings page; the DEFAULT arm is every Settings page on every device, and nobody is changing it - so it
 * is the arm that needs a control.
 */
class SettingsAppearanceTest {

    // Condition 1: the arm nobody is changing is pinned to today's layouts, ids and cell drawables. Mutation: map DEFAULT's
    // MENU (or any row, the page, or a cell) to a kid layout ⇒ red.
    @Test fun `DEFAULT is exactly today's layouts - every Settings page on every device`() {
        assertEquals(R.layout.fragment_settings_list, SettingsAppearanceLayouts.page(SettingsAppearance.DEFAULT))
        val today = mapOf(
            SettingsRowKind.MENU to R.layout.item_settings_menu, SettingsRowKind.TOGGLE to R.layout.item_settings_toggle,
            SettingsRowKind.ACTION to R.layout.item_settings_action,
            SettingsRowKind.SECTION_HEADER to R.layout.item_settings_section_header,
            SettingsRowKind.INFO to R.layout.item_settings_info, SettingsRowKind.SLIDER to R.layout.item_settings_slider,
            SettingsRowKind.TEXT_INPUT to R.layout.item_settings_text_input,
            // KIDCAL3 (KS 11-18): the ONE kind added since; every kind above is unchanged. Nothing selected CHOICE before.
            SettingsRowKind.CHOICE to R.layout.item_settings_choice,
        )
        assertEquals(SettingsRowKind.entries.toSet(), today.keys)
        today.forEach { (kind, layout) -> assertEquals("$kind", layout, SettingsAppearanceLayouts.row(SettingsAppearance.DEFAULT, kind)) }
        val cells = mapOf(
            SectionPosition.SINGLE to R.drawable.settings_cell_bg_single, SectionPosition.TOP to R.drawable.settings_cell_bg_top,
            SectionPosition.MIDDLE to R.drawable.settings_cell_bg_middle, SectionPosition.BOTTOM to R.drawable.settings_cell_bg_bottom,
        )
        cells.forEach { (pos, d) -> assertEquals("$pos", d, SettingsAppearanceLayouts.cell(SettingsAppearance.DEFAULT, pos)) }
    }

    // Condition 2: the adapter and the base fragment READ the table; no layout or cell is named beside it, so the family
    // path provably goes through the same lookup. Mutation: inflate R.layout.item_settings_menu directly again ⇒ red.
    @Test fun `the adapter and the base fragment name no row layout, page or cell outside the table`() {
        val adapter = src("halite/settings/adapters/SettingsAdapter.kt")
        assertFalse(Regex("""R\.layout\.item_settings_""").containsMatchIn(adapter))
        assertFalse(Regex("""R\.drawable\.settings_cell_bg_""").containsMatchIn(adapter))
        assertTrue(adapter.contains("SettingsAppearanceLayouts.cell(appearance, position)"))
        val base = src("halite/settings/fragments/BaseSettingsFragment.kt")
        assertFalse(base.contains("R.layout.fragment_settings_list"))
        assertTrue(base.contains("SettingsAppearanceLayouts.page(appearance)"))
    }

    // A kid layout is bound by the DEFAULT holder (findViewById with the default ids), so a missing id is a crash at bind
    // time on the device, nowhere else. Mutation: rename tvValue in item_kids_settings_menu ⇒ red naming it.
    @Test fun `every KIDS_CARD layout carries every id its default layout has`() {
        val pairs = listOf(
            "fragment_settings_list" to "fragment_kids_settings_list",
            "layout_settings_nav_bar" to "fragment_kids_settings_list",
            "item_settings_menu" to "item_kids_settings_menu",
            "item_settings_toggle" to "item_kids_settings_toggle",
            "item_settings_section_header" to "item_kids_settings_section_header",
            "item_settings_info" to "item_kids_settings_info",
            "item_settings_choice" to "item_kids_settings_choice",
        )
        pairs.forEach { (def, kid) ->
            val want = ids(def) - setOf("settingsNavBar")   // the nav bar's own container id: nothing binds it
            val missing = want - ids(kid)
            assertTrue("$kid lacks $missing that $def has", missing.isEmpty())
            assertTrue("$def read no ids - the check would pass on anything", want.isNotEmpty())
        }
    }

    private fun src(path: String): String {
        val f = File("src/main/java/com/dashieapp/Dashie/$path")
        assertTrue("run from the app module: ${f.absolutePath}", f.exists())
        return f.readText()
    }

    private fun ids(layout: String): Set<String> {
        val f = File("src/main/res/layout/$layout.xml")
        assertTrue("no layout ${f.absolutePath}", f.exists())
        return Regex("""android:id="@\+id/(\w+)"""").findAll(f.readText()).map { it.groupValues[1] }.toSet()
    }
}
