package com.dashieapp.Dashie.halite.smarthome.relay

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import com.dashieapp.Dashie.halite.smarthome.keys.FeedCredentialSeeder
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * The relay's media engine (decision 5): go2rtc, hosted by [Go2rtcService] in its own process and driven over its
 * loopback API from Dashie's process. One go2rtc stream PER SESSION (`relay-<session id>`, the offer nonce), so a revoke
 * or an end deletes exactly that viewer's stream (relay structure §3 containment).
 *   answer: bind (first session) → PUT /api/streams (the camera's RTSP URL WITH its login, held only in go2rtc's memory)
 *           → POST /api/webrtc (WHEP: offer SDP in, answer SDP out, candidates inside: non-trickle)
 *   stop:   DELETE /api/streams; the last stop unbinds, which ends the go2rtc process
 * Blocking: call off the main thread (RelayService runs on the relay worker). Every failure is a logged DROP and a null
 * answer, which RelayService turns into `media_failed`. Never logs a URL or the secret.
 */
class Go2rtcMedia(private val context: Context) : RelayService.RelayMedia {
    private val app = context.applicationContext
    private val http = OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    private var conn: ServiceConnection? = null
    private var port = 0
    private var auth = ""
    private val live = mutableSetOf<String>()
    private val playing = mutableSetOf<String>()

    @Synchronized override fun answer(sessionId: String, cameraRef: String, offerSdp: String): String? {
        val source = cameraUrl(cameraRef) ?: return drop("no rtsp source for ref=$cameraRef")
        if (!ensureUp()) return drop("go2rtc did not come up")
        val name = streamName(sessionId)
        val put = call(Request.Builder().url(api("api/streams") { addQueryParameter("name", name).addQueryParameter("src", source) })
            .put(ByteArray(0).toRequestBody()))
        if (put?.first !in 200..299) return drop("stream create failed status=${put?.first}").also { release(sessionId) }
        live += sessionId
        val ans = call(Request.Builder().url(api("api/webrtc") { addQueryParameter("src", name) })
            .post(offerSdp.toRequestBody(SDP)))
        if (ans?.first != 201 || ans.second.isBlank()) return drop("webrtc answer failed status=${ans?.first}").also { stop(sessionId) }
        PersistentLog.info(TAG, "SMARTHOME_GO2RTC_ANSWERED session=$sessionId ref=$cameraRef")
        return ans.second
    }

    @Synchronized override fun stop(sessionId: String) {
        if (sessionId !in live) return
        call(Request.Builder().url(api("api/streams") { addQueryParameter("src", streamName(sessionId)) }).delete())
        release(sessionId)
    }

    /** PLAYING once go2rtc is SENDING to this session's viewer (its senders start only on PeerConnection Connected,
     *  i.e. ICE + DTLS done: pkg/webrtc/conn.go:132-139); GONE when a viewer seen playing is no longer a consumer. */
    @Synchronized override fun state(sessionId: String): RelayService.MediaState {
        // D-301: (a) and (b) below are the reads that could not be taken at all, so they are loud. The `else` at the end
        // is the NORMAL pre-play state (attached, nothing sent yet) and stays quiet.
        if (sessionId !in live) return unread(sessionId, "not_live")
        val res = call(Request.Builder().url(api("api/streams") { addQueryParameter("src", streamName(sessionId)) }).get())
        if (res?.first != 200) return unread(sessionId, res?.let { "status=${it.first}" } ?: "unreachable")
        unread.hit(sessionId)
        val body = res.second
        PersistentLog.info(TAG, stateLine(sessionId, body))
        val consumers = runCatching { JSONObject(body).optJSONArray("consumers") }.getOrNull()
        return when {
            sending(body) -> { playing += sessionId
                if (trackSend(sessionId, sentTotal(body))) RelayService.MediaState.STALLED else RelayService.MediaState.PLAYING }
            sessionId in playing && (consumers == null || consumers.length() == 0) -> RelayService.MediaState.GONE
            else -> RelayService.MediaState.UNKNOWN
        }
    }

    private val unread = RelayMisses("SMARTHOME_GO2RTC_STATE_UNREAD")
    private fun unread(sessionId: String, why: String): RelayService.MediaState {
        unread.line(sessionId, why)?.let { PersistentLog.warn(TAG, it) }
        return RelayService.MediaState.UNKNOWN
    }

