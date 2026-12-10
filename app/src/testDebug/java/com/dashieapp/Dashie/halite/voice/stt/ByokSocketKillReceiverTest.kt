package com.dashieapp.Dashie.halite.voice.stt

import android.content.Intent
import android.os.Looper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.time.Duration

/**
 * [ByokSocketKillReceiver]'s own semantics — extras parsing, the clamp, consume, expiry.
 *
 * ── 🔴 WHY THIS FILE IS IN `src/testDebug` AND NOT IN `src/test` (D-327) ──
 * Its subject lives in `src/debug`, which is on the compile path for DEBUG variants only. The one leg that
 * used to test this hook sat in the SHARED `src/test`, so `:app:compileProdReleaseUnitTestKotlin` could not
 * compile at all — `ByokMidTurnRetryTest.kt:201 Unresolved reference 'ByokSocketKillReceiver'` — on this
 * branch and on `feature-voice`, since 42282bd3f. A test goes where its subject lives.
 *
 * ⚠️ THE REJECTED ALTERNATIVE, recorded because it is the one the next person will reach for first: keep the
 * leg in `src/test` and drive `ByokMidTurnRetry.debugOnByokReady` directly, dropping the reference. That
 * compiles, which is exactly what makes it tempting, and it leaves this class with NO tests while looking
 * fixed. A test that keeps compiling by ceasing to test its subject is the wrong trade (O approved this
 * reasoning 2026-10-19). The PROVIDER-side half of that old leg — "the provider invokes the seam at ready and
 * a kill there is retried" — is main-source-set behaviour, so it correctly STAYS in
 * `src/test/…/ByokMidTurnRetryTest.kt` with an inline hook.
 *
 * ── 🔑 WHAT THIS SUITE IS ACTUALLY FOR, beyond making the release variant compile ──
 * `onReceive` WAS NEVER EXERCISED. The old leg called `arm()` directly and skipped intent parsing entirely,
 * so `getLongExtra("after_ms", 600L)` was unmeasured — and a misspelled or renamed extra SILENTLY yields
 * 600 ms / 1 kill while the log still prints ARMED. This is a measurement instrument lying to the person
 * using it: someone who types `--el after-ms 0` reads "ARMED", then measures a retry window that is not the
 * one they asked for. That defect is now a rule-2 DROP (misspelled AND mistyped extras), asserted below with a
 * control that the documented command logs none.
 *
 * The documented defaults are asserted AGAINST THE DOCUMENTATION (this class's KDoc and
 * `src/debug/AndroidManifest.xml`'s comment, which both say after_ms=600, kills 1 or 2) rather than against
 * whatever the code happens to do. That is the difference between a test and a transcript.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ByokSocketKillReceiverTest {

    @After fun tearDown() { ByokMidTurnRetry.debugOnByokReady = null }

    private fun msgs() = ShadowLog.getLogs().map { it.msg }
    private fun armedLine() = msgs().single { "BYOK-FAULT-HOOK ARMED" in it }

    /** Deliver a broadcast the way `adb shell am broadcast` does — through onReceive, not through arm(). */
    private fun deliver(vararg extras: Pair<String, Any>) {
        val intent = Intent(ByokSocketKillReceiver.ACTION)
        for ((k, v) in extras) when (v) {
            is Long -> intent.putExtra(k, v)
            is Int -> intent.putExtra(k, v)
            else -> error("test only sends the two documented extra types")
        }
        ByokSocketKillReceiver().onReceive(RuntimeEnvironment.getApplication(), intent)
    }

    /** Drive one `ready` through whatever is armed, and report whether the socket got killed. */
    private fun ready(): Int {
        var kills = 0
        ByokMidTurnRetry.debugOnByokReady?.invoke { kills++; true }
        shadowOf(Looper.getMainLooper()).idle()
        return kills
    }

    // ── CONTROL ──────────────────────────────────────────────────────────────────────────────────────
    @Test fun `CONTROL - nothing is armed until a broadcast arrives`() {
        // Without this, every leg below could be reading a leftover arm from another leg and still pass.
        assertNull("the seam must start null, or this suite is measuring its own residue", ByokMidTurnRetry.debugOnByokReady)
        assertEquals("and an unarmed ready kills nothing", 0, ready())
    }

    // ── onReceive: the intent surface, which nothing measured before ────────────────────────────────
    @Test fun `onReceive arms exactly the values the documented adb command sends`() {
        ShadowLog.clear()
        deliver("after_ms" to 1234L, "kills" to 2)
        val line = armedLine()
        assertTrue(line, "KILLED 1234ms after ready" in line)
        assertTrue(line, "the next 2 BYOK socket(s)" in line)
        assertNotNull("and the seam is actually installed", ByokMidTurnRetry.debugOnByokReady)
    }

    @Test fun `onReceive with no extras arms the DOCUMENTED defaults - 600ms and one kill`() {
        // Asserted against the KDoc + src/debug/AndroidManifest.xml ("after_ms (long, default 600),
        // kills (int, 1 or 2)"), NOT against the literals in onReceive. If the code and the documented
        // contract drift apart, this leg is the one that is supposed to notice.
        ShadowLog.clear()
        deliver()
        val line = armedLine()
        assertTrue(line, "KILLED 600ms after ready" in line)
        assertTrue(line, "the next 1 BYOK socket(s)" in line)
    }

    @Test fun `CONTROL - the documented command logs NO DROP`() {
        // Without this, the two DROP legs below would pass for a receiver that warns on EVERY broadcast.
        ShadowLog.clear()
        deliver("after_ms" to 1234L, "kills" to 2)
        assertTrue(msgs().toString(), msgs().none { "DROP:" in it })
    }

    @Test fun `onReceive DROP-logs a misspelled extra and still arms the default`() {
        // `getLongExtra("after_ms", 600L)` cannot tell a missing extra from a misspelled one, so
        // `--el after-ms 0` (hyphen, the likeliest typo) arms a 600 ms kill while logging ARMED. Until the
        // rule-2 DROP landed this leg asserted the SILENCE as a known defect; it now asserts the DROP. Arming
        // the default is unchanged — the fix makes the substitution loud, it does not refuse the broadcast.
        ShadowLog.clear()
        deliver("after-ms" to 0L)
        assertTrue(armedLine(), "KILLED 600ms after ready" in armedLine())
        assertTrue(msgs().toString(), msgs().any { "DROP:" in it && "unrecognised extra 'after-ms'" in it })
    }

    @Test fun `onReceive DROP-logs a MISTYPED extra - an int where a long belongs`() {
        // `--ei after_ms 0` instead of `--el`: Bundle.getLong returns the default for an Integer, so this is
        // the same silent 600 ms as a typo, with a CORRECT key — the harder one to spot by reading the command.
        ShadowLog.clear()
        deliver("after_ms" to 0)
        assertTrue(armedLine(), "KILLED 600ms after ready" in armedLine())
        assertTrue(msgs().toString(), msgs().any { "DROP:" in it && "extra 'after_ms' is a Integer" in it && "--el" in it })
    }

    @Test fun `kills out of range is CLAMPED to two, not rejected`() {
        // coerceIn(1, 2). Asserted so the clamp is a decision in the record rather than folklore: a thread
        // asking for 5 kills gets 2 and is told so in the ARMED line, which is the behaviour to rely on.
        ShadowLog.clear()
        deliver("kills" to 5)
        assertTrue(armedLine(), "the next 2 BYOK socket(s)" in armedLine())
    }

    // ── arm(): consume and expiry ───────────────────────────────────────────────────────────────────
    @Test fun `the armed hook kills once and then disarms itself`() {
        ShadowLog.clear()
        ByokSocketKillReceiver.arm(afterMs = 0, kills = 1)
        assertEquals(1, ready())
        assertNull("consumed after its last kill, so the retry's socket survives", ByokMidTurnRetry.debugOnByokReady)
        assertTrue(msgs().toString(), msgs().any {
            "DROP: BYOK-FAULT-HOOK" in it && "KILLED this BYOK socket" in it && "INJECTED" in it
        })
    }

    @Test fun `kills=2 survives the first ready and disarms after the second`() {
        ShadowLog.clear()
        ByokSocketKillReceiver.arm(afterMs = 0, kills = 2)
        assertEquals(1, ready())
        assertNotNull("still armed, so the RETRY's socket dies too", ByokMidTurnRetry.debugOnByokReady)
        assertEquals(1, ready())
        assertNull("disarmed after the second", ByokMidTurnRetry.debugOnByokReady)
    }

    @Test fun `a STALE arm disarms itself and kills NOTHING`() {
        // 🔴 The shared-bench safety property, and until now it was measured by nothing. Many sessions share
        // these tablets; an arm left behind by a finished run must not ambush the next thread's turn and
        // present as a phantom regression. ARM_WINDOW_MS is read from the class, never restated here.
        ShadowLog.clear()
        ByokSocketKillReceiver.arm(afterMs = 0, kills = 1)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ByokSocketKillReceiver.ARM_WINDOW_MS + 1))
        assertEquals("an expired arm must kill nothing", 0, ready())
        assertNull("and must disarm itself rather than linger", ByokMidTurnRetry.debugOnByokReady)
        assertTrue(msgs().toString(), msgs().any { "expired unused" in it })
    }
}
