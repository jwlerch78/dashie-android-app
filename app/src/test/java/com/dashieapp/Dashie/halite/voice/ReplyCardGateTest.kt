package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Board D-044, display half: in Silent, the reply card still showed.
 *
 * The card gate was a copy of the Response Format taken once at startup. The legacy dialog and the
 * JS bridge pushed updates into it; the native Settings picker (the one testers actually use) only
 * saved the setting, so the card kept the startup value until Dashie restarted. The fix reads the
 * saved setting at the moment a reply is shown, the way Display Format already did.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReplyCardGateTest {

    @Test
    fun `the gate follows the setting on every read, with no push`() {
        var saved = true
        val c = VoiceIndicatorController()
        c.showResponsesProvider = { saved }

        assertTrue(c.showResponses)
        saved = false   // what the native picker does: save, tell nobody
        assertFalse("the card must see Silent without a restart", c.showResponses)
        saved = true
        assertTrue(c.showResponses)
    }

    @Test
    fun `with nothing wired the card shows, as before`() {
        assertTrue(VoiceIndicatorController().showResponses)
    }

    // ── Source pins: the legs above pass even if nobody wires the provider ──────

    private fun code(path: String): String {
        val f = File("src/main/java/com/dashieapp/Dashie/halite/voice/$path")
        assertTrue("expected to find ${f.absolutePath}", f.exists())
        return f.readText().lines().joinToString("\n") { it.substringBefore("//") }
    }

    @Test
    fun `setup wires the provider to the saved setting`() {
        val setup = code("HaliteVoiceController.kt")
            .substringAfter("fun setupVoiceIndicator(").substringBefore("\n    fun ")
        // Read through `effective` since 2026-11-14 (SimpleVoiceProfile): still the saved setting, read live on every
        // reply, except on a simple-profile tablet, where it is Read & Display. The live read is what this pins.
        assertTrue(
            "setupVoiceIndicator must wire showResponsesProvider to halitePrefs.voice.effective.showResponses",
            setup.contains("voiceIndicatorController?.showResponsesProvider = { halitePrefs.voice.effective.showResponses }")
        )
    }

    @Test
    fun `the card's gate is the provider, not a stored copy`() {
        val card = code("VoiceIndicatorController.kt")
        assertEquals("a stored showResponses on the card is the D-044 bug",
            0, Regex("""var showResponses\s*:""").findAll(card).count())
        assertTrue(card.contains("get() = showResponsesProvider?.invoke() ?: true"))
    }

    @Test
    fun `showSpeaking reads the gate before showing a reply`() {
        val speaking = code("VoiceIndicatorController.kt")
            .substringAfter("private fun showSpeaking(").substringBefore("\n    }")
        assertTrue(speaking.contains("if (!showResponses) {"))
        assertTrue(speaking.indexOf("if (!showResponses) {") < speaking.indexOf("resultCard.show("))
    }
}