    // D-301, the frozen-but-attached viewer: bytes_send is cumulative, so a stalled stream still reads PLAYING. After the
    // latch, a total unchanged from the previous good read is a stall. INFO, not DROP: it is a state observation, and a
    // real low-fps or static camera may legitimately pause (O 10-18). N=5 was chosen against 77 live polls on 10-17/18
    // with 0 zero-delta polls and a smallest step of ~23.5 KB.
    private val stall = RelayMisses("SMARTHOME_GO2RTC_SEND_STALLED", firstAt = STALL_POLLS, drop = false)
    private val lastSent = HashMap<String, Long>()
    /** True once the sender has not moved for [STALL_POLLS] reads: the session is then STALLED (D-301: excluded from the
     *  viewer cap, not ended - a viewer is known to be there and the camera may recover). */
    private fun trackSend(sessionId: String, total: Long): Boolean {
        if (!stalled(lastSent.put(sessionId, total), total)) { stall.hit(sessionId); return false }
        stall.line(sessionId, detail = "bytes_send=$total")?.let { PersistentLog.info(TAG, it) }
        return stall.count(sessionId) >= STALL_POLLS
    }

    private fun release(sessionId: String) {
        unread.hit(sessionId); stall.hit(sessionId); lastSent -= sessionId
        playing -= sessionId
        live -= sessionId
        if (live.isEmpty()) conn?.let { runCatching { app.unbindService(it) } }.also { conn = null }
    }

