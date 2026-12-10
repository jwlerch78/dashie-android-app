package com.dashieapp.Dashie.halite.sports

import android.util.Log
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Fetch one ESPN slate on behalf of the page, because the page cannot.
 *
 * 🔴 WHY THIS EXISTS — one measured fact. `User-Agent` is a **forbidden header** in `fetch`/XHR, so a
 * request from the WebView always carries the WebView's own browser-shaped string, and ESPN **403s**
 * every browser-shaped user agent. CORS is wide open (`access-control-allow-origin: *`), so CORS was
 * never the obstacle. There is no configuration in which the dashboard's own JS reaches ESPN, which is
 * what forces a native transport. Plan: `20260921_DEVICE_DIRECT_ESPN_STRUCTURE.md`, approved by John.
 *
 * 🔴 IT IS A DUMB PIPE AND MUST STAY ONE. It does not know what a game is, does not parse, and has no
 * sports vocabulary beyond the host it is allowed to talk to. The parser lives in the gateway and is
 * the ONLY parser — duplicating it here would be a hand-mirror of ~950 lines of nontrivial logic
 * across the JS/Kotlin boundary. If this file ever grows a notion of a "score", something has gone
 * wrong upstream of it.
 *
 * ⚠️ NO `User-Agent` IS SET, DELIBERATELY, AND "FIXING" THAT BREAKS THE FEED. John ruled okhttp
 * (2026-09-21: *"I don't see any advantage to not using okhttp"*), and OkHttp's `BridgeInterceptor`
 * already supplies `User-Agent: okhttp/<version>` when a request carries none — so leaving it unset
 * makes the string TRUE about this client rather than a hardcoded claim that rots the day the
 * dependency moves. The allow-list is token-based and version-insensitive; measured 2026-09-21, each
 * over two runs:
 *     200 → `okhttp` · `okhttp/4.9.3` · `okhttp/4.12.0` · `okhttp/5.0.0` · `okhttp/99.0.0-SNAPSHOT`
 *     403 → a Chrome/WebView string · `Dashie/1.1.5` · `Dashie/1.1.5 (+https://dashieapp.com)` · none at all
 * ⇒ A dependency bump cannot break this. A hardcoded or "polite" user agent can, and the failure looks
 * like ESPN blocking Dashie rather than like a string edit.
 */
object EspnDirectFetcher {

    private const val TAG = "SportsDirect"

    /** The only host this may be pointed at. The URL comes from our own gateway; this is the backstop. */
    const val ALLOWED_HOST = "site.api.espn.com"

    /** Below the page's own 15 s ceiling, so a native timeout reports as one rather than as a JS timeout. */
    private const val TIMEOUT_S = 10L

