package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G2 — Settings → Display → Theme shows "Event themes" only to alpha accounts (release gate, O -3d 2026-09-14).
 *
 * The defect: `themeSubScreen()` rendered [EventThemeSection.themeSection] for every account, so a store user
 * saw a Sports control whose write goes through a web bridge that prod does not have.
 */
class DisplayThemeEventGateTest {

    private fun themeItemIds(schema: SettingsPageSchema): List<String> =
        schema.subScreens.getValue("display-theme").sections.flatMap { it.items }.map { it.id }

    @Test fun `CONTROL - the Theme picker is on the sub-screen for everyone`() {
        assertTrue(themeItemIds(DisplayPageSchema.create(showEventTheme = false)).contains("theme_family_picker"))
        assertTrue(themeItemIds(DisplayPageSchema.create(showEventTheme = true)).contains("theme_family_picker"))
    }

    @Test fun `🔴 non-alpha - Theme has no Event themes row`() {
        assertFalse(themeItemIds(DisplayPageSchema.create(showEventTheme = false)).contains(EventThemeSection.ROW_EVENT_THEME))
    }

    @Test fun `🔴 default - a caller that passes nothing gets no Event themes row (unknown ⇒ hidden)`() {
        assertFalse(themeItemIds(DisplayPageSchema.create()).contains(EventThemeSection.ROW_EVENT_THEME))
    }

    @Test fun `alpha - Theme carries the Event themes row`() {
        assertTrue(themeItemIds(DisplayPageSchema.create(showEventTheme = true)).contains(EventThemeSection.ROW_EVENT_THEME))
    }

    @Test fun `the Sports page keeps its own Event themes row - that page is gated at its door`() {
        val ids = SportsPageSchema.create().sections.flatMap { it.items }.map { it.id }
        assertTrue(ids.contains(EventThemeSection.ROW_EVENT_THEME))
    }
}
