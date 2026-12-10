package com.dashieapp.Dashie.halite.voice

/**
 * May THIS speech-end release the music duck?
 *
 * ## 🔴 The third unduck path, and the one that survived the rows-4/6 fix
 * s180 closed two ways a barge could release the duck the NEW turn had just taken: the cascade's
 * `onWakeWordInterrupting` leg (deleted) and HA-Assist's posted `IDLE` announcement ([TurnEnd]).
 * A third remained, and it is reachable from the same barge:
 *
 * ```
 * barge → stopAllSpeech() → CloudTtsClient.stop()      → generation++
 *         in-flight playback sees gen != generation    → done() → main.post { onDone() }
 *         onDone == NativeResponseTts's `complete`     → onSpeechEnd() → onTtsSpeechEnd()
 *                                                      → "resume music immediately"  ← NEW turn's duck
 * ```
 *
 * ⚠️ **The completion contract is NOT uniform across engines, which is the real hazard.**
 * [tts.PcmTtsPlayer] deliberately suppresses its callback on stop (*"onComplete will NOT fire"*,
 * `completed = !stopped`). But `CloudTtsClient`, `LocalTtsClient` and `HaTtsEngineDirectClient`
 * all use a `generation++` guard that **calls `done()` on mismatch** rather than swallowing it —
 * correct for *their* contract (a caller waiting on `onDone` must not hang), and it means whether
 * a barge releases the duck depends on **which engine happened to be speaking**. A defect that
 * only appears on some engines is exactly the kind that survives a bench pass.
 *
 * ## Why identity here, and not the [TurnEnd] shape
 * The rule this codebase now follows (`HA_VOICE_PATHWAYS.md` → *"Is this still my turn?"*):
 * **remove the misleading announcement when you own the announcer; stamp identity when the late
 * arrival is a callback you cannot un-queue.** Here the announcer is a third-party engine's
 * completion callback, correctly fired, on a `main.post`. It cannot be un-queued and it *should*
 * not be suppressed — the caller's `onDone` re-arm still needs it. Only the **duck release** is
 * wrong, so only the duck release is guarded.
 *
 * Pure: no Android, no prefs, no I/O — the caller supplies the facts.
 */
object DuckReleasePolicy {

    /**
     * @param ducked `musicPausedForVoice` — nothing to release if false.
     * @param dialogActive a cascade Dialog owns the conversation; each turn's TTS end is NOT the
     *   end of it, and releasing here made every follow-up window listen over the music.
     * @param staleTurn this speech-end belongs to a turn that has since been superseded — the
     *   duck it would release now belongs to somebody else.
     */
    fun shouldRelease(ducked: Boolean, dialogActive: Boolean, staleTurn: Boolean): Boolean =
        ducked && !dialogActive && !staleTurn
}
