package com.dashieapp.Dashie.halite.settings.dialogs

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The game-day theme prompt's SENTENCE, on the native side.
 *
 * 🔴 WHY THIS IS A SEPARATE TEST FROM THE COPY GATE. `npm run lint:theme-prompt-copy` compares the five
 * strings across the two repos, and it deliberately normalises the team placeholder away — so it cannot see
 * the POSSESSIVE RULE at all. The rule is behaviour, not copy, and it has to be pinned on each side
 * independently or the gate's green would be covering a hole it does not know about. (Its own header says
 * so; this file is the other half of that statement.)
 */
class EventThemePromptCopyTest {

    @Test
    fun `a team name ending in s takes the apostrophe ALONE - the majority pro case`() {
        // NOT AN EDGE CASE. Nearly every US pro team name is plural, so a flat + "'s" renders
        // "Show Buccaneers's colors on game day?" for most of the teams a household follows.
        for (plural in listOf("Buccaneers", "Chiefs", "Bills", "Ravens", "Chargers", "Bengals")) {
            assertEquals("$plural must not gain an extra s", "$plural'", EventThemePrompt.possessive(plural))
        }
        // THE CONTROL. The youth case that shipped first is singular and correct either way, which is why
        // nothing about the working feature pointed at the bug. Without this, `name + "'"` would pass the
        // loop above and break every kids' team.
        for (singular in listOf("Flag Football", "Fire", "Union", "Jack")) {
            assertEquals("$singular keeps the s", "$singular's", EventThemePrompt.possessive(singular))
        }
    }

    @Test
    fun `the sentence the household reads, both ways round`() {
        assertEquals("Show Buccaneers' colors on game day?", EventThemePrompt.title("Buccaneers"))
        assertEquals("Show Flag Football's colors on game day?", EventThemePrompt.title("Flag Football"))
    }

    @Test
    fun `no name still reads as a sentence`() {
        // The surface may not know the name (an older caller, or a write that added more than one team). A
        // title reading "Show 's colors" is the kind of defect that only shows up on a real device.
        for (blank in listOf(null, "", "   ")) {
            assertEquals("Show your team colors on game day?", EventThemePrompt.title(blank))
        }
    }
}
