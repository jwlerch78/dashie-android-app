package com.dashieapp.Dashie.webview.delegates

import android.content.Context
import android.os.Looper
import android.webkit.WebView
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.preferences.SettingsSyncNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.time.Duration

/**
 * `general.language` cloud → native (the SETTINGS_KEY_MAP `native:` setter). The key is declared
 * HOUSEHOLD but had no cloud → native path, so a second device never followed a change. This pins the
 * setter AND the no-echo property: a cloud-originated set must not upload back out.
 *
 * Mutations (run 2026-10-06, each turns its leg red):
 *  · `general.language = value` removed ⇒ storesTheTag
 *  · blank guard removed ⇒ aBlankTagIsRefused
 *  · "language" mapped in PREF_KEY_TO_CATEGORY instead of SYNC_EXEMPT ⇒ aCloudSetDoesNotUpload
 *  · "language" removed from SYNC_EXEMPT ⇒ noFalseDropOnALanguageChange
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LanguageSetterTest {

    private lateinit var ctx: Context
    private lateinit var prefs: HalitePreferences
    private lateinit var display: JsBridgeDisplayDelegate
    private val dispatched = mutableListOf<String>()

    @Before fun setup() {
        ShadowLog.clear()
        ctx = RuntimeEnvironment.getApplication()
        prefs = HalitePreferences(ctx)
        display = JsBridgeDisplayDelegate(ctx, WebView(ctx)) { prefs }
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

    @Test fun storesTheTag() {
        display.setLanguage("es-ES")
        assertEquals("es-ES", prefs.general.language)
        assertEquals("es-ES", display.getLanguage())
    }

    @Test fun systemRoundTrips() {
        display.setLanguage("es-ES")
        display.setLanguage("system")
        assertEquals("system", prefs.general.language)
    }

    @Test fun aBlankTagIsRefused() {
        display.setLanguage("fr-FR")
        display.setLanguage("   ")
        assertEquals("a blank cloud value must not wipe the device's language", "fr-FR", prefs.general.language)
    }

    /** The no-echo property. CONTROL first: a mapped key in the same watched file DOES dispatch, so an
     *  empty list below is the notifier choosing not to, not a notifier that never runs. */
    @Test fun aCloudSetDoesNotUpload() {
        val notifier = SettingsSyncNotifier(ctx) { dispatched += it }
        notifier.start()
        ctx.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE)
            .edit().putString("header_text_mode", "custom").commit()
        settle()
        assertTrue("control: a mapped key must dispatch, got $dispatched", "display" in dispatched)

        dispatched.clear()
        display.setLanguage("de-DE")
        settle()
        assertEquals("a cloud-originated setLanguage must not upload back out", emptyList<String>(), dispatched)
    }

    @Test fun noFalseDropOnALanguageChange() {
        SettingsSyncNotifier(ctx) { dispatched += it }.start()
        display.setLanguage("it-IT")
        settle()
        val drops = ShadowLog.getLogs().filter { it.msg.contains("DROP: watched pref 'language'") }
        assertEquals(emptyList<Any>(), drops)
    }
}
