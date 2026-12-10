package com.dashieapp.Dashie.halite.voice

import com.dashieapp.Dashie.halite.voice.stt.SttProviderManager

/**
 * The per-device VOICE CAPABILITY record — what this device's voice stack actually has
 * REGISTERED and what is actually RUNNING, in the frozen id vocabulary the console speaks.
 *
 * Built for Thread B's console device card (row 68's sibling): a per-device override is only
 * offerable if the console knows what this device can actually do. Published over the existing
 * `?cmd=voiceEngines` endpoint rather than a new one — `VoiceEnginesHandler` already enumerates
 * the neighbouring facts, already carries the "configured != reachable" caveat, and is already
 * reachable headlessly, which a fleet inventory requires (standing rule 1: share the first).
 *
 * ## 🔴 The one property this type exists to guarantee: REGISTERED, never OFFERED
 * `SttProviderFactory.resolvePriority` answers *"what would this preference resolve to"* — a
 * statement about the picker's vocabulary, which will happily name a provider that was never
 * registered on this hardware. **That was S's row-54 defect.** A capability record validated
 * against the picker lies on exactly the devices it exists to describe: a Fire HD with no
 * `RecognitionService`, a 32-bit box with no sherpa `.so`. So every field here is read from the
 * live [SttProviderManager], and the gap between `registered` and `available` is kept visible
 * rather than collapsed.
 *
 * ## Vocabulary
 * Ids come from `SttProviderFactory.settingValueOf`, which is DERIVED from the same table the
 * resolver uses — not hand-written here (CONTRACT #16 / `lint:voice-options`).
 * ⚠️ **This vocabulary is a SUPERSET of the console's offered set, on purpose.**
 * `sherpa_moonshine_tiny` is retired and deliberately absent from `STT_PROVIDER_IDS` (the OFFERED
 * rows), but a device that has tiny installed and base not still RUNS it via the retirement
 * bridge. A publisher of what-ran that could not say `sherpa_moonshine_tiny` would report the
 * running engine as unknown on precisely the devices the bridge exists to protect. Consumers must
 * treat "runs" and "is offered" as different questions.
 *
 * 🔴 **And it cuts BOTH ways — this is the direction that bites (Thread B, a157, found by
 * rendering the device card).** Naming a retired engine is required; OFFERING one is forbidden.
 * Building a picker from [Report.sttRegistered] directly would RESURRECT a retired engine through
 * the console card on exactly the devices that still run it — against the standing "no picker
 * offers it" ruling. ⇒ **Offer `registered ∩ the console's offered vocabulary`; name `running`
 * from the full superset.** Every consumer of this record faces that fork, and it is invisible
 * until someone renders a control from it.
 *
 * ## What a device CANNOT publish
 * An ESPHome/Wyoming satellite has no APK, no bridge and no Dashie runtime — it cannot answer
 * this. Its capabilities must be inferred integration-side from HA's device registry +
 * `assist_satellite` entities. That half is NOT verified ground and is not claimed here.
 */
object VoiceCapabilityReport {

    /** Which reply lane owns the voice stack right now — the two lanes register into DIFFERENT
     *  [SttProviderManager] instances (`VoicePipelineCoordinator` vs `HaLocalSttStage`), so a
     *  report that did not say which one it read would be ambiguous exactly where it matters. */
    const val LANE_HA_ASSIST = "ha_assist"
    const val LANE_CASCADE = "cascade"
    const val LANE_NONE = "none"

