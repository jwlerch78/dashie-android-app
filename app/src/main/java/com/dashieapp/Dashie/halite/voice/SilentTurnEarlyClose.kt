package com.dashieapp.Dashie.halite.voice

/**
 * Close a turn early when the wake was FALSE — nobody ever started speaking.
 *
 * Row 76, ruled by John 2026-08-28 ("Yes. #3.").
 *
 * ## The problem, as measured by T (s48 cont.1)
 * A false wake opens `LISTENING` and then sits there for the full utterance ceiling —
 * `HaLocalSttStage.MAX_UTTERANCE_MS = 10_000`, counted on **wall clock**, not on speech. So a
 * detector false-positive costs the user ~10 s of dead air with the indicator up, and nothing in
 * the path notices that zero speech ever arrived. T's linger instrument measures exactly this
 * window (mean ~10.1 s).
 *
 * ## The fix is wiring, not a new detector
 * `VoiceActivityDetector.hasSpeech` already answers *"has this utterance had real speech in it"* —
 * it is set the moment speech is first detected and is exactly the fact needed. This just reads it
 * once, late enough to be safe, and ends the turn through the **existing no-speech path** (same
 * `Result.NoSpeech`, same subtitle, same silence) rather than inventing a terminal path.
 *
 * ## 🔴 Why [GRACE_MS] is 4 s, and why the bias is deliberately LATE
 * The two errors are not symmetric:
 *  - **Closing too early on a real utterance** cuts the user off before they have spoken. That is
 *    a defect they feel immediately and would report as "it stopped listening to me".
 *  - **Closing too late on a false wake** costs some extra dead air. That is a papercut — and it
 *    is the *status quo* at 10 s, so any value below 10 s is already an improvement.
 * ⇒ When in doubt, wait. 4 s sits ~2.5 s beyond a typical post-wake speech onset (people begin
 * within roughly 0.5–1.5 s), leaves room for a slow or hesitant start, and still cuts the false-wake
 * window from ~10.1 s to ~4 s — the change T's idle-arm oracle is expected to measure.
 * 📌 It is a GRACE PERIOD, not an endpointing decision: end-of-speech is still the VAD's
 * (`SILENCE_TIMEOUT_MS`), and a speaker who HAS begun keeps the full 10 s ceiling untouched.
 *
 * ## ⚖️ Lane scope — decided explicitly, because this is the asymmetry class I audited
 * The cascade carries the same ceiling (`VoicePipelineCoordinator.MAX_RECORDING_DURATION_SEC`),
 * structurally, unmeasured. **The DECISION is shared — it lives here so there is one of it — while
 * the WIRING lands HA-Assist-first.** That split is the honest one: what drifts between the lanes
 * is the *rule* (my 2026-08-26 audit: the cascade grew a router, HA-Assist called a leaf, and every
 * capability added to one silently missed the other), whereas the capture loops genuinely differ
 * and share no VAD instance. So the cascade adopts by calling [shouldCloseEarly] from its own loop
 * — no second decision to get wrong — and until it does, this file is the single place recording
 * that it has not yet.
 *
 * ## 🔴 CORRECTION (VH, 2026-10-12): the lane-scope paragraph above was WRONG when written
 * Not stale: it was already untrue on 2026-08-28. The cascade had a silent close before this file
 * existed, so do not trust the paragraph above about the cascade. It sent two threads to the wrong
 * call site (B and O, 2026-10-12, sizing silent-turn billing). Source read on `feature-voice` at
 * `0bbf434d3`, not device-measured. `VoicePipelineCoordinator` has THREE listen shapes:
 *  - **Wake turn** (`startSttSession`): `onSessionStarted` → `armNoTranscriptTimeout()`, with
 *    `NO_TRANSCRIPT_TIMEOUT_MS = 6000`. When it fires it reads `vad?.hasSpeech`: speech → flush to
 *    STT, none → `handleNoSpeech`. That is this file's rule at 6 s (FB19, July 2026).
 *  - **DLG-6 re-armed listen** (`reArmPrimaryListen` → `startSttSession`): the same 6 s close.
 *  - **Dialog re-listen** (`cascadeReListen`): no no-transcript timeout. Its silence stop is
 *    `cascadeIdleTimer` at `RealtimeConfig.DEFAULT_IDLE_MS` (8 s). VAD onset (`onSpeechStarted`)
 *    or any interim cancels it. So it ALREADY means `stillListening && vadPresent && !hasSpeech`,
 *    with an 8 s grace instead of 4.
 * ⇒ Calling [shouldCloseEarly] from the cascade would stack a second timer on a working mechanism.
 * ✅ DONE (item 11, John 2026-10-12 "go with 6s first", converged with B): the dialog window now
 * reads `NO_TRANSCRIPT_TIMEOUT_MS` (6 s) at BOTH the deadline and the timer, so the wake listen and
 * the dialog re-listen close a silent turn at the same 6 s by construction. `RealtimeConfig.
 * DEFAULT_IDLE_MS` is untouched (Live reads it). Pinned by CascadeSilentWindowTest (timer firing).
 * 📌 [GRACE_MS]'s 4 s is derived from POST-WAKE onset. A dialog follow-up is a different speech
 * event: the cascade already gives it 1000 ms endpointing vs 400 ms. No follow-up onset
 * distribution is on record, so no shorter dialog value is derived yet.
 */
object SilentTurnEarlyClose {

    /** Grace period from the moment `LISTENING` opens. See the class doc for why 4 s, and why late. */
    const val GRACE_MS = 4_000L

    /**
     * @param stillListening the turn is still open (a delivered turn must not be closed twice).
     * @param hasSpeech `VoiceActivityDetector.hasSpeech` — has ANY real speech arrived this turn.
     * @param vadPresent false when the provider owns the mic and endpoints itself
     *   (`SpeechRecognizer`): there is no VAD to ask, so there is no basis to close early and the
     *   provider's own endpointing is authoritative. Answering "close" here would cut a live
     *   recognizer mid-command on exactly the devices that have no other STT.
     */
    fun shouldCloseEarly(stillListening: Boolean, hasSpeech: Boolean, vadPresent: Boolean): Boolean =
        stillListening && vadPresent && !hasSpeech
}
