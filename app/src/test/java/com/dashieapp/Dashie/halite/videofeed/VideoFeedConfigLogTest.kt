package com.dashieapp.Dashie.halite.videofeed

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * D-475: the configJson setter's enabled-flip trace printed `configJson.take(300)`, and local configJson KEEPS camera
 * logins (HomeFeedStore keepLocalSecrets). A bare android.util.Log never reaches PersistentLog's redactor, so nothing
 * scrubbed it. Floor: VideoFeedsSettings.kt:16 (the other line) needs a SettingsActivity; it is fixed by read only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoFeedConfigLogTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val pass = "Pz7@k:w/9%q"
    private val config = JSONObject().put("enabled", true).put("rules", JSONArray().put(JSONObject().put("id", "garage")
        .put("streamSourceType", "rtsp").put("streamSourceUrl", "rtsp://viewer:Pz7%40k%3Aw%2F9%25q@192.168.86.31/stream1"))).toString()

    @Before fun clean() { ShadowLog.clear() }

    @Test fun the_enabled_flip_trace_runs_and_carries_no_login() {
        VideoFeedPreferences(ctx).configJson = config
        assertTrue("the flip branch must have run, or the absence below proves nothing",
            ShadowLog.getLogs().any { it.tag == "VF_DEBUG" && "CHANGED enabled" in it.msg })
        assertTrue(ShadowLog.getLogs().any { it.tag == "VF_DEBUG" && "rules=1" in it.msg })
        assertFalse("a camera password reached the log", LogSecretScan.found(pass))
    }

    /** CONTROL: the old line's shape, logged, is found by the same scan. */
    @Test fun control_the_old_trace_would_be_found() {
        Log.w("VF_DEBUG", "  configJson (first 300): ${config.take(300)}")
        assertTrue(LogSecretScan.found(pass))
    }
}
