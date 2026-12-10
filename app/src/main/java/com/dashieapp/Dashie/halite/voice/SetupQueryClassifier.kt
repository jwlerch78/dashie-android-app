package com.dashieapp.Dashie.halite.voice

/**
 * "What are you using for speech?" — the `dashie_setup` category (contract #6).
 *
 * Kept out of [KotlinIntentPatterns] for the same reason [OpenAppClassifier] is: that file sits
 * at its 800-line budget, and the gate exists precisely to stop a category being appended to it
 * instead of being given a home. Unlike `OpenAppClassifier` this one IS mirrored from the shared
 * JS canonical — the patterns come from [GeneratedIntentData], generated from
 * `js/vendor/dashie-shared/intent-classifier/src/patterns.js`, so a Kotlin-only divergence is
 * impossible by construction. That was V's design point, adopted by O: a Kotlin-only category
 * would have been the fifth HA-Assist/cascade lane asymmetry one day after the audit that named
 * the class.
 *
 * ## 🔴 The answer is composed by the CALLER, and the empty `ttsResponse` is deliberate
 * The truthful answer needs resolved runtime state — the live [VoiceCapabilityReport] — which a
 * pure classifier has no business holding. `query_time` takes its one fact as a `classify`
 * parameter instead; that scales to an Int and not to a capability record that would then be
 * built on **every transcript** to answer a question nobody usually asks. So this returns the
 * category and [VoiceSetupAnswer] does the work, in the arm that handles it.
 *
 * ## Why the two JS sources are unioned here
 * JS exports two predicates; Kotlin has one classifier. A CONSUMPTION difference in hand-written
 * logic — the same shape as the volume lists, and documented the same way. The golden vectors
 * (`isSetupQuery` cases in `intent-vectors.json`) are what hold the two behaviours together.
 */
object SetupQueryClassifier {

    private val SETUP_QUERY = listOf(
        Regex(GeneratedIntentData.SETUP_QUERY_USING, RegexOption.IGNORE_CASE),
        Regex(GeneratedIntentData.SETUP_QUERY_ENGINE, RegexOption.IGNORE_CASE),
    )

    /**
     * ⚠️ Called LAST in [KotlinIntentPatterns.classify], and the position is load-bearing rather
     * than incidental: this is the rarest category and the one whose false positive is worst —
     * it *answers* instead of doing what was asked. Running last gives every command classifier
     * first refusal, which is what keeps "turn up the voice volume" a volume command even if
     * these patterns were loosened. 📌 That protection is real but partial, and the corpus proves
     * the boundary: under a deliberately greedy injection, "turn up the voice volume" survived
     * (the volume classifier claimed it first) while "what is the voice volume" and "open the
     * voice settings" were stolen. Ordering covers what an earlier category claims; only the
     * patterns cover the rest.
     *
     * [normalized] should be lowercased + trimmed of trailing punctuation by the caller.
     */
    fun classify(normalized: String): KotlinIntentPatterns.InterceptResult? {
        if (SETUP_QUERY.none { it.containsMatchIn(normalized) }) return null
        return KotlinIntentPatterns.InterceptResult("dashie_setup", "query_setup", "")
    }
}
