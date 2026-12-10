package com.dashieapp.Dashie.halite.kidboot

/**
 * Does this Dashie Kids build have a way to use voice? NOT YET: BW-STRUCTURE-dashie-kids-boot.md:158 has AI voice off
 * in the MVP by construction (A4 skips the wake word), and a Kids voice entry point is unassigned (John/O, 10-17).
 *
 * The Tablet settings Voice row (John 10-16: "For voice and ai it should just be to enable it for the tablet") is
 * built, and shows only while this is true, so the row and its reader land in the same build (O 10-16: a setting
 * with no reader is not a feature).
 *
 * 🔴 Whoever sets this true, in the same change:
 *  - the voice entry point that reads `voice.enabled` in a Kids build;
 *  - CreditStateHolder inert in Kids: no CR2 prompt, never "Voice unavailable" for credits. John 10-16: "This is
 *    for plus and won't use credits."
 *  - the backend fact "a Plus household never gets insufficient_credits", re-derived from source.
 * Structure §2.
 */
object KidsVoice {
    const val AVAILABLE = false
}
