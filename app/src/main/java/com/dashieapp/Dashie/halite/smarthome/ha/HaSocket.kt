package com.dashieapp.Dashie.halite.smarthome.ha

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** HA refused the token (auth_invalid): `ha_signed_out`. */
class HaAuthRejected : Exception("auth_invalid")
/** No socket, or no answer in time: `unreachable`. */
class HaUnreachable(msg: String) : Exception(msg)

/**
 * One authenticated Home Assistant WebSocket session, the tablet's twin of `HaSocket` in HaClient.swift: open, auth with
 * the token, run `commands` in order, close. Returns each command's `result`. A command HA answers `success:false`
 * throws a plain exception (`device_error`).
 */
fun interface HaSocket {
    fun run(base: String, accessToken: String, commands: List<JSONObject>): List<Any?>
}

/** The real socket: one short-lived OkHttp WebSocket per call. Blocking; never on the main thread. */
class OkHttpHaSocket(
    private val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).build(),
    private val timeoutMs: Long = 10_000,
) : HaSocket {

    override fun run(base: String, accessToken: String, commands: List<JSONObject>): List<Any?> {
        val wsUrl = base.trimEnd('/').replace("https://", "wss://").replace("http://", "ws://") + "/api/websocket"
        if (!wsUrl.startsWith("ws")) throw HaUnreachable("no scheme in HA origin")
        val results = arrayOfNulls<Any?>(commands.size)
        var received = 0
        var failure: Exception? = null
        val done = CountDownLatch(1)

        val listener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (msg.optString("type")) {
                    "auth_required" -> webSocket.send(JSONObject().put("type", "auth").put("access_token", accessToken).toString())
                    "auth_invalid" -> { failure = HaAuthRejected(); done.countDown() }
                    "auth_ok" -> commands.forEachIndexed { i, c -> webSocket.send(JSONObject(c.toString()).put("id", i + 1).toString()) }
                    "result" -> {
                        val i = msg.optInt("id") - 1
                        if (i !in commands.indices) return
                        if (!msg.optBoolean("success")) {
                            failure = Exception("HA refused ${commands[i].optString("type")}: ${msg.optJSONObject("error")?.optString("code")}")
                            done.countDown(); return
                        }
                        results[i] = msg.opt("result")
                        if (++received == commands.size) done.countDown()
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (failure == null) failure = HaUnreachable("${t.javaClass.simpleName}: ${t.message}")
                done.countDown()
            }
        }

        val ws = runCatching { http.newWebSocket(Request.Builder().url(wsUrl).build(), listener) }
            .getOrElse { throw HaUnreachable("could not open $wsUrl: ${it.message}") }
        try {
            if (!done.await(timeoutMs, TimeUnit.MILLISECONDS)) throw HaUnreachable("no answer in ${timeoutMs}ms")
            failure?.let { throw it }
            return results.toList()
        } finally {
            ws.close(1000, null)
        }
    }
}
