package com.dashieapp.Dashie.halite.smarthome.share

import android.content.Context

/**
 * Nonces this tablet has already ANSWERED or refused after a valid signature (plan P3), PERSISTED (O, 10-13) so a
 * restart inside the 60 s `ts` window cannot reopen a captured request. Entries older than [WINDOW_MS] are pruned:
 * past that, the `ts` check refuses the request anyway.
 *
 * File `dashie_smart_home_nonces`, declared CLEAR in SignOutScopeManifest. It holds random request ids, no secrets.
 */
class NonceLedger(context: Context, private val now: () -> Long = System::currentTimeMillis) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Records [nonce] and returns true if it is new; returns false (records nothing) if it was seen inside the window. */
    @Synchronized
    fun firstUse(nonce: String): Boolean {
        val t = now()
        val edit = prefs.edit()
        prefs.all.forEach { (k, v) -> if (v !is Long || t - v > WINDOW_MS) edit.remove(k) }
        val seen = (prefs.all[nonce] as? Long)?.let { t - it <= WINDOW_MS } == true
        if (!seen) edit.putLong(nonce, t)
        edit.commit()
        return !seen
    }

    companion object {
        const val PREFS_NAME = "dashie_smart_home_nonces"
        const val WINDOW_MS = 10 * 60 * 1000L
    }
}
