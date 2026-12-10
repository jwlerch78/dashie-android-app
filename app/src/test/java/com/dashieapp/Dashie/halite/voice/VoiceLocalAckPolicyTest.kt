package com.dashieapp.Dashie.halite.voice

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The guard that decides whether a locally-handled voice result skips the conversation reply card.
 *
 * 🔴 **The leg that matters is the FULL-MODE one, and it is a prediction, not a hope.** This fix
 * lives in native Kotlin, and native Kotlin crosses BOTH Android modes — so a change made for
 * kiosk reaches full mode by default. It does not here, for a structural reason: only the kiosk
 * lane returns an `action`. Full mode's `window.dashie.processVoiceCommand` never sets one
 * (measured, with a control listing the five fields it does set). Full mode already drops its own
 * card in `_emitCommandExecuted`, so it must keep the behaviour it has.
 *
 * If someone later makes full mode return an `action`, `a full-mode result never matches` goes
 * red — which is the point. That is a real behaviour change arriving with a warning instead of as
 * a report of "timers stopped showing a reply card on tablets".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceLocalAckPolicyTest {

    private fun action(vararg pairs: Pair<String, String>) =
        JSONObject().apply { pairs.forEach { (k, v) -> put(k, v) } }

    @Test
    fun `a kiosk timer create draws its own card`() {
        assertTrue(
            VoiceLocalAckPolicy.timerStartDrawsOwnCard(
                action("category" to "timer", "command" to "create")
            )
        )
    }

    /** The full-mode prediction. A null action is what full mode always sends. */
    @Test
    fun `a full-mode result never matches`() {
        assertFalse(
            "full mode returns no action at all — it must keep its existing reply card path",
            VoiceLocalAckPolicy.timerStartDrawsOwnCard(null)
        )
    }

    /**
     * Pause/resume/cancel return no `action` today, so they would fall through regardless — but
     * the rule names `create` so that a timer action added to the kiosk lane tomorrow does not
     * inherit this one and silently lose its confirmation.
     */
    @Test
    fun `other timer commands do not match`() {
        for (cmd in listOf("pause", "resume", "cancel", "add_time", "")) {
            assertFalse(
                "timer/$cmd must not be treated as a start",
                VoiceLocalAckPolicy.timerStartDrawsOwnCard(action("category" to "timer", "command" to cmd))
            )
        }
    }

    /** Music has its own branch and its own compact card — it must not be swallowed by this one. */
    @Test
    fun `a music action does not match`() {
        assertFalse(
            VoiceLocalAckPolicy.timerStartDrawsOwnCard(
                action("category" to "music", "command" to "create")
            )
        )
    }

    /** An action with neither field — the shape a malformed or future lane could send. */
    @Test
    fun `an empty action does not match`() {
        assertFalse(VoiceLocalAckPolicy.timerStartDrawsOwnCard(JSONObject()))
    }

    /**
     * ⚠️ Control for the category leg. Without this, `category == "timer"` could be dropped from
     * the rule entirely and every leg above would still pass — `command == "create"` alone is
     * satisfied by nothing else in the suite, so the category check would be untested.
     */
    @Test
    fun `create alone is not enough without the timer category`() {
        assertFalse(
            "a non-timer lane sending command=create must not skip its card",
            VoiceLocalAckPolicy.timerStartDrawsOwnCard(action("command" to "create"))
        )
    }
}
