package com.dashieapp.Dashie.halite.preferences.scope

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.preferences.AiPreferences
import com.dashieapp.Dashie.halite.preferences.VoicePreferences
import com.dashieapp.Dashie.halite.screensaver.ScreensaverPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Both branches of every [SignOutReset] (O -27, 2026-09-17). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SignOutResetsTest {

    private lateinit var context: Context
    private lateinit var prefs: HalitePreferences
    private val lite get() = context.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs = HalitePreferences(context)
    }

    private fun run(fn: SignOutReset) = SignOutResets.apply(fn, prefs, lite)

    // ── RESET_LAYOUT_UNLESS_KIOSK (John Q5) ──

    @Test fun layoutWidgetsOrSinglePanelResetsToDefault() {
        for (v in listOf("widgets", "single_panel")) {
            lite.edit().putString("layout_mode", v).commit()
            run(SignOutReset.RESET_LAYOUT_UNLESS_KIOSK)
            assertFalse("$v should reset", lite.contains("layout_mode"))
        }
    }

    @Test fun layoutKioskStays() {
        lite.edit().putString("layout_mode", "kiosk").commit()
        run(SignOutReset.RESET_LAYOUT_UNLESS_KIOSK)
        assertEquals("kiosk", lite.getString("layout_mode", null))
    }

    // ── CLEAR_PHOTO_SOURCE_IF_ACCOUNT (John Q6) ──

    @Test fun accountPhotoSourcesClear() {
        for (v in SignOutResets.ACCOUNT_PHOTO_SOURCES) {
            lite.edit().putString("photo_source_type", v).commit()
            run(SignOutReset.CLEAR_PHOTO_SOURCE_IF_ACCOUNT)
            assertFalse("$v should clear", lite.contains("photo_source_type"))
        }
    }

    @Test fun houseAndNeutralPhotoSourcesStay() {
        for (v in listOf(ScreensaverPreferences.PHOTO_SOURCE_HA_MEDIA, ScreensaverPreferences.PHOTO_SOURCE_IMMICH,
                ScreensaverPreferences.PHOTO_SOURCE_UNSPLASH)) {
            lite.edit().putString("photo_source_type", v).commit()
            run(SignOutReset.CLEAR_PHOTO_SOURCE_IF_ACCOUNT)
            assertEquals(v, lite.getString("photo_source_type", null))
        }
    }

    // ── REVERT_VOICE_OFF_CLOUD (John Q7/Q10) ──

    @Test fun cloudVoiceRevertsToHaAssist() {
        prefs.voice.sttProvider = VoicePreferences.STT_DASHIE_CLOUD
        prefs.voice.ttsProvider = VoicePreferences.TTS_DASHIE_CLOUD
        prefs.voice.cloudShareAvailable = true
        AiPreferences(context).aiModel = "gemini-2.5-flash"
        run(SignOutReset.REVERT_VOICE_OFF_CLOUD)
        assertEquals(VoicePreferences.STT_VA_DEFAULT, prefs.voice.sttProvider)
        assertEquals(VoicePreferences.TTS_ANDROID_VOICE, prefs.voice.ttsProvider)
        assertFalse(prefs.voice.cloudShareAvailable)
        assertEquals("ha_assist", prefs.voice.pipelinePreset)
        // ONE canonical value: both readers of ai_model agree after the reset (their absent-key defaults differ).
        assertEquals(VoicePreferences.AI_MODEL_HOME_ASSISTANT, prefs.voice.aiModel)
        assertEquals(prefs.voice.aiModel, AiPreferences(context).aiModel)
    }

    @Test fun houseVoiceEnginesStay() {
        prefs.voice.sttProvider = VoicePreferences.STT_LOCAL_URL
        prefs.voice.ttsProvider = VoicePreferences.TTS_HA_ENGINE
        run(SignOutReset.REVERT_VOICE_OFF_CLOUD)
        assertEquals(VoicePreferences.STT_LOCAL_URL, prefs.voice.sttProvider)
        assertEquals(VoicePreferences.TTS_HA_ENGINE, prefs.voice.ttsProvider)
    }
}
