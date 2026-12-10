package com.dashieapp.Dashie.halite.preferences.scope

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.voice.speakerid.VoiceprintStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Thread SO: sign-out clears what belongs to the Dashie account and nothing else (John, 2026-09-16/17).
 *
 * Every declared store is seeded, then swept. Legs: ① each CLEAR key/file/dir is gone; ② each KEEP
 * survives with its value; ③ John's named examples (font size clears, HA zoom stays), the 09-16 sports
 * leak and real voiceprint FILES; ④ an undeclared key is cleared and reported, and an undeclared file is
 * reported and left alone; ⑤ a reset that throws is a DROP and the rest of the sweep still happens;
 * ⑥ all three de-auth paths call the sweep (a source-level check, the weaker instrument, named as such).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SignOutSweeperTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun sp(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun seedEverything() {
        for (store in SignOutScopeManifest.STORES) {
            when (store) {
                is StoreDecl.WholeFile -> sp(store.name).edit().putString("seeded", "x").commit()
                is StoreDecl.KeyedFile -> {
                    val e = sp(store.name).edit()
                    store.rules.keys.forEach { e.putString(it, "seeded-$it") }
                    store.prefixRules.forEach { (p, _) -> e.putString("${p}probe", "seeded") }
                    e.commit()
                }
                is StoreDecl.Directory -> {
                    val root = when (store.root) {
                        StoreRoot.FILES -> context.filesDir
                        StoreRoot.CACHE -> context.cacheDir
                        StoreRoot.EXTERNAL_FILES -> context.getExternalFilesDir(null) ?: continue
                    }
                    File(root, store.path).apply { mkdirs() }.resolve("seeded.bin").writeText("x")
                }
            }
        }
    }

    @Test
    fun clearsAccountStateAndKeepsThePanelAndTheHouse() {
        seedEverything()
        val report = SignOutSweeper.sweep(context, "test")

        for (store in SignOutScopeManifest.STORES) {
            when (store) {
                is StoreDecl.WholeFile -> {
                    val present = sp(store.name).contains("seeded")
                    if (store.rule == SignOutRule.CLEAR) assertFalse("${store.name} should be cleared", present)
                    else assertTrue("${store.name} should be kept", present)
                }
                is StoreDecl.KeyedFile -> store.rules.forEach { (key, rule) ->
                    val present = sp(store.name).contains(key)
                    if (rule == SignOutRule.CLEAR) assertFalse("${store.name}/$key should be cleared", present)
                    else assertEquals("${store.name}/$key should be kept", "seeded-$key", sp(store.name).getString(key, null))
                }
                is StoreDecl.Directory -> {
                    val root = when (store.root) {
                        StoreRoot.FILES -> context.filesDir
                        StoreRoot.CACHE -> context.cacheDir
                        StoreRoot.EXTERNAL_FILES -> context.getExternalFilesDir(null) ?: continue
                    }
                    val exists = File(root, store.path).exists()
                    if (store.rule == SignOutRule.CLEAR) assertFalse("${store.name} should be deleted", exists)
                    else assertTrue("${store.name} should be kept", exists)
                }
            }
        }
        // Seeding is type-agnostic (every key a String), so the typed getters inside the resets may throw here —
        // that is this test's artifact, and it doubles as proof that a throwing reset never stops the sweep.
        // The resets' behaviour is SignOutResetsTest's job; no STORE may drop.
        assertTrue(report.drops.toString(), report.drops.all { it.startsWith("reset:") })
        assertTrue(report.undeclaredKeys.toString(), report.undeclaredKeys.isEmpty())
    }

    @Test
    fun johnsExamplesAndTheSportsLeak() {
        val lite = sp("dashie_lite_prefs")
        lite.edit()
            .putInt("widget_font_size", 150)          // John: "Font size should clear because that's non HA"
            .putInt("widget_zoom", 125)
            .putInt("dashboard_zoom", 60)             // John: "HA zoom level should not clear"
            .putString("ha_url", "http://ha.local:8123/lovelace")
            .putString("mqtt_password", "broker-secret")
            .putString("lock_pin", "1234")            // the account-delete path used to wipe this and unlock the kiosk
            .putString("supabase_jwt", "jwt")
            .putString("zip_code", "32801")           // John Q3: the household's location clears
            .putBoolean("use_24_hour_clock", true)    // John Q3: kept
            .commit()
        sp("dashie_sports_prefs").edit().putString("selected_teams_json", "[{\"name\":\"Celtic U13\"}]").commit()

        SignOutSweeper.sweep(context, "test")

        assertFalse(lite.contains("widget_font_size"))
        assertFalse(lite.contains("widget_zoom"))
        assertEquals(60, lite.getInt("dashboard_zoom", -1))
        assertEquals("http://ha.local:8123/lovelace", lite.getString("ha_url", null))
        assertEquals("broker-secret", lite.getString("mqtt_password", null))
        assertEquals("1234", lite.getString("lock_pin", null))
        assertFalse(lite.contains("supabase_jwt"))
        assertFalse(lite.contains("zip_code"))
        assertTrue(lite.getBoolean("use_24_hour_clock", false))
        assertFalse(sp("dashie_sports_prefs").contains("selected_teams_json"))
    }

    @Test
    fun voiceprintFilesAreDeletedAndTheLiveStoreForgetsThem() {
        val store = VoiceprintStore(context)
        store.addVector("m1", "Jack", FloatArray(256) { it / 256f }, VoiceprintStore.Source.EXPLICIT, nowMs = 1)
        store.enrollmentAudioDir("m1").resolve("take1.wav").writeText("audio")
        val dir = File(context.filesDir, "speakerid")
        assertTrue("control: voiceprints on disk before sign-out", dir.walkBottomUp().count { it.isFile } >= 2)

        val report = SignOutSweeper.sweep(context, "test")

        assertFalse("filesDir/speakerid must not exist after sign-out", dir.exists())
        assertTrue(report.summary(), report.summary().contains("files/speakerid=deleted("))
        assertTrue("the running store must not still match the previous household", store.getProfiles().isEmpty())
    }

    @Test
    fun undeclaredKeyIsClearedAndReportedUndeclaredFileIsReportedAndKept() {
        sp("dashie_lite_prefs").edit().putString("zz_undeclared_probe", "x").commit()
        sp("zz_undeclared_file").edit().putString("k", "v").commit()

        val report = SignOutSweeper.sweep(context, "test")

        assertFalse(sp("dashie_lite_prefs").contains("zz_undeclared_probe"))
        assertTrue(report.undeclaredKeys.contains("dashie_lite_prefs:zz_undeclared_probe"))
        assertTrue(report.undeclaredFiles.toString(), report.undeclaredFiles.contains("zz_undeclared_file"))
        assertEquals("v", sp("zz_undeclared_file").getString("k", null))
    }

    @Test
    fun aThrowingResetIsADropAndTheSweepStillCompletes() {
        // layout_mode stored as an Int makes getString throw inside RESET_LAYOUT_UNLESS_KIOSK.
        sp("dashie_lite_prefs").edit().putInt("layout_mode", 7).putInt("widget_font_size", 150).commit()
        sp("dashie_sports_prefs").edit().putString("selected_teams_json", "[]").commit()

        val report = SignOutSweeper.sweep(context, "test")

        assertTrue(report.drops.toString(), report.drops.contains("reset:RESET_LAYOUT_UNLESS_KIOSK"))
        assertFalse(sp("dashie_lite_prefs").contains("widget_font_size"))
        assertFalse(sp("dashie_sports_prefs").contains("selected_teams_json"))
        assertNotNull(report.summary())
    }

    /** Weaker instrument (source text, not behaviour): each de-auth path must call the one sweep. */
    @Test
    fun allThreeDeAuthPathsCallTheSweep() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "app/src/main/java").isDirectory }
        fun src(rel: String) = File(root, "app/src/main/java/com/dashieapp/Dashie/$rel").readText()
        for (rel in listOf(
            "MainBroadcastManager.kt",
            "webview/delegates/JsBridgeSystemDelegate.kt",
            "halite/auth/KioskJwtRefresher.kt",
        )) {
            assertTrue("$rel must call SignOutSweeper.sweep", src(rel).contains("SignOutSweeper.sweep("))
        }
        assertNull(
            "the account-delete keep-list (which wiped the kiosk lock) must be gone",
            Regex("fun clearMainPrefsKeepingHa").find(src("webview/delegates/JsBridgeSystemDelegate.kt")),
        )
    }
}
