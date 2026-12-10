package com.dashieapp.Dashie.halite.voice.tts

import android.media.AudioAttributes

/**
 * The ONE [AudioAttributes] for an HA-Assist reply, and the only thing allowed to describe it.
 *
 * ## Why this exists (standing rule 1, and trap 28)
 * `HaTtsPlayer` has two routes — the AEC-teed PCM player and the legacy MediaPlayer — and each
 * built its own attributes. That is how D-002's original fix went wrong: `adee56c5` changed
 * `USAGE_ASSISTANT` → `USAGE_MEDIA` on the **MediaPlayer** branch, the reporter's device takes the
 * **AEC** branch, and so a shipped "fix" did nothing for the person who reported it. Two copies of
 * one audio policy, drifting independently, in the file whose whole job is that policy.
 *
 * ## And why [describe] lives here rather than in the logger
 * The diagnostic used to print `usage=MEDIA` as a **hardcoded literal** — it would have said MEDIA
 * whatever the track did, which is trap 28: a shipped probe printing a constant for the exact field
 * it was built to measure. [describe] reads the very object handed to the builder, so if someone
 * changes the policy above, the log follows it instead of continuing to reassure us.
 *
 * ⚠️ `AudioTrack.getAudioAttributes()` is API 33+, and the devices this bug lives on are API 27,
 * so reading it back off the track is not available. Describing the object that CONFIGURED the
 * track is the strongest honest option.
 */
object TtsAudioAttributes {

    /**
     * USAGE_MEDIA (→ STREAM_MUSIC, the media-volume rocker) — NOT USAGE_ASSISTANT.
     * STREAM_ASSISTANT is a separate stream the user can't adjust and defaults to 0 on some
     * devices (verified silent on Samsung SM-X200), so USAGE_ASSISTANT playback is inaudible
     * there. USAGE_MEDIA is also what AEC3 requires (VoiceDuckController).
     */
    val MEDIA_SPEECH: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /** Human-readable, derived from [attrs] itself — never a literal. */
    fun describe(attrs: AudioAttributes?): String {
        if (attrs == null) return "usage=unknown contentType=unknown"
        val usage = when (attrs.usage) {
            AudioAttributes.USAGE_MEDIA -> "MEDIA"
            AudioAttributes.USAGE_ASSISTANT -> "ASSISTANT"
            AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE -> "ASSISTANCE_NAV"
            AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY -> "ASSISTANCE_A11Y"
            AudioAttributes.USAGE_VOICE_COMMUNICATION -> "VOICE_COMMUNICATION"
            AudioAttributes.USAGE_NOTIFICATION -> "NOTIFICATION"
            AudioAttributes.USAGE_ALARM -> "ALARM"
            else -> "other(${attrs.usage})"
        }
        val content = when (attrs.contentType) {
            AudioAttributes.CONTENT_TYPE_SPEECH -> "SPEECH"
            AudioAttributes.CONTENT_TYPE_MUSIC -> "MUSIC"
            AudioAttributes.CONTENT_TYPE_SONIFICATION -> "SONIFICATION"
            else -> "other(${attrs.contentType})"
        }
        return "usage=$usage contentType=$content"
    }
}
