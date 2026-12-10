package com.dashieapp.Dashie.halite.voice

import com.dashieapp.Dashie.halite.voice.VoiceReplyDiagnostics.FailureKind
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins [VoiceReplyDiagnostics.classify] — the bucket a failed HA-Assist turn is filed under in a
 * tester's exported log (D-146).
 *
 * ## Why this is worth a test at all
 * The bucket is the part a board row quotes and the part that stays greppable across uploads
 * after HA rewords its own errors. If it silently collapses to [FailureKind.OTHER], the log still
 * looks healthy — a line is written, it just stops distinguishing the config failures from
 * everything else, which is exactly the class of failure D-146 exists to end.
 *
 * ⚠️ Both spellings of each config error are pinned on purpose. HA emits *"does not support
 * text-to-speech"*; `HaVoiceService:497-508` rewrites that for the user into *"...doesn't have
 * Text-to-Speech configured"* — and BOTH strings reach [VoiceReplyDiagnostics.turnFailed], the
 * raw one from the `pipeline` stage and the rewritten one from the `shown` stage. A classifier
 * that only knew HA's wording would file our own message under OTHER.
 */
class VoiceFailureClassifyTest {

    @Test
    fun haRawTtsWordingIsTtsNotConfigured() {
        assertEquals(
            FailureKind.TTS_NOT_CONFIGURED,
            VoiceReplyDiagnostics.classify("Pipeline does not support text-to-speech")
        )
    }

    /** Our own rewrite of the same failure — the text the user actually reads. */
    @Test
    fun ourRewrittenTtsWordingIsAlsoTtsNotConfigured() {
        assertEquals(
            FailureKind.TTS_NOT_CONFIGURED,
            VoiceReplyDiagnostics.classify(
                "This Home Assistant pipeline doesn't have Text-to-Speech configured."
            )
        )
    }

    @Test
    fun haRawSttWordingIsSttNotConfigured() {
        assertEquals(
            FailureKind.STT_NOT_CONFIGURED,
            VoiceReplyDiagnostics.classify("Pipeline does not support speech-to-text")
        )
    }

    @Test
    fun ourRewrittenSttWordingIsAlsoSttNotConfigured() {
        assertEquals(
            FailureKind.STT_NOT_CONFIGURED,
            VoiceReplyDiagnostics.classify(
                "This Home Assistant pipeline doesn't have Speech-to-Text configured. " +
                    "Pick a different pipeline in Settings → Voice & AI → Voice Pipeline."
            )
        )
    }

    /** HA's casing is not guaranteed; the service matches these case-insensitively and so must this. */
    @Test
    fun matchingIsCaseInsensitive() {
        assertEquals(
            FailureKind.TTS_NOT_CONFIGURED,
            VoiceReplyDiagnostics.classify("DOES NOT SUPPORT TEXT-TO-SPEECH")
        )
    }

    /**
     * 🔑 TTS and STT must not collapse into each other. They are the two candidates D-146 is
     * trying to tell apart in a field report, so a classifier that answered "a config problem"
     * for both would be worthless for the one question it is asked.
     */
    @Test
    fun ttsAndSttAreNotConfused() {
        val tts = VoiceReplyDiagnostics.classify("does not support text-to-speech")
        val stt = VoiceReplyDiagnostics.classify("does not support speech-to-text")
        assertEquals(FailureKind.TTS_NOT_CONFIGURED, tts)
        assertEquals(FailureKind.STT_NOT_CONFIGURED, stt)
    }

    @Test
    fun authFailureIsAuth() {
        assertEquals(FailureKind.AUTH, VoiceReplyDiagnostics.classify("No auth token"))
        assertEquals(FailureKind.AUTH, VoiceReplyDiagnostics.classify("Unauthorized"))
    }

    @Test
    fun noSpeechIsItsOwnBucket() {
        assertEquals(
            FailureKind.NO_SPEECH,
            VoiceReplyDiagnostics.classify("I didn't understand that")
        )
    }

    @Test
    fun agentFailureIsAgentError() {
        assertEquals(
            FailureKind.AGENT_ERROR,
            VoiceReplyDiagnostics.classify("conversation agent returned an error")
        )
    }

    /** An unrecognised string still classifies — it must never throw on the voice path. */
    @Test
    fun unknownTextFallsThroughToOther() {
        assertEquals(FailureKind.OTHER, VoiceReplyDiagnostics.classify("kaboom"))
    }

    @Test
    fun nullAndBlankAreOtherRatherThanACrash() {
        assertEquals(FailureKind.OTHER, VoiceReplyDiagnostics.classify(null))
        assertEquals(FailureKind.OTHER, VoiceReplyDiagnostics.classify(""))
    }
}
