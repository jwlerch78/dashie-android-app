package com.dashieapp.Dashie.halite.smarthome.relay

import com.dashieapp.Dashie.halite.smarthome.share.RequestSignature
import java.security.MessageDigest

/**
 * The signed bytes of a remote camera session (contract row 210 `/relay`, HC + U 10-15; relay structure §3). Each message
 * is the UTF-8 of its lines joined by "\n", no trailing newline:
 *   OFFER  (phone's key):  dashie-home-v1 / POST /relay / <phone device_id> / <nonce> / <ts> / sha256hex(offer_sdp) / <camera ref>
 *   ANSWER (tablet's key): dashie-home-v1 / ANSWER /relay / <tablet device_id> / <offer nonce> / <ts> /
 *                          sha256hex(offer_sdp) / sha256hex(answer_sdp) / <camera ref>
 * 🔴 The hashes are ALWAYS computed here from the SDP that was RECEIVED (or sent), never taken from a field: that is what
 * stops a substituted offer, whose `a=fingerprint` would aim the media at someone else. The camera ref is signed both
 * ways, so an offer can't be re-aimed at another camera and a phone can't be handed another camera's answer.
 * `ANSWER` on line 2 means an offer signature can never pass as an answer. Algorithms as in [RequestSignature].
 * Vectors: relay-signature-vectors.json (independent Python; RelaySignatureVectorsTest).
 */
object RelaySignature {
    const val ROUTE = "/relay"

    /** Null when any field can't be a line (empty, or holds \n / \r): such an offer is malformed, never signed or checked. */
    fun offer(deviceId: String, nonce: String, ts: Long, offerSdp: String, cameraRef: String): ByteArray? =
        lines(RequestSignature.DOMAIN, "POST $ROUTE", deviceId, nonce, ts.toString(), sha256Hex(offerSdp), cameraRef)
            ?.takeIf { offerSdp.isNotEmpty() }

    fun answer(tabletId: String, offerNonce: String, ts: Long, offerSdp: String, answerSdp: String, cameraRef: String): ByteArray? =
        lines(RequestSignature.DOMAIN, "ANSWER $ROUTE", tabletId, offerNonce, ts.toString(), sha256Hex(offerSdp),
            sha256Hex(answerSdp), cameraRef)?.takeIf { offerSdp.isNotEmpty() && answerSdp.isNotEmpty() }

    /** Lowercase hex over the UTF-8 bytes exactly as given: no trim, no CRLF rewrite. */
    fun sha256Hex(sdp: String): String =
        MessageDigest.getInstance("SHA-256").digest(sdp.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun lines(vararg fields: String): ByteArray? =
        if (fields.any { it.isEmpty() || it.contains('\n') || it.contains('\r') }) null
        else fields.joinToString("\n").toByteArray(Charsets.UTF_8)
}
