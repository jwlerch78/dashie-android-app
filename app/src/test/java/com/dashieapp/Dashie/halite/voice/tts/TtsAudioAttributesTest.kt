package com.dashieapp.Dashie.halite.voice.tts

import android.media.AudioAttributes
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Trap 28: the D-002 probe shipped to an external reporter printed `usage=MEDIA` as a hardcoded
 * literal — the one field it existed to measure. The replacement derives it from the attributes
 * object, so these legs exist to prove the field CAN say something other than MEDIA. A probe
 * whose output cannot vary is the old probe with more confidence.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TtsAudioAttributesTest {

    @Test
    fun `the shipped policy describes as MEDIA + SPEECH`() {
        assertEquals(
            "usage=MEDIA contentType=SPEECH",
            TtsAudioAttributes.describe(TtsAudioAttributes.MEDIA_SPEECH)
        )
    }

    /** THE LEG THAT MATTERS: the exact regression D-002 was about must be visible in the log. */
    @Test
    fun `an ASSISTANT track does NOT report as MEDIA`() {
        val assistant = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        assertEquals("usage=ASSISTANT contentType=SPEECH", TtsAudioAttributes.describe(assistant))
    }

    @Test
    fun `a music-content track is distinguishable too`() {
        val music = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        assertEquals("usage=VOICE_COMMUNICATION contentType=MUSIC", TtsAudioAttributes.describe(music))
    }

    /** Absent attributes must read as unknown, never as the default we hope for. */
    @Test
    fun `null attributes report unknown, not MEDIA`() {
        assertEquals("usage=unknown contentType=unknown", TtsAudioAttributes.describe(null))
    }
}
