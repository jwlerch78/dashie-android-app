package com.dashieapp.Dashie.halite.videofeed

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import com.dashieapp.Dashie.halite.smarthome.keys.FeedCredentialSeeder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.security.KeyPair
import java.security.KeyPairGenerator

/**
 * The tablet's OWN screen plays a camera whose login lives only in its CredentialStore (camera plan B1, HC 10-24, O
 * approved). A login typed on a phone lands in the store as `cam:<rule id>`, never in the rule's URL (the server strips
 * it), and before this DirectFeed played `streamSourceUrl` verbatim, so that camera failed on the tablet's own screen.
 * Robolectric has no AndroidKeyStore: a software RSA pair stands in for the device key, as in CredentialStoreTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DirectFeedLoginTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val kp: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private var keyAsks = 0
    private val store = CredentialStore(ctx) { keyAsks++; kp }
    private val login: (String, String) -> String = { url, id -> FeedCredentialSeeder.withStoredLogin(url, id, store) }

    private val user = "cam-viewer"
    private val pass = "Pz7@k:w/9%q"   // every character a URL login must encode
    private val bare = "rtsp://192.168.86.31:554/stream2"

    private fun feed(url: String, id: String = "front") = VideoFeedData.fromJson(JSONObject()
        .put("id", id).put("name", "Front").put("streamSourceType", "rtsp").put("streamSourceUrl", url).put("store", "home"))
    private fun storeLogin(ruleId: String, u: String = user, p: String = pass) =
        assertTrue(store.put(FeedCredentialSeeder.PREFIX + ruleId, "rtsp", FeedCredentialSeeder.KIND,
            JSONObject().put("v", 1).put("user", u).put("pass", p).toString().toByteArray()))

    private fun logsHoldSecret() = LogSecretScan.found(pass)

    @Before fun clean() {
        ctx.getSharedPreferences(CredentialStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        ShadowLog.clear(); keyAsks = 0
    }

    @Test fun a_stored_login_is_filled_into_a_url_without_one() {
        storeLogin("front")
        val played = DirectFeed.of(feed(bare), login)!!.rtspUrl
        assertEquals(user to pass, FeedCredentialSeeder.loginOf(played))   // decodes back to exactly what was stored
        assertTrue(played.endsWith("@192.168.86.31:554/stream2"))
    }

    @Test fun a_url_with_its_own_login_is_left_alone_and_the_store_is_not_read() {
        storeLogin("front", "someone-else", "other-pass")
        val own = "rtsp://admin:pw@192.168.86.31:554/stream2"
        keyAsks = 0
        assertEquals(own, DirectFeed.of(feed(own), login)!!.rtspUrl)
        assertEquals(0, keyAsks)
    }

    @Test fun no_stored_login_plays_as_is_and_asks_for_no_device_key() {
        assertEquals(bare, DirectFeed.of(feed(bare), login)!!.rtspUrl)
        assertEquals("a tablet with no stored login must not create a device key", 0, keyAsks)
    }

    @Test fun another_cameras_login_is_never_used() {
        storeLogin("garage")
        assertEquals(bare, DirectFeed.of(feed(bare, id = "front"), login)!!.rtspUrl)
    }

    @Test fun an_unopenable_login_plays_as_is() {
        val other = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        assertTrue(CredentialStore(ctx) { other }.put("cam:front", "rtsp", "camera",
            JSONObject().put("v", 1).put("user", user).put("pass", pass).toString().toByteArray()))
        assertEquals(bare, DirectFeed.of(feed(bare), login)!!.rtspUrl)
    }

    @Test fun the_login_never_reaches_the_log_on_any_path() {
        storeLogin("front")
        DirectFeed.of(feed(bare), login)
        VideoFeedPopupSource.of(feed(bare), noHa = true, haBaseUrl = "", haToken = "", login = login)
        DirectFeed.orDrop(feed(bare), "test", login)
        DirectFeed.orDrop(VideoFeedData.fromJson(JSONObject().put("id", "front").put("streamSourceType", "entity")), "test", login)
        CredentialStore(ctx) { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }.get("cam:front")  // the store's DROP
        assertTrue("the paths above must have logged something, or this proves nothing", ShadowLog.getLogs().isNotEmpty())
        assertFalse("a camera password reached the log", logsHoldSecret())
    }

    /** CONTROL: the scan above finds a secret that IS logged, in the encoded form a filled URL carries. */
    @Test fun control_the_log_scan_catches_a_logged_url() {
        storeLogin("front")
        Log.i("DirectFeedLoginTest", "playing ${DirectFeed.of(feed(bare), login)!!.rtspUrl}")
        assertTrue(logsHoldSecret())
    }
}
