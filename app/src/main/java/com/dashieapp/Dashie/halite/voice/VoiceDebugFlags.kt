package com.dashieapp.Dashie.halite.voice

import java.util.concurrent.atomic.AtomicBoolean

/**
 * In-memory, one-shot voice debug switches for DEVICE PROOFS, set over the opt-in :2323 API.
 * Never persisted (no pref, no sync, nothing to clear at sign-out); a restart forgets them.
 */
object VoiceDebugFlags {
    /** The NEXT brain turn asks the server to skip its picture search (options.force_image_fail),
     *  so the speak-first failure path can be driven instead of waited for (VH 2026-10-11). */
    private val forceImageFailNext = AtomicBoolean(false)

    fun armForceImageFail() = forceImageFailNext.set(true)

    /** Read-and-clear: true for exactly one turn after [armForceImageFail]. */
    fun consumeForceImageFail(): Boolean = forceImageFailNext.getAndSet(false)

    // ── Gemini voice proofs (VH 2026-10-12, O): debug-only at arm AND at consume, never persisted. ──

    /**
     * Every Gemini reply AND every Gemini voice-input session (S2) until the window expires skips the household-key
     * path (every HA hop: the TTS relay, the STT key-token mint, STT via HA) and goes straight to credits, so the
     * credits source can be proven on a tablet whose HA we must not touch.
     *
     * 🔴 TIME-BOXED, not one-shot (O's first condition, corrected 10-12): one voice command can produce MORE than
     * one spoken reply (dialog follow-ups, "Say that again?", the degraded notice), so a one-shot skip left reply #2
     * on the key path, POSTing to the excluded HA. A window covers them all and still expires by itself.
     */
    @Volatile private var skipGeminiKeyPathUntil = 0L
    const val SKIP_KEY_PATH_MAX_MS = 300_000L
    /** Arms the window ([ms] clamped to 1..[SKIP_KEY_PATH_MAX_MS]); returns the window used, or null on a non-debug build. */
    fun armSkipGeminiKeyPath(ms: Long, now: Long = System.currentTimeMillis()): Long? {
        if (!com.dashieapp.Dashie.BuildConfig.DEBUG) return null
        val w = ms.coerceIn(1L, SKIP_KEY_PATH_MAX_MS)
        skipGeminiKeyPathUntil = now + w
        return w
    }
    fun skipGeminiKeyPathActive(now: Long = System.currentTimeMillis()): Boolean =
        com.dashieapp.Dashie.BuildConfig.DEBUG && now < skipGeminiKeyPathUntil
}
