package com.dashieapp.Dashie.halite.preferences.scope

import android.content.SharedPreferences
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.screensaver.ScreensaverPreferences
import com.dashieapp.Dashie.halite.settings.schema.wiring.VoicePresetSeeder

/**
 * The implementations of [SignOutReset]. Each one is conditional, and each branch is unit-tested
 * (SignOutResetsTest). They run BEFORE the sweep's clears, so they read the signed-out account's real
 * values.
 */
object SignOutResets {

    /** Photo sources that are the Dashie account or the household's Google login. */
    val ACCOUNT_PHOTO_SOURCES = setOf(
        ScreensaverPreferences.PHOTO_SOURCE_SUPABASE,
        ScreensaverPreferences.PHOTO_SOURCE_GOOGLE_DRIVE,
        ScreensaverPreferences.PHOTO_SOURCE_GOOGLE,
    )

    const val LAYOUT_KIOSK = "kiosk"

    fun apply(fn: SignOutReset, prefs: HalitePreferences, litePrefs: SharedPreferences) {
        when (fn) {
            // Already the de-auth floor on every path (sign-out, revoke) — the manifest now names the
            // keys it owns. ai_model is always WRITTEN (home_assistant), never removed: its two readers
            // disagree on the absent default (AiPreferences.DEFAULT_AI_MODEL vs VoicePreferences
            // AI_MODEL_HOME_ASSISTANT), so a remove() would split the device.
            SignOutReset.REVERT_VOICE_OFF_CLOUD -> VoicePresetSeeder.revertOffCloud(prefs.voice)
            SignOutReset.RESET_LAYOUT_UNLESS_KIOSK -> {
                if (litePrefs.getString(KEY_LAYOUT_MODE, null) != LAYOUT_KIOSK) {
                    litePrefs.edit().remove(KEY_LAYOUT_MODE).commit()
                }
            }
            SignOutReset.CLEAR_PHOTO_SOURCE_IF_ACCOUNT -> {
                if (litePrefs.getString(KEY_PHOTO_SOURCE_TYPE, null) in ACCOUNT_PHOTO_SOURCES) {
                    litePrefs.edit().remove(KEY_PHOTO_SOURCE_TYPE).commit()
                }
            }
        }
    }

    private const val KEY_LAYOUT_MODE = "layout_mode"
    private const val KEY_PHOTO_SOURCE_TYPE = "photo_source_type"
}
