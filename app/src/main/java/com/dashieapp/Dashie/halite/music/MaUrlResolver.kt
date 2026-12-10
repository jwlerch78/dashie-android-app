package com.dashieapp.Dashie.halite.music

import android.util.Log
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.util.LocalHostsTrustingHttpClient
import com.dashieapp.Dashie.util.LocalNetworkHostnames
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Resolve the Music Assistant base URL to a candidate that actually ANSWERS.
 *
 * ## Why this exists (D-242, GitHub `dashie-ha-integration` #5 / contact form 2026-10-10)
 *
 * A household's HA box changed IP. The MA URL did not follow it, and the stale value could not be
 * cleared by the user at all:
 *
 *  * It is not stored on the tablet. It lives in **Home Assistant**, written by our own integration
 *    (`music_token_store.py`, `STORAGE_KEY "dashie.music_token"`), and the device pulls it back with
 *    `GET /api/dashie/music/token`. **So uninstalling the app cannot clear it** — on reinstall the app
 *    asks HA and HA hands the old host straight back.
 *  * The central value is only replaced on a SUCCESSFUL MA login. The login fails *because* the URL is
 *    stale. ⇒ a deadlock: the only thing that can fix the value is the thing the value is breaking.
 *
 * The reporter corrected the address by hand repeatedly and we discarded every correction.
 *
 * ## The defect in one line
 *
 * [com.dashieapp.Dashie.halite.preferences.ConnectionPreferences.getEffectiveMaApiUrl] returns the
 * first **non-empty** rung of its chain. It needs to return the first **working** one.
 *
 * ## What this does, and what it deliberately does not
 *
 * The precedence order is **unchanged** — central, stored, streams-derived, HA-derived. This only
 * SKIPS rungs that do not answer. A working household therefore resolves exactly as before (its first
 * rung answers and wins), which is the required bias: never break a setup that works in order to
 * repair one that does not. In particular MA may legitimately live on a different host from HA, so
 * hosts are never *compared* — they are probed.
 *
 * ## Local heal vs household heal (O's review, 2026-10-11)
 *
 * A probe answers *"can **I** reach this, **now**, from **this** network"*. That is NOT the same
 * question as *"where does MA live for this household"*. A device on cellular, a guest VLAN or a
 * neighbour's wifi can fail to reach the right host, win a wrong fallback, and — if it published that
 * centrally — re-infect every other device through the exact mechanism described above.
 *
 * So the two writes have different bars:
 *  * **local** write is unconditional — a device healing itself is always safe;
 *  * **central** write requires the HA connection to be LOCAL ([LocalNetworkHostnames.isLocalHost]),
 *    because healing the household is a privileged act. If we reached HA over a remote/Nabu Casa URL,
 *    this device's probe says nothing about the home LAN and it does not get a vote.
 *
 * ## Every outcome is logged, including total failure
 *
 * The bug being fixed is a function that returned something and left nobody able to tell it was wrong.
 * So a resolve that finds nothing emits a `DROP:` naming **every** candidate and why each lost — not a
 * silent empty string. See [Outcome].
 */
object MaUrlResolver {

    private const val TAG = "MaUrlResolver"
    private const val LOG_TAG = "MUSIC"

    /** Short on purpose: this runs on a LAN and sits in front of a user-visible action. */
    private const val PROBE_TIMEOUT_SEC = 2L

    /** MA's default port. The derived rungs rebuild a host against this. */
    private const val MA_DEFAULT_PORT = 8095

    /** One URL to try, and where it came from — the source is what makes the logs legible. */
    data class Candidate(val url: String, val source: String)

    /**
     * @param url the winning URL, or `null` when no candidate answered.
     * @param source which rung won (or `"none"`).
     * @param healedLocally true when this changed the device's stored URL.
     * @param publishedCentrally true when the household's central value was updated too.
     * @param tried every candidate probed, with its result — kept so callers can log or surface it.
     */
    data class Outcome(
        val url: String?,
        val source: String,
        val healedLocally: Boolean = false,
        val publishedCentrally: Boolean = false,
        val tried: List<String> = emptyList(),
    )

    /**
     * Build the candidate list in the EXISTING precedence order, de-duplicated.
     *
     * @param centralUrl an `ma_url` just fetched from the central store, if any. It goes first
     *   because that is the order the current code trusts — but unlike the current code it has to
     *   answer a probe before it is adopted.
     */
    fun candidatesFor(prefs: HalitePreferences, centralUrl: String? = null): List<Candidate> {
        val out = LinkedHashMap<String, Candidate>()
        fun add(raw: String?, source: String) {
            val url = raw?.trim()?.trimEnd('/').orEmpty()
            if (url.isEmpty()) return
            out.putIfAbsent(url, Candidate(url, source))
        }

        add(centralUrl, "central")
        add(prefs.connection.maApiUrl, "stored")
        add(deriveOnMaPort(prefs.connection.maServerUrl), "streams-derived")
        val haRaw = prefs.connection.haBaseUrl?.takeIf { it.isNotEmpty() } ?: prefs.connection.haUrl
        add(deriveOnMaPort(haRaw), "ha-derived")

        return out.values.toList()
    }

