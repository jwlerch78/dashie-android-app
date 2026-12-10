package com.dashieapp.Dashie.halite.voice.stt

import org.json.JSONObject

/**
 * The dashie_voice STT relay (HV, dashie-voice-integration `dd315c4`): `POST {ha}/api/dashie_voice/voice/stt-relay`
 * with the HA token and a canonical 16 kHz mono PCM16 WAV. Unlike HA's `/api/stt/<entity>`, which flattens every
 * add-on failure into 200 `result: error` (HaSttFlattenedErrorTest), the relay passes the add-on's status and reason
 * through, so the tablet can say WHY. Every relay reply carries [HEADER]; a 404 WITHOUT it is an older integration.
 *
 * Pure (no Android, no network): [classify] maps one reply to what the tablet does. 🔴 NO OUTCOME RETRIES: Gemini via
 * HA is the LAST rung of the `gemini` chain, and [Outcome.OutcomeUnknown] in particular must never be retried,
 * because the add-on may already have billed credits (the double charge (c) exists to close, O 2026-10-12).
 */
object GeminiSttRelay {
    const val PATH = "/api/dashie_voice/voice/stt-relay"
    const val HEADER = "X-Dashie-Stt-Relay"

    /** Approved by John as written, 2026-10-12 (relayed by O). Follows his blessed key-error pattern ("Check the key in
     *  Dashie → API Keys"). Pinned verbatim in GeminiSttRelayTest: change it only with his word. */
    const val NO_KEY_MESSAGE = "Add a Gemini key in Dashie → API Keys, or sign in to use credits."
    const val ADDON_UNAVAILABLE_MESSAGE = "Dashie for Home Assistant isn't reachable from Home Assistant."
    const val OUTCOME_UNKNOWN_MESSAGE = "Gemini speech-to-text didn't answer in time."

    sealed class Outcome {
        data class Text(val text: String) : Outcome()
        /** An older dashie_voice with no relay: use the STT entity path (reasons unavailable there). */
        object RelayMissing : Outcome()
        /** The turn ends with this error. [code] is for the log; [message] is what the coordinator sees. */
        data class Fail(val code: String, val message: String) : Outcome()
    }

    fun classify(status: Int, relayHeader: Boolean, body: String?): Outcome {
        if (!relayHeader) {
            return if (status == 404) Outcome.RelayMissing
            else Outcome.Fail("ha_http_$status", "HA STT relay HTTP $status")   // HA itself answered (e.g. 401)
        }
        val o = try { body?.let { JSONObject(it) } } catch (e: Exception) { null }
        val error = o?.optString("error").orEmpty()
        val reason = o?.optString("reason").orEmpty()
        return when {
            status in 200..299 && o != null -> Outcome.Text(o.optString("text"))
            // The coordinator matches this string and shows the clean out-of-credits prompt (as from the stream rung).
            status == 402 || error == "insufficient_credits" -> Outcome.Fail("insufficient_credits", "insufficient_credits")
            error == "gemini_stt_no_key" -> Outcome.Fail("gemini_stt_no_key", NO_KEY_MESSAGE)
            reason == "addon_unavailable" -> Outcome.Fail("addon_unavailable", ADDON_UNAVAILABLE_MESSAGE)
            // 🔴 SENT, THEN FAILED: the add-on may have billed credits. Never retried, by this class or anyone after it.
            reason == "addon_outcome_unknown" -> Outcome.Fail("addon_outcome_unknown", OUTCOME_UNKNOWN_MESSAGE)
            else -> Outcome.Fail("relay_${status}_${error.ifEmpty { reason.ifEmpty { "unknown" } }}",
                "Gemini speech-to-text failed on Home Assistant ($status)")
        }
    }
}
