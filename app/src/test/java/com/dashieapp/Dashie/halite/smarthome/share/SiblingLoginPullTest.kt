package com.dashieapp.Dashie.halite.smarthome.share

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import com.dashieapp.Dashie.halite.videofeed.DirectFeed
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Collections

/**
 * A tablet that missed a phone's /camera-login asks a sibling for it (John 10-24, O approved): from sync, at boot and on
 * every rule write. And the user opening Smart Home settings is never refused by the 5-minute floor an automatic pull
 * spent (O's required change). Floor: not on a Wi-Fi reconnect alone, nor when the sibling comes up later.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SiblingLoginPullTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val pulls = Collections.synchronizedList(mutableListOf<String>())
    private val floors = Collections.synchronizedList(mutableListOf<Long>())
    private val originalPull = LoginShareListener.pullFromSibling
    private val originalKey = LoginShareListener.registerKey

    private fun rule(id: String, url: String, type: String = "rtsp") =
        JSONObject().put("id", id).put("streamSourceType", type).put("streamSourceUrl", url)

    @Before fun hook() {
        LoginShareListener.pullFromSibling = { _, t, floor -> pulls += t; floors += floor }
        LoginShareListener.registerKey = { true }
        ctx.getSharedPreferences(CredentialStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }
    @After fun restore() {
        LoginShareListener.stop(ctx, "test")
        LoginShareListener.pullFromSibling = originalPull; LoginShareListener.registerKey = originalKey
    }

    // ── which cameras lack a login ──
    @Test fun an_rtsp_rule_with_no_login_anywhere_is_missing() {
        assertEquals(1, LoginShareListener.missingCameraLogins(listOf(rule("garage", "rtsp://192.168.86.31/stream1")), emptySet()))
    }

    @Test fun control_a_url_login_a_stored_login_or_a_non_rtsp_feed_is_not_missing() {
        val rules = listOf(rule("a", "rtsp://u:p@192.168.86.31/s"), rule("b", "rtsp://192.168.86.32/s"), rule("c", "", "entity"))
        assertEquals(0, LoginShareListener.missingCameraLogins(rules, setOf("cam:b")))
        assertEquals(1, LoginShareListener.missingCameraLogins(rules, emptySet()))   // the same rules, b unstored: counted
    }

    // ── sync starts the pull ──
    @Test fun sync_on_a_signed_in_smart_home_tablet_pulls_for_a_missing_login_with_its_trigger() {
        SmartHomePreferences(ctx).enabled = true
        ConnectionPreferences(ctx).supabaseJwt = "jwt"; ConnectionPreferences(ctx).supabaseUserId = "owner-1"
        VideoFeedPreferences(ctx).configJson = JSONObject().put("enabled", true).put("rules", JSONArray().put(rule("garage", "rtsp://192.168.86.31/s"))).toString()
        LoginShareListener.sync(ctx, "boot")
        assertTrue(pulls.toString(), "camlogin_boot" in pulls)
    }

    /** John 11-11: the TP-Link keys move the same way. A tablet whose household has a KLAP device and no keys asks at boot. */
    @Test fun sync_pulls_for_missing_tplink_keys_and_not_once_they_are_held() {
        val origHousehold = MissingLogins.household; val origKid = MissingLogins.isKidTablet
        try {
            MissingLogins.household = { listOf(com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice(ip = "192.168.86.243", name = "Kitchen 1",
                brand = "TP-Link", model = "HS220(US)", kind = com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind.LIGHT_SWITCH, haDomain = null,
                protocols = setOf("tplink-klap"), access = com.dashieapp.Dashie.halite.smarthome.discovery.LocalAccess.NEEDS_ACCOUNT)) }
            MissingLogins.isKidTablet = { false }
            SmartHomePreferences(ctx).enabled = true
            ConnectionPreferences(ctx).supabaseJwt = "jwt"; ConnectionPreferences(ctx).supabaseUserId = "owner-1"
            VideoFeedPreferences(ctx).configJson = JSONObject().put("enabled", true).put("rules", JSONArray()).toString()
            LoginShareListener.sync(ctx, "boot")
            assertTrue(pulls.toString(), "tplink_boot" in pulls)
            pulls.clear()
            assertTrue(CredentialStore(ctx) { java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
                .put("tplink:account", "tplink", "klap", "{}".toByteArray()))
            LoginShareListener.sync(ctx, "boot")
            assertFalse("control: held keys are not asked for: $pulls", "tplink_boot" in pulls)
            LoginShareListener.tplinkTapped(ctx)
            assertFalse("a tap with the keys held does not ask", "tplink_tile_tap" in pulls)
        } finally { MissingLogins.household = origHousehold; MissingLogins.isKidTablet = origKid }
    }

    @Test fun control_signed_out_sync_pulls_nothing() {
        SmartHomePreferences(ctx).enabled = true
        ConnectionPreferences(ctx).supabaseJwt = ""; ConnectionPreferences(ctx).supabaseUserId = ""
        VideoFeedPreferences(ctx).configJson = JSONObject().put("enabled", true).put("rules", JSONArray().put(rule("garage", "rtsp://192.168.86.31/s"))).toString()
        LoginShareListener.sync(ctx, "boot")
        assertFalse(pulls.toString(), pulls.any { it.startsWith("camlogin_") })
    }

    // ── camera open + the Video Feeds page (John 10-24: "It should ask when the camera interface opens too") ──
    @Test fun opening_a_camera_with_no_login_anywhere_asks_a_sibling_on_the_30s_floor() {
        LoginShareListener.cameraOpened(ctx, "rtsp://192.168.86.31/stream1", "garage")
        assertEquals(listOf("camera_open"), pulls.toList()); assertEquals(listOf(HolderBrowser.USER_OPEN_FLOOR_MS), floors.toList())
    }

    /** O 10-24: the fill returns the URL unchanged for a URL that HAS a login too; that camera works and must never pull. */
    @Test fun control_opening_a_camera_whose_url_has_its_login_or_whose_login_is_stored_asks_nothing() {
        LoginShareListener.cameraOpened(ctx, "rtsp://admin:pw@192.168.86.31/stream1", "garage")
        assertTrue(CredentialStore(ctx) { java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
            .put("cam:porch", "rtsp", "camera", "{}".toByteArray()))
        LoginShareListener.cameraOpened(ctx, "rtsp://192.168.86.32/stream1", "porch")
        assertTrue(pulls.toString(), pulls.none { it == "camera_open" })   // scoped: a prior test's background sync may land here
    }

    @Test fun the_shown_path_asks_through_directfeeds_real_fill() {
        DirectFeed.of(com.dashieapp.Dashie.halite.videofeed.VideoFeedData.fromJson(rule("garage", "rtsp://192.168.86.31/stream1").put("name", "G")),
            DirectFeed.storedLogin(ctx))
        assertEquals(listOf("camera_open"), pulls.toList())
    }

    @Test fun the_video_feeds_page_asks_only_when_a_camera_lacks_its_login() {
        VideoFeedPreferences(ctx).configJson = JSONObject().put("enabled", true).put("rules", JSONArray().put(rule("garage", "rtsp://u:p@192.168.86.31/s"))).toString()
        LoginShareListener.feedsSettingsOpened(ctx); assertFalse(pulls.toString(), "feeds_settings" in pulls)
        VideoFeedPreferences(ctx).configJson = JSONObject().put("enabled", true).put("rules", JSONArray().put(rule("garage", "rtsp://192.168.86.31/s"))).toString()
        LoginShareListener.feedsSettingsOpened(ctx); assertTrue(pulls.toString(), "feeds_settings" in pulls)
    }

    @Test fun a_second_camera_open_inside_30s_is_floored_settings_still_forces_and_it_reopens_after_30s() {
        val t0 = 9_200_000_000_000L
        HolderBrowser.admit(t0 - 3_600_000, force = true)
        assertTrue(HolderBrowser.admit(t0, false, HolderBrowser.USER_OPEN_FLOOR_MS))
        assertFalse(HolderBrowser.admit(t0 + 10_000, false, HolderBrowser.USER_OPEN_FLOOR_MS))
        assertTrue(HolderBrowser.admit(t0 + 15_000, force = true))
        assertTrue(HolderBrowser.admit(t0 + 46_000, false, HolderBrowser.USER_OPEN_FLOOR_MS))
    }

    /** ONE timestamp: a camera open 10 s after an automatic pull is floored by it (O: never a timestamp per trigger). */
    @Test fun one_timestamp_a_camera_open_right_after_an_automatic_pull_waits() {
        val t0 = 9_300_000_000_000L
        HolderBrowser.admit(t0 - 3_600_000, force = true)
        assertTrue(HolderBrowser.admit(t0, false))
        assertFalse(HolderBrowser.admit(t0 + 10_000, false, HolderBrowser.USER_OPEN_FLOOR_MS))
    }

    // ── the shared floor (times far from any other test's, since the window is process-wide) ──
    @Test fun settings_two_minutes_after_a_spent_automatic_pull_still_pulls() {
        val t0 = 9_000_000_000_000L
        HolderBrowser.admit(t0 - 3_600_000, force = true)   // this test's own baseline, an hour back
        assertTrue("boot pull", HolderBrowser.admit(t0, force = false))
        assertFalse("a rule write 1 min later stays on the floor", HolderBrowser.admit(t0 + 60_000, force = false))
        assertTrue("the user opening Smart Home settings is never refused", HolderBrowser.admit(t0 + 120_000, force = true))
    }

    @Test fun control_the_floor_reopens_after_five_minutes() {
        val t0 = 9_100_000_000_000L
        HolderBrowser.admit(t0, force = true)   // this test's own baseline
        assertTrue(HolderBrowser.admit(t0 - 1, force = true))
        HolderBrowser.admit(t0, force = true)
        assertFalse("inside the window", HolderBrowser.admit(t0 + 299_000, force = false))
        assertTrue("past the window", HolderBrowser.admit(t0 + 301_000, force = false))
    }
}
