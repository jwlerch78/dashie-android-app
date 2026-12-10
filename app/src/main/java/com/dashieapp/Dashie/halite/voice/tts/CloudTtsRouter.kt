package com.dashieapp.Dashie.halite.voice.tts

import android.content.Context
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.preferences.VoicePreferences
import com.dashieapp.Dashie.halite.voice.aec.CascadeAecController
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.voice.CreditBalanceReader

/**
 * Routes native cloud-TTS to the selected vendor (ElevenLabs / Inworld) and owns the
 * cross-cutting concerns for both: shared CR2 credential + credit-denied + AEC wiring,
 * connection warm-up, and barge-in stop. Extracted from HaliteVoiceController so the
 * vendor logic lives in one small place (and to keep the controller off the file-size
 * budget). WHICH source speaks is [TtsLadder] (pure): this class walks it — Dashie credits (Inworld /
 * ElevenLabs edge fns), the household's own key via HA → add-on (Gemini / ElevenLabs), the device voice.
 */
class CloudTtsRouter(
    context: Context,
    private val prefs: HalitePreferences,
    // NB: distinct-from-the-client-property names ON PURPOSE. CloudTtsClient has
    // `credentialProvider`/`onCreditDenied`/`aecControllerProvider` properties;
    // inside the `.wired()` extensions below the receiver's members shadow an
    // outer param of the same name, so `it.credentialProvider = credentialProvider`
    // silently self-assigned null (account JWT never reached native TTS → every
    // cascade-Dialog utterance billed anon/unmetered). Keep the `Fn` suffix.
    private val credentialProviderFn: () -> String?,
    private val onCreditDeniedFn: () -> Unit,
    private val aecControllerProviderFn: () -> CascadeAecController?,
) {
    private fun ElevenLabsTtsClient.wired() = also {
        it.credentialProvider = credentialProviderFn
        it.onCreditDenied = onCreditDeniedFn
        it.aecControllerProvider = aecControllerProviderFn
    }
    private fun InworldTtsClient.wired() = also {
        it.credentialProvider = credentialProviderFn
        it.onCreditDenied = onCreditDeniedFn
        it.aecControllerProvider = aecControllerProviderFn
    }

    private val elevenLabs by lazy { ElevenLabsTtsClient(context).wired() }
    private val inworld by lazy { InworldTtsClient(context).wired() }
    // The household-key client (Gemini and ElevenLabs alike: one relay route, voice_provider picks the lane).
    private val haKey by lazy { HaGeminiTtsClient(context).also { it.aecControllerProvider = aecControllerProviderFn } }

    // After the relay is MISSING or UNREACHABLE (not a no_key / key_failed answer, which are live decisions),
    // skip the key path for a while so a household without it does not pay a failed hop on every reply.
    @Volatile private var haKeyPathSkipUntil = 0L
    // Force the balance read once per key-failure (provider|status), so the pill shows on THIS turn.
    @Volatile private var forcedRefreshFor: String? = null

    /** Test seam: stands in for the Dashie credits edge fns, so a JVM test never calls the real Supabase. */
    @androidx.annotation.VisibleForTesting
    internal var creditsSpeakerForTest: ((rung: TtsLadder.Rung.Credits, onStart: () -> Unit, onFail: (Int) -> Unit, onDone: () -> Unit) -> Unit)? = null

    /** Inworld for this personality voice? The brain's voice_provider decides; the cloudTtsVendor pref is a
     *  DEV-ONLY force override, and no provider at all (e.g. an older brain) means Inworld. */
    private fun useInworld(brainVoiceProvider: String?): Boolean {
        val pick = brainVendor(prefs.voice.cloudTtsVendor, brainVoiceProvider)
        pick.unknown?.let {
            PersistentLog.warn(TAG, "DROP: brain voice_provider '$it' is not a dashie_cloud vendor — speaking Inworld")
        }
        return pick.inworld
    }

    /** This device's ElevenLabs voice for a rung with no personality voice of its own: the picked one, else Bella. */
    private fun deviceElevenLabsVoice(): String = prefs.voice.voiceId.ifBlank { TtsVendor.ELEVENLABS.defaultVoiceId }

    /**
     * A personality voice (voice.ttsProvider = dashie_cloud): [TtsLadder.forPersonality]. [onStart] gets the
     * source that spoke ("key" / "credits" / "device") and the engine id for voice_turn_timing.
     */
    fun speak(
        text: String, voice: BrainVoice, sessionId: String?,
        haOrigin: String?, haToken: String?, creditsBlocked: Boolean,
        deviceFallback: (onStart: () -> Unit, onDone: () -> Unit) -> Unit,
        onStart: (source: String, engine: String) -> Unit, onDone: () -> Unit,
    ) {
        val rungs = TtsLadder.forPersonality(voice, useInworld(voice.provider), deviceElevenLabsVoice(),
            keyPathPossible = keyPath(haOrigin, haToken) != null, creditsBlocked = creditsBlocked)
        walk(text, sessionId, rungs, 0, creditsBarred = false, keyPath(haOrigin, haToken), deviceFallback, onStart, onDone)
    }

    /**
     * The default voice (voice.ttsProvider = gemini): [TtsLadder.forGemini]. [voiceName] is the Live voice
     * (blank → Aoede); the Inworld rung speaks Ashley, the ElevenLabs rung this device's ElevenLabs voice.
     */
    fun speakGemini(
        text: String, voiceName: String, sessionId: String?,
        haOrigin: String?, haToken: String?, creditsBlocked: Boolean,
        deviceFallback: (onStart: () -> Unit, onDone: () -> Unit) -> Unit,
        onStart: (source: String, engine: String) -> Unit, onDone: () -> Unit,
    ) {
        val kp = keyPath(haOrigin, haToken)
        if (kp == null && com.dashieapp.Dashie.halite.voice.VoiceDebugFlags.skipGeminiKeyPathActive()) {
            PersistentLog.warn(TAG, "TTS-LADDER: key path SKIPPED by the debug window (skipGeminiKeyPathFor)")
        }
        val rungs = TtsLadder.forGemini(voiceName, deviceElevenLabsVoice(), keyPathPossible = kp != null, creditsBlocked = creditsBlocked)
        walk(text, sessionId, rungs, 0, creditsBarred = false, kp, deviceFallback, onStart, onDone)
    }

    /** (origin, token) when a key rung may be tried now: HA known, not inside the skip window or the debug skip. */
    private fun keyPath(haOrigin: String?, haToken: String?): Pair<String, String>? {
        val origin = haOrigin?.takeIf { it.isNotBlank() } ?: return null
        val token = haToken?.takeIf { it.isNotBlank() } ?: return null
        if (com.dashieapp.Dashie.halite.voice.VoiceDebugFlags.skipGeminiKeyPathActive()) return null
        if (System.currentTimeMillis() < haKeyPathSkipUntil) return null
        return origin to token
    }

    /**
     * Speak rung [i]; when it cannot, the next. [creditsBarred]: Ruling A (John 10-12 "Yes - A") — after a key
     * failure that is NOT the key's fault (an outage, a timeout), no credits rung speaks this reply.
     */
    private fun walk(
        text: String, sessionId: String?, rungs: List<TtsLadder.Rung>, i: Int, creditsBarred: Boolean,
        kp: Pair<String, String>?,
        deviceFallback: (onStart: () -> Unit, onDone: () -> Unit) -> Unit,
        onStart: (source: String, engine: String) -> Unit, onDone: () -> Unit,
    ) {
        val rung = rungs.getOrNull(i) ?: TtsLadder.Rung.Device
        val next = { barred: Boolean -> walk(text, sessionId, rungs, i + 1, barred, kp, deviceFallback, onStart, onDone) }
        val nextName = { rungs.getOrNull(i + 1)?.toString() ?: "Device" }
        when (rung) {
            TtsLadder.Rung.Device -> deviceFallback({ onStart("device", "device") }, onDone)
            is TtsLadder.Rung.Credits -> {
                if (creditsBarred) {
                    PersistentLog.info(TAG, "TTS-LADDER: credits ${rung.vendor} skipped (a key outage never pays with credits) → ${nextName()}")
                    next(true); return
                }
                val failNext = { code: Int ->
                    PersistentLog.warn(TAG, "DROP: TTS-LADDER: credits ${rung.vendor} failed (http $code) → ${nextName()}")
                    next(creditsBarred)
                }
                creditsSpeakerForTest?.let { it(rung, { onStart("credits", rung.vendor) }, failNext, onDone); return }
                val client = if (rung.vendor == TtsLadder.PROVIDER_INWORLD) inworld else elevenLabs
                client.speak(text, rung.voiceId, sessionId, onStart = { onStart("credits", rung.vendor) },
                    // Any failure (402 included, after onCreditDenied marks credits exhausted) moves down the ladder,
                    // loudly: a reply that ends silent was every cloud reply's 402 until 2026-10-15.
                    onFail = { code, _ -> failNext(code) },
                    onDone = onDone)
            }
            is TtsLadder.Rung.GeminiKey, is TtsLadder.Rung.HouseholdKey -> {
                val (provider, voiceId, wire) = when (rung) {
                    is TtsLadder.Rung.GeminiKey -> Triple(VoicePreferences.TTS_GEMINI, rung.voiceName, null)
                    is TtsLadder.Rung.HouseholdKey -> Triple(rung.provider, rung.voiceId, rung.provider)
                    else -> error("unreachable")
                }
                if (kp == null || System.currentTimeMillis() < haKeyPathSkipUntil) { next(creditsBarred); return }
                haKey.speakViaHa(text, voiceId, kp.first, kp.second, voiceProvider = wire,
                    onStart = { forcedRefreshFor = null; onStart("key", provider) },
                    onDone = onDone,
                    onDecline = { d -> next(declined(provider, d, nextName()) || creditsBarred) })
            }
        }
    }

    /** Log a key rung's decline and apply its side effects. Returns true when credits are now barred (Ruling A). */
    private fun declined(provider: String, d: HaGeminiTtsClient.Decline, nextName: String): Boolean {
        val what = "${d.reason}${d.status?.let { "/$it" } ?: ""}, http ${d.httpCode}"
        if (d.notTheKeysFault) {
            PersistentLog.warn(TAG, "DROP: TTS-LADDER: $provider key failed, NOT the key's fault ($what) → $nextName, no credits")
            return true
        }
        val line = "TTS-LADDER: $provider key declined ($what) → $nextName"
        if (d.expected) PersistentLog.info(TAG, line) else PersistentLog.warn(TAG, "DROP: $line")
        if (d.routeMissing) haKeyPathSkipUntil = System.currentTimeMillis() + KEY_PATH_SKIP_MS
        if (d.keyFailed) {
            val k = "${d.provider}|${d.status}"
            if (forcedRefreshFor != k) {
                forcedRefreshFor = k
                credentialProviderFn()?.let { CreditBalanceReader.refreshAsync(it, force = true) }
            }
        }
        return false
    }

    /** Pre-warm the likely vendor's connection + edge fn (voice init + each wake). The turn's
     *  actual vendor may differ per personality, but the pooled connection to the same functions
     *  host is reused regardless. Warms Inworld (the default) unless a dev override forces EL. */
    fun warmUp() {
        (if (prefs.voice.cloudTtsVendor == VoicePreferences.CLOUD_TTS_ELEVENLABS) elevenLabs else inworld).warmUp()
    }

    /** Cut any in-flight reply on barge-in/cancel — stops both (the idle one is a no-op). */
    fun stop() { elevenLabs.stop(); inworld.stop(); haKey.stop() }

    data class VendorPick(val inworld: Boolean, val unknown: String? = null)

    companion object {
        private const val TAG = "CloudTtsRouter"
        private const val KEY_PATH_SKIP_MS = 5 * 60_000L

        /**
         * Which dashie_cloud vendor speaks the brain's voice. Pure (JVM-tested).
         * Was `brainVoiceProvider != "elevenlabs"`, which sent ANY other provider to Inworld
         * silently: a `gemini` voice id would have reached inworld-tts and failed as silence
         * (VH 2026-10-11). Unknown providers still speak Inworld, but say so ([VendorPick.unknown]).
         * Gemini is NOT a brain vendor: it is its own engine (`voice.ttsProvider = gemini`).
         */
        fun brainVendor(devOverride: String, brainVoiceProvider: String?): VendorPick = when (devOverride) {
            VoicePreferences.CLOUD_TTS_INWORLD -> VendorPick(inworld = true)       // dev override: force Inworld
            VoicePreferences.CLOUD_TTS_ELEVENLABS -> VendorPick(inworld = false)   // dev override: force ElevenLabs
            else -> when (val p = brainVoiceProvider?.lowercase()?.takeIf { it.isNotBlank() }) {
                null, TtsLadder.PROVIDER_INWORLD -> VendorPick(inworld = true)    // no provider (e.g. a follow-up) → Inworld default
                TtsLadder.PROVIDER_ELEVENLABS -> VendorPick(inworld = false)
                else -> VendorPick(inworld = true, unknown = p)
            }
        }
    }
}
