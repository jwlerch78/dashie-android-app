package com.dashieapp.Dashie.halite.smarthome.tplink

import android.util.Log
import java.security.SecureRandom

/** One HTTP hop to a device (`http://<ip>/app/...`). Swift `KlapTransport`; the real one is [OkHttpKlapTransport]. */
interface KlapTransport {
    class Reply(val status: Int, val body: ByteArray, val cookie: String?)
    fun post(path: String, query: String?, body: ByteArray, cookie: String?): Reply
}

class KlapNoMatchingKeyException : Exception("no KLAP key matched the device's handshake")
class KlapHttpException(val status: Int) : Exception("KLAP HTTP $status")
class KlapMalformedException : Exception("KLAP handshake1 reply is not 48 bytes")

/** A live session: [request] encrypts, posts to /app/request?seq=N and decrypts the reply. */
class KlapConnection internal constructor(
    val version: Int,
    val usedDefault: Boolean,
    private val session: KlapSession,
    private val cookie: String?,
    private val transport: KlapTransport,
) {
    fun request(json: ByteArray): ByteArray {
        val (seq, payload) = session.encrypt(json)
        val r = transport.post("/app/request", "seq=$seq", payload, cookie)
        if (r.status != 200) throw KlapHttpException(r.status)
        return session.decrypt(seq, r.body)
    }
}

/**
 * KLAP handshake (port of Swift `KlapClient.connect`). Tries the account's keys first, in the version discovery hinted
 * (`lv`, default 1), then Kasa's default keys (an unbound device). Only a key whose server proof MATCHES the device's is
 * used; nothing is sent in handshake2 otherwise, so a wrong key never reaches the device as a guess.
 */
class KlapClient(
    private val transport: KlapTransport,
    private val seed: () -> ByteArray = ::randomSeed,
) {
    fun connect(hintVersion: Int?, keys: TplinkKeys?): KlapConnection {
        val local = seed()
        val h1 = transport.post("/app/handshake1", null, local, null)
        if (h1.status != 200) throw KlapHttpException(h1.status)
        if (h1.body.size != 48) throw KlapMalformedException()
        val remote = h1.body.copyOf(16)
        val proof = h1.body.copyOfRange(16, 48)

        val first = if (hintVersion == 2) 2 else 1
        val versions = listOf(first, 3 - first)
        val candidates = buildList {
            if (keys != null) versions.forEach { v -> keys.forVersion(v)?.let { add(Triple(v, it, false)) } }
            versions.forEach { v -> TplinkKeys.KASA_DEFAULT.forVersion(v)?.let { add(Triple(v, it, true)) } }
        }
        for ((version, auth, isDefault) in candidates) {
            if (!KlapHandshake.serverProof(version, local, remote, auth).contentEquals(proof)) continue
            val mine = KlapHandshake.clientProof(version, local, remote, auth)
            val h2 = transport.post("/app/handshake2", null, mine, h1.cookie)
            if (h2.status != 200) throw KlapHttpException(h2.status)
            Log.i(TAG, "SMARTHOME_KLAP_HANDSHAKE ok version=$version key=${if (isDefault) "default" else "user"}")
            return KlapConnection(version, isDefault, KlapSession(local, remote, auth), h1.cookie, transport)
        }
        Log.w(TAG, "SMARTHOME_KLAP_HANDSHAKE no_matching_key tried=${candidates.size}")
        throw KlapNoMatchingKeyException()
    }

    companion object {
        private const val TAG = "SmartHomeTplink"
        fun randomSeed(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }
    }
}
