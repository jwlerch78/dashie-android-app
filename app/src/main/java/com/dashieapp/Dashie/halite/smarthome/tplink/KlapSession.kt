package com.dashieapp.Dashie.halite.smarthome.tplink

import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** KLAP's two handshake proofs (python-kasa `KlapTransport` / `KlapTransportV2`). Port of Swift `KlapHandshake`. */
object KlapHandshake {
    /** What the DEVICE sends back in handshake1 if it holds `auth`. */
    fun serverProof(version: Int, local: ByteArray, remote: ByteArray, auth: ByteArray): ByteArray = when (version) {
        1 -> sha256(local, auth)
        2 -> sha256(local, remote, auth)
        else -> throw IllegalArgumentException("KLAP version $version")
    }

    /** What WE send in handshake2. */
    fun clientProof(version: Int, local: ByteArray, remote: ByteArray, auth: ByteArray): ByteArray = when (version) {
        1 -> sha256(remote, auth)
        2 -> sha256(remote, local, auth)
        else -> throw IllegalArgumentException("KLAP version $version")
    }
}

class KlapSignatureException : Exception("KLAP reply signature mismatch")

/**
 * One KLAP session: AES-128-CBC with a per-request IV (iv12 + seq), each payload prefixed by sha256(sig + seq + ct).
 * Port of Swift `KlapSession`; held to the vectors' `session` blocks (key, iv12, startSeq, sig28, request/response).
 */
class KlapSession(local: ByteArray, remote: ByteArray, auth: ByteArray) {
    internal val key: ByteArray
    internal val iv12: ByteArray
    internal val sig: ByteArray
    var seq: Int
        private set

    init {
        val base = local + remote + auth
        val ivFull = sha256("iv".toByteArray(), base)
        key = sha256("lsk".toByteArray(), base).copyOf(16)
        iv12 = ivFull.copyOf(12)
        sig = sha256("ldk".toByteArray(), base).copyOf(28)
        seq = ((ivFull[28].toInt() and 0xFF) shl 24) or ((ivFull[29].toInt() and 0xFF) shl 16) or
            ((ivFull[30].toInt() and 0xFF) shl 8) or (ivFull[31].toInt() and 0xFF)
    }

    /** Advance the sequence (wrapping like Swift's &+) and encrypt at it. */
    fun encrypt(plain: ByteArray): Pair<Int, ByteArray> {
        seq += 1
        return seq to payload(plain, seq)
    }

    internal fun payload(plain: ByteArray, at: Int): ByteArray {
        val ct = cipher(Cipher.ENCRYPT_MODE, at).doFinal(plain)
        return sha256(sig, seqBE(at), ct) + ct
    }

    fun decrypt(seq: Int, payload: ByteArray): ByteArray {
        if (payload.size <= 32) throw KlapSignatureException()
        val ct = payload.copyOfRange(32, payload.size)
        if (!sha256(sig, seqBE(seq), ct).contentEquals(payload.copyOf(32))) throw KlapSignatureException()
        return cipher(Cipher.DECRYPT_MODE, seq).doFinal(ct)
    }

    private fun cipher(mode: Int, at: Int) = Cipher.getInstance("AES/CBC/PKCS5Padding")
        .apply { init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv12 + seqBE(at))) }

    companion object {
        fun seqBE(n: Int) = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())
    }
}
