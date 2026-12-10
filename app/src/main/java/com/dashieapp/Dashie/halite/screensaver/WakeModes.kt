package com.dashieapp.Dashie.halite.screensaver

/**
 * The screen-wake sources a user can pick (`screensaver.motionWakeMode`), with every label each
 * surface shows for them.
 *
 * ## Why one table
 *
 * Until the Voice source was added (2026-10-03) the value→label map was hand-copied in SEVEN
 * places — the Wake Mode page, its summary row, the sidebar picker and formatter, the Control
 * Center (twice) and the JS bridge's description. Adding a fifth source would have meant editing
 * all seven and missing one (standing rule 1: share before writing another copy). Every Kotlin
 * surface now reads this table. The one copy that cannot share it is the web Console's
 * `WAKE_MODES` (`dashie-console` `js/pages/devices-detail-modals.js`, vendored from
 * `dashie-ha-console`); it falls back to the raw value for anything it does not list.
 */
object WakeModes {

    const val TOUCH = ScreensaverPreferences.MOTION_WAKE_DISABLED
    const val CAMERA = ScreensaverPreferences.MOTION_WAKE_CAMERA
    const val FACE = ScreensaverPreferences.MOTION_WAKE_FACE
    const val BRIGHTNESS = ScreensaverPreferences.MOTION_WAKE_BRIGHTNESS
    const val VOICE = ScreensaverPreferences.MOTION_WAKE_VOICE

    data class Mode(
        val value: String,
        /** Settings rows and summaries ("Motion (Camera)"). */
        val label: String,
        /** Control Center status line ("Wake: Motion"). */
        val shortLabel: String,
        /** Sidebar quick picker. */
        val pickerLabel: String,
        /** Wake Mode page sublabel. */
        val description: String,
    )

    /** Display order everywhere a list is shown. */
    val ALL = listOf(
        Mode(TOUCH, "Touch Only", "Touch", "Touch Only", "Screen only wakes on touch"),
        Mode(CAMERA, "Motion (Camera)", "Motion", "Motion (Camera)", "Uses front camera to detect movement"),
        Mode(FACE, "Face Detection (Camera)", "Face", "Face (Camera)", "Wakes when a face is detected nearby"),
        Mode(BRIGHTNESS, "Brightness Sensor", "Brightness", "Brightness Sensor", "Uses ambient light sensor to detect motion"),
        Mode(VOICE, "Voice (Sound Level)", "Voice", "Voice (Sound Level)",
            "Wakes when sound nearby passes a level you set"),
    )

    /** Unknown or legacy values (e.g. "touch") read as Touch Only, as every old copy did. */
    fun of(value: String?): Mode = ALL.firstOrNull { it.value == value } ?: ALL[0]

    fun label(value: String?): String = of(value).label

    /**
     * Does this mode run [com.dashieapp.Dashie.halite.MotionWakeManager]? Touch needs nothing and
     * Voice is driven by the microphone ([SoundWakeMonitor]), not the camera or light/proximity
     * sensors. Without the VOICE exclusion, picking Voice would build a MotionWakeManager that
     * falls back to the proximity sensor — a second, unasked-for wake source.
     */
    fun usesMotionWakeManager(value: String?): Boolean = value != TOUCH && value != VOICE
}
