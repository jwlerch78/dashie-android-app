package com.dashieapp.Dashie.halite.settings.schema

import com.dashieapp.Dashie.halite.settings.schemas.DisplayPageSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `directPicker` shortcuts past a sub-screen only when that sub-screen is nothing but the picker.
 *
 * 🔴 THE CLAIM THIS FILE HAS TO EARN IS AN ABSENCE: "the other 17 targets still render exactly as
 * before." An absence claim is satisfied just as well by a test that inspects nothing, so every
 * such assertion here is paired with a control showing it COULD have caught a change. That is the
 * same failure that bit this unit's sibling on the JS side — a refusal test and a dead instrument
 * produce identical output.
 */
class SubScreenSchemaPickerOnlyTest {

    private fun picker(id: String) = SchemaItem.Picker(
        id = id, label = id, settingKey = "display.$id", options = emptyList()
    )

    private fun sub(vararg sections: SettingsSection) =
        SubScreenSchema(title = "t", parent = "display", sections = sections.toList())

    // ── the shape the 17 unaffected targets have ────────────────────────────
    @Test
    fun `one section holding one picker is picker-only`() {
        assertTrue(sub(SettingsSection(items = listOf(picker("a")))).isPickerOnly())
    }

    @Test
    fun `a footer does not stop the shortcut - deliberately preserved behaviour`() {
        // Footers are dropped by the shortcut before and after this change. Including them in the
        // predicate would alter what up to 17 correct screens render, to fix an unreported wart.
        val s = sub(SettingsSection(items = listOf(picker("a")), footer = "note"))
        assertTrue(s.isPickerOnly())
    }

    // ── 🔴 THE CONTROL: the predicate can actually say NO ───────────────────
    @Test
    fun `a second item in the same section stops the shortcut`() {
        val s = sub(SettingsSection(items = listOf(
            picker("a"),
            SchemaItem.Toggle(id = "t", label = "T", settingKey = "display.t")
        )))
        assertFalse(s.isPickerOnly())
    }

    @Test
    fun `a second section stops the shortcut`() {
        val s = sub(
            SettingsSection(items = listOf(picker("a"))),
            SettingsSection(items = listOf(SchemaItem.Toggle(id = "t", label = "T", settingKey = "display.t")))
        )
        assertFalse(s.isPickerOnly())
    }

    @Test
    fun `a lone non-picker item does not shortcut - closes the old dead end`() {
        // Previously this returned early inside the fragment and the row did NOTHING when tapped.
        val s = sub(SettingsSection(items = listOf(
            SchemaItem.Toggle(id = "t", label = "T", settingKey = "display.t")
        )))
        assertFalse(s.isPickerOnly())
    }

    @Test
    fun `an empty sub-screen does not shortcut`() {
        assertFalse(sub(SettingsSection(items = emptyList())).isPickerOnly())
    }

    // ── the real schema, which is what the claim is actually about ──────────
    /**
     * 🔴 The regression guard, and the reason it reads the REAL schema rather than fixtures: the
     * whole risk of this change is the 17 targets it must not touch. Fixtures would prove the
     * predicate and say nothing about them — the component/outcome trap.
     */
    private fun notPickerOnlyTargets(showEventTheme: Boolean): List<String> {
        val schema = DisplayPageSchema.create(
            isHaEnabled = false, isDevFlavor = false, isTv = false, showEventTheme = showEventTheme
        )
        val directTargets = schema.sections
            .flatMap { it.items }
            .filterIsInstance<SchemaItem.Navigation>()
            .filter { it.directPicker }
            .mapNotNull { nav -> schema.subScreens[nav.navigateTo]?.let { nav.navigateTo to it } }

        // CONTROL: if this list is empty the assertions below are vacuous and would "pass".
        assertTrue("no directPicker targets resolved — the sweep found nothing to check",
            directTargets.size >= 5)

        return directTargets.filterNot { it.second.isPickerOnly() }.map { it.first }
    }

    @Test
    fun `every Display directPicker target except the theme screen is picker-only - alpha`() {
        // The theme screen is the ONE that must render fully for an alpha account — it carries the
        // Event Theme section. Naming it explicitly means this test fails if a SECOND screen ever
        // joins it, rather than quietly accepting a growing list.
        assertEquals(listOf("display-theme"), notPickerOnlyTargets(showEventTheme = true))
    }

    @Test
    fun `non-alpha - with Event themes gated out, every Display directPicker target is picker-only`() {
        // Release gate (O -3d, 2026-09-14): Event themes are alpha-only, so for everyone else the theme
        // screen is one picker again and the Theme row shortcuts straight to it. The alpha leg above is
        // the control that this sweep can still see a screen that is not picker-only.
        assertEquals(emptyList<String>(), notPickerOnlyTargets(showEventTheme = false))
    }
}
