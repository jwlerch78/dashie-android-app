package com.dashieapp.Dashie.halite.smarthome.discovery.probes

import android.util.Log
import com.dashieapp.Dashie.halite.smarthome.tplink.KasaXor
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/**
 * TP-Link Kasa/Tapo discovery on BOTH ports, because the house has both generations (HC §17, 2026-09-28):
 *  - 9999: legacy XOR-obfuscated `get_sysinfo` → the HS105 answered here.
 *  - 20002: the newer query → the three HS220 dimmers answered here, advertising `KLAP` encryption, which means
 *    CONTROLLING them needs the family's TP-Link cloud login (HC §8). Discovery itself needs nothing.
 * Reference: python-kasa `kasa/discover.py`.
 */
class TplinkProbe(
    /** Limited broadcast plus the subnet's directed broadcast: some Android builds don't route 255.255.255.255 out Wi-Fi. */
    private val broadcasts: List<String> = listOf("255.255.255.255"),
) : Probe {
    override val name = "tplink"

    override fun run(timeoutMs: Long, emit: (Finding) -> Unit) {
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = 400
            val legacy = KasaXor.encrypt(LEGACY_QUERY.toByteArray())
            val sendAll = {
                for (b in broadcasts.distinct()) {
                    val addr = InetAddress.getByName(b)
                    socket.send(DatagramPacket(legacy, legacy.size, addr, LEGACY_PORT))
                    socket.send(DatagramPacket(NEW_QUERY, NEW_QUERY.size, addr, NEW_PORT))
                }
            }
            val buf = ByteArray(8192)
            val seen = HashSet<String>()
            val start = System.currentTimeMillis()
            val end = start + timeoutMs
            var sent = 0
            while (System.currentTimeMillis() < end) {
                // UDP broadcast replies get lost (09-29: one HS105 of five missed a scan), so ask SENDS times, spaced out.
                if (sent < SENDS && System.currentTimeMillis() >= start + sent * RESEND_GAP_MS) { runCatching(sendAll); sent++ }
                val packet = DatagramPacket(buf, buf.size)
                try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                val ip = packet.address.hostAddress ?: continue
                if (!seen.add("$ip:${packet.port}")) continue
                val data = packet.data.copyOf(packet.length)
                val finding = if (packet.port == LEGACY_PORT) parseLegacy(ip, data) else parseNew(ip, data)
                finding?.let(emit) ?: Log.w(TAG, "DROP: TP-Link reply from $ip:${packet.port} not parseable")
            }
        }
    }

    companion object {
        private const val TAG = "SmartHomeScan"
        const val LEGACY_PORT = 9999
        const val NEW_PORT = 20002
        const val SENDS = 3
        const val RESEND_GAP_MS = 1_500L
        const val LEGACY_QUERY = """{"system":{"get_sysinfo":{}}}"""
        val NEW_QUERY: ByteArray = "020000010000000000000000463cb5d3".chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        /** Pure: a 9999 reply → alias/model/type. */
        fun parseLegacy(ip: String, data: ByteArray): Finding? = runCatching {
            val info = JSONObject(String(KasaXor.decrypt(data))).getJSONObject("system").getJSONObject("get_sysinfo")
            Finding(ip, "tplink-legacy", buildMap {
                info.optString("alias").takeIf { it.isNotBlank() }?.let { put("name", it) }
                info.optString("model").takeIf { it.isNotBlank() }?.let { put("model", it) }
                (info.optString("mac").ifBlank { info.optString("mic_mac") }).takeIf { it.isNotBlank() }?.let { put("uid", it) }
                (info.optString("type").ifBlank { info.optString("mic_type") }).takeIf { it.isNotBlank() }?.let { put("type", it) }
            })
        }.getOrNull()

        /** Pure: a 20002 reply (16-byte header + JSON) → model/type/encryption. The alias is not in it. */
        fun parseNew(ip: String, data: ByteArray): Finding? = runCatching {
            val result = JSONObject(String(data, 16, data.size - 16)).getJSONObject("result")
            Finding(ip, "tplink-klap", buildMap {
                result.optString("device_model").takeIf { it.isNotBlank() }?.let { put("model", it) }
                result.optString("device_type").takeIf { it.isNotBlank() }?.let { put("type", it) }
                result.optString("mac").takeIf { it.isNotBlank() }?.let { put("uid", it) }
                result.optJSONObject("mgt_encrypt_schm")?.optString("encrypt_type")?.takeIf { it.isNotBlank() }
                    ?.let { put("encrypt", it) }
            })
        }.getOrNull()
    }
}
