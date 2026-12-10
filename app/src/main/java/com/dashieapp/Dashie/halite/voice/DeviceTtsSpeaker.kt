package com.dashieapp.Dashie.halite.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.voice.tts.DeviceTtsPcmSpeaker
import com.dashieapp.Dashie.halite.diagnostics.DiagnosticBuffer

/**
 * The Android system TTS engine, as a speaker — the LEAF at the bottom of the reply-lane
 * router.
 *
 * Extracted from HaliteVoiceController 2026-08-28 (need 63). Same reason and same shape as
 * [NativeResponseTts]'s own extraction: that controller is ~2.5x its 800-line budget and was
 * 15 lines under its grandfathered ceiling, so the next unit to touch it would have been
 * blocked by the file-size gate. Dependencies arrive as lambdas so this stays decoupled from
 * the controller's internals.
 *
 * ⚠️ **Reached only through [NativeResponseTts]** — as its device branch, or as any other
 * branch's failure fallback. Two consequences worth stating so they are not "tidied" later:
 *  - the response-handling gates below are the router's **belt-and-braces**, not the only copy;
 *  - the `isCommand` confirmation-tone gate does NOT live here. It was hoisted ABOVE the engine
 *    branch at vc191 ([TtsRoutePlan.speaksToneInsteadOfWords]) precisely so it applies whichever
 *    engine speaks. A copy here would re-create the second owner that made it miss.
 *
 * [onEngineUnavailable] carries the HA-pipeline fallback the controller owns: on the HA-Assist
 * lane it hands the turn to `HaVoiceService.onLocalTtsFailed()`, and in the native pipeline
 * (where there is no HaVoiceService) it reduces to the caller's completion.
 */
class DeviceTtsSpeaker(
    private val context: Context,
    private val prefs: HalitePreferences,
    private val ttsProvider: () -> TextToSpeech?,
    private val pcmSpeaker: DeviceTtsPcmSpeaker,
    private val onEngineUnavailable: (onComplete: () -> Unit) -> Unit,
) {
    companion object { private const val TAG = "DeviceTtsSpeaker" }

    /** Applied only when it CHANGES — setLanguage() before every utterance costs ~100-150 ms
     *  of main-thread voice re-selection. Moved here with the speaker it belongs to. */
    private var lastAppliedTtsLanguage: String? = null

    /**
     * Speak [text] via the on-device TextToSpeech engine, invoking [onComplete] when speech
     * finishes/errors/skips, and [onStart] at real first audio. Reached only through
     * [NativeResponseTts] — as the device branch, or as any branch's failure fallback — so
     * the response-handling gates below are the router's belt-and-braces, and the
     * confirmation-tone gate that used to live here is now hoisted ABOVE the engine branch
     * ([TtsRoutePlan.speaksToneInsteadOfWords]); a copy here would be a second owner of one
     * rule, which is the defect class this change exists to close.
     * In the native (overlay) pipeline haVoiceService is null, so the HA-fallback branches
     * reduce to [onComplete].
     */
    fun speak(text: String, onStart: () -> Unit, onComplete: () -> Unit) {
        // Check response handling mode (from Voice Pipeline Settings)
        val responseHandling = prefs.voice.effective.responseHandling
        if (responseHandling == "display_only" || responseHandling == "none") {
            Log.i(TAG, "🔊 TTS skipped - response handling is $responseHandling")
            onComplete()
            return
        }

        // Check if Read Responses Aloud is enabled
        if (!prefs.voice.effective.readResponsesAloud) {
            Log.i(TAG, "🔊 TTS skipped - Read Responses Aloud is disabled")
            onComplete()
            return
        }

        val tts = ttsProvider()
        if (tts == null) {
            Log.e(TAG, "🎤 Local TTS not initialized, falling back to HA pipeline TTS")
            DiagnosticBuffer.error("TTS", "speak() failed: TTS engine is null, falling back to HA pipeline")
            onEngineUnavailable(onComplete)
            return
        }

        Log.i(TAG, "🔊 TTS speak request: '$text'")
        Log.i(TAG, "🔊 TTS engine: ${tts.defaultEngine}")
        DiagnosticBuffer.info("TTS", "speak(): engine=${tts.defaultEngine}, text=${text.take(50)}")

        // Apply the configured language only when it actually changes. Calling
        // setLanguage() before every utterance adds ~100-150ms of main-thread
        // voice re-selection before speech starts. TtsManager applies it at
        // init; this just catches a live Language-setting change for the next
        // response (the first Spanish utterance still pays the one-time voice
        // load inside the engine). Hoisted above the WS-F.0b branch so the
        // synthesizeToFile route speaks the configured language too.
        val ttsLangTag = com.dashieapp.Dashie.halite.preferences.GeneralPreferences(context).language
        if (ttsLangTag != lastAppliedTtsLanguage) {
            runCatching {
                com.dashieapp.Dashie.halite.TtsLocaleResolver.apply(tts, ttsLangTag)
            }
            lastAppliedTtsLanguage = ttsLangTag
        }

        // WS-F.0b: AEC-teed route — synthesizeToFile → WAV → PcmTtsPlayer with a render
        // reference for the cascade AEC. tts.speak() plays inside the engine (no PCM →
        // echo-blind self-hearing). Every failure falls back to the legacy route below.
        val speakLegacy = { speakLegacy(tts, text, onStart, onComplete) }
        if (pcmSpeaker.trySpeak(tts, text, onDone = onComplete, fallback = speakLegacy, onStart = onStart)) return
        speakLegacy()
    }

    /** The pre-F.0b device-TTS route: engine-internal playback (no AEC render reference). */
    private fun speakLegacy(
        tts: android.speech.tts.TextToSpeech,
        text: String,
        onStart: () -> Unit,
        onComplete: () -> Unit,
    ) {
        // Set up utterance listener to know when speech completes
        tts.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                Log.i(TAG, "🔊 TTS onStart: $utteranceId")
                onStart()   // real first audio → the device engine's stage timing
            }

            override fun onDone(utteranceId: String?) {
                Log.i(TAG, "🔊 TTS onDone: $utteranceId")
                (context as? android.app.Activity)?.runOnUiThread {
                    onComplete()
                }
            }

            @Deprecated("Deprecated in API 21")
            override fun onError(utteranceId: String?) {
                Log.e(TAG, "🔊 TTS onError (deprecated): $utteranceId")
                (context as? android.app.Activity)?.runOnUiThread {
                    onComplete()
                }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                Log.e(TAG, "🔊 TTS onError: $utteranceId, code=$errorCode")
                DiagnosticBuffer.error("TTS", "Utterance error: code=$errorCode, id=$utteranceId")
                (context as? android.app.Activity)?.runOnUiThread {
                    onComplete()
                }
            }
        })

        // Speak the text (language already applied by speakDeviceTts before the branch)
        val utteranceId = "ha_voice_response_${System.currentTimeMillis()}"
        val result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        Log.i(TAG, "🔊 TTS speak() result: $result (SUCCESS=${TextToSpeech.SUCCESS}, ERROR=${TextToSpeech.ERROR})")

        if (result != TextToSpeech.SUCCESS) {
            Log.e(TAG, "🔊 Failed to start TTS, result=$result, falling back to HA pipeline TTS")
            DiagnosticBuffer.error("TTS", "speak() returned error=$result, engine=${tts.defaultEngine}, falling back to HA pipeline")
            onEngineUnavailable(onComplete)
        }
    }
}
