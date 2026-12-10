package com.dashieapp.Dashie.halite.smarthome.relay

import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.smarthome.share.RequestSignature
import com.dashieapp.Dashie.halite.smarthome.share.ShareRequestVerifier.Outcome
import java.security.KeyPair

/**
 * One relay message in, the tablet's reply out (relay structure §2-§5). The WebView hands [onMessage] a channel string
 * UNOPENED and sends whatever comes back through [send]; every decision is here, in Kotlin (O's condition 1).
 *   offer → [RelayEnvelope.parse] → [RelayAdmission.admit] → [RelaySessions.start] → [RelayMedia.answer] → the answer
 *   signed with THIS tablet's key over [RelaySignature.answer] and sealed to the phone ([RelayEnvelope.answer]).
 * Every refusal goes back as an advisory `end` carrying its reason, so the phone shows why instead of timing out
 * (except an offer that doesn't open: its sender is unknown, see [RelayEnvelope.Inbound.Bad]). It OWNS [sessions], so
 * every later end (no_bytes_sent, revoked, recheck_unreachable, signalling_lost, no_media) reaches the phone through ONE
 * path, [sessionEnded], exactly once. A session's id IS its offer nonce (unique and single-use), so an end can name it.
 * 🔴 An `end` is ADVISORY and UNSIGNED (envelope v1): it lets a phone show a reason early. It can NOT be trusted to end a
 * session: the tablet stops sending media on its own rules (RelaySessions: 60 s re-check, DTLS deadline, heartbeat), and
 * nothing here ever treats an `end` it RECEIVES as teardown authority. Doing so would hand any household member a
 * free way to hang up anyone's camera (O 10-15).
 * Media is [Go2rtcMedia] (decision 5, 10-15) when the APK carries the go2rtc library; with no library [media] is null
 * and every admitted offer ends `no_media` at once. Blocking (admission
 * fetches the key list): call [onMessage] off the main thread.
 */
