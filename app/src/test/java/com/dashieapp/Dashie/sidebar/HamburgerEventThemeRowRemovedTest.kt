package com.dashieapp.Dashie.sidebar

import com.dashieapp.Dashie.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pre-vc233 **Event Theme** row is still gone — and since 2026-10-18 there is a **Theme** row in its
 * place that is not the same thing. Both halves are asserted here on purpose.
 *
 * ## 🔴 Why this file was rewritten rather than left passing (trap 328)
 * It used to assert only the absences: no `popoutItemEventTheme`, no `HamburgerAction.EVENT_THEME`. Those
 * are still true, so **every leg would have stayed green** when the Theme row landed — while the sentence
 * the file was written to defend (contract row 132: *"the header banner is the only native route to the
 * chooser"*) had become **false**. A test that passes on a technicality while its claim has quietly expired
 * is worse than a red one: a red gets investigated, and a green gets read as endorsement. The next person
 * asking "does the September decision still hold?" runs this suite, sees green, and stops.
 *
 * ## What is actually true now
 *  · **September's decision stands:** the row that carried a ONE-TAP toggle (`EventThemeState.rowTap` /
 *    `RowTap` / `rowLabel`, all since deleted) is gone and is NOT being rebuilt.
 *  · **John asked for the chooser to be reachable from the submenu again** (2026-10-18, *"The game-day
 *    holiday chooser"*), so a `Theme` row opens it — and falls through to Settings → Display → Theme on a
 *    non-alpha account, because the chooser is alpha-gated and a refusing row is a dead control.
 *  · ⇒ **the hamburger is a native route to the chooser again**, which row 132 must no longer deny. The
 *    header banner remains the other route and is unchanged.
 *
 * Asserted by NAME through reflection, not `R.id.…`, so this file compiles whichever rows exist and each
 * absence can be shown red by putting the thing back.
 */
class HamburgerEventThemeRowRemovedTest {

    private fun hasId(name: String) = R.id::class.java.fields.any { it.name == name }

    @Test fun `CONTROL - the id lookup finds a row that exists`() {
        assertTrue("popoutItemControlCenter must resolve, or every absence below means nothing",
            hasId("popoutItemControlCenter"))
    }

    @Test fun `🔴 the hamburger layout has no Event Theme row or divider`() {
        assertFalse("the Event Theme row must be gone from popout_hamburger.xml", hasId("popoutItemEventTheme"))
        assertFalse("its divider must be gone too", hasId("popoutEventThemeDivider"))
    }

    @Test fun `🔴 no hamburger action is Event Theme`() {
        assertFalse("HamburgerAction.EVENT_THEME must be gone - the one-tap toggle it dispatched no longer exists",
            HamburgerPopout.HamburgerAction.values().any { it.name == "EVENT_THEME" })
    }

    @Test fun `🔴 and the row that replaced it is the THEME row, not a restored EVENT_THEME row`() {
        // The half that keeps the green honest. Without it this file would report "the September decision
        // holds" while saying nothing about the entry point that has since been added beside it.
        // Mutation: delete the Theme row -> red here, and the file goes back to defending a claim nobody
        // has checked. Full coverage of the new row is in HamburgerThemeRowTest.
        assertTrue("popoutItemTheme must exist: the chooser is reachable from the submenu again (John 10-18)",
            hasId("popoutItemTheme"))
        assertTrue("and it dispatches THEME",
            HamburgerPopout.HamburgerAction.values().any { it.name == "THEME" })
    }

    @Test fun `🔴 the one-tap toggle is NOT rebuilt - the row-tap model stays deleted`() {
        // Measured 2026-10-18 before the Theme row was built: rowTap/RowTap/rowLabel = 0 occurrences in
        // EventThemeState.kt, against a control of 15 for a pattern that is there. Rebuilding them would
        // mean re-deriving John's 2026-09-13 product calls from a diff, which is why O refused that arm.
        // This leg is what makes "we declined to rebuild it" a fact the suite holds rather than a note in
        // a commit message: if someone adds it back, they have to come here and say so deliberately.
        val members = EventThemeState::class.java.methods.map { it.name } +
            EventThemeState::class.java.declaredFields.map { it.name }
        assertFalse("EventThemeState must have no rowTap/rowLabel surface: $members",
            members.any { it.contains("rowTap", ignoreCase = true) || it.contains("rowLabel", ignoreCase = true) })
        assertTrue("CONTROL: EventThemeState really was loaded and does expose its choices",
            members.any { it.contains("choices", ignoreCase = true) })
    }
}
