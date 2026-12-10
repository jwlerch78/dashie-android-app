package com.dashieapp.Dashie.halite.voice.stt

import android.util.Log
import com.dashieapp.Dashie.voice.realtime.LiveTokenClient

/**
 * One household-key Gemini Live token, ready before the wake word when possible (HV step 2, BYOK
 * streaming STT, O go 2026-10-09).
 *
 * The household's HA box mints a short-lived Live-only token from its stored Gemini key
 * ([LiveTokenClient] → integration → add-on; the raw key never leaves the box). A token can START a
 * session only within ~2 min of minting, and each relay session spends it. So:
 *  - [acquire] hands out a held token if it is unused and still has [MIN_START_WINDOW_MS] of start
 *    window left; otherwise it mints now (single-flight: concurrent callers share one mint).
 *  - every token is handed out ONCE, and a replacement is minted in the background right after, so
 *    back-to-back commands do not wait for a mint.
 *  - nothing refreshes on a timer: an idle tablet does not mint every two minutes forever. The first
 *    command after a quiet spell mints on demand; since the audio pump drains the connect backlog in
 *    one burst (4522acb0d), that wait is not carried to the final the way it was before. ⚠️ That is a
 *    design intent, NOT a measured gain (O's condition): token-route latency is unmeasured.
 *
 * A null token (box unreachable, no Gemini key, mint refused) is a loud `DROP:`, never a silent
 * switch to Dashie's key: the caller fails the session so the chain's next rung (the household's
 * own key again, via HA) takes the turn.
 */
class LiveTokenCache(
    private val mint: (onResult: (LiveTokenClient.Result?) -> Unit) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    companion object {
        private const val TAG = "LiveTokenCache"
        /** Never hand out a token closer than this to the end of its start window. */
        const val MIN_START_WINDOW_MS = 30_000L
        /** When Google gives no start window, assume the box's documented 2 min. */
        private const val ASSUMED_START_WINDOW_MS = 120_000L
    }

    private val lock = Any()
    private var held: LiveTokenClient.Result? = null
    private var heldExpiresAtMs = 0L
    private var minting = false
    private val waiters = mutableListOf<(String?) -> Unit>()

    /** Why the most recent mint gave no token (set by the mint's failure callback; cleared by a token). The BYOK
     *  provider reads it to decide whether the credits rung may take the turn (KeyFaultPolicy, "Yes - A"). */
    @Volatile var lastFailure: LiveTokenClient.MintFailure? = null

    /** A token for ONE session, or null. [onResult] may run on a background thread. */
    fun acquire(onResult: (String?) -> Unit) {
        val ready: String? = synchronized(lock) {
            val h = held
            if (h != null && heldExpiresAtMs - now() >= MIN_START_WINDOW_MS) {
                held = null
                h.token
            } else {
                held = null
                waiters += onResult
                null
            }
        }
        if (ready != null) {
            onResult(ready)
            startMint()          // replace what was just spent
            return
        }
        startMint()
    }

    /** Mint ahead of the first command (e.g. when the BYOK chain is installed). */
    fun prewarm() = startMint()

    private fun startMint() {
        synchronized(lock) {
            if (minting) return
            if (held != null && heldExpiresAtMs - now() >= MIN_START_WINDOW_MS && waiters.isEmpty()) return
            minting = true
        }
        mint { result ->
            val toNotify: List<(String?) -> Unit>
            var handOut: String? = null
            synchronized(lock) {
                minting = false
                toNotify = waiters.toList()
                waiters.clear()
                if (result != null) {
                    lastFailure = null
                    val expires = if (result.newSessionExpireAtMs > 0) result.newSessionExpireAtMs
                        else now() + ASSUMED_START_WINDOW_MS
                    if (toNotify.isEmpty()) { held = result; heldExpiresAtMs = expires }
                    else handOut = result.token
                }
            }
            if (result == null) {
                Log.w(TAG, "DROP: byok-live-token-unavailable — mint returned nothing " +
                    "(box unreachable / no Gemini key / refused); ${toNotify.size} session(s) fail over")
            }
            // One mint, one token, one session: the first waiter gets it, any others mint again.
            toNotify.firstOrNull()?.invoke(handOut)
            if (toNotify.size > 1) {
                synchronized(lock) { waiters += toNotify.drop(1) }
                startMint()
            } else if (handOut != null) {
                startMint()      // the token was spent on arrival; hold the next one
            }
        }
    }
}
