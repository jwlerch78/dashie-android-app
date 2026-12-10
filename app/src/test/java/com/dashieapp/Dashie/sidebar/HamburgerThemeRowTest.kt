package com.dashieapp.Dashie.sidebar

import com.dashieapp.Dashie.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The hamburger submenu's **Theme** row (John, 2026-10-18: *"it needs to be accessible from the submenu
 * from the hamburger menu"*; which theme surface, asked and answered: *"The game-day holiday chooser"*).
 *
 * ⚠️ **WHAT A GREEN HERE DOES NOT PROVE.** These legs are structural: the row exists, the action exists,
 * the action maps to the row, and a kid cannot reach it. They say **nothing** about what a tap does —
 * [ThemeRowOpener]'s chooser-vs-Settings branch needs the bridge and a popout manager, so it is proved on
 * a device by its `THEMEROW:` markers, not here. And they say nothing about DISCOVERABILITY, which was the
 * entire request: that is John looking at the panel and saying it is where he would look.
 */
class HamburgerThemeRowTest {

    private fun hasId(name: String) = idValue(name) != null

    /**
     * The id's VALUE by name, or null when no such row exists.
     *
     * 🔴 WHY REFLECTION AND NOT `R.id.popoutItemTheme`: my first version of the mapping leg below wrote
     * the constant directly, and the mutation that matters most - someone deletes the row - then made this
     * FILE fail to compile instead of making its legs red. A compile error is not the same signal: no test
     * runs, so the leg that claims "the row exists" is never observed failing, and the result file can
     * still read 0 failures from the previous run. That is the inert injection `a75e5043` recorded, hit
     * again here by me. Resolving by name keeps every leg in this file runnable with the row absent, which
     * is the only way its absence can be MEASURED rather than inferred from a build log.
     */
    private fun idValue(name: String): Int? =
        R.id::class.java.fields.firstOrNull { it.name == name }?.getInt(null)

    @Test fun `the Theme row exists in the hamburger layout`() {
        assertTrue("popoutItemTheme must exist in popout_hamburger.xml", hasId("popoutItemTheme"))
    }

    @Test fun `CONTROL - the id lookup can fail`() {
        // Without this, a reflection lookup that silently found nothing for every name would make the leg
        // above pass on an empty R.id. Same control the removal test used, for the same reason.
        assertFalse("a name that does not exist must not resolve", hasId("popoutItemNoSuchRowXyz"))
        assertTrue("and a row that does exist must", hasId("popoutItemControlCenter"))
    }

    @Test fun `THEME is a hamburger action`() {
        assertTrue("HamburgerAction.THEME must exist - the row has nothing to dispatch without it",
            HamburgerPopout.HamburgerAction.values().any { it.name == "THEME" })
    }

    @Test fun `the action owns the row, so the kid filter can find it`() {
        // 🔑 This is the leg that matters most, and it is not about theming at all. applyKidRestrictions
        // DERIVES the ids it hides from BLOCKED_ACTIONS through this map. An action that is blocked but has
        // no row entry is hidden nowhere: the row stays on screen and the tap is refused - a dead control,
        // which HamburgerPopout's own KDoc exists about.
        val rows = HamburgerPopout.ROW_IDS_BY_ACTION[HamburgerPopout.HamburgerAction.THEME]
        val themeRow = idValue("popoutItemTheme")
        assertEquals("THEME must map to exactly its one row (popoutItemTheme=$themeRow)",
            listOf(themeRow), rows)
    }

    @Test fun `a kid profile cannot reach the theme row`() {
        // Mutation: drop THEME from BLOCKED_ACTIONS -> this goes red.
        assertTrue("THEME must be blocked for a kid profile: it leads to PIN-gated Settings",
            HamburgerPopout.HamburgerAction.THEME in KidTabletGate.BLOCKED_ACTIONS)
        assertFalse("and the gate must refuse the action, not only hide the row",
            KidTabletGate.allowsAction(HamburgerPopout.HamburgerAction.THEME, isKid = true))
        assertFalse("including on a kid-tablet DASHBOARD, where CONTROL_CENTER is the only exception",
            KidTabletGate.allowsAction(
                HamburgerPopout.HamburgerAction.THEME, isKid = true, isKidTabletDevice = true))
    }

    @Test fun `CONTROL - a grown-up profile CAN reach it`() {
        // Without this, blocking everything would satisfy the leg above.
        assertTrue(KidTabletGate.allowsAction(HamburgerPopout.HamburgerAction.THEME, isKid = false))
    }
}
