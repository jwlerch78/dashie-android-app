package com.dashieapp.Dashie.halite.smarthome.discovery.probes

import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.UUID

/**
 * ONVIF WS-Discovery: one SOAP Probe to 239.255.255.250:3702, cameras answer with a ProbeMatch carrying their
 * service address (XAddrs) and Scopes (…/name/C120, …/hardware/C120). Verified against John's two Tapo C120s
 * from a Mac on 2026-09-28 (HC §17); the same probe finds Reolink, Amcrest, Dahua, Hikvision white labels.
 */
class OnvifProbe : Probe {
    override val name = "onvif"

    override fun run(timeoutMs: Long, emit: (Finding) -> Unit) {
        DatagramSocket().use { socket ->
            socket.soTimeout = 400
            val body = probeMessage().toByteArray()
            socket.send(DatagramPacket(body, body.size, InetAddress.getByName(GROUP), PORT))
            val buf = ByteArray(65_535)
            val end = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < end) {
                val packet = DatagramPacket(buf, buf.size)
                try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                val ip = packet.address.hostAddress ?: continue
                parseProbeMatch(ip, String(packet.data, 0, packet.length))?.let(emit)
                    ?: Log.w(TAG, "DROP: ONVIF reply from $ip had no ProbeMatch")
            }
        }
    }

    companion object {
        private const val TAG = "SmartHomeScan"
        const val GROUP = "239.255.255.250"
        const val PORT = 3702

        fun probeMessage(): String =
            """<?xml version="1.0" encoding="UTF-8"?><e:Envelope xmlns:e="http://www.w3.org/2003/05/soap-envelope" """ +
                """xmlns:w="http://schemas.xmlsoap.org/ws/2004/08/addressing" xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery" """ +
                """xmlns:dn="http://www.onvif.org/ver10/network/wsdl"><e:Header><w:MessageID>uuid:${UUID.randomUUID()}</w:MessageID>""" +
                """<w:To e:mustUnderstand="true">urn:schemas-xmlsoap-org:ws:2005:04:discovery</w:To>""" +
                """<w:Action e:mustUnderstand="true">http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</w:Action></e:Header>""" +
                """<e:Body><d:Probe><d:Types>dn:NetworkVideoTransmitter</d:Types></d:Probe></e:Body></e:Envelope>"""

        /** Pure: a ProbeMatch reply → the service address plus the name/hardware scopes. Null if not a match. */
        fun parseProbeMatch(ip: String, xml: String): Finding? {
            if (!xml.contains("ProbeMatch")) return null
            val xaddrs = Regex("<[^>]*XAddrs>([^<]+)<").find(xml)?.groupValues?.get(1)?.trim()
            val scopes = Regex("<[^>]*Scopes>([^<]+)<").find(xml)?.groupValues?.get(1)?.split(Regex("\\s+")).orEmpty()
            fun scope(key: String) = scopes.firstOrNull { it.contains("/$key/") }
                ?.substringAfter("/$key/")?.let { java.net.URLDecoder.decode(it, "UTF-8") }
            val fields = buildMap {
                xaddrs?.let { put("xaddrs", it) }
                Regex("<[^>]*EndpointReference>\\s*<[^>]*Address>([^<]+)<").find(xml)?.groupValues?.get(1)?.trim()?.let { put("uid", it) }
                scope("name")?.let { put("name", it) }
                scope("hardware")?.let { put("hardware", it) }
                scope("location")?.let { put("location", it) }
            }
            return Finding(ip, "onvif", fields)
        }
    }
}
