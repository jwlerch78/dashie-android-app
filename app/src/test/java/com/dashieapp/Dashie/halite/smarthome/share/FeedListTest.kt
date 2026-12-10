package com.dashieapp.Dashie.halite.smarthome.share

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
 * `POST /feeds` (contract row 210, HC + U 10-15): a household phone learns this tablet's cameras as PARTS, never a login.
 * The no-login leg comes first; then the gate (the same as /logins) and the route binding.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FeedListTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val holder: KeyPair = rsa()
    private val phone: KeyPair = rsa()
    private val home = InetAddress.getByName("192.168.86.20")
    private val lan = listOf(SubnetCheck.Subnet(InetAddress.getByName("192.168.86.31"), 24))
    private val pw = "p@ss:w/rd!"   // every character a careless URL edit would trip on

    private fun rsa(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private fun rule(id: String, url: String, type: String = "rtsp", name: String = "Garage") =
        JSONObject().put("id", id).put("name", name).put("streamSourceType", type).put("streamSourceUrl", url)
    private val tapo = rule("garage", "rtsp://cam:" + java.net.URLEncoder.encode(pw, "UTF-8") + "@192.168.86.245:554/stream1")
    private fun meta(ref: String, at: Long?) = CredentialStore.Meta(ref, "rtsp", "camera", "account", at)
    private fun cam(list: JSONObject, i: Int = 0) = list.getJSONArray("cameras").getJSONObject(i)

    @Before fun clean() {
        ctx.getSharedPreferences(CredentialStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences(NonceLedger.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    // Mutation: put the raw streamSourceUrl in the answer (e.g. a "url" field) ⇒ red.
    @Test fun the_answer_never_carries_the_login_or_anything_that_looks_like_one() {
        val body = FeedList.build(listOf(tapo), listOf(meta("cam:garage", 1L)), "tcp").toString()
        assertFalse("the password", body.contains("p@ss") || body.contains("w/rd") || body.contains("p%40ss"))
        assertFalse("the user name", body.contains("\"cam\"") || body.contains("cam:p"))
        assertFalse("userinfo of any kind", body.contains("@"))
    }

    // Decision 4 (John 10-15, B/C): the phone gets a LIST, never a play address. Mutation: put "host" back ⇒ red.
    @Test fun a_camera_is_exactly_ref_name_kind_enabled_rev_and_no_address() {
        val c = cam(FeedList.build(listOf(tapo), listOf(meta("cam:garage", 1L)), "tcp"))
        assertEquals(setOf("ref", "name", "kind", "enabled", "rev"), c.keys().asSequence().toSet())
        assertEquals("cam:garage", c.getString("ref")); assertEquals("rtsp", c.getString("kind")); assertEquals("Garage", c.getString("name"))
        assertFalse("no camera address on the wire", c.toString().contains("192.168.86.245") || c.toString().contains("stream1"))
    }

    @Test fun a_url_that_cannot_be_relayed_is_still_omitted_with_a_reason() {
        val list = FeedList.build(listOf(rule("dahua", "rtsp://u:p@10.0.0.5/cam/realmonitor?channel=1&subtype=0"), rule("bad", "rtsp:///nohost")), emptyList(), "auto")
        assertEquals("control: a good URL is listed", "cam:dahua", cam(list).getString("ref"))
        assertEquals("unplayable_url", list.getJSONArray("omitted").getJSONObject(0).getString("reason"))
    }

    // Standing rule 2: nothing the phone can't play simply vanishes.
    @Test fun an_ha_entity_camera_comes_back_with_a_reason_and_an_unusable_rule_is_counted() {
        val list = FeedList.build(listOf(rule("frigate", "", type = "entity"), rule("odd", "http://10.0.0.6/x.mjpg"),
            rule("weird", "", type = "go2rtc")), emptyList(), "tcp")
        assertEquals("ha_entity", cam(list).getString("kind"))
        assertEquals("plays_through_home_assistant", cam(list).getString("reason"))
        val omitted = list.getJSONArray("omitted")
        assertEquals(2, omitted.length())
        assertEquals(setOf("unplayable_url", "not_playable_on_phone"), (0 until 2).map { omitted.getJSONObject(it).getString("reason") }.toSet())
    }

    // Mutation: put the password (or a hash of it) into rev ⇒ the first assertion reddens.
    @Test fun rev_follows_the_logins_updated_at_and_is_not_derived_from_the_password() {
        val other = rule("garage", "rtsp://cam:DIFFERENT@192.168.86.245:554/stream1")
        val a = cam(FeedList.build(listOf(tapo), listOf(meta("cam:garage", 5L)), "tcp")).getString("rev")
        val b = cam(FeedList.build(listOf(other), listOf(meta("cam:garage", 5L)), "tcp")).getString("rev")
        assertEquals("rev must not depend on the password", a, b)
        val c = cam(FeedList.build(listOf(tapo), listOf(meta("cam:garage", 6L)), "tcp")).getString("rev")
        assertNotEquals("a re-stored login must change rev", a, c)
        val d = cam(FeedList.build(listOf(rule("garage", "rtsp://cam:x@192.168.86.246:554/stream1")), listOf(meta("cam:garage", 5L)), "tcp")).getString("rev")
        assertNotEquals("a moved camera must change rev", a, d)
    }

    private fun handler(access: String, reason: String?) = FeedListHandler(
        ShareRequestVerifier(keys = { listOf(HouseholdKeyList.Key("phone-1", null, Base64.encodeToString(phone.public.encoded, Base64.NO_WRAP),
            "RSA_OAEP_2048", access, reason)) }, firstUse = NonceLedger(ctx)::firstUse, subnets = { lan }),
        { listOf(tapo) }, CredentialStore(ctx) { holder }, { "tcp" })

    @Test fun a_kid_off_phone_learns_nothing_not_even_how_many_cameras() {
        val r = handler("refuse", "kid_off").handle(home, LoginShareClient.buildRequest("phone-1", phone, RequestSignature.FEEDS).toString())
        assertEquals(403, r.status)
        assertEquals("kid_off", r.body.getString("refused"))
        assertFalse(r.body.has("cameras"))
    }

    @Test fun an_auto_phone_gets_the_list_and_a_logins_signature_is_refused_at_feeds() {
        val ok = handler("auto", null).handle(home, LoginShareClient.buildRequest("phone-1", phone, RequestSignature.FEEDS).toString())
        assertEquals(200, ok.status)
        assertEquals("cam:garage", cam(ok.body).getString("ref"))
        val crossed = handler("auto", null).handle(home, LoginShareClient.buildRequest("phone-1", phone, RequestSignature.LOGINS).toString())
        assertEquals(403, crossed.status)
        assertEquals("bad_signature", crossed.body.getString("refused"))
    }
}
