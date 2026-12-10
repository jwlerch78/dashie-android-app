package com.dashieapp.Dashie.halite.smarthome.tplink

/**
 * The legacy Kasa protocol's autokey XOR (initial key 171), used on port 9999: UDP discovery ([TplinkProbe]) and TCP
 * control ([KasaLegacyClient]). THE one Kotlin copy (moved out of TplinkProbe, HC 10-26); Swift `KasaXor.swift` and
 * `tools/smart-home-fixtures/tplink-crypto.mjs` are the other two, all held to `tplink-protocol-vectors.json` `xor`.
 * Encrypt and decrypt differ only in which byte feeds the key.
 */
object KasaXor {
    fun encrypt(plain: ByteArray): ByteArray {
        var key = 171
        return ByteArray(plain.size) { i -> key = key xor (plain[i].toInt() and 0xFF); key.toByte() }
    }

    fun decrypt(cipher: ByteArray): ByteArray {
        var key = 171
        return ByteArray(cipher.size) { i ->
            val c = cipher[i].toInt() and 0xFF
            val p = key xor c
            key = c
            p.toByte()
        }
    }

    /** TCP only: a 4-byte big-endian length, then the XOR'd body. UDP has no prefix. */
    fun frameTcp(plain: ByteArray): ByteArray {
        val n = plain.size
        return byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()) + encrypt(plain)
    }

    /** The body length a TCP reply's first 4 bytes announce, or null for a short header. */
    fun tcpLength(header: ByteArray): Int? =
        if (header.size < 4) null else (0 until 4).fold(0) { acc, i -> (acc shl 8) or (header[i].toInt() and 0xFF) }
}
