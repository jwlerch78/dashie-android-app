package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection

/**
 * Schema definition for the Wake Mode settings page.
 *
 * Uses Navigation items with dynamic `checked` state (read from preferences each render)
 * so the 4 mode options display inline as checkmark items — no sub-menu needed.
 *
 * Below the mode options, conditional sections show calibration controls:
 * - Camera mode: threshold info + "Calibrate Motion Detection" button
 * - Face mode: distance info + "Calibrate Face Detection" button
 */
object WakeModePageSchema {

    private val isCameraMode = Condition.Equals("display.motionWakeMode", "camera")
    private val isFaceMode = Condition.Equals("display.motionWakeMode", "face")
    private val isVoiceMode = Condition.Equals("display.motionWakeMode", "voice")

    /**
     * Brightness mode AND a device that actually runs the light path (board D-027).
     *
     * 🔴 THE SECOND HALF IS NOT DEFENSIVE POLISH. `MotionWakeManager.fallbackToSensorDetection()`
     * picks PROXIMITY first and the user's mode choice never enters that function, so on a
     * proximity-equipped device the light path never runs and the threshold is never read.
     * Showing the calibration there would be a control that cannot do anything, under a mode
     * whose sublabel already promises "Uses ambient light sensor". John, 2026-09-21: hide it.
     * Reversing proximity-first is deferred to 1.1.6, to be decided on the wake telemetry
     * shipping alongside this rather than on reasoning.
     */
    private val isCalibratableBrightnessMode = Condition.And(listOf(
        Condition.Equals("display.motionWakeMode", "brightness"),
        Condition.IsTrue("display.lightWakeCalibratable")
    ))

    /** Item ids are `wake_<value>` (wake_disabled, wake_camera, …) as before the shared table. */
    private val modeOptions = com.dashieapp.Dashie.halite.screensaver.WakeModes.ALL

    /**
     * Create the schema. Called fresh each render so `currentMode` reflects live preferences.
     * @param currentMode The current motionWakeMode value from preferences
     */
    fun create(currentMode: String) = SettingsPageSchema(
        id = "wake_mode",
        title = "Wake Mode",
        sections = listOf(
            modeSelectionSection(currentMode),
            motionCalibrationSection(),
            faceCalibrationSection(),
            brightnessCalibrationSection(),
            voiceCalibrationSection()
        )
    )

    private fun modeSelectionSection(currentMode: String) = SettingsSection(
        items = modeOptions.map { option ->
            SchemaItem.Navigation(
                id = "wake_${option.value}",
                label = option.label,
                sublabel = option.description,
                navigateTo = "action:set_wake_mode:${option.value}",
                checked = option.value == currentMode,
                // K5: don't offer Brightness on a device with neither sensor. The KF2150 has no
                // TYPE_LIGHT and no TYPE_PROXIMITY (HW measured; 8 other sensors present), so
                // picking it there only logs "No light sensor available either - motion wake
                // disabled" (MotionWakeManager:281-282) and silently does nothing.
                // ⚠️ Gated on AVAILABILITY, not on `display.lightWakeCalibratable` — that one is
                // `hasLight && !hasProximity` and would hide this mode on a light+proximity device
                // WHERE IT WORKS. Every other mode is unconditional: camera/face have their own
                // gates and Touch/Voice need no sensor.
                visibleWhen = if (option.value == com.dashieapp.Dashie.halite.screensaver.WakeModes.BRIGHTNESS) {
                    Condition.IsTrue("display.brightnessWakeAvailable")
                } else {
                    null
                }
            )
        }
    )

    private fun motionCalibrationSection() = SettingsSection(
        header = "Motion Detection",
        visibleWhen = isCameraMode,
        items = listOf(
            SchemaItem.Info(
                id = "motion_threshold_display",
                label = "Threshold",
                valueKey = "display.motionThresholdDisplay"
            ),
            SchemaItem.Action(
                id = "calibrate_motion",
                label = "Calibrate Motion Detection",
                action = "openMotionCalibration"
            )
        )
    )

    private fun brightnessCalibrationSection() = SettingsSection(
        header = "Brightness Detection",
        visibleWhen = isCalibratableBrightnessMode,
        items = listOf(
            SchemaItem.Info(
                id = "brightness_threshold_display",
                label = "Sensitivity",
                valueKey = "display.brightnessWakeLuxDisplay"
            ),
            SchemaItem.Action(
                id = "calibrate_brightness",
                label = "Calibrate Brightness Detection",
                action = "openBrightnessCalibration"
            )
        )
    )

    private fun voiceCalibrationSection() = SettingsSection(
        header = "Voice Detection",
        visibleWhen = isVoiceMode,
        items = listOf(
            SchemaItem.Info(
                id = "sound_threshold_display",
                label = "Sensitivity",
                valueKey = "display.soundWakeDbDisplay"
            ),
            SchemaItem.Action(
                id = "calibrate_sound",
                label = "Calibrate Voice Detection",
                action = "openSoundCalibration"
            )
        )
    )

    private fun faceCalibrationSection() = SettingsSection(
        header = "Face Detection",
        visibleWhen = isFaceMode,
        items = listOf(
            SchemaItem.Info(
                id = "face_distance_display",
                label = "Distance",
                valueKey = "display.faceDistanceDisplay"
            ),
            SchemaItem.Action(
                id = "calibrate_face",
                label = "Calibrate Face Detection",
                action = "openFaceCalibration"
            )
        )
    )
}
