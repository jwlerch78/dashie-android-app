package com.dashieapp.Dashie.halite.preferences

import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A3 (HC 10-18), red-first: "cameras on" is written to the pref alone (VideoFeedSwitch.set, the settings toggle), but
 * the configJson setter copies the JSON's `enabled` over the pref on EVERY write. So a later rule save could switch
 * cameras off and hide the sidebar camera button (e.g. adding a login from Smart Home camera detail).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoFeedEnabledSurvivesSaveTest {
    private val prefs = VideoFeedPreferences(ApplicationProvider.getApplicationContext())
    private fun rule() = JSONObject().put("id", "front").put("name", "Front").put("streamSourceType", "rtsp")
        .put("streamSourceUrl", "rtsp://192.168.86.31:554/stream2").put("enabled", true)

    @Test fun switching_cameras_on_survives_saving_a_camera() {
        prefs.configJson = """{"enabled":false,"rules":[]}"""
        prefs.enabled = true                  // what VideoFeedSwitch.set(context, true) writes
        prefs.saveRule(rule())
        assertTrue("saving a camera switched cameras OFF", prefs.enabled)
    }

    // Control: the web Settings page (saveVideoFeedConfig writes configJson whole) still turns cameras on AND off.
    @Test fun a_whole_config_write_from_outside_still_sets_the_switch_both_ways() {
        prefs.configJson = """{"enabled":true,"rules":[]}"""
        assertTrue(prefs.enabled)
        prefs.configJson = """{"enabled":false,"rules":[]}"""
        assertFalse(prefs.enabled)
    }

    @Test fun switching_cameras_on_survives_deleting_a_camera() {
        prefs.configJson = """{"enabled":false,"rules":[]}"""
        prefs.enabled = true
        prefs.saveRule(rule())
        prefs.deleteRule("front")
        assertTrue("deleting a camera switched cameras OFF", prefs.enabled)
    }
}
