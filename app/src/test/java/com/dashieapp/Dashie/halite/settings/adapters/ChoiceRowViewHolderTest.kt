package com.dashieapp.Dashie.halite.settings.adapters

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.settings.items.SettingsItem
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SchemaPickerOption
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** KIDCAL3 (KS 2026-11-18, O ruling (b)): the inline 2-3 way row. Both appearances' layouts are bound by one holder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChoiceRowViewHolderTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val three = listOf("show" to "Shown", "tagged" to "Only Winston's", "hide" to "Hidden")

    private fun holder(appearance: SettingsAppearance, taps: MutableList<String>): ChoiceRowViewHolder {
        val parent = FrameLayout(ctx)
        val view = LayoutInflater.from(ctx).inflate(SettingsAppearanceLayouts.row(appearance, SettingsRowKind.CHOICE), parent, false)
        return ChoiceRowViewHolder(view, style = { _, _ -> }, onChange = { _, v -> taps += v })
    }

    private fun seg(h: ChoiceRowViewHolder, i: Int): TextView = h.itemView.findViewById(ChoiceRowViewHolder.SEGMENT_IDS[i])

    // Mutation: drop `seg.isSelected = ...` (or select by index) => red.
    @Test fun `three options - labels drawn, only the stored value selected, in both looks`() {
        for (a in SettingsAppearance.entries) {
            val h = holder(a, mutableListOf())
            h.bind(SettingsItem.Choice("c", "Dad's work", three, selected = "tagged"), SettingsAdapter.SectionPosition.SINGLE)
            assertEquals("$a", listOf("Shown", "Only Winston's", "Hidden"), (0..2).map { seg(h, it).text.toString() })
            assertEquals("$a", listOf(false, true, false), (0..2).map { seg(h, it).isSelected })
            assertTrue("$a", (0..2).all { seg(h, it).visibility == View.VISIBLE })
        }
    }

    // Mutation: leave the third segment visible for a two-way row => red. (The kid's own calendar: Shown / Hidden.)
    @Test fun `two options - the third segment is gone`() {
        val h = holder(SettingsAppearance.KIDS_CARD, mutableListOf())
        h.bind(SettingsItem.Choice("c", "Winston's soccer", listOf("show" to "Shown", "hide" to "Hidden"), "show"), SettingsAdapter.SectionPosition.SINGLE)
        assertEquals(View.GONE, seg(h, 2).visibility)
        assertEquals(View.VISIBLE, seg(h, 1).visibility)
    }

    // Mutation: report the label (or index) instead of the option value, or fire on the selected one => red.
    @Test fun `a tap reports the option VALUE once - tapping the current choice or a disabled row reports nothing`() {
        val taps = mutableListOf<String>()
        val h = holder(SettingsAppearance.DEFAULT, taps)
        h.bind(SettingsItem.Choice("c", "Dad's work", three, selected = "tagged"), SettingsAdapter.SectionPosition.SINGLE)
        seg(h, 2).performClick()
        seg(h, 1).performClick()
        assertEquals(listOf("hide"), taps)
        h.bind(SettingsItem.Choice("c", "Dad's work", three, selected = "tagged", isEnabled = false), SettingsAdapter.SectionPosition.SINGLE)
        seg(h, 0).performClick()
        assertEquals(listOf("hide"), taps)
    }

    @Test fun `the schema refuses fewer than 2 or more options than the row has segments`() {
        val o = { v: String -> SchemaPickerOption(v, v) }
        assertThrows(IllegalArgumentException::class.java) { SchemaItem.Choice("c", "l", "k", listOf(o("a"))) }
        assertThrows(IllegalArgumentException::class.java) { SchemaItem.Choice("c", "l", "k", listOf(o("a"), o("b"), o("c"), o("d"))) }
        assertEquals(ChoiceRowViewHolder.SEGMENT_IDS.size, SchemaItem.Choice.MAX_OPTIONS)
    }

    // The Kids page's own D-535 guard: a Choice row has a kid layout, so it never falls back to the family look.
    @Test fun `KIDS_CARD draws a Choice row in its own layout, not the family one`() {
        val c = SchemaItem.Choice("c", "l", "k", listOf(SchemaPickerOption("a", "A"), SchemaPickerOption("b", "B")))
        val schema = SettingsPageSchema(id = "p", title = "t", sections = listOf(SettingsSection(items = listOf(c))))
        assertTrue(SettingsAppearanceLayouts.unstyledRows(SettingsAppearance.KIDS_CARD, schema).isEmpty())
        assertFalse(SettingsAppearanceLayouts.row(SettingsAppearance.KIDS_CARD, SettingsRowKind.CHOICE) == R.layout.item_settings_choice)
    }
}
