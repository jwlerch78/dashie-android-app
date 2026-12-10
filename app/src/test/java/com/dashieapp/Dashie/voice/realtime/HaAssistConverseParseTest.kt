package com.dashieapp.Dashie.voice.realtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [HaAssistConverse.parse] + [HaAssistConverse.Result.queryAnswer] — which HA replies the fast path
 * SPEAKS instead of handing to the brain (VH s6, 2026-09-30). Robolectric only for org.json/Log.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HaAssistConverseParseTest {

    private val converse = HaAssistConverse { throw AssertionError("parse must not read prefs") }

    private fun body(type: String, speech: String?) =
        """{"response":{"response_type":"$type",""" +
            (if (speech != null) """"speech":{"plain":{"speech":"$speech"}},""" else "") +
            """"data":{"success":[],"failed":[]}}}"""

    @Test fun `query_answer with speech is spoken, not a command`() {
        val r = converse.parse(body("query_answer", "The office switch is on"))!!
        assertTrue(r.queryAnswered)
        assertFalse(r.actionDone)
        assertEquals("The office switch is on", r.queryAnswer)
    }

    @Test fun `query_answer with blank or missing speech falls through to the brain`() {
        assertNull(converse.parse(body("query_answer", "   "))!!.queryAnswer)
        assertNull(converse.parse(body("query_answer", null))!!.queryAnswer)
    }

    /** 701b6ce6's trap: a SUCCESSFUL type carrying an apology. action_done is a command result, never
     *  a question answer, so its speech must not be spoken through the query lane. */
    @Test fun `action_done apology is not a query answer`() {
        val r = converse.parse(body("action_done", "I am sorry, I cannot get the current weather information"))!!
        assertTrue(r.actionDone)
        assertNull(r.queryAnswer)
    }

    @Test fun `error is neither handled nor answered`() {
        val r = converse.parse(body("error", "Sorry, I am not aware of any device called office"))!!
        assertFalse(r.actionDone)
        assertNull(r.queryAnswer)
    }

    @Test fun `executeCommands-shaped result defaults to not answered`() {
        assertNull(HaAssistConverse.Result(actionDone = true, speech = "Done").queryAnswer)
    }
}
