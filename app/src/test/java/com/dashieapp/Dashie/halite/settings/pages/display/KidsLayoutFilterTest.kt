package com.dashieapp.Dashie.halite.settings.pages.display

import com.dashieapp.Dashie.BuildConfig
import com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate
import com.dashieapp.Dashie.halite.settings.DeviceModeView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * KS-BW-STRUCTURE-kids-webview-migration.md §1 (b): in Dashie Kids, "Change who uses this tablet" lists ONLY the kid rows,
 * by NAME, with the check on the selected kid. The view is the shape row 99 parses, so a wrong field misrenders silently;
 * these legs read names and the check mark, not counts.
 */
class KidsLayoutFilterTest {

    @After fun reset() = KidsSurfaceGate.resetForTest()

    private val kid1 = DeviceModeView.Kid("k-ava", "Ava")
    private val kid2 = DeviceModeView.Kid("k-ben", "Ben")
    private val kidTabletOnBen = DeviceModeView(
        eligible = true, deviceType = "tablet", mode = DeviceModeView.MODE_KID_TABLET, selection = kid2.id, kids = listOf(kid1, kid2)
    )

    private fun rows(view: DeviceModeView, kidsOnly: Boolean, current: String = "single_panel") =
        buildLayoutChoices(view, haEnabled = true, devFlavor = false, kidsOnly = kidsOnly)
            .map { it.rowLabel to isLayoutChoiceChecked(it, view, current) }

    @Test
    fun `Dashie Kids lists all kids plus each kid by name, no family layouts, check on kid 2`() {
        assertEquals(listOf("all kids" to false, "Ava" to false, "Ben" to true), rows(kidTabletOnBen, kidsOnly = true))
    }

    @Test
    fun `family app control keeps its layouts above the kid rows`() {
        assertEquals(
            listOf("Calendar, Photos, & Widgets", "Single Panel", "Kiosk mode (HA-only)", "all kids", "Ava", "Ben"),
            rows(kidTabletOnBen, kidsOnly = false).map { it.first }
        )
    }

    @Test
    fun `Dashie Kids with no JS answer is an EMPTY list, which the page logs as a DROP`() {
        assertEquals(emptyList<Pair<String, Boolean>>(), rows(DeviceModeView.UNAVAILABLE, kidsOnly = true))
        val src = File("src/main/java/com/dashieapp/Dashie/halite/settings/pages/display/LayoutModeDialog.kt").readText()
        assertTrue("an empty Kids Layout page must log a DROP", src.contains("DROP: KIDSAPP Layout has no kid rows"))
    }

    @Test
    fun `the gate is the build, and the page reads the gate`() {
        val kidsFlavor = BuildConfig.FLAVOR.startsWith("dashieKids")
        println("KIDS-LAYOUT: flavor=${BuildConfig.FLAVOR} expected kidsOnly=$kidsFlavor got=${KidsSurfaceGate.layoutKidRowsOnly()}")
        assertEquals(kidsFlavor, KidsSurfaceGate.layoutKidRowsOnly())
        val src = File("src/main/java/com/dashieapp/Dashie/halite/settings/pages/display/LayoutModeDialog.kt").readText()
        assertTrue("layoutChoices must pass KidsSurfaceGate.layoutKidRowsOnly() to buildLayoutChoices",
            Regex("""val kidsOnly = [\w.]*KidsSurfaceGate\.layoutKidRowsOnly\(\)""").containsMatchIn(src) &&
                Regex("""= buildLayoutChoices\(view,[\s\S]{0,200}?, kidsOnly\)""").containsMatchIn(src))
    }
}
