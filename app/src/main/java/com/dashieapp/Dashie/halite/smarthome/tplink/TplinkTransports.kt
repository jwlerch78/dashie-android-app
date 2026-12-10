package com.dashieapp.Dashie.halite.smarthome.tplink

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * KLAP over plain HTTP to `http://<ip>/app/...` (port of Swift `URLSessionKlapTransport`): no cookie jar, no cache, short
 * timeouts; the session cookie is carried by hand (only `TP_SESSIONID`).
 * 🔴 Its client is a plain [OkHttpClient] built HERE, never `LocalHostsTrustingHttpClient`: this is http to a LAN device,
 * so no TLS trust is involved, and that lenient client must never become the default for device traffic (O condition 7,
 * pinned by TplinkClientGuardTest's source scan).
 */
class OkHttpKlapTransport(private val ip: String, private val client: OkHttpClient = CLIENT) : KlapTransport {
    override fun post(path: String, query: String?, body: ByteArray, cookie: String?): KlapTransport.Reply {
        val url = "http://$ip$path" + (query?.let { "?$it" } ?: "")
        val req = Request.Builder().url(url).post(body.toRequestBody(OCTET))
            .apply { if (cookie != null) header("Cookie", cookie) }.build()
        client.newCall(req).execute().use { r ->
            return KlapTransport.Reply(r.code, r.body?.bytes() ?: ByteArray(0), sessionCookie(r.headers("Set-Cookie")))
        }
    }

    companion object {
        private val OCTET = "application/octet-stream".toMediaType()
        private val CLIENT: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(3, TimeUnit.SECONDS)
                .callTimeout(5, TimeUnit.SECONDS).followRedirects(false).build()
        }

        /** `TP_SESSIONID=…` from any Set-Cookie header, or null. */
        fun sessionCookie(headers: List<String>): String? = headers.asSequence()
            .flatMap { it.split(';', ',').asSequence() }.map { it.trim() }.firstOrNull { it.startsWith("TP_SESSIONID=") }
    }
}

class KasaLegacyException(message: String) : Exception(message)

/** The legacy XOR protocol over TCP 9999 (port of Swift `KasaLegacyClient`): one framed request, one framed reply. */
class KasaLegacyClient(private val exchange: (ip: String, frame: ByteArray) -> ByteArray = ::tcpExchange) {
    fun send(json: ByteArray, ip: String): ByteArray {
        val reply = exchange(ip, KasaXor.frameTcp(json))
        val n = KasaXor.tcpLength(reply) ?: throw KasaLegacyException("short reply")
        val body = reply.copyOfRange(4, reply.size)
        if (body.size != n) throw KasaLegacyException("length announced $n, got ${body.size}")
        return KasaXor.decrypt(body)
    }

    companion object {
        const val PORT = 9999
        private const val MAX_REPLY = 64 * 1024

        fun tcpExchange(ip: String, frame: ByteArray): ByteArray = Socket().use { s ->
            s.connect(InetSocketAddress(ip, PORT), 3_000)
            s.soTimeout = 3_000
            s.getOutputStream().apply { write(frame); flush() }
            val input = DataInputStream(s.getInputStream())
            val header = ByteArray(4).also { input.readFully(it) }
            val n = KasaXor.tcpLength(header)!!
            if (n !in 0..MAX_REPLY) throw KasaLegacyException("reply length $n out of range")
            header + ByteArray(n).also { input.readFully(it) }
        }
    }
}