    /**
     * Probe the chain and adopt the first candidate that answers.
     *
     * Blocking; call from a background thread. Never throws.
     */
    fun resolve(prefs: HalitePreferences, centralUrl: String? = null): Outcome {
        val candidates = candidatesFor(prefs, centralUrl)
        if (candidates.isEmpty()) {
            val msg = "DROP: MA url unresolved — no candidates at all " +
                "(no central value, no stored url, no streams url, no HA url). Nothing to probe."
            Log.w(TAG, msg)
            PersistentLog.warn(LOG_TAG, msg)
            return Outcome(url = null, source = "none")
        }

        val tried = mutableListOf<String>()
        for (candidate in candidates) {
            val status = probe(candidate.url)
            if (status != null) {
                tried.add("${candidate.source}=${candidate.url} answered HTTP $status")
                return adopt(prefs, candidate, tried)
            }
            tried.add("${candidate.source}=${candidate.url} no answer")
        }

        // Nothing answered. This is the loud arm: name every loser, or the next person debugging a
        // silent MA failure is where the reporter was — holding a value nobody could check.
        val msg = "DROP: MA url unresolved — no candidate answered. Tried: ${tried.joinToString("; ")}"
        Log.w(TAG, msg)
        PersistentLog.warn(LOG_TAG, msg)
        return Outcome(url = null, source = "none", tried = tried)
    }

    /** Record the winner locally, and publish it to the household only if we are entitled to. */
    private fun adopt(prefs: HalitePreferences, winner: Candidate, tried: List<String>): Outcome {
        val previous = prefs.connection.maApiUrl.trim().trimEnd('/')
        if (previous == winner.url) {
            Log.d(TAG, "MA url ${winner.url} (${winner.source}) answered; unchanged")
            return Outcome(winner.url, winner.source, tried = tried)
        }

        // LOCAL heal — unconditional. Safe because it only ever affects this device.
        prefs.connection.maApiUrl = winner.url
        val healMsg = "MA url healed on this device: '$previous' -> '${winner.url}' " +
            "(${winner.source}). Tried: ${tried.joinToString("; ")}"
        Log.i(TAG, "🎵 $healMsg")
        PersistentLog.info(LOG_TAG, healMsg)

        // CENTRAL heal — privileged, so it needs the stricter bar.
        val haHost = hostOf(
            prefs.connection.haBaseUrl?.takeIf { it.isNotEmpty() } ?: prefs.connection.haUrl
        )
        if (!LocalNetworkHostnames.isLocalHost(haHost)) {
            val why = "DROP: not publishing MA url '${winner.url}' to the household — this device " +
                "reached HA over a non-local host ($haHost), so its probe says nothing about the " +
                "home LAN. Healed locally only."
            Log.w(TAG, why)
            PersistentLog.warn(LOG_TAG, why)
            return Outcome(winner.url, winner.source, healedLocally = true, tried = tried)
        }
        if (prefs.connection.maApiToken.isEmpty()) {
            // The central store refuses a url-only update while it holds no token, so say so rather
            // than letting the publish disappear. (Integration side of that is held, not ours here.)
            val why = "DROP: not publishing MA url '${winner.url}' to the household — no MA token on " +
                "this device, and the central store needs a token alongside the url. Healed locally only."
            Log.w(TAG, why)
            PersistentLog.warn(LOG_TAG, why)
            return Outcome(winner.url, winner.source, healedLocally = true, tried = tried)
        }

        com.dashieapp.Dashie.halite.settings.schema.wiring.SettingsDialogWiring
            .saveCentralMaToken(prefs)
        val pubMsg = "Publishing healed MA url '${winner.url}' to the household central store " +
            "(HA reached locally at $haHost)"
        Log.i(TAG, "🎵 $pubMsg")
        PersistentLog.info(LOG_TAG, pubMsg)
        return Outcome(
            winner.url, winner.source, healedLocally = true, publishedCentrally = true, tried = tried
        )
    }

    /**
     * True when something answered HTTP at [url] — any status counts, including 4xx.
     *
     * The question is "is a server there", not "is it happy": MA answers `POST /api` with 401 for a
     * stale token, and that is still a reachable MA. Returns the status code, or null if the
     * connection itself failed.
     */
    private fun probe(url: String): Int? = try {
        val client = LocalHostsTrustingHttpClient.builder()
            .connectTimeout(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
        val request = okhttp3.Request.Builder().url("$url/").get().build()
        client.newCall(request).execute().use { it.code }
    } catch (e: Exception) {
        Log.d(TAG, "probe $url failed: ${e.javaClass.simpleName} ${e.message}")
        null
    }

    /** Rebuild [raw]'s host on MA's port, dropping any path. Null/blank in, empty out. */
    private fun deriveOnMaPort(raw: String?): String {
        val src = raw?.trim().orEmpty()
        if (src.isEmpty()) return ""
        return try {
            val parsed = URL(src)
            "${parsed.protocol}://${parsed.host}:$MA_DEFAULT_PORT"
        } catch (_: Exception) {
            ""
        }
    }

    private fun hostOf(raw: String?): String? = try {
        raw?.takeIf { it.isNotEmpty() }?.let { URL(it).host }
    } catch (_: Exception) {
        null
    }
}
