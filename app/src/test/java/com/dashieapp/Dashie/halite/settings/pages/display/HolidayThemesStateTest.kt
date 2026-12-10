package com.dashieapp.Dashie.halite.settings.pages.display

import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schemas.DisplayPageSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Display → Holiday themes (A, John 11-16). 🔴 The first leg is the CONTRACT: it parses the web repo's committed
 * `js/ui/themes/holiday-theme-bridge.fixture.json` — the JS bridge's REAL state() output — not a sample written here,
 * so a shape change on either side reds. Not found (no web checkout beside this one) = SKIPPED via Assume, never a
 * silent pass. Point it at a checkout with DASHIE_STAGING_ROOT.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HolidayThemesStateTest {

    private fun fixture(): String? {
        val rel = "js/ui/themes/holiday-theme-bridge.fixture.json"
        val roots = listOfNotNull(System.getenv("DASHIE_STAGING_ROOT"), "../../dashieapp_staging", "../../../projects/dashieapp_staging",
            System.getProperty("user.home") + "/projects/dashieapp_staging", System.getProperty("user.home") + "/projects/worktrees/a-holiday")
        return roots.map { File(it, rel) }.firstOrNull { it.exists() }?.readText()
    }

    private fun view(): HolidayThemesView {
        val json = fixture()
        assumeTrue("SKIPPED: no web checkout with the holiday-theme-bridge fixture (set DASHIE_STAGING_ROOT)", json != null)
        return assertNotNull(HolidayThemesView.parse(json!!)).let { HolidayThemesView.parse(json)!! }
    }

    @Test fun `CONTRACT - the JS bridge's real state parses, every field the screen reads`() {
        val v = view()
        assertEquals(listOf(true, "US", "United States"), listOf(v.enabled, v.country, v.countryName))
        assertEquals(11, v.holidays.size)
        val xmas = v.holidays.first { it.id == "christmas" }
        assertEquals(listOf("Dec 1", "Dec 26", "12-01", "12-26"), listOf(xmas.start, xmas.end, xmas.startMmDd, xmas.endMmDd))
        assertTrue(xmas.themeReady && xmas.on && !xmas.edited)
        assertEquals(false, v.holidays.first { it.id == "easter" }.themeReady)
        val late = v.overlaps.first { it.a == "hanukkah" && it.b == "newyear" }
        assertEquals(listOf("hanukkah", "hanukkah", "New Year's"), listOf(late.winner, late.defaultWinner, late.keptFor))
        assertEquals(listOf("Dec 31"), late.mainDaysKept)
        val chosen = v.overlaps.first { it.a == "christmas" && it.b == "hanukkah" }
        assertEquals(listOf("christmas", "hanukkah"), listOf(chosen.winner, chosen.defaultWinner))   // the household's answer vs ours
    }

    @Test fun `a state that does not parse is null with a DROP, not a crash`() {
        assertNull(HolidayThemesView.parse("not json"))
        assertNull(HolidayThemesView.parse("{\"holidays\":[{\"name\":\"no id\"}]}"))
    }

    @Test fun `the page rows come from the state - Overlaps then Holidays, each tappable, the master switch on top`() {
        val v = view()
        val field = HolidayThemesState::class.java.getDeclaredField("view").apply { isAccessible = true }
        field.set(HolidayThemesState, v)
        val schema = HolidayThemesPage.schema()
        val items = schema.sections.flatMap { it.items }
        assertEquals(HolidayThemesPage.KEY_ENABLED, (items.first() as SchemaItem.Toggle).settingKey)
        assertEquals("United States · from Location", (items[1] as SchemaItem.Info).staticValue)
        assertEquals(listOf("Overlaps", "Holidays"), schema.sections.mapNotNull { it.header })
        val overlap = items.filterIsInstance<SchemaItem.Navigation>().first { it.id == "holiday_overlap_hanukkah_newyear" }
        assertEquals("Hanukkah", overlap.displayValue)
        val easter = items.filterIsInstance<SchemaItem.Navigation>().first { it.id == "holiday_easter" }
        assertTrue(easter.sublabel!!.contains("theme coming soon"))
        field.set(HolidayThemesState, null)
        assertEquals("holiday_loading", HolidayThemesPage.schema().sections.single().items.single().id)
    }

    // The row moved off Display into Theme -> Automatic in 41fe7bf63 (John 11-18); its placement there is pinned by
    // ThemeScreenLayoutTest. This leg used to pin "Display, right under Theme" and went stale at that commit.
    @Test fun `the row lives on the Theme screen now - Display no longer carries a second copy`() {
        val items = DisplayPageSchema.create().sections.flatMap { it.items }
        assertTrue("theme row missing from Display", items.any { it.id == "theme" })
        assertTrue("Display still carries holiday_themes", items.none { it.id == "holiday_themes" })
    }

    @Test fun `the row opens Holiday themes, for a signed-in dashboard only`() {
        val row = HolidayThemesPage.displayRow()
        assertEquals(listOf("holiday_themes", HolidayThemesPage.ROUTE), listOf(row.id, row.navigateTo))
        assertEquals(Condition.IsTrue("account.isLinked"), row.visibleWhen)
    }
}
