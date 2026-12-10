package com.dashieapp.Dashie.halite.smarthome.keys

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences
import com.dashieapp.Dashie.halite.smarthome.share.HouseholdKeyList
import com.dashieapp.Dashie.halite.smarthome.share.LoginShareClient
import com.dashieapp.Dashie.halite.smarthome.share.LoginShareHandler
import com.dashieapp.Dashie.halite.smarthome.share.NonceLedger
import com.dashieapp.Dashie.halite.smarthome.share.ShareRequestVerifier
import com.dashieapp.Dashie.halite.smarthome.share.SubnetCheck
import org.json.JSONArray
import org.json.JSONObject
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
import java.net.InetAddress
import java.security.KeyPair
import java.security.KeyPairGenerator

/**
 * Camera logins reach the store P3 shares from (HC-STRUCTURE-20261014_CAMERA_ACCESS_IPHONE §3③): before the seeder,
 * nothing wrote them, so P3 had nothing to send for a camera. The protective legs come first: a rule WITHOUT a login must
 * not wipe a stored one, and a Smart-Home-off tablet must not be touched at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FeedCredentialSeederTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val kp: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val store get() = CredentialStore(ctx) { kp }

    private fun rule(id: String, url: String, type: String = "rtsp") =
        JSONObject().put("id", id).put("streamSourceType", type).put("streamSourceUrl", url)
    private fun secret(ref: String) = store.get(ref)?.let { JSONObject(String(it)) }

    @Before fun clean() {
        ctx.getSharedPreferences(CredentialStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        SmartHomePreferences(ctx).enabled = false
    }

    @Test fun control_a_camera_rule_with_a_login_is_stored_under_cam_id() {
        val r = FeedCredentialSeeder.seed(listOf(rule("garage-cam", "rtsp://cam:campass@192.168.86.245:554/stream1")), store)
        assertEquals(1, r.written)
        assertEquals("cam", secret("cam:garage-cam")!!.getString("user"))
        assertEquals("campass", secret("cam:garage-cam")!!.getString("pass"))
        assertEquals(FeedCredentialSeeder.KIND, store.list().single().kind)
    }

    // Mutation: remove the `?: continue` after loginOf (store an empty login) or delete on a missing login ⇒ red.
    @Test fun a_rule_without_a_login_keeps_the_login_this_tablet_already_holds() {
        assertTrue(store.put("cam:garage-cam", "rtsp", "camera", """{"v":1,"user":"cam","pass":"fromP3"}""".toByteArray()))
        val r = FeedCredentialSeeder.seed(listOf(rule("garage-cam", "rtsp://192.168.86.245:554/stream1")), store)
        assertEquals("fromP3", secret("cam:garage-cam")!!.getString("pass"))
        assertEquals(0, r.removed)
    }

    // Mutation: drop the `it.startsWith(PREFIX)` filter ⇒ the TP-Link entry is removed ⇒ red.
    @Test fun a_deleted_rule_removes_only_its_own_camera_login() {
        FeedCredentialSeeder.seed(listOf(rule("a", "rtsp://u:p@10.0.0.2/s"), rule("b", "rtsp://u:q@10.0.0.3/s")), store)
        assertTrue(store.put("tplink:account", "tplink", "account", "k".toByteArray()))
        val r = FeedCredentialSeeder.seed(listOf(rule("a", "rtsp://u:p@10.0.0.2/s")), store)
        assertEquals(1, r.removed)
        assertNull(store.get("cam:b"))
        assertNotNull(store.get("cam:a"))
        assertNotNull("another kind of login must survive", store.get("tplink:account"))
    }

    @Test fun an_entity_rule_has_no_login_and_is_ignored() {
        val r = FeedCredentialSeeder.seed(listOf(rule("frigate", "", type = "entity")), store)
        assertEquals(0, r.written)
        assertTrue(store.list().isEmpty())
    }

    @Test fun an_unchanged_login_is_not_rewritten_and_a_changed_one_is() {
        FeedCredentialSeeder.seed(listOf(rule("a", "rtsp://u:p@10.0.0.2/s")), store)
        assertEquals(1, FeedCredentialSeeder.seed(listOf(rule("a", "rtsp://u:p@10.0.0.2/s")), store).unchanged)
        assertEquals(1, FeedCredentialSeeder.seed(listOf(rule("a", "rtsp://u:NEW@10.0.0.2/s")), store).written)
        assertEquals("NEW", secret("cam:a")!!.getString("pass"))
    }

    @Test fun percent_encoded_logins_are_decoded_and_a_plus_stays_a_plus() {
        assertEquals("me@home" to "p:w+d/1", FeedCredentialSeeder.loginOf("rtsp://me%40home:p%3Aw+d%2F1@10.0.0.2:554/s"))
        assertNull(FeedCredentialSeeder.loginOf("rtsp://10.0.0.2:554/s"))
        assertNull(FeedCredentialSeeder.loginOf("not a url"))
    }

    @Test fun an_id_that_cannot_be_a_ref_is_skipped_not_stored() {
        val r = FeedCredentialSeeder.seed(listOf(rule("has space", "rtsp://u:p@10.0.0.2/s")), store)
        assertEquals(1, r.skipped)
        assertTrue(store.list().isEmpty())
    }

    // Mutation: drop the enabled check in seedIfEnabled ⇒ red (and on a device the store's first use mints a Keystore key).
    @Test fun smart_home_off_touches_nothing_and_on_seeds_from_the_saved_rules() {
        VideoFeedPreferences(ctx).configJson =
            JSONObject().put("enabled", true).put("rules", JSONArray().put(rule("garage-cam", "rtsp://cam:campass@10.0.0.9/s"))).toString()
        assertNull(FeedCredentialSeeder.seedIfEnabled(ctx, store))
        assertTrue("Smart Home off must leave the store untouched", store.list().isEmpty())
        SmartHomePreferences(ctx).enabled = true
        assertEquals(1, FeedCredentialSeeder.seedIfEnabled(ctx, store)!!.written)
    }

    /** The seeded login rides P3 and its gate unchanged: a kid_off phone is refused and holds nothing; an auto phone opens it. */
    @Test fun a_seeded_camera_login_is_refused_to_a_kid_off_phone_and_sent_to_an_auto_one() {
        FeedCredentialSeeder.seed(listOf(rule("garage-cam", "rtsp://cam:campass@10.0.0.9/s")), store)
        val phone = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val pub = Base64.encodeToString(phone.public.encoded, Base64.NO_WRAP)
        val lan = listOf(SubnetCheck.Subnet(InetAddress.getByName("192.168.86.31"), 24))
        fun ask(access: String, reason: String?): LoginShareHandler.Response {
            ctx.getSharedPreferences(NonceLedger.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
            val list = listOf(HouseholdKeyList.Key("phone-1", null, pub, "RSA_OAEP_2048", access, reason))
            return LoginShareHandler(ShareRequestVerifier(keys = { list }, firstUse = NonceLedger(ctx)::firstUse, subnets = { lan }), store)
                .handle(InetAddress.getByName("192.168.86.20"), LoginShareClient.buildRequest("phone-1", phone, com.dashieapp.Dashie.halite.smarthome.share.RequestSignature.LOGINS).toString())
        }
        val refused = ask("refuse", "kid_off")
        assertEquals(403, refused.status)
        assertFalse("no login may leave for a kid_off phone", refused.body.toString().contains("cam:garage-cam"))

        val sent = ask("auto", null)
        assertEquals(200, sent.status)
        val blob = sent.body.getJSONArray("logins").getJSONObject(0)
        assertEquals("cam:garage-cam", blob.getString("ref"))
        val opened = JSONObject(String(CredentialSealer.unseal(blob.getJSONObject("blob").toString(), phone.private, "cam:garage-cam".toByteArray())))
        assertEquals("campass", opened.getString("pass"))
    }
}