    /**
     * ~5× the largest real slate (an NFL Sunday scoreboard measured 268,800 bytes on 2026-09-21).
     *
     * 🔴 The body is read with a LIMIT rather than read-then-checked: `body.string()` on an unbounded
     * response allocates whatever the far end sends, so a check afterwards has already paid for the
     * thing it refuses.
     */
    private const val MAX_BYTES = 1_500_000L

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(TIMEOUT_S, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_S, TimeUnit.SECONDS)
            .callTimeout(TIMEOUT_S, TimeUnit.SECONDS)
            .build()
    }

    /**
     * The envelope handed back to JS.
     *
     * 🔴 THE SAME KEY SET `callHAProxy` EMITS — `{requestId, success, status, data|error}` — on purpose:
     * one envelope vocabulary in the codebase, two transports. Registered in `JS_KOTLIN_CONTRACTS.md`
     * with a gate that compares the KEY SETS of both emitters, because a check that merely greps for
     * `"requestId"` passes while one side emits `ok` and the other `success` — which is the drift.
     */
    fun envelope(requestId: String, success: Boolean, status: Int, data: String?, error: String?): String =
        JSONObject().apply {
            put("requestId", requestId)
            put("success", success)
            put("status", status)
            if (data != null) put("data", data)
            if (error != null) put("error", error)
        }.toString()

    /**
     * The request this class sends. Extracted so the user-agent decision is ASSERTABLE rather than
     * reviewable: `fetch` only talks to [ALLOWED_HOST], so a test cannot point it at a local server
     * without weakening the gate it is also supposed to prove.
     *
     * 🔴 NO `User-Agent` HEADER IS SET HERE, ON PURPOSE. OkHttp's `BridgeInterceptor` supplies
     * `okhttp/<version>` when a request carries none, which is what makes the string true rather than
     * a hardcoded claim. Setting a branded one 403s the endpoint — see the class note's table.
     */
    fun buildRequest(url: String): Request =
        Request.Builder().url(url).header("Accept", "application/json").build()

    /** Is this a URL we are willing to fetch? Pure, so the refusal is testable without a network. */
    fun hostAllowed(url: String): Boolean = try {
        java.net.URI(url).host == ALLOWED_HOST
    } catch (_: Exception) {
        false
    }

    /**
     * Fetch [url] and hand the raw bytes back through [deliver], on a background thread.
     *
     * 🔴 EVERY FAILURE IS WRITTEN TO [PersistentLog], NOT ONLY logcat, AND THAT IS THE POINT OF THE
     * CLASS AS MUCH AS THE FETCH IS. A device-direct fetch fails in ways a server-side proxy never did
     * — captive portals, IPv6-only networks, an ESPN 403 on one household's ISP — and a JS-side error
     * field that renders as an empty card gives a field report of "sports stopped working" with nothing
     * to read. Precedent (A, D-027, 2026-09-21): the wake path logged with `Log.i` only, so **no wake
     * event had ever reached prod diagnostics** and a broken device was indistinguishable from a quiet
     * one. `PersistentLog` is what `device_cmd → diagnostics_reports` can actually retrieve.
     */
    fun fetch(requestId: String, url: String, deliver: (String) -> Unit) {
        if (!hostAllowed(url)) {
            val why = "refused host in $url (only $ALLOWED_HOST)"
            Log.w(TAG, "DROP: SPORTS-ESPN-DIRECT $why")
            PersistentLog.warn(TAG, "DROP: SPORTS-ESPN-DIRECT $why")
            deliver(envelope(requestId, false, 0, null, why))
            return
        }
        Thread {
            val started = System.currentTimeMillis()
            try {
                val request = buildRequest(url)
                http.newCall(request).execute().use { response ->
                    val body = response.body?.source()?.let { source ->
                        source.request(MAX_BYTES + 1)
                        val buffered = source.buffer
                        if (buffered.size > MAX_BYTES) null else buffered.readUtf8()
                    }
                    val ms = System.currentTimeMillis() - started
                    when {
                        !response.isSuccessful -> {
                            val why = "http-${response.code}"
                            Log.w(TAG, "DROP: SPORTS-ESPN-DIRECT $why in ${ms}ms — $url")
                            PersistentLog.warn(TAG, "DROP: SPORTS-ESPN-DIRECT $why host=$ALLOWED_HOST ${ms}ms")
                            deliver(envelope(requestId, false, response.code, null, why))
                        }
                        body == null -> {
                            // Over the ceiling, or a body that could not be read. Both are a refusal
                            // rather than a success with nothing in it: a 200 carrying no usable body
                            // would be uploaded, refused by the gateway, and blamed on the wrong layer.
                            val why = "body over ${MAX_BYTES}B or unreadable"
                            Log.w(TAG, "DROP: SPORTS-ESPN-DIRECT $why")
                            PersistentLog.warn(TAG, "DROP: SPORTS-ESPN-DIRECT $why")
                            deliver(envelope(requestId, false, response.code, null, why))
                        }
                        else -> {
                            // The success line is INFO in both logs: a fleet reading needs the positive
                            // case too, or "no failures" is indistinguishable from "never ran".
                            Log.i(TAG, "SPORTS-ESPN-DIRECT: fetched ${response.code} in ${ms}ms bytes=${body.length}")
                            PersistentLog.info(TAG, "SPORTS-ESPN-DIRECT: fetched ${response.code} in ${ms}ms bytes=${body.length}")
                            deliver(envelope(requestId, true, response.code, body, null))
                        }
                    }
                }
            } catch (e: IOException) {
                val why = e.message ?: e.javaClass.simpleName
                Log.w(TAG, "DROP: SPORTS-ESPN-DIRECT transport failed — $why")
                PersistentLog.warn(TAG, "DROP: SPORTS-ESPN-DIRECT transport failed — $why")
                deliver(envelope(requestId, false, 0, null, why))
            } catch (e: Exception) {
                // Anything else must still ANSWER. An unanswered request is a 15-second hang on the
                // page followed by a timeout that names the wrong cause.
                val why = "${e.javaClass.simpleName}: ${e.message}"
                Log.w(TAG, "DROP: SPORTS-ESPN-DIRECT unexpected — $why")
                PersistentLog.warn(TAG, "DROP: SPORTS-ESPN-DIRECT unexpected — $why")
                deliver(envelope(requestId, false, 0, null, why))
            }
        }.start()
    }
}
