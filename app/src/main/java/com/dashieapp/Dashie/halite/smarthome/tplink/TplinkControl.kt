package com.dashieapp.Dashie.halite.smarthome.tplink

import android.util.Log
import org.json.JSONObject

/**
 * The tablet's TP-Link control: THE entry point for reading, switching and dimming one device (HC 10-26, structure
 * HC-STRUCTURE-20261026_TABLET_TPLINK_CONTROL.md; port of Swift `HomeService.perform`).
 *
 * Args and replies are the plugin's `perform` method EXACTLY (tools/smart-home-fixtures/dashie-home-plugin.json), so the
 * widget's JS sends the same request on a tablet as on a phone:
 *   args  {scope, ip, via: legacy|klap, lv: 1|2|null, family: iot|smart, action: read|relay|brightness, value}
 *   reply {ok:true, state:{on, brightness?, alias?}}  ·  {ok:false, reason: not_signed_in|wrong_sign_in|unreachable|device_error}
 * Every ok reply carries the state the DEVICE confirmed after the action (a read-back), never our own guess.
 * A KLAP device with no keys for `scope` still gets a handshake: an unbound device accepts Kasa's default keys; a bound
 * one answers no_matching_key, which becomes not_signed_in (no keys) or wrong_sign_in (keys that don't match).
 */
class TplinkControl(
    private val keysFor: (scope: String) -> TplinkKeys?,
    private val klapTransport: (ip: String) -> KlapTransport = ::OkHttpKlapTransport,
    private val legacy: KasaLegacyClient = KasaLegacyClient(),
    private val smart: () -> CommandSet = { CommandSet.Smart() },
) {
    fun perform(args: JSONObject, source: String): JSONObject {
        val req = parse(args) ?: return fail("device_error", "bad_args", source)
        val keys = if (req.via == "klap") keysFor(req.scope) else null
        return try {
            val send: (ByteArray) -> ByteArray
            val cmds: CommandSet
            if (req.via == "legacy") {
                send = { legacy.send(it, req.ip) }
                cmds = CommandSet.Iot
            } else {
                val c = KlapClient(klapTransport(req.ip)).connect(req.lv, keys)
                send = { c.request(it) }
                cmds = if (req.family == "smart") smart() else CommandSet.Iot
            }
            val reply = when (req.action) {
                "relay" -> send(cmds.relay(req.value as Boolean))
                "brightness" -> send(cmds.brightness(req.value as Int))
                else -> null
            }
            if (reply != null && !cmds.ok(reply)) return fail("device_error", "device_refused", source)
            val state = cmds.state(send(cmds.read))
            if (req.action != "read") Log.i(TAG, "SMARTHOME_TPLINK_SET ok=${state != null} proto=${req.via} source=$source")
            if (state == null) fail("device_error", "unreadable_state", source) else ok(state)
        } catch (_: KlapNoMatchingKeyException) {
            fail(if (keys == null) "not_signed_in" else "wrong_sign_in", "no_matching_key", source)
        } catch (e: Exception) {
            fail("unreachable", e.javaClass.simpleName, source)
        }
    }

    private class Req(val scope: String, val ip: String, val via: String, val lv: Int?, val family: String, val action: String, val value: Any?)

    /** Null on anything the contract doesn't allow: a malformed request is refused, never guessed at. */
    private fun parse(a: JSONObject): Req? {
        val via = a.optString("via").takeIf { it == "legacy" || it == "klap" } ?: return null
        val action = a.optString("action").takeIf { it in setOf("read", "relay", "brightness") } ?: return null
        val ip = a.optString("ip").takeIf { IPV4.matches(it) } ?: return null
        val value: Any? = when (action) {
            "relay" -> (a.opt("value") as? Boolean) ?: return null
            "brightness" -> (a.opt("value") as? Number)?.toInt()?.coerceIn(1, 100) ?: return null
            else -> null
        }
        val lv = if (a.isNull("lv")) null else a.optInt("lv", 0).takeIf { it == 1 || it == 2 }
        val family = a.optString("family", "iot").ifBlank { "iot" }.takeIf { it == "iot" || it == "smart" } ?: return null
        return Req(a.optString("scope"), ip, via, lv, family, action, value)
    }

    private fun ok(s: TplinkState) = JSONObject().put("ok", true).put("state", JSONObject().put("on", s.on).apply {
        s.brightness?.let { put("brightness", it) }
        s.alias?.let { put("alias", it) }
    })

    /** The reason goes to the widget; `why` only to the log (an exception class name, never a key, IP or body). */
    private fun fail(reason: String, why: String, source: String): JSONObject {
        Log.w(TAG, "SMARTHOME_TPLINK_SET ok=false reason=$reason why=$why source=$source")
        return JSONObject().put("ok", false).put("reason", reason)
    }

    companion object {
        private const val TAG = "SmartHomeTplink"
        private val IPV4 = Regex("""^(\d{1,3}\.){3}\d{1,3}$""")
    }
}
