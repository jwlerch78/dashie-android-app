package com.dashieapp.Dashie.halite.voice

/**
 * Splits ONE native brain turn's `brain_ms` into named spans — and reports what is left over.
 *
 * 🔴 WHY THIS EXISTS. `voice_turn_timing.brain_ms` means TWO DIFFERENT THINGS depending on `path`,
 * and nothing said so:
 *
 *   cascade_brain  (JS router)  — the SERVER's self-reported `turn.total_latency_ms`, network
 *                                 EXCLUDED (voice-command-router.js:883).
 *   cascade_dialog (this path)  — a DEVICE span, VoicePipelineCoordinator brainStartMs → the
 *                                 brainMs stamp, which INCLUDES the network round trip, the
 *                                 on-device tool resolve, HA command execution and the overlay.
 *
 * The native number is a strict SUPERSET of the JS one. So every native-vs-JS latency comparison
 * ever made off this column compared a superset to a subset, and the native path "being slower"
 * (2995 ms vs 2059 ms, 30 d staging) is partly or wholly a definitional artifact. Measured
 * 2026-10-01: the server's own total is DISCARDED by BrainConverseClient — it parses no latency
 * field at all — so the subtraction that would have exposed this was never available on-device.
 *
 * ⇒ This class records the server's number alongside the device's, derives `network_ms` by the
 *   SAME formula the JS path uses (client − server, floored at 0) so the two paths finally mean
 *   the same thing, and names the device-side spans that only exist here.
 *
 * 🔑 `unattributedMs` IS THE POINT, not a nicety. Naming four spans and declaring the gap explained
 * is how a measurement quietly stops being useful. The remainder is therefore always computed and
 * always emitted — especially when it is embarrassing. If it stays large the honest output is
 * "still unexplained, now bounded", never a redefinition that makes the gap vanish. Same rule as
 * the server-side prep marks (prep-timing.ts), deliberately: one discipline across both halves.
 *
 * ⚠️ ONE INSTANCE PER TURN, created at the converse call. Never a shared/object-level accumulator:
 * a superseded turn's late callback would otherwise write its spans onto the next turn's row, which
 * is exactly the stale-but-plausible failure that cost a day on `endpoint_ms` (VoiceStageTiming
 * :120-128) — a wrong latency reads as a measurement, where a null reads as "not measured".
 */
class BrainTurnBreakdown(private val brainStartMs: Long) {

    /** Device wall-clock around the HTTP call only: converse() → the callback firing. */
    private var clientMs: Long? = null
    /** The brain's OWN `total_latency_ms` for this turn, as reported in the response. */
    private var serverMs: Long? = null
    /** HA command dispatch — the sequential, blocking `executeCommands` loop. */
    private var execMs: Long? = null
    /** How many resolved commands that dispatch ran (0 = the Assist text-forward branch). */
    private var commandCount: Int? = null
    /** On-device tool resolve (weather/calendar) + action appliers, which block this thread. */
    private var resolveMs: Long? = null

    /**
     * The HTTP call returned. [serverTotalMs] is the brain's self-reported total, or null on an
     * old brain / an error turn — null is kept as null, never coerced to 0, so "the brain did not
     * tell us" stays distinguishable from "the brain took no time".
     */
    fun markHttpDone(serverTotalMs: Long?) {
        if (clientMs == null) clientMs = System.currentTimeMillis() - brainStartMs
        if (serverTotalMs != null && serverTotalMs >= 0) serverMs = serverTotalMs
    }

    /** Time a block of HA command dispatch, recording how many commands it was handed. */
    fun <T> timeExec(commands: Int, block: () -> T): T {
        val start = System.currentTimeMillis()
        try {
            return block()
        } finally {
            // Records on the FAILURE path too (finally runs, then the exception propagates
            // untouched): a dispatch that throws after 6 s — HaAssistConverse's per-call timeout —
            // is the most interesting measurement there is, and a version that recorded only
            // successes would omit exactly those turns, making the system look better the worse
            // it behaves.
            execMs = (execMs ?: 0L) + (System.currentTimeMillis() - start)
            commandCount = (commandCount ?: 0) + commands
        }
    }

    /** Time the on-device tool resolve / action-applier block. */
    fun <T> timeResolve(block: () -> T): T {
        val start = System.currentTimeMillis()
        try {
            return block()
        } finally {
            resolveMs = (resolveMs ?: 0L) + (System.currentTimeMillis() - start)
        }
    }

    /**
     * The spans for this turn, against a total of [brainMs].
     *
     * @param exit WHICH exit the turn left through — 'answer' (the only one that previously
     *   emitted a row at all), 'ha_command', 'miss', 'assist_fallback', 'no_credits'. Load-bearing:
     *   four of those five classes were absent from `voice_turn_timing` entirely, so the table's
     *   `cascade_dialog` population was plain spoken answers and nothing else. Without this label a
     *   reader cannot tell a newly-visible slow class from a regression in the old one.
     */
    fun fields(brainMs: Long, exit: String): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        out["exit"] = exit
        clientMs?.let { out["brain_client_ms"] = it }
        serverMs?.let { out["brain_server_ms"] = it }
        // Same derivation as the JS path (voice-command-router.js:891) so the two are comparable.
        val c = clientMs; val s = serverMs
        if (c != null && s != null) out["network_ms"] = (c - s).coerceAtLeast(0L)
        execMs?.let { out["exec_ms"] = it }
        commandCount?.let { out["command_count"] = it }
        resolveMs?.let { out["resolve_ms"] = it }
        // The remainder: everything inside brain_ms that no span above claimed. Emitted even when
        // zero — an ABSENT field reads as "fine", which is the one thing it must never read as.
        val named = (clientMs ?: 0L) + (execMs ?: 0L) + (resolveMs ?: 0L)
        out["turn_unattributed_ms"] = (brainMs - named).coerceAtLeast(0L)
        return out
    }
}