class RelayService(
    private val myDeviceId: () -> String?,
    private val myKey: () -> KeyPair?,
    private val admission: RelayAdmission,
    recheckKeys: () -> List<com.dashieapp.Dashie.halite.smarthome.share.HouseholdKeyList.Key>?,
    private val media: RelayMedia?,
    private val send: (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** The media engine's one job here: an answer SDP for this offer, or null when it can't serve that camera. */
    fun interface RelayMedia {
        fun answer(sessionId: String, cameraRef: String, offerSdp: String): String?
        /** The session is over, for any reason: release its media (go2rtc deletes that session's stream). */
        fun stop(sessionId: String) {}
        /** Polled each tick: PLAYING once the viewer's connection (ICE + DTLS) is up, GONE when a playing viewer left. */
        fun state(sessionId: String): MediaState = MediaState.UNKNOWN
    }

    /** STALLED (D-301): readable, a viewer attached, but nothing sent for [Go2rtcMedia.STALL_POLLS] reads. */
    enum class MediaState { UNKNOWN, PLAYING, STALLED, GONE }

    /** The relay's 1 s tick (only while a session exists): media state first, then every timing rule. */
    fun tick(now: Long) {
        media?.let { m ->
            for (s in sessions.sessions) {
                when (m.state(s.id)) {
                    MediaState.PLAYING -> { mediaUnknown.hit(s.id); sessions.stalled(s.id, false); if (s.dtlsAt == null) sessions.dtlsComplete(s.id, now) }
                    // D-301 (O 10-18), split by what is KNOWN. STALLED: readable, a viewer is attached, nothing is moving
                    // => out of the cap, NOT ended (the camera may recover). Whether to end it, and what the phone shows,
                    // is John's open question (b).
                    MediaState.STALLED -> { mediaUnknown.hit(s.id); sessions.stalled(s.id, true) }
                    MediaState.GONE -> { mediaUnknown.hit(s.id); sessions.stop(s.id, VIEWER_LEFT) }
                    // Before the latch the deadline owns an UNKNOWN. After it nothing else would ever end the session
                    // (device 10-18: a killed :go2rtc respawns and 404s the stream forever, the session outliving its
                    // viewer), and holding a slot on NO information is worse than releasing it: a viewer still there
                    // re-offers. So after [MEDIA_LOST_POLLS] unreadable polls it is ended `media_lost`.
                    MediaState.UNKNOWN -> if (s.dtlsAt != null) {
                        mediaUnknown.line(s.id)?.let { PersistentLog.warn(TAG, it) }
                        if (mediaUnknown.count(s.id) >= MEDIA_LOST_POLLS) sessions.stop(s.id, MEDIA_LOST)
                    }
                }
            }
        }
        sessions.tick(now)
    }

    val sessions = RelaySessions(recheckKeys, ::sessionEnded)
    private val mediaUnknown = RelayMisses("SMARTHOME_RELAY_MEDIA_UNKNOWN_AFTER_PLAYING")

    private fun sessionEnded(s: RelaySessions.Session, reason: String) {
        media?.stop(s.id)   // every end path, exactly once (RelaySessions calls this once per session)
        mediaUnknown.hit(s.id)
        send(RelayEnvelope.end(s.deviceId, s.id, reason))
    }

    fun onMessage(message: String) {
        val me = myDeviceId() ?: return drop("no device id")
        val kp = myKey() ?: return drop("no device key")
        val offer = when (val p = RelayEnvelope.parse(message, me, kp.private)) {
            is RelayEnvelope.Inbound.Offer -> p.offer
            RelayEnvelope.Inbound.NotForMe, is RelayEnvelope.Inbound.Bad -> return
        }
        // A second DELIVERY of a live session's own offer (same nonce, same phone). Seen on the first device leg (10-17):
        // one phone send arrived twice, and the replay `end` sent for the copy named the live session, so the phone hung
        // up before any media. Ignore it, LOUDLY: this masks a doubling channel rather than explaining it (O, D-288/289).
        // A replayed nonce with no live session, or from another device, still goes to admission and is refused.
        if (sessions.sessions.any { it.id == offer.nonce && it.deviceId == offer.deviceId }) {
            return PersistentLog.warn(TAG, "SMARTHOME_RELAY_DUPLICATE_OFFER session=${offer.nonce} device=${offer.deviceId.take(64)} ignored, nothing sent")
        }
        val phone = when (val o = admission.admit(offer)) {
            is Outcome.Send -> o.key
            is Outcome.Refuse -> return send(RelayEnvelope.end(offer.deviceId, offer.nonce, o.reason.wire))
        }
        val sessionId = offer.nonce
        sessions.start(sessionId, offer.deviceId, offer.cameraRef, now())
            ?: return send(RelayEnvelope.end(offer.deviceId, offer.nonce, RelaySessions.BUSY))
        val answerSdp = media?.answer(sessionId, offer.cameraRef, offer.offerSdp)
        if (answerSdp.isNullOrEmpty()) return sessions.stop(sessionId, if (media == null) NO_MEDIA else MEDIA_FAILED)
        val ts = now()
        val bytes = RelaySignature.answer(me, offer.nonce, ts, offer.offerSdp, answerSdp, offer.cameraRef)
        val sig = bytes?.let { runCatching { RequestSignature.signRsa(kp.private, it) }.getOrNull() }
        val sealed = sig?.let { RelayEnvelope.answer(phone, offer.nonce, me, ts, offer.cameraRef, answerSdp, it) }
        if (sealed == null) return sessions.stop(sessionId, ANSWER_FAILED)
        PersistentLog.info(TAG, "SMARTHOME_RELAY_ANSWERED session=$sessionId ref=${offer.cameraRef} to=${offer.deviceId.take(64)}")
        send(sealed)
    }

    private fun drop(why: String) = PersistentLog.warn(TAG, "DROP: SMARTHOME_RELAY offer ignored: $why")

    companion object {
        private const val TAG = "SmartHomeRelay"
        const val NO_MEDIA = "no_media"
        const val MEDIA_FAILED = "media_failed"
        const val ANSWER_FAILED = "answer_failed"
        const val VIEWER_LEFT = "viewer_left"
        /** D-301: a PLAYING session whose media went unreadable for [MEDIA_LOST_POLLS] polls. JS_KOTLIN_CONTRACTS row 233 (lint:relay-end-reasons). */
        const val MEDIA_LOST = "media_lost"
        /** 1 s polls. 0 UNKNOWN reads in 77+ healthy polls (10-17/18); a killed go2rtc never came back (n=280). */
        const val MEDIA_LOST_POLLS = 10
    }
}
