package com.dashieapp.Dashie.halite.voice

import android.util.Log
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * The turn TIMELINE: wall-clock marks for each moment of one voice turn, sent as offsets from the
 * turn's anchor (the wake word, or the mic re-opening on a dialog follow-up) in the existing
 * `voice_turn_timing` row's `marks` object (migration 202610052030).
 *
 * Why (John, 2026-10-05): on the Mio 15" a turn felt slow after he stopped talking, and the only
 * way to see where the time went was adb logcat — unavailable on a customer's tablet. The stage
 * spans already in the row (stt_ms, silence_to_transcript_ms, brain_client_ms, tts_ms) are each
 * measured from their OWN start, so they cannot be laid end to end, and nothing at all covered
 * wake → mic open or speech → endpoint on a provider-endpointed turn. One anchor fixes both.
 *
 * Marks (ms after the anchor; absent = that moment never happened on this turn):
 *   stt_open      STT session connected (Deepgram websocket up) — audio replays from the ring buffer
 *   speech_start  VAD first heard speech
 *   first_interim first interim transcript from a streaming provider
 *   speech_end    VAD silence began (the user stopped talking, as far as the device can tell)
 *   endpoint      the device decided the turn was over (VAD / max-duration path only)
 *   transcript    final transcript in hand
 *   shown         final transcript drawn on screen
 *   brain_sent    brain request sent
 *   first_audio   first audio of the reply actually playing
 *
 * First write wins for every mark, so a re-fired callback cannot move a moment later. Best-effort
 * analytics: nothing here may affect the turn.
 *
 * TWO LIVE TIMELINES, and why two is EMPIRICAL, not an invariant (VH 2026-10-11, vc366): in DIALOG mode
 * the follow-up mic re-arms (begin("rearm")) before the finishing turn's row calls take(), so begin()
 * keeps ONE previous timeline and take() picks whichever belongs to the submitted turn. Nothing bounds
 * the count to two: the finishing row is submitted from the cascade onDone, which can be delayed until its
 * 30 s safety net (VoicePipelineCoordinator onDone/tDone), and a fast follow-up can re-arm again inside that
 * window. A THIRD begin() before the first take() evicts the oldest timeline, and that turn's take() then
 * logs `DROP: no timeline belongs to this turn` to PersistentLog. Degraded, but loud, never silent. If that
 * DROP is ever seen, widen this to a small ring keyed by anchorAt.
 *
 * ⚠️ KNOWN LIMIT for anyone adding a mark: once the re-arm has begun, mark() writes to the NEW (follow-up)
 * timeline. A mark for the finishing turn that fires after the re-arm is filed under the follow-up. Today
 * every mark (shown, first_audio included) fires before the re-arm. A mark that can fire after it needs to
 * name its turn.
 */
object VoiceTurnMarks {
    private const val TAG = "VoiceTurnMarks"
    /** A turn whose anchor is older than this at submit is someone else's — drop the marks. */
    private const val MAX_TURN_MS = 120_000L

    private val lock = Any()
    private var anchor: String? = null
    private var anchorAt = 0L
    private val marks = LinkedHashMap<String, Long>()
    // ONE previous timeline, kept when begin() starts a new one. In DIALOG mode the follow-up mic re-arms
    // (begin("rearm")) BEFORE the finishing turn's row is submitted, so without this the finishing turn found
    // only the re-arm's timeline and dropped (Samsung vc366, 2026-10-11: "anchor=rearm not this turn's").
    private var prevAnchor: String? = null
    private var prevAnchorAt = 0L
    private val prevMarks = LinkedHashMap<String, Long>()

    /** Tests only: forget every timeline. */
    internal fun resetForTest() = synchronized(lock) {
        anchor = null; anchorAt = 0L; marks.clear(); prevAnchor = null; prevAnchorAt = 0L; prevMarks.clear()
    }

    /** Start a new turn timeline. `anchor` is 'wake' or 'rearm' (dialog follow-up, no wake word). */
    fun begin(anchorName: String, atMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        prevAnchor = anchor; prevAnchorAt = anchorAt; prevMarks.clear(); prevMarks.putAll(marks)
        anchor = anchorName; anchorAt = atMs; marks.clear()
    }

    /** Record [name] at [atMs] (default now). No-op before [begin], for a pre-anchor time, or if already set. */
    fun mark(name: String, atMs: Long? = System.currentTimeMillis()) = synchronized(lock) {
        if (atMs == null || atMs <= 0L || anchor == null || atMs < anchorAt) return@synchronized
        marks.putIfAbsent(name, atMs)
    }

    /**
     * The `marks` object for the row of the turn whose recording started at [turnStartMs], then
     * clear. Null when no timeline belongs to that turn (no anchor, or the anchor is AFTER the
     * recording start or implausibly long before it) — a stale timeline must never be reported as
     * this turn's, for the same reason VoiceStageTiming gates its slots: a plausible wrong number
     * reads as a measurement, a null reads as "not measured".
     */
    fun take(turnStartMs: Long): org.json.JSONObject? = synchronized(lock) {
        fun belongs(a: String?, at: Long) = a != null && at <= turnStartMs && turnStartMs - at <= MAX_TURN_MS
        fun build(a: String, at: Long, m: Map<String, Long>) = org.json.JSONObject().apply {
            put("anchor", a)
            put("anchor_epoch_ms", at)
            m.forEach { (k, t) -> put(k, t - at) }
        }
        when {
            // The current timeline is this turn's: report it and clear both (the previous one is older still).
            belongs(anchor, anchorAt) -> {
                val out = build(anchor!!, anchorAt, LinkedHashMap(marks))
                anchor = null; anchorAt = 0L; marks.clear(); prevAnchor = null; prevAnchorAt = 0L; prevMarks.clear()
                out
            }
            // The previous one is this turn's (a dialog re-arm started a newer one first): report it, and KEEP
            // the current one, which belongs to the follow-up turn and will be taken by that turn's row.
            belongs(prevAnchor, prevAnchorAt) -> {
                val out = build(prevAnchor!!, prevAnchorAt, LinkedHashMap(prevMarks))
                prevAnchor = null; prevAnchorAt = 0L; prevMarks.clear()
                out
            }
            else -> {
                // LOUD and in PersistentLog (rule 2): the Samsung's logcat is flooded by diagmon, and the
                // no-anchor case used to return null with no log at all.
                if (anchor == null && prevAnchor == null) {
                    PersistentLog.warn(TAG, "DROP: no timeline anchor for this turn (turnStart=$turnStartMs) - begin() never ran")
                } else {
                    PersistentLog.warn(TAG, "DROP: no timeline belongs to this turn (current=$anchor@$anchorAt previous=$prevAnchor@$prevAnchorAt turnStart=$turnStartMs)")
                }
                // A current timeline that STARTED AFTER this turn belongs to a later turn: keep it. Anything
                // else here is stale and is cleared, so it can never be reported as a later turn's.
                if (anchor != null && anchorAt <= turnStartMs) { anchor = null; anchorAt = 0L; marks.clear() }
                prevAnchor = null; prevAnchorAt = 0L; prevMarks.clear()
                null
            }
        }
    }
}
