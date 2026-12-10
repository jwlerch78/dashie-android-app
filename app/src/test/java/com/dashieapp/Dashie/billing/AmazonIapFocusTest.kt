package com.dashieapp.Dashie.billing

import com.dashieapp.Dashie.billing.AmazonIapFocus.Controls
import com.dashieapp.Dashie.billing.AmazonIapFocus.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The refusal path is the reason this exists: both terms go disabled while one of them is
 * focused. See AmazonIapFocus's header. Injections are recorded in the commit message.
 */
class AmazonIapFocusTest {

    private fun controls(
        monthly: Boolean = true, annual: Boolean = true,
        restore: Boolean = true, cancel: Boolean = true,
    ) = Controls(monthly, annual, restore, cancel)

    // ── the bug this closes ──────────────────────────────────────────────────

    @Test
    fun `refusal disables both terms while a term is focused - focus is rescued`() {
        // Amendment ①a returns Refused, and it is reviewer-reachable.
        val after = controls(monthly = false, annual = false)
        assertEquals(Target.RESTORE, AmazonIapFocus.rescue(after, focused = Target.MONTHLY))
    }

    @Test
    fun `focus is never left on a disabled control`() {
        val after = controls(monthly = false, annual = false)
        for (was in listOf(Target.MONTHLY, Target.ANNUAL)) {
            val got = AmazonIapFocus.rescue(after, focused = was)
            assertNotEquals("focus stayed on a disabled control from $was", was, got)
        }
    }

    @Test
    fun `focus is never left nowhere while any control is usable`() {
        val after = controls(monthly = false, annual = false)
        assertNotEquals(Target.NONE, AmazonIapFocus.rescue(after, focused = Target.MONTHLY))
    }

    // ── do not yank focus from a user who is using it ────────────────────────

    @Test
    fun `a still-enabled focused control keeps focus`() {
        assertEquals(Target.ANNUAL, AmazonIapFocus.rescue(controls(), focused = Target.ANNUAL))
        assertEquals(Target.RESTORE, AmazonIapFocus.rescue(controls(), focused = Target.RESTORE))
        assertEquals(Target.CANCEL, AmazonIapFocus.rescue(controls(), focused = Target.CANCEL))
    }

    @Test
    fun `disabling the OTHER term does not move focus`() {
        // Independent term enablement must not disturb a buyer mid-choice.
        val after = controls(annual = false)
        assertEquals(Target.MONTHLY, AmazonIapFocus.rescue(after, focused = Target.MONTHLY))
    }

    // ── preference order ─────────────────────────────────────────────────────

    @Test
    fun `nothing focused yet - a buyable term wins over cancel`() {
        assertEquals(Target.MONTHLY, AmazonIapFocus.rescue(controls(), focused = null))
    }

    @Test
    fun `monthly unavailable in this marketplace - annual takes focus, not restore`() {
        assertEquals(Target.ANNUAL, AmazonIapFocus.rescue(controls(monthly = false), focused = null))
    }

    @Test
    fun `no term is buyable - restore is preferred over cancel`() {
        val c = controls(monthly = false, annual = false)
        assertEquals(Target.RESTORE, AmazonIapFocus.rescue(c, focused = null))
    }

    // ── the floor ────────────────────────────────────────────────────────────

    @Test
    fun `cancel is the floor when nothing else can take focus`() {
        val c = controls(monthly = false, annual = false, restore = false)
        assertEquals(Target.CANCEL, AmazonIapFocus.rescue(c, focused = Target.MONTHLY))
    }

    @Test
    fun `NONE is unreachable while cancel is enabled - which it always is in the dialog`() {
        // Pins the claim AmazonIapFocus's KDoc makes, rather than leaving it as prose.
        val everythingElseDead = controls(monthly = false, annual = false, restore = false)
        for (was in listOf(Target.MONTHLY, Target.ANNUAL, Target.RESTORE, Target.CANCEL, Target.NONE, null)) {
            assertNotEquals(
                "NONE returned while cancel was enabled (focused=$was)",
                Target.NONE, AmazonIapFocus.rescue(everythingElseDead, focused = was),
            )
        }
    }

    @Test
    fun `NONE only when genuinely nothing can take focus`() {
        val allDead = controls(monthly = false, annual = false, restore = false, cancel = false)
        assertEquals(Target.NONE, AmazonIapFocus.rescue(allDead, focused = Target.MONTHLY))
    }

    @Test
    fun `a stale NONE as the focused value never survives`() {
        assertEquals(Target.MONTHLY, AmazonIapFocus.rescue(controls(), focused = Target.NONE))
    }
}
