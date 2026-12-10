package com.dashieapp.Dashie.halite.settings.dialogs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ADD ask's two SENTENCES, on the native side.
 *
 * ⚖️ John, 2026-11-18: *"I think an ask before putting the events on the calendar makes sense."*
 *
 * 🔴 WHY THIS IS SEPARATE FROM `lint:add-prompt-copy`, which already compares six strings across the two
 * repos: that gate normalises the team placeholder away, so it cannot see **which** form of the name each
 * sentence uses. And this prompt uses TWO different forms on purpose — the title takes the name RAW, the
 * body takes the POSSESSIVE. That asymmetry is behaviour, not copy, so it has to be pinned on each side
 * independently or the gate's green covers a hole it does not know about. Same division
 * `EventThemePromptCopyTest` next door states from the other end.
 */
class AddToCalendarPromptCopyTest {

    @Test
    fun `the TITLE takes the name RAW - no possessive`() {
        // "Put the Buccaneers games on your calendar too?" — the possessive here would read
        // "Put the Buccaneers' games", which is a different (and slightly odd) sentence. The gate cannot
        // tell these apart because it compares the text AROUND the placeholder.
        assertEquals(
            "Put the Buccaneers games on your calendar too?",
            AddToCalendarPrompt.title("Buccaneers")
        )
        assertFalse(
            "the title must not contain a possessive apostrophe on the team name",
            AddToCalendarPrompt.title("Buccaneers").contains("Buccaneers'")
        )
    }

    @Test
    fun `the BODY takes the POSSESSIVE, borrowed from EventThemePrompt`() {
        // "…can add the Buccaneers' schedule…" — and a flat + "'s" would give "Buccaneers's", which is
        // the majority pro case rather than an edge case.
        assertEquals(
            "Dashie can add Buccaneers' schedule to your Google account as its own calendar.",
            AddToCalendarPrompt.body("Buccaneers")
        )
        assertTrue(AddToCalendarPrompt.body("Buccaneers").contains("Buccaneers'"))
        assertFalse(AddToCalendarPrompt.body("Buccaneers").contains("Buccaneers's"))
    }

    @Test
    fun `a singular name takes the full apostrophe-s in the body`() {
        assertEquals(
            "Dashie can add Heat's schedule to your Google account as its own calendar.",
            AddToCalendarPrompt.body("Heat")
        )
    }

    @Test
    fun `🔴 NO NAME is a real case and reads as a sentence, never as a gap`() {
        // Kotlin genuinely does not always have a name: a pro team's display name lives in the JS
        // catalogue, not the roster, and the nav target carries league+teamKey only. So the bare form is
        // what the household sees on the league-picker path — it is the common case, not a fallback.
        for (empty in listOf(null, "", "   ")) {
            assertEquals(
                "Put this team's games on your calendar too?",
                AddToCalendarPrompt.title(empty)
            )
            assertEquals(
                "Dashie can add the schedule to your Google account as its own calendar.",
                AddToCalendarPrompt.body(empty)
            )
        }
    }

    @Test
    fun `🔴 the buttons say what they DO - and the decline is not Cancel`() {
        // The follow has already happened by the time this dialog opens, so "Cancel" would be a lie: it
        // implies undoing something. Only the calendar is in question.
        assertEquals("Just follow", AddToCalendarPrompt.DECLINE)
        assertEquals("Add to calendar", AddToCalendarPrompt.ACCEPT)
        assertFalse(AddToCalendarPrompt.DECLINE.contains("Cancel"))
    }

    @Test
    fun `the body says the calendar lands on the GOOGLE ACCOUNT, which is the thing being agreed to`() {
        // The whole point of asking: a yes is a real write to the household's Google account, visible on
        // every device they own. A body that omits that is asking them to agree to something unstated.
        for (name in listOf("Buccaneers", null)) {
            val body = AddToCalendarPrompt.body(name)
            assertTrue("names the account: $body", body.contains("Google account"))
            assertTrue("says it is its own calendar: $body", body.contains("its own calendar"))
        }
    }
}
