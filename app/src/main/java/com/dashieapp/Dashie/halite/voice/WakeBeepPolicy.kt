package com.dashieapp.Dashie.halite.voice

/**
 * D-274 — should the wake-word beep play, and if not, WHY NOT.
 *
 * GitHub `dashie-android-app` #19 (rikman122): the reporter wants confirmation that the
 * wake word registered, **usable without looking at the screen**, which is the one thing
 * no on-screen indicator can give.
 *
 * This object holds the DECISION only — no Context, no MediaPlayer, no Android types — so
 * the truth table can be tested as a pure function and cannot drift behind a mock. The
 * caller ([HaliteVoiceController]'s wake fan-out) owns playing the sound and logging.
 *
 * 🔴 **The four behaviors below are JOHN'S, 2026-10-16, answering a four-question list.**
 * Where his answer went against the recommendation he was given, that is marked — because a
 * recommendation that gets quietly re-applied later is exactly how a decision gets reverted
 * by someone who thinks they are fixing a bug.
 */
object WakeBeepPolicy {

    /**
     * The beep itself. Already in [com.dashieapp.Dashie.halite.audio.AlertSoundService]'s
     * catalog, so D-274 ships no new audio asset.
     */
    const val WAKE_BEEP_SOUND = "notify_simple_beep"

    sealed class Outcome {
        /** Play [soundName] at [volume] (0..1). */
        data class Play(val soundName: String, val volume: Float) : Outcome()

        /**
         * Do not play, and say which rule silenced it. [reason] is the `reason=` value in
         * `DROP: WAKEBEEP skipped reason=…` (CLAUDE.md standing rule 2: no silent drops).
         */
        data class Skip(val reason: String) : Outcome()
    }

    /**
     * @param enabled  `voice.wakeBeepEnabled` — DEFAULT OFF (John: *"Default Off"*). An
     *                 existing household must not start beeping after a silent APK update.
     * @param micMuted `voice.micMuted` — the mic mute is reachable here because the mute
     *                 check lives DOWNSTREAM at `VoicePipelineCoordinator:421`, so a muted
     *                 wake really does reach the fan-out. This leg is live, not dead code.
     * @param volume   `voice.confirmationToneVolume` — the SHARED slider (John: *"it should
     *                 use the volume for the confirmation that's on the same page"*).
     */
    fun decide(enabled: Boolean, micMuted: Boolean, volume: Float): Outcome = when {
        // John: "Default Off". Off is off.
        !enabled -> Outcome.Skip("disabled")

        // John, asked whether a wake heard while the mic is MUTED should beep: "No - it
        // shouldn't". A beep promises "I'm listening" and nothing follows it.
        micMuted -> Outcome.Skip("muted")

        // O's review condition, NOT John's ruling — recorded as O's so nobody later reads it
        // as a product decision. `WAKEBEEP: played` must never be loggable for a beep nobody
        // can hear, or the log says the feature worked on exactly the devices where it did not.
        // ⚠️ Unreachable from the Settings slider, which coerces to 1..10 → 0.1f minimum
        // (VoiceAiSettingsWiring.kt:315-316). It IS reachable from the cloud/JS path, which
        // writes the float with no coercion (JsBridgeVoiceDelegate.kt:707). So this is a real
        // state arriving by sync, not a defensive branch.
        volume <= 0f -> Outcome.Skip("volume-zero")

        else -> Outcome.Play(WAKE_BEEP_SOUND, volume)
    }

    // 🔴 THERE IS DELIBERATELY NO `turn-active` CASE — DO NOT ADD ONE.
    // A re-wake while a turn is already running BEEPS. John, 2026-10-16, choosing between
    // two spelled-out behaviors: **"Beep every time it hears the wake word."**
    // ⚠️ This OVERRODE the recommendation he was given (A's and O's, both: beep only on a
    // wake that starts a turn). It is recorded here because the recommendation is the thing
    // a future reader will rediscover and "restore" — the reporter's need is to know the mic
    // heard him, and that need does not pause because Dashie is still talking.
}
