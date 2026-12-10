package com.dashieapp.Dashie.halite.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.junit.Before
import org.junit.runner.RunWith

/**
 * The two role/auth markers (standing rule 2 — no silent drops), and the fact that they are
 * markers and NOT guards.
 *
 * ── Rule 9, the injections these were written against ───────────────────────────────────────
 *  · deleting the `lastUiMode == UI_MODE_OFF` warn in `setRole` reds
 *    `aRoleAssertedWhileSignedOutIsLoud`;
 *  · deleting the sign-out warn in `noteUiMode` reds `signingOutWhileHoldingARoleIsLoud`;
 *  · making either warn unconditional reds `anOrdinarySignedInRoleChangeIsQuiet` — which is the
 *    leg that matters most, because a marker that fires on the ordinary path is noise and gets
 *    filtered out, and then it is not a marker at all.
 *
 * ⚠️ **AMENDED 2026-09-05, and the amendment is the interesting part.** This file first shipped
 * with a leg called `behaviourIsUnchanged`, pinning that the unit was log lines and nothing else,
 * and saying that if it ever reddened someone had turned a marker into a gate. O then ruled the
 * belt (row 173) — so it reddened, deliberately, by O's word and not by accident. It is renamed
 * `theOnlyBehaviourChangeIsTheSignOutBelt` and now pins the NEW boundary: a role asserted while
 * signed out is still HELD, and the ONLY thing that invalidates a role is the sign-out transition
 * itself. Everything else about this class is still observation.
 *
 * 📌 Recorded rather than silently rewritten because a test whose claim you edit to match your
 * new code is worth nothing — the edit has to be as loud as the change that forced it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShellRoleAuthMarkerTest {

    @Before
    fun setUp() {
        ShadowLog.clear()
        ShadowLog.stream = null
    }

    private fun markerLines(): List<String> =
        ShadowLog.getLogs()
            .filter { it.msg != null && it.msg.contains(ShellRoleGate.MARKER) }
            .map { it.msg }

    @Test
    fun aRoleAssertedWhileSignedOutIsLoud() {
        val gate = ShellRoleGate()
        gate.noteUiMode("off")
        gate.setRole(ShellRoleGate.Role.KID)

        val lines = markerLines()
        assertEquals("exactly one marker line", 1, lines.size)
        // The line has to name BOTH the role and the auth state — a marker that says only
        // "something happened" costs the next reader the session it was meant to save.
        assertTrue(lines[0], lines[0].contains("KID"))
        assertTrue(lines[0], lines[0].contains("SIGNED OUT"))
    }

    @Test
    fun signingOutWhileHoldingARoleIsLoud() {
        // Row 173's shape: a kid role is live, then the user signs out. The line names the role
        // that was invalidated — so a log read says WHICH role the ended session carried, which
        // is the evidence O spent a live device session getting.
        // ⚠️ Asserts INVALIDATING, not RETAINED: it said RETAINED until the belt landed, and a
        // marker describing behaviour the code no longer has is worse than no marker.
        val gate = ShellRoleGate()
        gate.noteUiMode("full")
        gate.setRole(ShellRoleGate.Role.KID)
        assertTrue("no marker yet — this is the ordinary path", markerLines().isEmpty())

        gate.noteUiMode("off")

        val lines = markerLines()
        assertEquals(1, lines.size)
        assertTrue(lines[0], lines[0].contains("KID"))
        assertTrue(lines[0], lines[0].contains("INVALIDATING"))
    }

    @Test
    fun anOrdinarySignedInRoleChangeIsQuiet() {
        // A parent handing the tablet to a child and back, on a signed-in device: the exact
        // sequence the feature exists for. Zero markers, or the two above are worthless.
        val gate = ShellRoleGate()
        gate.noteUiMode("full")
        gate.setRole(ShellRoleGate.Role.OWNER)
        gate.setRole(ShellRoleGate.Role.KID)
        gate.setRole(ShellRoleGate.Role.PARENT)
        gate.noteUiMode("kiosk")
        gate.noteUiMode("full")

        assertTrue(markerLines().toString(), markerLines().isEmpty())
    }

    @Test
    fun signingOutWithNoRoleHeldIsQuiet() {
        // The common case by far — every signed-out device that never reported a role.
        val gate = ShellRoleGate()
        gate.noteUiMode("full")
        gate.noteUiMode("off")
        assertTrue(markerLines().isEmpty())
    }

    @Test
    fun anUnreportedUiModeNeverFiresEither() {
        // No evidence is not evidence: a build whose shell never calls setUiMode (old webapp,
        // third-party HTML) must not start emitting warnings about it.
        val gate = ShellRoleGate()
        gate.setRole(ShellRoleGate.Role.KID)
        assertTrue(markerLines().isEmpty())
    }

    @Test
    fun theOnlyBehaviourChangeIsTheSignOutBelt() {
        // Everything except the sign-out TRANSITION is still observation. In particular a role
        // asserted while already signed out is HELD, not refused: the web owns this value, and
        // refusing a push would make Kotlin a second opinion about who is acting.
        val gate = ShellRoleGate()
        gate.noteUiMode("off")
        gate.setRole(ShellRoleGate.Role.KID)
        assertTrue("a role asserted while signed out is still HELD, not refused", gate.isKid())
        assertEquals(ShellRoleGate.Role.KID, gate.getRole())

        gate.noteUiMode("full")
        assertTrue("and moving back to a signed-in mode changes nothing by itself", gate.isKid())

        gate.setRole(ShellRoleGate.Role.OWNER)
        assertFalse(gate.isKid())
    }

    @Test
    fun theUiModeStringIsCaseInsensitiveAndUnknownModesAreNotSignedOut() {
        // parseMode elsewhere maps anything unrecognised to OFF; this class must NOT, or a
        // third-party page that reports something odd would look like a sign-out.
        val gate = ShellRoleGate()
        gate.setRole(ShellRoleGate.Role.KID)
        gate.noteUiMode("OFF")
        assertEquals("uppercase OFF is still a sign-out", 1, markerLines().size)

        ShadowLog.clear()
        val other = ShellRoleGate()
        other.setRole(ShellRoleGate.Role.KID)
        other.noteUiMode("something-else")
        assertTrue("an unrecognised mode is not a sign-out claim", markerLines().isEmpty())
    }

    // ── The BELT (row 173, O's word after Y's device read) ──────────────────────────────────
    //
    // Y measured the mechanism: `setShellRole` has ONE caller — the mobile-dashboard renderer's
    // constructor — so a process that boots signed in as a kid-shell user pushes "kid", and a
    // switch to another account on a shell that never constructs that renderer pushes NOTHING.
    // Kotlin kept exactly what it was told, which is the documented contract and is why the
    // native half is not at fault. The web fix (push on every shell construction + an explicit
    // reset) is Y's and is the real fix.
    //
    // This is the belt, and its framing is deliberately narrow: SIGN-OUT INVALIDATES ANY ROLE WE
    // WERE TOLD. It does not detect the re-push, it does not make the gate authoritative, and it
    // must not be described as fixing the leak — a role re-asserted after a new sign-in is
    // indistinguishable from a legitimate one, and only the web can tell them apart.

    @Test
    fun signingOutInvalidatesTheRoleWeWereTold() {
        val gate = ShellRoleGate()
        gate.noteUiMode("full")
        gate.setRole(ShellRoleGate.Role.KID)
        assertTrue(gate.isKid())

        gate.noteUiMode("off")

        assertEquals("sign-out invalidates the role", ShellRoleGate.Role.UNKNOWN, gate.getRole())
        assertFalse("and UNKNOWN reads as not-a-kid everywhere", gate.isKid())
    }

    @Test
    fun theResetFiresTheListenerSoNativeMenusReRender() {
        // Without this the menu keeps rendering restricted until the next role push — i.e. the
        // belt would fix the state and not the surface, which is the component/outcome trap.
        val gate = ShellRoleGate()
        val seen = mutableListOf<ShellRoleGate.Role>()
        gate.onRoleChanged = { seen.add(it) }
        gate.noteUiMode("full")
        gate.setRole(ShellRoleGate.Role.KID)
        gate.noteUiMode("off")

        assertEquals(listOf(ShellRoleGate.Role.KID, ShellRoleGate.Role.UNKNOWN), seen)
    }

    @Test
    fun theResetIsTOWARDSTheUnrestrictedDirection() {
        // The fail direction has to stay the one the header documents: an uncertain state is
        // never KID. A belt that reset to anything else would be a native opinion about who is
        // acting, which is the thing this class exists NOT to have.
        val gate = ShellRoleGate()
        gate.noteUiMode("full")
        for (role in listOf(ShellRoleGate.Role.OWNER, ShellRoleGate.Role.PARENT,
                            ShellRoleGate.Role.FAMILY_MEMBER, ShellRoleGate.Role.KID)) {
            gate.setRole(role)
            gate.noteUiMode("off")
            assertEquals(ShellRoleGate.Role.UNKNOWN, gate.getRole())
            gate.noteUiMode("full")
        }
    }

    @Test
    fun kioskIsNotASignOutAndDoesNotResetTheRole() {
        // KIOSK is an HA-only dashboard, not the login screen. Resetting there would drop the
        // role on a mode change the user makes deliberately, and the next push may be far away.
        val gate = ShellRoleGate()
        gate.noteUiMode("full")
        gate.setRole(ShellRoleGate.Role.KID)
        gate.noteUiMode("kiosk")
        assertTrue("kiosk must not invalidate the role", gate.isKid())
    }
}
