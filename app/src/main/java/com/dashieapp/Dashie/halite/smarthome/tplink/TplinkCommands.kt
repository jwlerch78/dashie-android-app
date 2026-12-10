package com.dashieapp.Dashie.halite.smarthome.tplink

import android.util.Base64
import org.json.JSONObject
import java.util.UUID

/** A device's state as read back FROM the device (never from our own record). */
data class TplinkState(val on: Boolean, val brightness: Int?, val alias: String?)

/**
 * The two JSON families a TP-Link device speaks inside its transport (port of Swift `KasaCommands` + `SmartCommands`):
 * IOT `{"system":{…}}` (legacy XOR plugs, IOT.KLAP) and SMART method requests (SMART.*, e.g. John's HS220 =
 * SMART.KASASWITCH). Sending one family to the other is answered with an error, so a wrong family reads as
 * device_error, never as a switched light.
 */
sealed class CommandSet {
    abstract val read: ByteArray
    abstract fun relay(on: Boolean): ByteArray
    abstract fun brightness(percent: Int): ByteArray
    abstract fun ok(reply: ByteArray): Boolean
    abstract fun state(reply: ByteArray): TplinkState?

    object Iot : CommandSet() {
        override val read = """{"system":{"get_sysinfo":{}}}""".toByteArray()
        override fun relay(on: Boolean) = """{"system":{"set_relay_state":{"state":${if (on) 1 else 0}}}}""".toByteArray()
        override fun brightness(percent: Int) =
            """{"smartlife.iot.dimmer":{"set_brightness":{"brightness":${percent.coerceIn(1, 100)}}}}""".toByteArray()

        /** Every module's err_code is 0, and there is at least one. */
        override fun ok(reply: ByteArray): Boolean = runCatching {
            val obj = JSONObject(String(reply))
            val codes = obj.keys().asSequence().flatMap { m ->
                val mod = obj.optJSONObject(m) ?: return@flatMap emptySequence<Int>()
                mod.keys().asSequence().mapNotNull { mod.optJSONObject(it)?.takeIf { o -> o.has("err_code") }?.getInt("err_code") }
            }.toList()
            codes.isNotEmpty() && codes.all { it == 0 }
        }.getOrDefault(false)

        override fun state(reply: ByteArray): TplinkState? = runCatching {
            val info = JSONObject(String(reply)).getJSONObject("system").getJSONObject("get_sysinfo")
            if (info.optInt("err_code", 0) != 0 || !info.has("relay_state")) return null
            TplinkState(info.getInt("relay_state") == 1, info.optInt("brightness", -1).takeIf { it >= 0 },
                info.optString("alias").ifBlank { null })
        }.getOrNull()
    }

    class Smart(
        private val now: () -> Long = System::currentTimeMillis,
        private val terminalUuid: String = Base64.encodeToString(UUID.randomUUID().toString().toByteArray().copyOf(16), Base64.NO_WRAP),
    ) : CommandSet() {
        override val read: ByteArray get() = request("get_device_info", null)
        override fun relay(on: Boolean) = request("set_device_info", """{"device_on":$on}""")
        override fun brightness(percent: Int) = request("set_device_info", """{"brightness":${percent.coerceIn(1, 100)}}""")

        /** Byte-for-byte the shape Swift `SmartCommands.request` builds (the vectors pin it). */
        internal fun request(method: String, params: String?): ByteArray {
            val s = StringBuilder("""{"method":"$method","request_time_milis":${now()},"terminal_uuid":"$terminalUuid"""")
            if (params != null) s.append(""","params":$params""")
            return s.append("}").toString().toByteArray()
        }

        override fun ok(reply: ByteArray): Boolean = runCatching { JSONObject(String(reply)).getInt("error_code") == 0 }.getOrDefault(false)

        override fun state(reply: ByteArray): TplinkState? = runCatching {
            val obj = JSONObject(String(reply))
            if (obj.getInt("error_code") != 0) return null
            val r = obj.getJSONObject("result")
            if (!r.has("device_on")) return null
            val alias = r.optString("nickname").ifBlank { null }?.let { String(Base64.decode(it, Base64.DEFAULT)) }
            TplinkState(r.getBoolean("device_on"), r.optInt("brightness", -1).takeIf { it >= 0 }, alias)
        }.getOrNull()
    }
}
