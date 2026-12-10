package com.dashieapp.Dashie.halite.smarthome

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest

/**
 * "Add camera" asks the camera itself whether the login is right, before a feed is saved: one RTSP DESCRIBE,
 * answered 401 with a Digest (or Basic) challenge, then the same request signed. A 200 means the login works;
 * a second 401 means it doesn't. Takes a couple of seconds; opens no video.
 */
object RtspLoginCheck {

    enum class Result { OK, WRONG_LOGIN, UNREACHABLE, UNEXPECTED }

    fun check(url: String, timeoutMs: Int = 3000): Result {
        val uri = try { URI(url) } catch (_: Exception) { return Result.UNEXPECTED }
        val host = uri.host ?: return Result.UNEXPECTED
        val port = if (uri.port > 0) uri.port else 554
        val info = uri.rawUserInfo.orEmpty()
        val user = URLDecoder.decode(info.substringBefore(':'), "UTF-8")
        val pass = URLDecoder.decode(info.substringAfter(':', ""), "UTF-8")
        val target = "rtsp://$host:$port${uri.rawPath.orEmpty()}"
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                s.soTimeout = timeoutMs
                val out = s.getOutputStream()
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
                out.write(describe(target, 1, null).toByteArray(Charsets.ISO_8859_1)); out.flush()
                val first = readResponse(reader)
                when (first.status) {
                    200 -> Result.OK
                    401 -> {
                        val auth = authorization(first.challenges, user, pass, target) ?: return Result.UNEXPECTED
                        out.write(describe(target, 2, auth).toByteArray(Charsets.ISO_8859_1)); out.flush()
                        when (readResponse(reader).status) {
                            200 -> Result.OK
                            401, 403 -> Result.WRONG_LOGIN
                            else -> Result.UNEXPECTED
                        }
                    }
                    else -> Result.UNEXPECTED
                }
            }
        } catch (_: SocketTimeoutException) { Result.UNREACHABLE
        } catch (_: ConnectException) { Result.UNREACHABLE
        } catch (_: NoRouteToHostException) { Result.UNREACHABLE
        } catch (_: Exception) { Result.UNEXPECTED }
    }

    private fun describe(target: String, cseq: Int, auth: String?) = buildString {
        append("DESCRIBE $target RTSP/1.0\r\nCSeq: $cseq\r\nAccept: application/sdp\r\nUser-Agent: Dashie\r\n")
        auth?.let { append("Authorization: $it\r\n") }
        append("\r\n")
    }

    internal class Response(val status: Int, val challenges: List<String>)

    internal fun readResponse(reader: BufferedReader): Response {
        val statusLine = reader.readLine() ?: return Response(-1, emptyList())
        val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: -1
        val challenges = mutableListOf<String>()
        var length = 0
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            val name = line.substringBefore(':').trim()
            val value = line.substringAfter(':').trim()
            if (name.equals("WWW-Authenticate", true)) challenges += value
            if (name.equals("Content-Length", true)) length = value.toIntOrNull() ?: 0
        }
        if (length > 0) reader.skip(length.toLong())
        return Response(status, challenges)
    }

    /** The Authorization header for the strongest challenge offered (Digest over Basic), or null. */
    internal fun authorization(challenges: List<String>, user: String, pass: String, target: String): String? {
        challenges.firstOrNull { it.startsWith("Digest", true) }?.let { c ->
            val realm = param(c, "realm") ?: return null
            val nonce = param(c, "nonce") ?: return null
            val response = digest(user, realm, pass, "DESCRIBE", target, nonce)
            return "Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$target\", response=\"$response\""
        }
        if (challenges.any { it.startsWith("Basic", true) }) {
            return "Basic " + java.util.Base64.getEncoder().encodeToString("$user:$pass".toByteArray())
        }
        return null
    }

    /** RFC 2617 digest without qop, as RTSP cameras use it. */
    internal fun digest(user: String, realm: String, pass: String, method: String, uri: String, nonce: String): String =
        md5("${md5("$user:$realm:$pass")}:$nonce:${md5("$method:$uri")}")

    private fun param(challenge: String, name: String): String? =
        Regex("""$name="([^"]*)"""", RegexOption.IGNORE_CASE).find(challenge)?.groupValues?.get(1)

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
