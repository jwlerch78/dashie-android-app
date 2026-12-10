package com.dashieapp.Dashie.halite.smarthome.share

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialSealer
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import com.dashieapp.Dashie.halite.smarthome.keys.FeedCredentialSeeder
import com.dashieapp.Dashie.halite.videofeed.LogSecretScan
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.net.InetAddress
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * `/camera-login` (camera plan B1): every refusal is OBSERVED as a refusal with nothing stored, beside a control that
 * stores. The phone signs with [RequestSignature.cameraLogin] here, the same bytes the handler rebuilds, so the tampered
 * leg tests what an attacker exploits: a valid signature stapled to another blob. The independent bytes are pinned by
 * CameraLoginVectorsTest. Robolectric has no AndroidKeyStore: software RSA pairs stand in for both device keys.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CameraLoginHandlerTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private fun rsa(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val tablet = rsa(); private val phone = rsa(); private val storeKey = rsa()
    private val store = CredentialStore(ctx) { storeKey }
    private val lock = Any()
    private val peer = InetAddress.getByName("192.168.86.50")
    private val lan = listOf(SubnetCheck.Subnet(InetAddress.getByName("192.168.86.7"), 24))
    private val now = 1_800_000_000_000L
    private val pass = "Pz7@k:w/9%q"

    private var role: String? = "owner"; private var access = "auto"; private var reason: String? = null
    private var rules = setOf("garage"); private var afterPull = setOf("garage"); private var pulls = 0
    private val seen = mutableSetOf<String>()

    private fun handler() = CameraLoginHandler(
        keys = { listOf(HouseholdKeyList.Key("phone-01", "Phone", b64(phone.public.encoded), "RSA_OAEP_2048", access, reason, role)) },
        firstUse = { seen.add(it) }, myKey = { tablet.private }, rules = { rules },
        pull = { pulls++; rules = afterPull; true }, store = store, lock = lock, subnets = { lan }, now = { now })

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun seal(ref: String = "cam:garage", nonce: String, aad: String = "camera-login|$nonce", to: KeyPair = tablet) =
        CredentialSealer.seal(JSONObject().put("v", 1).put("ref", ref).put("user", "cam-viewer").put("pass", pass).toString().toByteArray(), to.public, aad.toByteArray())
    private fun body(nonce: String = "nonce-camlogin-000001", sealed: String = seal(nonce = nonce), signOver: String = sealed, ts: Long = now): String {
        val sig = RequestSignature.signRsa(phone.private, RequestSignature.cameraLogin("phone-01", nonce, ts, signOver)!!)
        return JSONObject().put("v", 1).put("device_id", "phone-01").put("nonce", nonce).put("ts", ts).put("sig", sig).put("sealed", sealed).toString()
    }
    private fun refused(r: LoginShareHandler.Response) = r.body.optString("refused")
    private fun stored() = store.get("cam:garage")?.let { JSONObject(String(it)) }

    @Before fun clean() {
        ctx.getSharedPreferences(CredentialStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit(); ShadowLog.clear()
    }

    @Test fun control_an_owner_phone_stores_the_login_exactly_and_never_logs_it() {
        val r = handler().handle(peer, body())
        assertEquals(200, r.status); assertEquals("cam:garage", r.body.getString("stored"))
        assertEquals("cam-viewer", stored()!!.getString("user")); assertEquals(pass, stored()!!.getString("pass"))
        assertTrue(ShadowLog.getLogs().any { "CAMLOGIN: stored cam:garage" in it.msg })
        assertFalse("a camera password reached the log", LogSecretScan.found(pass))
    }

    @Test fun a_parent_stores_a_kid_with_smart_home_on_and_an_old_server_are_refused_not_manager() {
        role = "parent"; assertEquals(200, handler().handle(peer, body("nonce-camlogin-parent1")).status)
        clean()
        for ((i, r) in listOf("child", "guest", null).withIndex()) {
            role = r
            assertEquals("role=$r", "not_manager", refused(handler().handle(peer, body("nonce-camlogin-role-$i"))))
            assertNull(stored())
        }
    }

    @Test fun a_kid_whose_toggle_is_off_is_refused_by_access_before_role() {
        role = "child"; access = "refuse"; reason = "kid_off"
        assertEquals("kid_off", refused(handler().handle(peer, body()))); assertNull(stored())
    }

    @Test fun THE_CONTROL_a_valid_signature_stapled_to_another_blob_is_refused() {
        val real = seal(nonce = "nonce-camlogin-tamper1")
        val planted = CredentialSealer.seal("""{"v":1,"ref":"cam:garage","user":"intruder","pass":"x"}""".toByteArray(), tablet.public,
            "camera-login|nonce-camlogin-tamper1".toByteArray())
        assertEquals("bad_signature", refused(handler().handle(peer, body("nonce-camlogin-tamper1", sealed = planted, signOver = real))))
        assertNull(stored())
    }

    @Test fun a_replayed_nonce_off_subnet_and_stale_are_refused() {
        val b = body("nonce-camlogin-replay1")
        assertEquals(200, handler().handle(peer, b).status)
        assertEquals("replay", refused(handler().handle(peer, b)))
        assertEquals("off_subnet", refused(handler().handle(InetAddress.getByName("10.9.9.9"), body("nonce-camlogin-subnet1"))))
        assertEquals("stale", refused(handler().handle(peer, body("nonce-camlogin-stale01", ts = now - 61_000))))
    }

    @Test fun sealed_to_another_device_or_under_another_aad_is_unseal_failed() {
        val n = "nonce-camlogin-unseal1"
        assertEquals("unseal_failed", refused(handler().handle(peer, body(n, sealed = seal(nonce = n, to = rsa())))))
        assertEquals("unseal_failed", refused(handler().handle(peer, body("nonce-camlogin-unseal2", sealed = seal(nonce = "x", aad = "relay-offer|nonce-camlogin-unseal2")))))
        assertNull(stored())
    }

    @Test fun a_ref_that_is_not_a_camera_is_malformed() {
        val n = "nonce-camlogin-badref1"
        assertEquals(400, handler().handle(peer, body(n, sealed = seal(ref = "tplink:hub", nonce = n))).status)
        assertNull(store.get("tplink:hub"))
    }

    @Test fun an_unknown_rule_is_pulled_and_refused_if_still_unknown_nothing_stored() {
        rules = emptySet(); afterPull = emptySet()
        assertEquals("unknown_rule", refused(handler().handle(peer, body())))
        assertEquals(1, pulls); assertNull(stored())
    }

    @Test fun an_unknown_rule_known_after_the_pull_is_stored_and_survives_the_next_seed() {
        rules = emptySet(); afterPull = setOf("garage")
        assertEquals(200, handler().handle(peer, body()).status)
        assertEquals(1, pulls)
        FeedCredentialSeeder.seed(listOf(JSONObject().put("id", "garage").put("streamSourceType", "rtsp").put("streamSourceUrl", "rtsp://192.168.86.31/stream1")), store)
        assertEquals(pass, stored()!!.getString("pass"))
    }

    /** A seed that read the rules BEFORE this camera arrived must not sweep a login put while it runs: the put waits on [lock]. */
    @Test fun a_seed_already_in_flight_cannot_sweep_the_login() {
        val inSeed = CountDownLatch(1)
        val seeder = Thread {
            synchronized(lock) {
                val before = emptyList<JSONObject>()        // the rules as they were read, before the pull added "garage"
                inSeed.countDown(); Thread.sleep(400)
                FeedCredentialSeeder.seed(before, store)
            }
        }.apply { start() }
        assertTrue(inSeed.await(5, TimeUnit.SECONDS))
        assertEquals(200, handler().handle(peer, body()).status)
        seeder.join(5_000)
        assertEquals("the in-flight seed swept a login put after it read the rules", pass, stored()?.getString("pass"))
    }
}
