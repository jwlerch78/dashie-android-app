package com.dashieapp.Dashie.halite.voice

/**
 * What to DO with the response HA returned for a turn: speak it on the device, show it without
 * speaking, or wait for HA's own TTS audio.
 *
 * Extracted from HaVoiceService's `onIntentEnd` so the rules are pinned by tests instead of living
 * as nested ifs. Two of them are non-obvious and were previously undocumented anywhere but a
 * comment: an empty response becomes "I didn't understand that", and a response containing "sorry"
 * is DISPLAYED but never spoken (HA's not-understood replies are grating read aloud, especially
 * after a false wake).
 */
object HaAssistResponsePlanner {

    /** Displayed when HA returns nothing at all. */
    const val NOT_UNDERSTOOD = "I didn't understand that"

    sealed interface Action {
        /** Device TTS speaks [text]. [isCommand] marks an action ack (a tone may replace speech). */
        data class SpeakOnDevice(val text: String, val isCommand: Boolean) : Action

        /** Show [text], speak nothing, then complete. */
        data class DisplayOnly(val text: String) : Action

        /** Show [text] and wait for HA's `tts-end` audio to play. */
        data class AwaitHaAudio(val text: String) : Action
    }

    /**
     * Whether HA's synthesized audio is played this turn — **the one place that is decided.**
     *
     * Board D-044: before this, the HA-synthesized lane never read the response-format setting,
     * so `display_only` and `none` still spoke. [HaVoiceService] calls this ONCE at turn start,
     * uses the result to gate `onTtsEnd`, and hands the SAME value to [plan] at intent end.
     * Deciding once is the point: the gate and the plan must agree — audio played that the plan
     * discarded is the D-044 symptom, and a plan that waits for audio the gate threw away hangs the
     * turn in SPEAKING — and re-reading the setting at intent end would let a mid-turn change
     * split them.
     *
     * @param readsAloud `VoicePreferences.readResponsesAloud` — true for `read_and_display` and
     *   `read_only`.
     */
    fun playsHaAudio(deviceSpeaks: Boolean, readsAloud: Boolean): Boolean = !deviceSpeaks && readsAloud

    /**
     * @param response HA's spoken response text (may be empty).
     * @param isCommand HA reported `action_done` — a device command ran, not an informational reply.
     * @param deviceSpeaks the device owns TTS this turn (user choice, or the pipeline has no
     *   tts_engine — see HaAssistStagePlanner).
     * @param playsHaAudio this turn's [playsHaAudio] decision — pass the stored value, never a
     *   fresh read. Only consulted when HA synthesizes: on the device lane
     *   `NativeResponseTts.speak` already owns the reading gate.
     */
    fun plan(response: String, isCommand: Boolean, deviceSpeaks: Boolean, playsHaAudio: Boolean): Action {
        if (!deviceSpeaks) {
            val text = response.ifEmpty { NOT_UNDERSTOOD }
            // HA is synthesizing. Either show the text now and let the audio arrive, or — when
            // the user turned reading off — show it (subject to the display gate) and end the
            // turn here, because the audio is never going to be played.
            return if (playsHaAudio) Action.AwaitHaAudio(text)
            else Action.DisplayOnly(text)
        }
        if (response.isEmpty()) return Action.DisplayOnly(NOT_UNDERSTOOD)
        // "Sorry, I couldn't understand…" and friends: show, don't say.
        if (response.contains("sorry", ignoreCase = true)) return Action.DisplayOnly(response)
        return Action.SpeakOnDevice(response, isCommand)
    }
}
