package com.dashieapp.Dashie.halite.smarthome.discovery.probes

import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL

/**
 * SSDP M-SEARCH client (UPnP): TVs, Sonos, Roku, WeMo, routers, Hue bridges (older firmware). The app's
 * [com.dashieapp.Dashie.api.DashieSsdpService] is a RESPONDER that advertises the tablet; this is the other
 * direction and shares nothing with it but the multicast group.
 */
class SsdpProbe : Probe {
    override val name = "ssdp"

    override fun run(timeoutMs: Long, emit: (Finding) -> Unit) {
        DatagramSocket().use { socket ->
            socket.soTimeout = 400
            val msg = M_SEARCH.toByteArray()
            val buf = ByteArray(8192)
            val seen = HashSet<String>()
            val start = System.currentTimeMillis()
            val end = start + timeoutMs
            var sent = 0
            while (System.currentTimeMillis() < end) {
                // Sent three times: one lost multicast packet must not cost a device (09-29, TP-Link lost one the same way).
                if (sent < SENDS && System.currentTimeMillis() >= start + sent * RESEND_GAP_MS) {
                    runCatching { socket.send(DatagramPacket(msg, msg.size, InetAddress.getByName(GROUP), PORT)) }; sent++
                }
                val packet = DatagramPacket(buf, buf.size)
                try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                val ip = packet.address.hostAddress ?: continue
                val f = parseResponse(ip, String(packet.data, 0, packet.length))
                if (f == null) { Log.w(TAG, "DROP: SSDP reply from $ip not an HTTP 200"); continue }
                // One device answers once per service type; the first reply carries the SERVER and LOCATION we need.
                if (seen.add(ip)) emit(withDescription(f))
            }
        }
    }

    /**
     * The device's own UPnP description (the LOCATION url) holds the name the family gave it — `friendlyName` — plus
     * manufacturer and model. One unauthenticated GET on the LAN; on any failure the bare finding is kept.
     */
    private fun withDescription(f: Finding): Finding {
        val url = f.fields["location"]?.takeIf { it.startsWith("http://") } ?: return f
        val xml = runCatching {
            (URL(url).openConnection() as HttpURLConnection).run {
                connectTimeout = 1_500; readTimeout = 1_500
                try { inputStream.use { it.bufferedReader().readText().take(64 * 1024) } } finally { disconnect() }
            }
        }.getOrElse { Log.w(TAG, "DROP: SSDP description $url unreadable: $it"); return f }
        return f.copy(fields = f.fields + parseDescription(xml))
    }

    companion object {
        private const val TAG = "SmartHomeScan"
        const val GROUP = "239.255.255.250"
        const val PORT = 1900
        const val SENDS = 3
        const val RESEND_GAP_MS = 1_500L
        const val M_SEARCH = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n"

        /** Pure: an HTTP-over-UDP reply → its SERVER / ST / USN / LOCATION headers. */
        fun parseResponse(ip: String, text: String): Finding? {
            val lines = text.split("\r\n", "\n")
            if (lines.firstOrNull()?.contains(" 200 ") != true) return null
            val headers = lines.drop(1).mapNotNull { l ->
                val i = l.indexOf(':'); if (i <= 0) null else l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim()
            }.toMap()
            return Finding(ip, "ssdp", headers.filterKeys { it in setOf("server", "st", "usn", "location") })
        }

        /** Pure: a UPnP device description → friendlyName / manufacturer / modelName, blanks dropped. */
        fun parseDescription(xml: String): Map<String, String> =
            listOf("friendlyName", "manufacturer", "modelName").mapNotNull { tag ->
                Regex("<$tag>(.*?)</$tag>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)?.trim()
                    ?.takeIf { it.isNotEmpty() }?.let { tag to it }
            }.toMap()
    }
}
