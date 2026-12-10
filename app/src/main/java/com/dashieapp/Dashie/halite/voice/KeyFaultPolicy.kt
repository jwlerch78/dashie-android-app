package com.dashieapp.Dashie.halite.voice

/**
 * May a failed household-KEY call be paid with Dashie credits instead? Only when the KEY is at fault.
 *
 * John 2026-10-12, "Yes - A": key first, then credits, and credits pay ONLY for a real key fault. An outage, a
 * timeout or an unparsed answer is not the key's fault, so it must not spend the household's credits, in every
 * lane (TTS, STT, brain). Before this, the tablet paid credits on EVERY Gemini decline (CloudTtsRouter) and fell
 * to the credits STT rung on any BYOK error, including a socket that died 0.6 s after ready (S2 §10).
 *
 * The set is the add-on's `key-health.isKeyFault` (HV `8f151ac`) = `PILL_STATUSES` in
 * `supabase/functions/_shared/key-health-vocab.ts`: the SAME set that raises the "Voice key error" pill, so the
 * money path and the pill can never disagree (HV's design). 🔴 A HAND-MIRROR, GATED: `lint:voice-options`
 * (scripts/lib/key-fault-mirror-legs.mjs) reads that TS set and this one and fails on any difference.
 * JS_KOTLIN_CONTRACTS row 205 pre-registered this gate for the day the tablet switched on more than `rate_limited`.
 *
 * A MISSING status (an older add-on that sent a bare `key_failed`) is NOT a key fault: fail closed, never spend.
 */
object KeyFaultPolicy {

    /** Mirror of `PILL_STATUSES` (key-health-vocab.ts). Edit THERE first; the gate reds until this matches.
     *  `mint_failed` left both sets 2026-10-12 (HV staging `3fba0983a` + this): no producer sends it as a STATUS (the
     *  add-on's mint names its error `mint_failed` and puts the cause in `key_status`), and by its definition it is an
     *  unknown cause, which "Yes - A" says must not spend. It stays in KEY_FAILURE_STATUSES (the migration CHECK). */
    val KEY_FAULT_STATUSES: Set<String> = setOf("invalid_key", "forbidden", "rate_limited")

    /** True only for a status the household can fix by fixing the key. Null/blank/unknown → false (no credits). */
    fun paysWithCredits(status: String?): Boolean = status != null && status in KEY_FAULT_STATUSES

    /**
     * STT: the BYOK Live token never came. May the CREDITS rung take the turn?
     *  - no Gemini key on the box (503 `no_gemini_key`): yes. That is the ordinary "key first, then credits"
     *    route (John D1), not a failure.
     *  - the mint was refused (`mint_failed`): only for a key fault ([paysWithCredits] on the add-on's `key_status`).
     *    An outage (`upstream_error`/`timeout`/`other`) or an older add-on with no `key_status`: no.
     *  - the box was not reached / not authorised / no HA credentials / no route (-1, 0, 401, 404, other HTTP): yes,
     *    unchanged. Not a key result (same carve-out as TTS's unreachable/relay_missing/addon_unavailable).
     *  - no failure recorded at all: no (fail closed).
     */
    fun mintFailureMayUseCredits(f: com.dashieapp.Dashie.voice.realtime.LiveTokenClient.MintFailure?): Boolean = when {
        f == null -> false
        f.error == "no_gemini_key" -> true
        f.error == "mint_failed" -> paysWithCredits(f.keyStatus)
        else -> true
    }
}