    data class Report(
        val lane: String,
        /** Registered on this device — the factory decided this hardware could. */
        val sttRegistered: List<String>,
        /** Registered AND `isAvailable()` right now. The gap vs [sttRegistered] is the finding. */
        val sttAvailable: List<String>,
        /** The chain currently INSTALLED in the manager — not what prefs would resolve to. */
        val sttPriority: List<String>,
        /** The provider that would lead a turn started now, or null if none can. */
        val sttRunning: String?,
        /** The TTS engine the next reply would actually be spoken with (`TtsRoutePlan`). */
        val ttsResolved: String?,
        /** Every engine this DEVICE could speak with, not only the one picked — the console's
         *  per-device picker is drawn from this. Device-local usability ONLY: account
         *  affordability is the console's to intersect (`TtsRoutePlan.availableIds`). */
        val ttsAvailable: List<String>,
        /** Registered types with NO frozen id. Reported, never dropped — standing rule 2. */
        val unmappedTypes: List<String>,
        /** True when a voice stack is up. When false every list above is empty BECAUSE nothing is
         *  registered yet — a different answer from "this device supports nothing", and the
         *  consumer must not cache the empty one as a capability record. */
        val stackUp: Boolean,
    )

    /**
     * The wire form. Lives here rather than in the wiring because the type that defines the
     * record should define how it is published — the wiring file's own KDoc says it holds
     * hook-ups, not logic, and the file-size gate enforced that when this was drafted there.
     */
    fun Report.toJson(): org.json.JSONObject = org.json.JSONObject()
        .put("stackUp", stackUp)
        .put("lane", lane)
        .put("stt", org.json.JSONObject()
            .put("registered", org.json.JSONArray(sttRegistered))
            .put("available", org.json.JSONArray(sttAvailable))
            .put("priority", org.json.JSONArray(sttPriority))
            .put("running", sttRunning ?: org.json.JSONObject.NULL))
        .put("tts", org.json.JSONObject()
            .put("resolved", ttsResolved ?: org.json.JSONObject.NULL)
            .put("available", org.json.JSONArray(ttsAvailable)))
        // Empty on a healthy device. Non-empty means a registered ProviderType has no frozen id —
        // reported rather than dropped, so the list lengths above stay truthful.
        .put("unmappedTypes", org.json.JSONArray(unmappedTypes))
        .put("note", "REGISTERED/RUNNING from the live stack — not the picker's vocabulary. " +
            "A satellite (ESPHome/Wyoming) cannot publish this; infer those from HA's device registry.")

    /**
     * @param lane one of the LANE_* constants.
     * @param capability the live manager's snapshot, or null when no stack is up.
     * @param idOf ProviderType to frozen setting id (`SttProviderFactory::settingValueOf`).
     * @param ttsResolved `NativeResponseTts.describeResolvedEngine()`, or null when unavailable.
     * @param ttsAvailable `NativeResponseTts.availableEngines()`. Empty only when that read
     *   failed — never a claim that the device can speak with nothing, since the device engine
     *   is always a candidate.
     */
    fun build(
        lane: String,
        capability: SttProviderManager.Capability?,
        idOf: (SttProviderManager.ProviderType) -> String?,
        ttsResolved: String?,
        ttsAvailable: List<String> = emptyList(),
    ): Report {
        if (capability == null) {
            // TTS is reported even with no STT stack up: the two are independent, and a device
            // that cannot hear can still be told which voice to answer in.
            return Report(
                lane, emptyList(), emptyList(), emptyList(), null,
                ttsResolved, ttsAvailable, emptyList(), false,
            )
        }
        // A type we cannot name is surfaced under unmappedTypes rather than silently dropped: a
        // shorter list would read as "this device has fewer engines", which is a wrong answer
        // rather than a missing one.
        val unmapped = LinkedHashSet<String>()
        fun ids(types: List<SttProviderManager.ProviderType>): List<String> =
            types.mapNotNull { t -> idOf(t) ?: run { unmapped.add(t.name); null } }

        return Report(
            lane = lane,
            sttRegistered = ids(capability.registered),
            sttAvailable = ids(capability.available),
            sttPriority = ids(capability.priority),
            sttRunning = capability.running?.let { idOf(it) },
            ttsResolved = ttsResolved,
            ttsAvailable = ttsAvailable,
            unmappedTypes = unmapped.toList(),
            stackUp = true,
        )
    }
}
