package com.dashieapp.Dashie.halite.voice

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The bench affordance that lets `TurnGuard` be EXERCISED rather than merely present.
 *
 * 📌 The irony is deliberate and worth keeping: this object exists because T scored layer 2
 * UNEXERCISED, so it would be absurd for the probe itself to ship unexercised. Every branch is
 * driven here, including the release refusal — which is unreachable from a unit test unless the
 * gate is injectable, and is why it is.
 *
 * 🔻 What these do NOT prove: that arming actually reproduces a straggler on a device. That is
 * T's acceptance leg (`DROP: stale STT` fires AND the transcript is still delivered) and it needs
 * a device. These pin the latch semantics only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SttTeardownProbeTest {

    // Drains with BOTH clearing paths, deliberately. The probe is an object (process-wide), so
    // isolation between these tests would otherwise depend on `disarm()` — the very thing one of
    // them injects a fault into. Found by that injection cascading into the next test.
    @After
    fun tearDown() {
        SttTeardownProbe.debugBuild = true
        SttTeardownProbe.disarm()
        SttTeardownProbe.consumeSkipCancel()
    }

    /**
     * 🔴 THE safety property. A forgotten arm must cost exactly ONE early close, never leave the
     * lane permanently defective — this reintroduces a defect that shipped and cost a user their
     * next command.
     *
     * Fault-injected: reading the flag without clearing it (`armed.get()`) passes the first
     * assertion and fails the second, which is the whole point of the pairing.
     */
    @Test
    fun `arming fires exactly once`() {
        SttTeardownProbe.arm()
        assertTrue("the armed close must skip its cancel", SttTeardownProbe.consumeSkipCancel())
        assertFalse("and every close after it must NOT", SttTeardownProbe.consumeSkipCancel())
        assertFalse(SttTeardownProbe.consumeSkipCancel())
    }

    /**
     * The default must be off, or an ordinary turn silently loses layer 1.
     *
     * Fault-injected: initialising the latch to true fails this immediately.
     */
    @Test
    fun `unarmed is the default and never skips`() {
        assertFalse(SttTeardownProbe.isArmed())
        assertFalse(SttTeardownProbe.consumeSkipCancel())
    }

    /**
     * 🔴 The release refusal — the branch that keeps a deliberately-reintroduced defect out of a
     * store artifact. Reachable only because [SttTeardownProbe.debugBuild] is injectable; with a
     * bare `BuildConfig.DEBUG` this branch could never be run, which is exactly the "unexercised
     * defense" failure this whole object exists to fix.
     *
     * Fault-injected: dropping the guard from `arm()` makes it return true here and fail.
     */
    @Test
    fun `refuses to arm on a non-debug build`() {
        SttTeardownProbe.debugBuild = false
        assertFalse("must refuse", SttTeardownProbe.arm())
        assertFalse("and must not have armed anything", SttTeardownProbe.isArmed())
        assertFalse(SttTeardownProbe.consumeSkipCancel())
    }

    /**
     * A bench that abandons a run must be able to hand the lane back intact.
     *
     * Fault-injected: making `disarm()` a no-op leaves the latch set and fails the second
     * assertion — a leaked arm landing on whatever turn happens next.
     */
    @Test
    fun `disarm returns the lane to normal without spending the arm`() {
        SttTeardownProbe.arm()
        SttTeardownProbe.disarm()
        assertFalse(SttTeardownProbe.isArmed())
        assertFalse("a disarmed probe must not skip a cancel", SttTeardownProbe.consumeSkipCancel())
    }
}
