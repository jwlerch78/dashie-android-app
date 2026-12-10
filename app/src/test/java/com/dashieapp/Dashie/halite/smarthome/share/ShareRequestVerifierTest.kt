package com.dashieapp.Dashie.halite.smarthome.share

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.smarthome.share.ShareRequestVerifier.Outcome
import com.dashieapp.Dashie.halite.smarthome.share.ShareRequestVerifier.Reason
import org.json.JSONObject
import org.junit.Assert.assertEquals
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
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec

/**
 * Smart Home P3 holder check. Every refusal is OBSERVED as its typed reason, each beside a control that sends, so a
 * verifier that refused everything (or nothing) reddens. Requests are signed HERE, independently of RequestSignature:
 * the message is the literal contract string and the PSS parameters are spelled out, so a drift in either reddens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShareRequestVerifierTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val home = InetAddress.getByName("192.168.86.20")
    private val lan = listOf(SubnetCheck.Subnet(InetAddress.getByName("192.168.86.31"), 24))
    private val t0 = 1_800_000_000_000L
    private var clock = t0
    private val phone = rsa()
    private var serverList: List<HouseholdKeyList.Key>? = null
    private var fetches = 0

    @Before fun up() {
        ctx.getSharedPreferences(NonceLedger.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        clock = t0; fetches = 0
        serverList = listOf(key("phone-1", phone, "auto"))
    }

    private fun rsa(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun key(id: String, kp: KeyPair, access: String, reason: String? = null, alg: String = "RSA_OAEP_2048") =
        HouseholdKeyList.Key(id, null, b64(kp.public.encoded), alg, access, reason)

    private fun contract(id: String, nonce: String, ts: Long, route: String = "/logins") =
        "dashie-home-v1\nPOST $route\n$id\n$nonce\n$ts".toByteArray()
    /** The legs below were written for /logins; they say so through this one helper, the route still explicit. */
    private fun ShareRequestVerifier.verify(peer: InetAddress, r: ShareRequestVerifier.Request) = verify(peer, r, RequestSignature.LOGINS)
    private fun pssSign(k: PrivateKey, m: ByteArray) = b64(Signature.getInstance("RSASSA-PSS").run {
        setParameter(PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1)); initSign(k); update(m); sign()
    })
    private fun req(id: String = "phone-1", kp: KeyPair = phone, nonce: String = "nonce-0123456789abcdef", ts: Long = clock, signedTs: Long = ts) =
        ShareRequestVerifier.Request(id, nonce, ts, pssSign(kp.private, contract(id, nonce, signedTs)))

    private fun verifier() = ShareRequestVerifier(
        keys = { fetches++; serverList }, firstUse = NonceLedger(ctx) { clock }::firstUse, subnets = { lan }, now = { clock },
    )
    private fun refused(o: Outcome) = (o as? Outcome.Refuse)?.reason

    // Mutation: build the verifier's message from a fixed "/logins" (ignore `route`) ⇒ red.
    @Test fun a_signature_is_valid_only_at_the_route_it_was_made_for() {
        val loginsSigned = req(nonce = "nonce-route-logins000000")
        assertEquals("a /logins signature presented at /feeds", Reason.BAD_SIGNATURE,
            refused(verifier().verify(home, loginsSigned, RequestSignature.FEEDS)))
        val n = "nonce-route-feeds0000000"
        val feedsSigned = ShareRequestVerifier.Request("phone-1", n, clock, pssSign(phone.private, contract("phone-1", n, clock, "/feeds")))
        assertTrue("control: a /feeds signature at /feeds", verifier().verify(home, feedsSigned, RequestSignature.FEEDS) is Outcome.Send)
    }

    // ── control: the one send branch ──
    @Test fun auto_member_on_the_lan_with_a_valid_signature_is_sent() {
        val o = verifier().verify(home, req())
        assertTrue("expected Send, got $o", o is Outcome.Send)
        assertEquals("phone-1", (o as Outcome.Send).key.deviceId)
    }

    @Test fun the_server_list_is_fetched_per_request_not_cached() {
        val v = verifier()
        v.verify(home, req(nonce = "nonce-aaaaaaaaaaaaaaaa"))
        serverList = listOf(key("phone-1", phone, "refuse", "revoked"))   // revoked between two requests
        assertEquals(Reason.REVOKED, refused(v.verify(home, req(nonce = "nonce-bbbbbbbbbbbbbbbb"))))
        assertEquals(2, fetches)
    }

    // ── containment ──
    @Test fun off_subnet_is_refused_with_a_user_visible_reason() {
        assertEquals(Reason.OFF_SUBNET, refused(verifier().verify(InetAddress.getByName("192.168.87.20"), req())))
        assertNotNull(Reason.OFF_SUBNET.userMessage)
        assertEquals("the list is not even fetched for an off-subnet peer", 0, fetches)
    }

    @Test fun loopback_and_absurd_prefixes_are_not_the_lan() {
        assertEquals(Reason.OFF_SUBNET, refused(verifier().verify(InetAddress.getByName("127.0.0.1"), req())))
        val wide = listOf(SubnetCheck.Subnet(InetAddress.getByName("192.168.86.31"), 0))
        assertTrue(!SubnetCheck.sameSubnet(InetAddress.getByName("8.8.8.8"), wide))
        assertTrue(SubnetCheck.sameSubnet(InetAddress.getByName("10.1.2.3"), listOf(SubnetCheck.Subnet(InetAddress.getByName("10.9.9.9"), 8))))
    }

    // ── freshness ──
    @Test fun a_request_older_than_60s_is_stale_and_59s_is_not() {
        assertEquals(Reason.STALE, refused(verifier().verify(home, req(ts = clock - 61_000, nonce = "nonce-old0000000000000"))))
        assertTrue(verifier().verify(home, req(ts = clock - 59_000, nonce = "nonce-new0000000000000")) is Outcome.Send)
    }

    @Test fun a_replayed_nonce_is_refused_even_after_a_restart() {
        val r = req()
        assertTrue(verifier().verify(home, r) is Outcome.Send)
        assertEquals(Reason.REPLAY, refused(verifier().verify(home, r)))   // a NEW verifier + ledger = a restarted holder
    }

    @Test fun a_bad_signature_does_not_burn_the_nonce() {
        val forged = req(kp = rsa())
        assertEquals(Reason.BAD_SIGNATURE, refused(verifier().verify(home, forged)))
        assertTrue("the real request with that nonce must still send", verifier().verify(home, req()) is Outcome.Send)
    }

    // ── authentication ──
    @Test fun a_signature_by_another_key_or_over_other_bytes_is_refused() {
        assertEquals(Reason.BAD_SIGNATURE, refused(verifier().verify(home, req(kp = rsa()))))
        assertEquals(Reason.BAD_SIGNATURE, refused(verifier().verify(home, req(ts = clock - 1_000, signedTs = clock, nonce = "nonce-tamper0000000000"))))
        serverList = listOf(key("phone-1", phone, "auto", alg = "RSA_PKCS1_2048"))
        assertEquals(Reason.BAD_SIGNATURE, refused(verifier().verify(home, req(nonce = "nonce-alg0000000000000"))))
    }

    @Test fun unknown_device_and_no_list_are_refused() {
        assertEquals(Reason.UNKNOWN_DEVICE, refused(verifier().verify(home, req(id = "phone-2"))))
        serverList = null
        assertEquals(Reason.LIST_UNAVAILABLE, refused(verifier().verify(home, req(nonce = "nonce-nolist0000000000"))))
    }

    @Test fun malformed_requests_are_refused_before_anything_else() {
        assertEquals(Reason.MALFORMED, refused(verifier().verify(home, req(nonce = "short"))))
        assertEquals(Reason.MALFORMED, refused(verifier().verify(home, req(id = "phone/../1"))))
        assertEquals(0, fetches)
    }

    @Test fun an_ios_p256_signature_is_accepted() {
        val ec = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        serverList = listOf(key("iphone-1", ec, "auto", alg = "P256_ECDH_ECDSA"))
        val n = "nonce-ios0000000000000"
        val sig = b64(Signature.getInstance("SHA256withECDSA").run { initSign(ec.private); update(contract("iphone-1", n, clock)); sign() })
        assertTrue(verifier().verify(home, ShareRequestVerifier.Request("iphone-1", n, clock, sig)) is Outcome.Send)
    }

    // ── membership: only `auto` sends ──
    @Test fun every_non_auto_server_answer_is_refused_with_its_reason() {
        val cases = listOf(
            Triple("refuse", "kid_off", Reason.KID_OFF),
            Triple("ask", "unapproved_guest", Reason.UNAPPROVED_GUEST),
            Triple("refuse", "revoked", Reason.REVOKED),
            Triple("refuse", "not_household", Reason.NOT_HOUSEHOLD),
            Triple("AUTO", null, Reason.NOT_HOUSEHOLD),       // exact match only
            Triple("", null, Reason.NOT_HOUSEHOLD),
        )
        cases.forEachIndexed { i, (access, reason, want) ->
            serverList = listOf(key("phone-1", phone, access, reason))
            assertEquals("access=$access reason=$reason", want, refused(verifier().verify(home, req(nonce = "nonce-case$i-000000000000"))))
        }
    }

    @Test fun a_revoked_old_key_cannot_ride_a_live_row_for_the_same_device() {
        val newKey = rsa()
        serverList = listOf(key("phone-1", phone, "refuse", "revoked"), key("phone-1", newKey, "auto"))
        assertEquals(Reason.REVOKED, refused(verifier().verify(home, req(kp = phone, nonce = "nonce-oldkey0000000000"))))
        assertTrue(verifier().verify(home, req(kp = newKey, nonce = "nonce-newkey0000000000")) is Outcome.Send)
    }

    /** The server allows one ACTIVE row per device, so this should not arise; if it does, the holder fails closed. */
    @Test fun two_live_answers_for_one_key_that_disagree_are_refused() {
        serverList = listOf(key("phone-1", phone, "auto"), key("phone-1", phone, "refuse", "kid_off"))
        assertEquals(Reason.KID_OFF, refused(verifier().verify(home, req(nonce = "nonce-conflict00000000"))))
    }

    @Test fun key_list_parse_reads_the_server_shape() {
        val resp = JSONObject("""{"success":true,"keys":[{"device_id":"d1","device_label":"Kitchen","public_key":"AA==","alg":"RSA_OAEP_2048","access":"auto","reason":null},{"device_id":"d2"}]}""")
        val keys = HouseholdKeyList.parse(resp)
        assertEquals(1, keys.size)
        assertEquals("auto", keys[0].access)
        assertNull(keys[0].reason)
    }
}
