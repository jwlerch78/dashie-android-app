package com.dashieapp.Dashie.halite.smarthome.tplink

import java.security.MessageDigest

/**
 * A TP-Link account's two KLAP keys (HC 10-26, tablet TP-Link control). The tablet never sees the email or password: a
 * phone derives these and pushes them sealed (`/tplink-keys`). Same shape as the phone's `TplinkKeys` and its vault blob
 * `{"klap1":<hex32>,"klap2":<hex64>}`. Port of Swift `TplinkAuth.swift`; held to `tplink-protocol-vectors.json`.
 */
class TplinkKeys(val klap1: ByteArray, val klap2: ByteArray) {
    init {
        require(klap1.size == 16) { "klap1 must be 16 bytes" }
        require(klap2.size == 32) { "klap2 must be 32 bytes" }
    }

    fun forVersion(version: Int): ByteArray? = when (version) { 1 -> klap1; 2 -> klap2; else -> null }

    /** Never prints key bytes. */
    override fun toString() = "TplinkKeys(klap1=<16 bytes>, klap2=<32 bytes>)"

    companion object {
        /** KLAP v1 = md5(md5(user) + md5(password)); v2 = sha256(sha1(user) + sha1(password)). */
        fun derive(user: String, password: String): TplinkKeys = TplinkKeys(
            md5(md5(user.toByteArray()) + md5(password.toByteArray())),
            sha256(sha1(user.toByteArray()) + sha1(password.toByteArray())),
        )

        /** What a device not yet bound to a TP-Link account accepts (python-kasa). */
        val KASA_DEFAULT: TplinkKeys by lazy { derive("kasa@tp-link.net", "kasaSetup") }

        /** Keys from the pushed JSON `{"klap1":hex,"klap2":hex}`, or null when either is missing or malformed. */
        fun fromHex(klap1: String?, klap2: String?): TplinkKeys? = runCatching {
            TplinkKeys(hexToBytes(klap1!!), hexToBytes(klap2!!))
        }.getOrNull()
    }
}

internal fun md5(d: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(d)
internal fun sha1(d: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(d)
internal fun sha256(vararg parts: ByteArray): ByteArray =
    MessageDigest.getInstance("SHA-256").apply { parts.forEach { update(it) } }.digest()

internal fun hexToBytes(hex: String): ByteArray {
    require(hex.length % 2 == 0 && hex.all { it in "0123456789abcdefABCDEF" }) { "not hex" }
    return ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}
