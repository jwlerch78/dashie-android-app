package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Gemini key-path skip is a WINDOW (every reply in it skips, then it expires by itself), clamped to 5 min. */
class VoiceDebugFlagsTest {
    @Test fun `window covers every reply inside it, then expires`() {
        val t0 = 1_000_000L
        assertEquals(120_000L, VoiceDebugFlags.armSkipGeminiKeyPath(120_000L, now = t0))
        assertTrue("reply #1", VoiceDebugFlags.skipGeminiKeyPathActive(now = t0 + 1))
        assertTrue("reply #2 (a follow-up) is still covered", VoiceDebugFlags.skipGeminiKeyPathActive(now = t0 + 60_000))
        assertFalse("expired", VoiceDebugFlags.skipGeminiKeyPathActive(now = t0 + 120_000))
    }
    @Test fun `window is clamped to 5 minutes`() {
        assertEquals(VoiceDebugFlags.SKIP_KEY_PATH_MAX_MS, VoiceDebugFlags.armSkipGeminiKeyPath(86_400_000L, now = 0L))
        assertFalse(VoiceDebugFlags.skipGeminiKeyPathActive(now = VoiceDebugFlags.SKIP_KEY_PATH_MAX_MS))
    }
}