    /** Bind once and wait for the API to answer. A fresh port + secret per process start. */
    private fun ensureUp(): Boolean {
        if (conn != null && ready()) return true
        conn?.let { runCatching { app.unbindService(it) } }.also { conn = null }   // bound but silent: start over
        port = ServerSocket(0).use { it.localPort }
        val secret = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        auth = Credentials.basic(Go2rtcService.USER, secret)
        val c = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName, b: IBinder) {}
            override fun onServiceDisconnected(n: ComponentName) {   // its process died: every session is over
                // D-301: the line above states an invariant this does NOT implement - the sessions stay live (and hold
                // their viewer slots) until something else ends them. Logged with their ids so that is visible.
                PersistentLog.warn(TAG, "DROP: SMARTHOME_GO2RTC process died with ${live.size} live session(s) sessions=${live.joinToString(",")} (not ended here, D-301)")
            }
        }
        val intent = Intent(app, Go2rtcService::class.java).putExtra(Go2rtcService.EXTRA_PORT, port).putExtra(Go2rtcService.EXTRA_SECRET, secret)
        if (!app.bindService(intent, c, Context.BIND_AUTO_CREATE)) return false
        conn = c
        repeat(50) { if (ready()) return true; Thread.sleep(100) }
        return false
    }

    private fun ready() = call(Request.Builder().url(api("api") {}).get())?.first == 200

    private fun api(path: String, q: HttpUrl.Builder.() -> Unit): HttpUrl =
        HttpUrl.Builder().scheme("http").host("127.0.0.1").port(port).addPathSegments(path).apply(q).build()

    /** (status, body) or null on a transport error. */
    private fun call(b: Request.Builder): Pair<Int, String>? = runCatching {
        http.newCall(b.header("Authorization", auth).build()).execute().use { it.code to (it.body?.string() ?: "") }
    }.getOrNull()

    /** The camera's RTSP URL with its login: the local feed rule keeps it; else the login from [CredentialStore]. */
    private fun cameraUrl(ref: String): String? {
        val id = ref.removePrefix(FeedCredentialSeeder.PREFIX)
        val rule = VideoFeedPreferences(app).getRules().firstOrNull { it.optString("id") == id && it.optString("streamSourceType") == "rtsp" }
        val url = rule?.optString("streamSourceUrl")?.takeIf { it.startsWith("rtsp://") } ?: return null
        return FeedCredentialSeeder.withStoredLogin(url, id, CredentialStore(app))
    }

    private fun drop(why: String): String? { PersistentLog.warn(TAG, "DROP: SMARTHOME_GO2RTC $why"); return null }

    companion object {
        private const val TAG = "SmartHomeRelay"
        private val SDP = "application/sdp".toMediaType()
        fun streamName(sessionId: String) = "relay-$sessionId"
        private val LABEL = Regex("[A-Za-z0-9/_.-]{1,32}")

        /**
         * One line per poll of a live session: did go2rtc's camera pull deliver (producer bytes_recv) and did it send to
         * the viewer (webrtc bytes_send)? Placing a failed session needs both (10-17 leg 2: "no bytes sent" alone could
         * not tell a dead pull from a dead transport). 🔴 COUNTS ONLY: this body carries the producer URL WITH the
         * camera login (measured 10-15), so no URL, SDP or raw body may reach the log.
         */
        internal fun stateLine(sessionId: String, body: String): String {
            val j = runCatching { JSONObject(body) }.getOrNull()
                ?: return "SMARTHOME_GO2RTC_STATE session=$sessionId unparsed len=${body.length}"
            fun sum(a: org.json.JSONArray?, f: String) = a?.let { (0 until it.length()).sumOf { i -> it.optJSONObject(i)?.optLong(f) ?: 0L } } ?: 0L
            val p = j.optJSONArray("producers"); val c = j.optJSONArray("consumers")
            // The consumers' format_name as go2rtc reports it ("webrtc/whep", read 10-17 on vc417). No longer a gate (see
            // [sending]); logged so an unexpected extra consumer shows up here instead of being silently counted. A label, not a
            // secret; still logged only WHOLE and only if it looks like a label, else "?" (masking would let a URL's login through).
            val formats = c?.let { a -> (0 until a.length()).map { i -> a.optJSONObject(i)?.optString("format_name").orEmpty() } }
                ?.joinToString(",") { if (LABEL.matches(it)) it else "?" } ?: ""
            return "SMARTHOME_GO2RTC_STATE session=$sessionId producers=${p?.length() ?: 0} producer_bytes_recv=${sum(p, "bytes_recv")} " +
                "consumers=${c?.length() ?: 0} bytes_send=${sum(c, "bytes_send")} formats=[$formats]"
        }

        /**
         * D-294: is go2rtc sending to this session's viewer? Any consumer with bytes_send > 0, whatever its label. The stream is
         * per session (`relay-<nonce>`) and its only consumer is the one our own POST /api/webrtc creates, so the stream IS the
         * identity. The old `format_name == "webrtc"` gate could never be true (go2rtc says "webrtc/whep"), so PLAYING never
         * fired and the deadline tore down every working stream at ~15 s, media included (vc417 leg, 10-17).
         */
        // The phone's frozen-picture threshold (relay-stall-watch.js FROZEN_MS = 5 s) was chosen to match this so both ends
        // call a stall at the same instant (D-301(b), 10-18). Deliberate, not a contract: they may legitimately diverge.
        const val STALL_POLLS = 5

        /** D-301: the sender did not move since the previous good read (no previous read is not a stall). */
        internal fun stalled(prev: Long?, now: Long): Boolean = prev != null && now == prev

        /** Sum of bytes_send over this session's consumers; counts only. */
        internal fun sentTotal(body: String): Long {
            val c = runCatching { JSONObject(body).optJSONArray("consumers") }.getOrNull() ?: return 0L
            return (0 until c.length()).sumOf { c.optJSONObject(it)?.optLong("bytes_send") ?: 0L }
        }

        internal fun sending(body: String): Boolean {
            val c = runCatching { JSONObject(body).optJSONArray("consumers") }.getOrNull() ?: return false
            return (0 until c.length()).any { (c.optJSONObject(it)?.optLong("bytes_send") ?: 0L) > 0L }
        }

        /** Whether this APK carries the library for an ABI this device runs, read from the APK's zip entries (it is
         *  stored unextracted). Never loads it: loading happens only in the :go2rtc process. */
        fun availableIn(context: Context): Boolean = runCatching {
            java.util.zip.ZipFile(context.applicationInfo.sourceDir).use { z ->
                android.os.Build.SUPPORTED_ABIS.any { z.getEntry("lib/$it/libgo2rtc.so") != null }
            }
        }.getOrDefault(false)
    }
}
