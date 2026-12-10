package com.dashieapp.Dashie.halite.voice

import org.json.JSONArray

/**
 * A household's own API key that is FAILING, as the server reports it on `get_credit_balance`
 * (`key_health`, one entry per failing provider). The tablet's "Voice key error" pill reads this.
 *
 * The signal is HV's (`.reference/threads/HV-KEY-HEALTH-SIGNAL-STRUCTURE.md`): an account-side row
 * written by whoever saw the key fail (the add-on or the STT edge), on state CHANGE only. The pill
 * comes ONLY from this list, never from a voice turn's own routing answer: the server writes a row
 * only for a real key problem (invalid / forbidden / rate limited / mint failed), so a Google outage
 * or our own bug falls back to credits without telling a household to replace a working key.
 *
 * John 2026-10-12: "I think there should be a "Voice key error" in the small pill and then selecting
 * that gives more info and a dismiss option". Pure (no Android): JVM-tested.
 */
data class KeyFailure(
    val provider: String,
    /** HV's closed vocabulary (_shared/key-health.ts KEY_FAILURE_STATUSES). Unknown values are kept. */
    val status: String,
    /** Set when the key started failing and kept while it fails: the EPISODE id, and so the dismissal key. */
    val episodeStartedAt: String,
) {
    val dismissKey: String get() = "$provider|$episodeStartedAt"
}

object KeyHealth {
    const val PILL_TEXT = "Voice key error"

    /** `key_health` → failing entries. Absent (an older server) / malformed → empty, never a throw. */
    fun parse(arr: JSONArray?): List<KeyFailure> {
        if (arr == null) return emptyList()
        val out = mutableListOf<KeyFailure>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("state") != "failing") continue
            val provider = o.optString("provider").takeIf { it.isNotBlank() } ?: continue
            val episode = o.optString("episode_started_at").takeIf { it.isNotBlank() } ?: continue
            out.add(KeyFailure(provider, o.optString("last_status").ifBlank { "other" }, episode))
        }
        return out
    }

    fun providerName(provider: String): String = when (provider.lowercase()) {
        "gemini" -> "Gemini"
        "elevenlabs" -> "ElevenLabs"
        "inworld" -> "Inworld"
        "openai" -> "OpenAI"
        "deepgram" -> "Deepgram"
        else -> provider.replaceFirstChar { it.uppercase() }
    }

    /**
     * The detail behind the pill. BLESSED AS A SET by John 2026-10-12, to O, on the pill title + every variant
     * below: "That language is good for key errors." With credits: the problem + "Using your Dashie credits for
     * now." Without: the problem only (no fallback claim: STT has no device-voice fallback). Change only on his word.
     */
    fun detail(f: KeyFailure, creditsSpendable: Boolean): String {
        val name = providerName(f.provider)
        val problem = if (f.status == "rate_limited") "Your $name key has hit its usage limit."
                      else "Your $name key isn't working."
        val fallback = if (creditsSpendable) " Using your Dashie credits for now." else ""
        return "$problem$fallback Check the key in Dashie → API Keys."
    }
}
