package com.dashieapp.Dashie.halite.smarthome.share

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialSealer
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import com.dashieapp.Dashie.halite.smarthome.keys.EcdhSealer
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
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
import java.security.spec.ECGenParameterSpec

/**
 * Smart Home P3 end to end, minus the sockets: a requester builds a signed request, the holder's handler answers it,
 * and the requester stores what came back. Refusals are observed as their wire answer AND as an untouched store; the
 * send legs are the controls that would redden if the handler refused everything.
 *
 * Holder and requester share one Robolectric prefs file, so each test reads the holder's answer first, then clears the
 * file before the requester absorbs it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoginShareRoundTripTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val home = InetAddress.getByName("192.168.86.20")
    private val lan = listOf(SubnetCheck.Subnet(InetAddress.getByName("192.168.86.31"), 24))
    private val holderKp = rsa()
    private val phoneKp = rsa()
    private val pw1 = "tapo-cam-passw0rd!".toByteArray()
    private val pw2 = "garage-s3cret".toByteArray()
    private var serverList: List<HouseholdKeyList.Key> = emptyList()

    private fun rsa(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun clearPrefs() {
        ctx.getSharedPreferences(CredentialStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences(NonceLedger.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Before fun up() {
        clearPrefs()
        val holder = CredentialStore(ctx) { holderKp }
        assertTrue(holder.put("cam:front-door", "tapo", "camera", pw1.copyOf()))
        assertTrue(holder.put("garage:main", "meross", "garage", pw2.copyOf()))
        serverList = listOf(HouseholdKeyList.Key("phone-1", null, b64(phoneKp.public.encoded), "RSA_OAEP_2048", "auto", null))
    }

    private fun handler() = LoginShareHandler(
        ShareRequestVerifier(keys = { serverList }, firstUse = NonceLedger(ctx)::firstUse, subnets = { lan }),
        CredentialStore(ctx) { holderKp },
    )
    private fun ask(peer: InetAddress = home, kp: KeyPair = phoneKp, id: String = "phone-1") =
        handler().handle(peer, LoginShareClient.buildRequest(id, kp, RequestSignature.LOGINS).toString())

    @Test fun an_auto_member_receives_every_login_sealed_to_its_own_key() {
        val r = ask()
        assertEquals(200, r.status)
        val body = r.body.toString()
        assertFalse("plaintext on the wire", body.contains("tapo-cam-passw0rd") || body.contains("garage-s3cret"))
        val logins = r.body.getJSONArray("logins")
        assertEquals(2, logins.length())
        val cam = (0 until 2).map { logins.getJSONObject(it) }.first { it.getString("ref") == "cam:front-door" }
        val blob = cam.getJSONObject("blob").toString()
        assertArrayEquals(pw1, CredentialSealer.unseal(blob, phoneKp.private, "cam:front-door".toByteArray()))
        assertTrue("the holder's own key must not open it", runCatching { CredentialSealer.unseal(blob, holderKp.private, "cam:front-door".toByteArray()) }.isFailure)

        clearPrefs()
        val mine = CredentialStore(ctx) { phoneKp }
        assertEquals(2, LoginShareClient.absorb(r.body, phoneKp, mine, "test"))
        assertArrayEquals(pw1, mine.get("cam:front-door"))
        assertArrayEquals(pw2, mine.get("garage:main"))
        assertNull(LoginShareClient.lastRefusalMessage)
    }

    /**
     * John 11-11 (LoginPolicy): the TP-Link keys go to an owner's or parent's DISPLAY, the same /logins as every other login.
     * The child leg is the negative; the parent leg is its control, against the same holder and the same store.
     */
    @Test fun tplink_keys_go_to_a_parent_display_and_never_to_a_child() {
        val tplink = """{"v":1,"klap1":"00","klap2":"11"}""".toByteArray()
        assertTrue(CredentialStore(ctx) { holderKp }.put("tplink:account", "tplink", "klap", tplink.copyOf()))
        fun refs(r: LoginShareHandler.Response) = (0 until r.body.getJSONArray("logins").length()).map { r.body.getJSONArray("logins").getJSONObject(it).getString("ref") }.toSet()

        serverList = listOf(serverList[0].copy(householdRole = "parent"))
        val parent = ask()
        assertEquals(200, parent.status)
        assertEquals("control: a parent's display gets all three", setOf("cam:front-door", "garage:main", "tplink:account"), refs(parent))
        clearPrefs()
        val mine = CredentialStore(ctx) { phoneKp }
        assertEquals(3, LoginShareClient.absorb(parent.body, phoneKp, mine, "test"))
        assertArrayEquals("the keys arrive intact", tplink, mine.get("tplink:account"))

        up(); assertTrue(CredentialStore(ctx) { holderKp }.put("tplink:account", "tplink", "klap", tplink.copyOf()))
        serverList = listOf(serverList[0].copy(householdRole = "child"))
        org.robolectric.shadows.ShadowLog.clear()
        val child = ask()
        assertEquals(200, child.status)
        assertEquals("the child still gets what it got before", setOf("cam:front-door", "garage:main"), refs(child))
        assertTrue(org.robolectric.shadows.ShadowLog.getLogs().any {
            "DROP: SMARTHOME_CRED_WITHHELD ref=tplink:account" in it.msg && "role=child" in it.msg && "reason=tplink_role_child" in it.msg })
    }

    @Test fun an_iphone_receives_p256_blobs_it_can_open() {
        val ec = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        serverList = listOf(HouseholdKeyList.Key("iphone-1", null, b64(ec.public.encoded), "P256_ECDH_ECDSA", "auto", null))
        // An iPhone signs with ECDSA; build its request by hand.
        val nonce = "nonce-iphone0000000000"; val ts = System.currentTimeMillis()
        val sig = b64(java.security.Signature.getInstance("SHA256withECDSA").run { initSign(ec.private); update(RequestSignature.message(RequestSignature.LOGINS, "iphone-1", nonce, ts)); sign() })
        val req = JSONObject().put("v", 1).put("device_id", "iphone-1").put("nonce", nonce).put("ts", ts).put("sig", sig)
        val r = handler().handle(home, req.toString())
        assertEquals(200, r.status)
        // Decision 4 (John 10-15, B/C): a phone never holds a camera login. The RSA display leg above is the control that
        // still receives cam:. Mutation: drop LoginPolicy from LoginShareHandler ⇒ red.
        val refs = (0 until r.body.getJSONArray("logins").length()).map { r.body.getJSONArray("logins").getJSONObject(it).getString("ref") }
        assertEquals("the iPhone gets the garage login and NO camera login", listOf("garage:main"), refs)
        val blob = r.body.getJSONArray("logins").getJSONObject(0)
        assertEquals("P256_ECDH_HKDF_SHA256+A256GCM", blob.getJSONObject("blob").getString("alg"))
        assertNotNull(EcdhSealer.unseal(blob.getJSONObject("blob").toString(), ec.private, blob.getString("ref").toByteArray()))
    }

    @Test fun a_refused_member_gets_no_logins_and_its_store_stays_empty() {
        serverList = listOf(serverList[0].copy(access = "refuse", reason = "kid_off"))
        val r = ask()
        assertEquals(403, r.status)
        assertEquals("kid_off", r.body.getString("refused"))
        assertFalse(r.body.has("logins"))
        clearPrefs()
        val mine = CredentialStore(ctx) { phoneKp }
        assertEquals(0, LoginShareClient.absorb(r.body, phoneKp, mine, "test"))
        assertTrue(mine.list().isEmpty())
    }

    @Test fun off_subnet_carries_its_user_message_to_the_requester() {
        val r = ask(peer = InetAddress.getByName("10.0.0.7"))
        assertEquals(403, r.status)
        assertEquals("off_subnet", r.body.getString("refused"))
        LoginShareClient.absorb(r.body, phoneKp, CredentialStore(ctx) { phoneKp }, "test")
        assertEquals(ShareRequestVerifier.Reason.OFF_SUBNET.userMessage, LoginShareClient.lastRefusalMessage)
    }

    @Test fun malformed_bodies_are_400() {
        val h = handler()
        assertEquals(400, h.handle(home, "not json").status)
        assertEquals(400, h.handle(home, LoginShareClient.buildRequest("phone-1", phoneKp, RequestSignature.LOGINS).put("v", 2).toString()).status)
        assertEquals(400, h.handle(home, "{\"v\":1,\"pad\":\"" + "x".repeat(LoginShareHandler.MAX_BODY) + "\"}").status)
    }

    @Test fun a_blob_moved_to_another_ref_is_not_stored() {
        val r = ask()
        val logins = r.body.getJSONArray("logins")
        val a = logins.getJSONObject(0); val b = logins.getJSONObject(1)
        val ra = a.getString("ref"); a.put("ref", b.getString("ref")); b.put("ref", ra)   // swap refs in transit
        clearPrefs()
        val mine = CredentialStore(ctx) { phoneKp }
        assertEquals(0, LoginShareClient.absorb(r.body, phoneKp, mine, "test"))
        assertTrue(mine.list().isEmpty())
    }

    @Test fun household_tag_is_the_first_8_bytes_of_sha256_hex() {
        // Expected value computed independently: python hashlib.sha256(b"00000000-0000-4000-8000-000000000001").digest()[:8].hex()
        assertEquals("11e594f481958c10", LoginShareListener.householdTag("00000000-0000-4000-8000-000000000001"))
    }

    @Test fun txt_record_carries_version_household_tag_and_this_tablets_device_id() {
        assertEquals(mapOf("v" to "1", "h" to "11e594f481958c10", "d" to "b00d61cc13644928"),
            LoginShareListener.txtRecord("00000000-0000-4000-8000-000000000001", "b00d61cc13644928"))
    }
}
