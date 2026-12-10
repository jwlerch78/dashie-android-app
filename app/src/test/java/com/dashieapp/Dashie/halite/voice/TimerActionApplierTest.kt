package com.dashieapp.Dashie.halite.voice

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The brain→overlay translation for timers.
 *
 * 🔴 **What this file is really protecting is a contract with a PROMPT, which no compiler checks.**
 * `js/ai/prompts/response-format.md` (and its console + edge copies) tells the model to answer with
 * `command: "start_timer"` and `{duration_hours?, duration_minutes?, duration_seconds?}`. The timer
 * overlay wants one `durationSeconds`. Nothing fails loudly if those drift apart — the timer simply
 * never starts, which is indistinguishable from the routing bug this whole change exists to fix.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TimerActionApplierTest {

    private fun action(command: String?, params: JSONObject? = null, category: String = "timer") =
        JSONObject().apply {
            put("category", category)
            command?.let { put("command", it) }
            params?.let { put("parameters", it) }
        }

    // ── The contract with the prompt ─────────────────────────────────────────────────────────

    /** The exact shape the prompt asks for. John's report was a "2-minute timer". */
    @Test
    fun `the prompt's own shape produces a 2-minute timer`() {
        val plan = TimerActionApplier.plan(
            action("start_timer", JSONObject().put("duration_minutes", 2))
        )!!
        assertEquals("start_timer", plan.command)
        assertEquals(120L, plan.params["durationSeconds"])
        assertTrue(plan.sendable)
    }

    /**
     * "an hour and a half" arrives as two fields. They must ADD — if a later reader makes them
     * override, that phrasing quietly becomes a 30-minute timer, which no test would otherwise see.
     */
    @Test
    fun `the three duration fields add rather than override`() {
        val plan = TimerActionApplier.plan(
            action("start_timer", JSONObject()
                .put("duration_hours", 1)
                .put("duration_minutes", 30)
                .put("duration_seconds", 15))
        )!!
        assertEquals(5415L, plan.params["durationSeconds"])
    }

    /** A model answering 2.5 minutes must get 150 seconds, not a dropped timer. */
    @Test
    fun `a fractional duration survives`() {
        val plan = TimerActionApplier.plan(
            action("start_timer", JSONObject().put("duration_minutes", 2.5))
        )!!
        assertEquals(150L, plan.params["durationSeconds"])
    }

    @Test
    fun `the description rides along so the card is named`() {
        val plan = TimerActionApplier.plan(
            action("start_timer", JSONObject()
                .put("duration_minutes", 8)
                .put("description", "pasta"))
        )!!
        assertEquals("pasta", plan.params["description"])
    }

    // ── Not ours ─────────────────────────────────────────────────────────────────────────────

    /**
     * 🔴 THE NEGATIVE CONTROL John's report turns on. "remind me to call mom at 5" is a
     * schedule_action, NOT a timer — if this applier ever claims it, reminders stop working and
     * the fix has traded one misrouted intent for another.
     */
    @Test
    fun `a reminder is not a timer and is left for its own lane`() {
        assertNull(TimerActionApplier.plan(
            action("create_reminder", JSONObject().put("reminderText", "call mom"),
                category = "schedule_action")
        ))
    }

    @Test
    fun `a personality switch is left for its own applier`() {
        assertNull(TimerActionApplier.plan(
            action("set_personality", JSONObject().put("key", "santa"), category = "personality")
        ))
    }

    // ── Refusals that must stay LOUD, and still count as ours ────────────────────────────────

    /**
     * A timer with no duration must not become a 0-second timer that rings instantly. It is still
     * OURS — forwarding it to the JS registry would be a silent drop on kiosk, where that registry
     * is not present.
     */
    @Test
    fun `a timer with no duration is refused but still consumed`() {
        val plan = TimerActionApplier.plan(action("start_timer", JSONObject()))!!
        assertFalse(plan.sendable)
        assertTrue(plan.params.isEmpty())
    }

    @Test
    fun `a zero duration is refused`() {
        assertFalse(TimerActionApplier.plan(
            action("start_timer", JSONObject().put("duration_minutes", 0))
        )!!.sendable)
    }

    /** A timer action with no command at all is a start — that is what the prompt only ever emits. */
    @Test
    fun `a missing command defaults to starting a timer`() {
        val plan = TimerActionApplier.plan(
            action(null, JSONObject().put("duration_seconds", 45))
        )!!
        assertEquals("start_timer", plan.command)
        assertEquals(45L, plan.params["durationSeconds"])
    }

    /** Control commands carry no duration and must NOT be refused for lacking one. */
    @Test
    fun `pause and cancel need no duration`() {
        for (c in listOf("pause", "cancel", "resume")) {
            val plan = TimerActionApplier.plan(action(c))!!
            assertTrue("$c should be sendable", plan.sendable)
        }
    }
}
