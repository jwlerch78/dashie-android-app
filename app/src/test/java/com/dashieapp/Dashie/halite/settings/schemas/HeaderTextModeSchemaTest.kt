package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.preferences.DisplayPreferences
import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Header Text — the dropdown John asked for on 2026-10-01, and the three things about it that
 * are easy to break without noticing.
 *
 * ## What each leg is actually protecting
 *
 * **The ids** are a cross-runtime contract: the same persisted value is written by the console
 * and by iOS and read back here, so a rename on one side is a value the others silently coerce
 * away. CL's `check-header-text-options.mjs` is the cross-repo half; this is the Kotlin-local
 * half, and it exists because that gate reads a FILE — if the symbol moves, the gate can only
 * tell you it found nothing, not what it should have found.
 *
 * **The custom-only visibility** is John's words ("shows only when custom is selected") and the
 * one piece of this that a well-meaning simplification would flatten — the field reads fine
 * always-visible, it is just not what he asked for.
 *
 * **The gate** is the leg most likely to be "fixed" into a bug. Header Text sits under Animation
 * Level and John said "same as animations", so the obvious edit is to copy the neighbour's
 * `visibleWhen`. That neighbour gates on `display.themeHasOverlay` — whether the THEME has an
 * overlay — which would hide Header Text on Default and Blue for no reason. This leg fails loudly
 * if someone makes that edit.
 *
 * ⚠️ WHAT THIS FILE DOES NOT CLAIM. It asserts the SCHEMA, not the rendering: that the row is
 * declared with the right condition, not that a device with no header widget hides it. The
 * condition is a known approximation (`layoutMode == "widgets"` covers kiosk and single-panel but
 * not Mixed, nor a widgets layout whose header was deleted) and the agreed fix is a derived
 * `display.hasHeaderWidget` pushed from JS. When that lands, the gate leg below should be
 * UPDATED, not deleted — it is the thing that keeps the condition deliberate.
 */
class HeaderTextModeSchemaTest {

    private fun schema() = DisplayPageSchema.create(
        isHaEnabled = false, isDevFlavor = false, isTv = false,
        showEventTheme = true, previewing = false
    )

    private fun rows() = schema().sections.flatMap { it.items }

    private fun row(id: String) = rows().firstOrNull { it.id == id }

    // ── 🔴 THE CROSS-RUNTIME CONTRACT ────────────────────────────────────────────────────────
    @Test
    fun `the three persisted ids are exactly what the console and iOS write`() {
        assertEquals(
            "These ids are a cross-runtime contract (CL's check-header-text-options.mjs reads " +
                "DisplayPreferences' const vals). Renaming one here silently coerces every value " +
                "the console or iOS already wrote.",
            listOf("event_holiday", "family_name", "custom"),
            DisplayPreferences.HEADER_TEXT_MODES
        )
    }

    @Test
    fun `the picker offers exactly the ids the preference accepts - no hand-mirror`() {
        val picker = HeaderTextSubScreen.subScreen().sections.flatMap { it.items }
            .filterIsInstance<SchemaItem.Picker>().single()
        assertEquals(
            "The picker must be BUILT from the canonical list, not retyped beside the labels. " +
                "A drifted option id would select, write, and silently revert, because the " +
                "preference's setter coerces an unknown id back to the default.",
            DisplayPreferences.HEADER_TEXT_MODES,
            picker.options.map { it.value }
        )
        assertTrue("every option needs a human label", picker.options.all { it.label.isNotBlank() })
    }

    @Test
    fun `an unknown stored mode shows the default label rather than a raw id or a blank`() {
        // A device on a newer build can write a mode this one has never heard of.
        assertEquals("Event & holiday", HeaderTextSubScreen.labelFor("a_mode_from_the_future"))
        assertEquals("Event & holiday", HeaderTextSubScreen.labelFor(""))
    }

    // ── 🔴 JOHN'S WORDS: custom field only when custom ───────────────────────────────────────
    @Test
    fun `the custom text field is declared visible only while the mode is custom`() {
        val custom = row("header_text_custom") as? SchemaItem.TextInput
        assertNotNull("the Custom Text row is gone", custom)
        assertTrue("Custom Text must use dialogMode — inline EditText is covered by the on-screen " +
            "keyboard on a tablet, which is the surface this is for", custom!!.dialogMode)

        val terms = (custom.visibleWhen as Condition.And).conditions
        assertTrue(
            "The field must be gated on the mode being `custom` (John: \"shows only when custom " +
                "is selected\"). Always-visible reads fine and is not what he asked for.",
            terms.contains(Condition.Equals("display.headerTextMode", "custom"))
        )
    }

    // ── 🔴 THE LEG MOST LIKELY TO BE 'FIXED' INTO A BUG ──────────────────────────────────────
    @Test
    fun `Header Text is NOT gated on the animations condition`() {
        val nav = row("header_text") as? SchemaItem.Navigation
        assertNotNull("the Header Text row is gone", nav)

        assertEquals(
            "Header Text gates on full mode, not on the theme having an overlay. John said " +
                "\"same as animations\", and the neighbouring Animation Level row gates on " +
                "display.themeHasOverlay — copying it would hide this row on Default and Blue, " +
                "families with no overlay. If the derived display.hasHeaderWidget has landed, " +
                "UPDATE this leg; do not delete it.",
            Condition.Equals("display.layoutMode", "widgets"),
            nav!!.visibleWhen
        )

        val custom = (row("header_text_custom") as SchemaItem.TextInput)
        val terms = (custom.visibleWhen as Condition.And).conditions
        assertTrue("the custom field must carry the same full-mode gate as its parent row",
            terms.contains(Condition.Equals("display.layoutMode", "widgets")))
        assertTrue("neither header row may gate on themeHasOverlay",
            terms.none { it == Condition.IsTrue("display.themeHasOverlay") })
    }

    // ── 🔴 THE VACUITY CONTROL: these legs read a schema that really has the rows ────────────
    // Without this, a rename of either id turns `row(...)` into null everywhere and the
    // assertions above would be examining nothing. Two of them already assertNotNull; this one
    // pins the neighbour too, because "under animation level" is part of what John asked for and
    // nothing else checks the row still has a neighbour to sit under.
    @Test
    fun `the rows exist, sit under Animation Level, and the sub-screen is reachable`() {
        val ids = rows().map { it.id }
        assertTrue("header_text missing from the Display page", ids.contains("header_text"))
        assertTrue("header_text_custom missing", ids.contains("header_text_custom"))
        assertTrue(
            "Header Text must come after Animation Level (John: \"under animation level\")",
            ids.indexOf("header_text") > ids.indexOf("animation_level")
        )
        assertNotNull(
            "the Navigation target must resolve, or the row is a dead end",
            schema().subScreens["display-header-text"]
        )
        assertEquals("display-header-text", (row("header_text") as SchemaItem.Navigation).navigateTo)
    }

    @Test
    fun `the sub-screen has no ext rows, so it needs no page handler`() {
        // Guards the defect fixed on 2026-09-30: a sub-screen reached by tapping a row inherits
        // its page's `ext:` handler now, but a row added here later with an `ext:` target would
        // depend on that. Asserting none exist keeps this screen out of that class entirely.
        val navs = HeaderTextSubScreen.subScreen().sections.flatMap { it.items }
            .filterIsInstance<SchemaItem.Navigation>()
        assertNull(navs.firstOrNull { it.navigateTo.startsWith("ext:") })
    }
}
