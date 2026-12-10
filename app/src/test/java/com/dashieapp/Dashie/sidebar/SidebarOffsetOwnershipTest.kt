package com.dashieapp.Dashie.sidebar

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 157 — the Kotlin half of the unowned-sidebar marker. Its JS twin is
 * `js/core/native-sidebar-layout.test.js`.
 *
 * The field incident: a Fire TV drew the native sidebar over a dashboard that nothing had inset,
 * and **neither language logged anything** — this side returns before its `Log.i` when the margin
 * is already correct (and the failing state is a stable 0), while JS logged at `debug`.
 *
 * **Rule 9 — each leg shown RED by mutation before being trusted (recorded in A-status s184):**
 *  · drop the `!sidebarOccupiesSpace` guard ⇒ `aHiddenSidebarIsNotADrop` fails — the marker would
 *    fire on every device with the sidebar switched off, which is how a marker gets ignored.
 *  · drop the `targetMargin != 0` guard      ⇒ `whenThisSideReservedTheSpaceThereIsNoDrop` fails.
 *  · drop the `!jsLayoutOwnsOffset` guard    ⇒ `notDeferringIsADifferentBugAndSaysSo` fails — it
 *    would claim "deferring to the JS canvas" about a state where this side was NOT deferring,
 *    i.e. print a confident false explanation, which is worse than silence.
 */
class SidebarOffsetOwnershipTest {

    private fun drop(
        occupies: Boolean = true,
        margin: Int = 0,
        jsOwns: Boolean = true,
        pinned: Boolean = true,
        enabled: Boolean = true,
        locked: Boolean = false,
        gated: Boolean = false
    ) = SidebarOffsetOwnership.unownedOffsetDrop(occupies, margin, jsOwns, pinned, enabled, locked, gated)

    // ── the state that shipped ───────────────────────────────────────
    @Test
    fun theFieldStateIsReportedAndNamesItsInputs() {
        val msg = drop()
        assertNotNull("the row-157 state must produce a marker", msg)
        assertTrue(msg!!.startsWith("DROP:"))
        assertTrue("must name the pin input", msg.contains("pinned=true"))
        assertTrue("must point at the other half", msg.contains("NativeSidebarLayout"))
    }

    // ── the three guards, each a separate way to become noise or a lie ──
    @Test
    fun aHiddenSidebarIsNotADrop() {
        // Not occupying space (hidden, or an unpinned overlay) — a zero margin is CORRECT.
        // Without this guard the marker fires on every device that has the sidebar off.
        assertNull(drop(occupies = false))
    }

    @Test
    fun whenThisSideReservedTheSpaceThereIsNoDrop() {
        assertNull(drop(margin = 138))
    }

    @Test
    fun notDeferringIsADifferentBugAndSaysSo() {
        // Occupying space and reserved nothing, but NOT deferring to JS. Something is wrong, but
        // it is not the handoff gap — claiming "deferring to the JS canvas" would be a confident
        // false explanation, which sends the next reader to the wrong half of the system.
        assertNull(drop(jsOwns = false))
    }

    // ── the dedupe key must actually discriminate ───────────────────
    @Test
    fun theStateKeyChangesWhenAnyInputChanges() {
        val base = SidebarOffsetOwnership.stateKey(true, true, false, false)
        assertTrue(base != SidebarOffsetOwnership.stateKey(false, true, false, false))
        assertTrue(base != SidebarOffsetOwnership.stateKey(true, false, false, false))
        assertTrue(base != SidebarOffsetOwnership.stateKey(true, true, true, false))
        assertTrue(base != SidebarOffsetOwnership.stateKey(true, true, false, true))
        // and is stable for the same inputs, or the dedupe would spam
        assertTrue(base == SidebarOffsetOwnership.stateKey(true, true, false, false))
    }
}
