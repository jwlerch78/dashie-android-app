package com.dashieapp.Dashie.halite.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The wire contract for the kid-tablet role push, and the two directions it must not
 * get wrong.
 *
 * Rule 9 — shown RED by mutation before being trusted (recorded in A-status s183):
 *  · `else -> Role.UNKNOWN` changed to `else -> Role.KID` ⇒ `garbageRoleIsNotKid` fails.
 *    This is the direction that would empty every adult's native menu on any webapp
 *    that reports a role this build has not heard of. ⚠️ `unknownRoleIsNotKid` does NOT
 *    fail under this mutation and is not protection against it — it asserts the initial
 *    state and never calls parseRole. Written down because a mutation list that claims
 *    more coverage than it has is the same defect as a test that cannot fail.
 *  · `isKid()` changed to `role != Role.UNKNOWN` ⇒ `parentIsNotKid` and `ownerIsNotKid`
 *    fail — a parent profile on a kid tablet losing the parent menu is what strands the
 *    escape hatch, so it gets its own assertion rather than riding on the enum test.
 *  · the `if (role == newRole) return` early-out deleted ⇒ `repeatedSameRoleDoesNotNotify`
 *    fails (menus would re-render on every no-op push).
 *
 * The strings are a cross-boundary contract with menu-items.js; `family-member` is
 * hyphenated there and a `family_member` here would parse to UNKNOWN silently but for
 * the DROP log, which is why the exact spelling is asserted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShellRoleGateTest {

    @Test
    fun parsesEveryRoleTheWebShellCanSend() {
        assertEquals(ShellRoleGate.Role.OWNER, ShellRoleGate.parseRole("owner"))
        assertEquals(ShellRoleGate.Role.PARENT, ShellRoleGate.parseRole("parent"))
        assertEquals(ShellRoleGate.Role.FAMILY_MEMBER, ShellRoleGate.parseRole("family-member"))
        assertEquals(ShellRoleGate.Role.KID, ShellRoleGate.parseRole("kid"))
    }

    /** An old webapp never calls setShellRole at all. */
    @Test
    fun unknownRoleIsNotKid() {
        val gate = ShellRoleGate()
        assertEquals(ShellRoleGate.Role.UNKNOWN, gate.getRole())
        assertFalse(gate.isKid())
    }

    /** A role string from a newer webapp this build has not heard of. */
    @Test
    fun garbageRoleIsNotKid() {
        val gate = ShellRoleGate()
        gate.setRole(ShellRoleGate.parseRole("family_member"))
        assertFalse(gate.isKid())
        gate.setRole(ShellRoleGate.parseRole(""))
        assertFalse(gate.isKid())
    }

    /** The escape hatch: a parent profile on a kid tablet keeps the parent menu. */
    @Test
    fun parentIsNotKid() {
        val gate = ShellRoleGate()
        gate.setRole(ShellRoleGate.parseRole("parent"))
        assertFalse(gate.isKid())
    }

    @Test
    fun ownerIsNotKid() {
        val gate = ShellRoleGate()
        gate.setRole(ShellRoleGate.parseRole("owner"))
        assertFalse(gate.isKid())
    }

    @Test
    fun kidIsKid() {
        val gate = ShellRoleGate()
        gate.setRole(ShellRoleGate.parseRole("kid"))
        assertTrue(gate.isKid())
    }

    /** Switching back to a grown-up must clear it — this is the profile switcher. */
    @Test
    fun switchingBackToAParentClearsKid() {
        val gate = ShellRoleGate()
        gate.setRole(ShellRoleGate.Role.KID)
        gate.setRole(ShellRoleGate.Role.PARENT)
        assertFalse(gate.isKid())
    }

    @Test
    fun repeatedSameRoleDoesNotNotify() {
        val gate = ShellRoleGate()
        var notifications = 0
        gate.onRoleChanged = { notifications++ }
        gate.setRole(ShellRoleGate.Role.KID)
        gate.setRole(ShellRoleGate.Role.KID)
        gate.setRole(ShellRoleGate.Role.KID)
        assertEquals(1, notifications)
    }

    @Test
    fun everyTransitionNotifies() {
        val gate = ShellRoleGate()
        val seen = mutableListOf<ShellRoleGate.Role>()
        gate.onRoleChanged = { seen.add(it) }
        gate.setRole(ShellRoleGate.Role.KID)
        gate.setRole(ShellRoleGate.Role.PARENT)
        gate.setRole(ShellRoleGate.Role.KID)
        assertEquals(
            listOf(
                ShellRoleGate.Role.KID,
                ShellRoleGate.Role.PARENT,
                ShellRoleGate.Role.KID
            ),
            seen
        )
    }
}
