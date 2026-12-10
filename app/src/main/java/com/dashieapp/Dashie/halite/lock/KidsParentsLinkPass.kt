package com.dashieapp.Dashie.halite.lock

import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import java.util.UUID

/**
 * C (John 11-20, Jack's iPad: "Yes - we don't need a second PIN"): one PIN at the door of the Parents area, not one per
 * link inside it. Apple 1.3 asks for links out to sit in "a designated area behind a parental gate" - an AREA (IR 10-26).
 *
 * A ONE-SHOT pass for ONE openExternal, minted by NATIVE Parents at the tap, and ONLY when native's own record says this
 * Parents session was entered with a VERIFIED household PIN ([KidsParentsCloseOnLeave.verified]; O condition 1: native
 * is the AUTHORITY, not a holder - a page cannot mint one). The pass is a random id that rides the openExternal request
 * as its requestId; [JsBridgeKidPinDelegate.openExternal] spends it instead of asking the PIN a second time.
 *
 * What it does NOT change: no PIN set -> openExternal still refuses before any ask (KidsOutboundPolicy DENY_NO_PIN, John
 * 10-22), so a no-PIN household gets no pass and no link; a link from anywhere but Parents still asks every time.
 *
 * 🔴 Deliberately NOT LockGate's one-entry pass (grantOneSettingsEntry / consumeOneSettingsEntry), and named apart from
 * it (O condition 2): that one pays for a SETTINGS ENTRY and is spent unconditionally by every SettingsActivity.onCreate.
 * A shared field would let an unrelated Settings entry eat this pass with no symptom. Own state, own name; the test
 * proves an entry decision leaves it alone.
 *
 * Markers: `KIDSLINK: parents pass issued`, `KIDSLINK: parents pass refused (<why>)`.
 */
object KidsParentsLinkPass {
    private const val TAG = "KidsParentsLinkPass"
    /** The tap -> Settings closes -> the page opens the link: well under a second. 30 s is the most a stale pass lives. */
    const val TTL_MS = 30_000L

    private var id: String? = null
    private var expiresAt = 0L

    /** Mint a pass when the Parents session was entered with a verified PIN; null (no pass, the normal ask) otherwise. */
    @Synchronized
    fun issue(sessionVerified: Boolean, now: Long = System.currentTimeMillis(), mint: () -> String = { "pp-" + UUID.randomUUID() }): String? {
        if (!sessionVerified) {
            PersistentLog.info(TAG, "KIDSLINK: parents pass refused (session not entered with a verified PIN) - the link asks as before")
            return null
        }
        id = mint(); expiresAt = now + TTL_MS
        PersistentLog.info(TAG, "KIDSLINK: parents pass issued")
        return id
    }

    /** Spend the pass if [requestId] is it and it is live. One use: a second call with the same id is false. */
    @Synchronized
    fun consume(requestId: String?, now: Long = System.currentTimeMillis()): Boolean {
        val held = id ?: return false
        if (requestId != held) return false
        id = null
        return now <= expiresAt
    }

    @Synchronized
    fun clear() { id = null; expiresAt = 0L }

    /** Tests only. */
    @Synchronized
    internal fun peekForTest(): String? = id
}
