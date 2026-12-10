package com.dashieapp.Dashie.halite.smarthome

import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences
import com.dashieapp.Dashie.halite.smarthome.household.HomeFeedStore
import com.dashieapp.Dashie.halite.videofeed.FeedStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest

/**
 * Smart Home camera feeds on the server for tablets with no HA (build plan D6). Contract row 173: the shared rule is
 * read here AND by the server's home-feeds.test.ts from one fixture, byte-identical in both repos
 * (dashieapp_staging tools/smart-home-fixtures/home-feed.json).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeFeedStoreTest {

    /** Same constant as home-feeds.test.ts. Re-copy the file rather than "fixing" this. */
    private val fixtureSha256 = "d18361b3e2527d981c29e6d14c654479488b8f22a3bde05221fa120c188b3b2a"
    private val login = "rtsp://admin:s3cret@192.168.86.245:554/stream2"

    private fun fixture(): JSONObject {
        val bytes = javaClass.classLoader!!.getResourceAsStream("smart-home/home-feed.json")!!.readBytes()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("home-feed.json differs from dashieapp_staging's copy", fixtureSha256, hash)
        return JSONObject(String(bytes))
    }

    private fun canon(v: Any?): Any? = when (v) {
        is JSONObject -> v.keys().asSequence().sorted().associateWith { canon(v.get(it)) }
        is JSONArray -> (0 until v.length()).map { canon(v.get(it)) }
        else -> v
    }

    /** The Fire's own copy of the camera: the shared rule plus its login and its own choices. */
    private fun firesRule(): JSONObject = JSONObject(fixture().getJSONObject("rule").toString())
        .put("streamSourceUrl", login).put("subscriptionMode", "trigger").put("enabled", true).put(HomeFeedStore.ON_SERVER, true)

    private fun row(rule: JSONObject, modes: JSONObject = JSONObject()) =
        JSONObject().put("feed_id", rule.getString("id")).put("rule", rule).put("device_modes", modes)

    @Test fun what_goes_up_is_the_shared_rule_without_the_login_or_this_tablets_choices() {
        assertEquals(canon(fixture().getJSONObject("rule")), canon(HomeFeedStore.toServerRule(firesRule())))
    }

    @Test fun another_tablet_gets_the_camera_without_the_login_on_demand() {
        val server = JSONArray().put(row(fixture().getJSONObject("rule"), JSONObject().put("fire", "trigger")))
        val samsung = HomeFeedStore.merge(emptyList(), server, "samsung") { false }.rules.single()
        assertEquals("rtsp://192.168.86.245:554/stream2", samsung.getString("streamSourceUrl"))
        assertEquals("subscribed", samsung.getString("subscriptionMode"))
        assertEquals(true, FeedStore.isHome(samsung))
    }

    @Test fun the_tablet_that_holds_the_login_keeps_it_and_its_own_mode() {
        val server = JSONArray().put(row(fixture().getJSONObject("rule"), JSONObject().put("fire", "ignored")))
        val fire = HomeFeedStore.merge(listOf(firesRule()), server, "fire") { false }.rules.single()
        assertEquals(login, fire.getString("streamSourceUrl"))
        assertEquals("ignored", fire.getString("subscriptionMode"))
        assertEquals(false, fire.getBoolean("enabled"))
    }

    @Test fun deleted_elsewhere_goes_unsent_stays_ha_feeds_are_left_alone() {
        val ha = JSONObject().put("id", "family_room").put("streamSourceType", "entity")
        val deletedElsewhere = firesRule()
        val neverSent = JSONObject(firesRule().toString()).put("id", "offline-add").apply { remove(HomeFeedStore.ON_SERVER) }
        val m = HomeFeedStore.merge(listOf(ha, deletedElsewhere, neverSent), JSONArray(), "fire") { false }
        assertEquals(listOf("family_room", "offline-add"), m.rules.map { it.getString("id") })
        assertEquals(listOf("offline-add"), m.unsent.map { it.getString("id") })
        val justSaved = HomeFeedStore.merge(listOf(deletedElsewhere), JSONArray(), "fire") { true }
        assertEquals(1, justSaved.rules.size)
    }

    @Test fun each_tablet_shows_only_its_own_side_and_ha_never_orphans_a_smart_home_feed() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VideoFeedPreferences(ctx)
        prefs.configJson = JSONObject().put("enabled", true).put("rules", JSONArray()
            .put(JSONObject().put("id", "family_room").put("streamSourceType", "entity"))).toString()

        // No HA (fresh install: the default address): a saved feed is a Smart Home feed.
        prefs.saveRule(JSONObject().put("id", "tapo").put("name", "Tapo").put("streamSourceType", "rtsp").put("streamSourceUrl", login))
        assertEquals("home", prefs.getRules().first { it.getString("id") == "tapo" }.getString("store"))
        assertEquals(listOf("tapo"), prefs.getVisibleRules().map { it.getString("id") })

        // HA on: HA's feeds show, the Smart Home feed is hidden, and an HA pull without it does not delete it.
        ConnectionPreferences(ctx).apply { haEnabled = true; haUrl = "http://192.168.86.10:8123" }
        assertEquals(listOf("family_room"), prefs.getVisibleRules().map { it.getString("id") })
        VideoFeedPreferences::class.java.getDeclaredMethod("syncHaFeedsToLocal", JSONObject::class.java, Map::class.java)
            .apply { isAccessible = true }
            .invoke(VideoFeedPreferences(ctx), JSONObject().put("family_room", JSONObject().put("label", "Family Room")), emptyMap<String, String>())
        assertEquals(setOf("family_room", "tapo"), VideoFeedPreferences(ctx).getRules().map { it.getString("id") }.toSet())
    }
}
