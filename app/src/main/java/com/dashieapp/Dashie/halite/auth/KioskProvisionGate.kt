package com.dashieapp.Dashie.halite.auth

import android.content.Context
import android.util.Log
import com.dashieapp.Dashie.halite.diagnostics.DiagnosticBuffer

/**
 * Decides whether [KioskSessionProvisioner] may mint a device code right now.
 *
 * ## Why this exists (prod, 2026-10-02)
 * The provisioner mints a `create_device_code` row BEFORE it asks the HA box to authorize it, and
 * it ran on every HA-token extraction with no memory of the last answer. So a kiosk whose box says
 * no — household sharing off (403), no Dashie integration (404), add-on signed out — orphaned one
 * `pending` row per HA token cycle, forever. Prod measured 238,289 pending vs 12 authorized, ~99 %
 * `ha_kiosk` (thread DB, DB-FINDINGS F5). A refusal is an ANSWER; asking again every half hour
 * cannot change it.
 *
 * ## Policy
 * - After any non-success, the next mint waits 15 min × 2^(n-1), capped at 24 h.
 * - A success resets it. So does a change of HA origin (a different box may say yes).
 * - `force` bypasses the wait — only for the integration's `refreshVoiceConfig` push, which fires
 *   on exactly the events that can turn a no into a yes (sharing toggled, add-on signed in).
 *
 * Markers: `KIOSK_MINT:` on every allowed mint, `KIOSK_MINT_SKIP:` on every refused one.
 */
object KioskProvisionGate {

    private const val TAG = "KioskProvisionGate"
    private const val PREFS = "dashie_kiosk_provision_gate"
    private const val KEY_FAILURES = "consecutive_failures"
    private const val KEY_NEXT_AT = "next_allowed_at_ms"
    private const val KEY_ORIGIN = "ha_origin"

    private const val BASE_BACKOFF_MS = 15L * 60 * 1000
    private const val MAX_BACKOFF_MS = 24L * 60 * 60 * 1000

    /**
     * Returns true when a mint may proceed, and logs which way it went.
     * [trigger] is free text for the marker only ("ha_token", "voice_config_push").
     */
    fun mayMint(context: Context, haOrigin: String, trigger: String, force: Boolean): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_ORIGIN, null) != haOrigin) {
            // New or different box — its answer is unknown, so the old backoff doesn't apply.
            prefs.edit().clear().putString(KEY_ORIGIN, haOrigin).apply()
        }
        val failures = prefs.getInt(KEY_FAILURES, 0)
        val remainingMs = prefs.getLong(KEY_NEXT_AT, 0L) - System.currentTimeMillis()

        if (remainingMs > 0 && !force) {
            mark("KIOSK_MINT_SKIP: reason=cooldown trigger=$trigger failures=$failures " +
                "next_in=${remainingMs / 60_000}min")
            return false
        }
        mark("KIOSK_MINT: trigger=$trigger attempt=${failures + 1} force=$force")
        return true
    }

    /** Record how an allowed attempt ended. */
    fun record(context: Context, succeeded: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (succeeded) {
            prefs.edit().remove(KEY_FAILURES).remove(KEY_NEXT_AT).apply()
            return
        }
        val failures = prefs.getInt(KEY_FAILURES, 0) + 1
        val backoff = backoffMs(failures)
        prefs.edit()
            .putInt(KEY_FAILURES, failures)
            .putLong(KEY_NEXT_AT, System.currentTimeMillis() + backoff)
            .apply()
        mark("KIOSK_MINT_BACKOFF: failures=$failures next_in=${backoff / 60_000}min")
    }

    /** 15, 30, 60 … min, capped at 24 h. Internal for the unit test. */
    internal fun backoffMs(failures: Int): Long {
        val shift = (failures - 1).coerceIn(0, 20)
        return (BASE_BACKOFF_MS shl shift).coerceAtMost(MAX_BACKOFF_MS)
    }

    private fun mark(msg: String) {
        Log.i(TAG, msg)
        DiagnosticBuffer.info("KIOSK_AUTH", msg)
    }
}
