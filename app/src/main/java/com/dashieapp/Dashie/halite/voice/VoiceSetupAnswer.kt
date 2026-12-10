package com.dashieapp.Dashie.halite.voice

import android.util.Log

/**
 * The spoken answer to *"what are you using for speech?"* — composed from what this device is
 * ACTUALLY RUNNING, not from what its settings say it should run.
 *
 * John's want (2026-08-26), and the distinction is the whole feature: the honest answer comes
 * from **resolved runtime state**, which is strictly more truthful than any stored-config view
 * (V, adopted by O). A device whose picked Piper engine is unconfigured is speaking with its
 * built-in voice right now; a config-derived answer would say "Piper" and be wrong at exactly
 * the moment the user is asking because something sounds off.
 *
 * ## Where the facts come from — reuse, not a second resolver
 * Every input is already published by [VoiceCapabilityReport], built for the console device card
 * and guaranteed to report what is REGISTERED and RUNNING rather than what a picker would offer
 * (standing rule 1: share the first). This object adds no state reading of its own — it turns
 * that record into English and nothing else, which is why it is testable off-device at all.
 * **That matters here:** the bench devices cannot exercise most of these branches on demand —
 * a degraded substitution, an unconfigured HA engine, a device with no working recogniser.
 * ⚠️ Not *plain-JVM* pure, and the distinction is worth the word: the unknown-id path below
 * calls `android.util.Log`, so its test runs under Robolectric like [KotlinIntentPatterns]'s.
 * No device either way; "pure" would have been an overclaim.
 *
 * ## 🔴 The degraded/fallback clauses are the point, not decoration
 * `TtsRoutePlan.describe()` already appends *"— falling back to device TTS, X not configured"*
 * and *"— SUBSTITUTED (degraded), user picked X"*. Dropping those would make this feature a
 * confident half-truth: the device would name an engine while withholding the reason it is not
 * the one the user chose. So they are parsed back out and spoken.
 * ⚠️ **That parse is a contract with `TtsRoutePlan.describe`, and it is pinned by driving the
 * REAL producer in `VoiceSetupAnswerTest`** — never by matching a string this file invented. If
 * `describe()`'s format moves, the test fails rather than the answer quietly losing a clause.
 *
 * ## Vocabulary
 * Keyed by the frozen provider ids (CONTRACT #16). ⚠️ **Spoken labels are deliberately NOT the
 * picker labels** from `js/data/settings/voice-ai-options.js`: those read as
 * "On-Device (Open Source)", and a parenthetical is a visual device that does not survive being
 * spoken aloud. Contract #16 gates the **ids**, and states outright that labels differ per
 * surface — this is a third surface, with the same ids and its own register.
 * 📌 An id with no spoken phrase is answered truthfully and generically, never as a raw id, and
 * logs a `DROP:` marker (standing rule 2) so a newly-added provider is found by grep rather than
 * by a user hearing "sherpa underscore moonshine underscore base".
 */
object VoiceSetupAnswer {

    private const val TAG = "VoiceSetupAnswer"

    /** Spoken names for STT provider ids. Superset of the OFFERED set on purpose — a retired
     *  engine still RUNS via the retirement bridge, and this names what runs. */
    private val STT_SPOKEN = mapOf(
        "dashie_cloud" to "Dashie's cloud speech recognition",
        "sherpa_moonshine_base" to "the on-device Moonshine model",
        "sherpa_moonshine_tiny" to "the older on-device Moonshine model",
        "android_voice" to "this device's built-in recognizer",
        "ha_engine" to "Whisper on Home Assistant",
        "va_default" to "whatever your Home Assistant pipeline uses",
        "local_stt_url" to "Whisper on your own server",
    )

    /** Spoken names for TTS provider ids (`TtsRoutePlan`'s `settingValueOf` vocabulary). */
    private val TTS_SPOKEN = mapOf(
        "dashie_cloud" to "a Dashie cloud voice",
        "android_voice" to "this device's built-in voice",
        "ha_engine" to "Piper on Home Assistant",
        "va_default" to "your Home Assistant pipeline's voice",
        "local_url" to "a speech server on your own network",
    )

    private val LANE_SPOKEN = mapOf(
        VoiceCapabilityReport.LANE_HA_ASSIST to "Home Assistant's Assist pipeline",
        VoiceCapabilityReport.LANE_CASCADE to "Dashie's own assistant",
    )

    private fun spoken(map: Map<String, String>, id: String?, kind: String): String? {
        if (id.isNullOrBlank()) return null
        return map[id] ?: run {
            // Never read an id at the user. A generic truth beats a confident wrong noise.
            Log.w(TAG, "DROP: no spoken label for $kind id '$id' — answering generically")
            null
        }
    }

    /**
     * @param report the live capability record ([VoiceCapabilityReport.build]).
     * @param ttsDescription `NativeResponseTts.describeResolvedEngine()` — the DIAGNOSTIC form,
     *   whose leading token is the resolved engine id and whose ` — ` suffixes carry the
     *   fallback / degraded reasons. Pass `report.ttsResolved`; separate parameter so a caller
     *   with no reply lane can pass null explicitly.
     */
    fun compose(report: VoiceCapabilityReport.Report, ttsDescription: String?): String {
        // Not "this device supports nothing" — a different answer, and the record says so.
        if (!report.stackUp) {
            return "My voice stack isn't up yet, so I can't tell you what I'd use."
        }

        val stt = spoken(STT_SPOKEN, report.sttRunning, "STT")
        val lane = LANE_SPOKEN[report.lane]
        val tts = spoken(TTS_SPOKEN, engineIdOf(ttsDescription), "TTS")

        val parts = mutableListOf<String>()
        parts += when {
            stt != null -> "I'm listening with $stt"
            // Truthful rather than reassuring: the stack is up and NOTHING can transcribe.
            else -> "I don't have a working speech recognizer right now"
        }
        if (lane != null) parts += "I answer through $lane"
        if (tts != null) parts += "I speak with $tts"

        return parts.joinToString(", ").replaceFirstChar { it.uppercase() } +
            "." + reasonClause(ttsDescription)
    }

    /**
     * The engine id is the leading token of [describeResolvedEngine]'s output, before either the
     * `": detail"` or the `" — reason"` suffix. Pinned against the real producer in the test.
     */
    internal fun engineIdOf(description: String?): String? = description
        ?.substringBefore(" —")
        ?.substringBefore(":")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    /**
     * Speak WHY the engine is not the picked one, when it isn't. Both markers come from
     * `TtsRoutePlan.describe`; a description carrying neither yields "", so an honoured choice
     * gains no clause at all.
     */
    private fun reasonClause(description: String?): String {
        val d = description ?: return ""
        return when {
            // Order matters: a degraded substitution is the more specific fact, and a route can
            // in principle carry both markers. Naming the money reason first is the useful one.
            d.contains("SUBSTITUTED (degraded)") ->
                " I've switched to a free voice because this account is out of credits."
            d.contains("falling back to device TTS") -> {
                val picked = d.substringAfter("falling back to device TTS, ", "")
                    .substringBefore(" not configured").trim()
                val pickedSpoken = TTS_SPOKEN[picked]
                if (pickedSpoken != null) " That's because $pickedSpoken isn't set up yet."
                else " That's because the voice you picked isn't set up yet."
            }
            else -> ""
        }
    }
}
