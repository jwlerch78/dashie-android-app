package com.dashieapp.Dashie.halite.smarthome.share

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest

/**
 * The holder's request check against an INDEPENDENT implementation (Python cryptography): dashieapp_staging
 * tools/smart-home-fixtures/share-request-vectors.json, byte-identical here and sha-pinned (JS_KOTLIN_CONTRACTS row 210).
 * Each signature must VERIFY over the contract bytes, and the one made over ts+1 must NOT (paired, so a verify that
 * accepted everything, or rejected everything, reddens).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShareRequestVectorsTest {
    private val sha = "8b89c6f0c3e604ac78e9092b690b6b9d6540933ced775ba131ddbe643e1ec53e"
    private val bytes = javaClass.classLoader!!.getResourceAsStream("smart-home/share-request-vectors.json")!!.readBytes()
    private val v = JSONObject(String(bytes))
    private val msg = RequestSignature.message(RequestSignature.LOGINS, v.getString("device_id"), v.getString("nonce"), v.getLong("ts"))
    private val feedsMsg = RequestSignature.message(RequestSignature.FEEDS, v.getString("device_id"), v.getString("nonce"), v.getLong("ts"))

    @Test fun the_vectors_are_the_shipped_file() {
        val got = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("share-request-vectors.json differs from dashieapp_staging's copy", sha, got)
    }

    @Test fun the_signed_bytes_are_the_contract_string() {
        assertEquals(v.getString("message_utf8"), String(msg, Charsets.UTF_8))
    }

    @Test fun android_rsa_pss_verifies_and_refuses() = check("rsa_pss")

    @Test fun iphone_p256_ecdsa_verifies_and_refuses() = check("p256_ecdsa")

    @Test fun the_feeds_bytes_are_the_contract_string() {
        assertEquals(v.getJSONObject("feeds").getString("message_utf8"), String(feedsMsg, Charsets.UTF_8))
    }

    /** The route is signed: each key's /feeds signature verifies over /feeds and NOT over /logins, and the /logins one not over /feeds. */
    @Test fun a_signature_cannot_cross_routes() {
        val f = v.getJSONObject("feeds")
        for ((name, sigKey) in listOf("rsa_pss" to "rsa_pss_sig", "p256_ecdsa" to "p256_ecdsa_sig")) {
            val o = v.getJSONObject(name)
            assertTrue("$name /feeds sig", RequestSignature.verify(o.getString("alg"), o.getString("public_spki"), feedsMsg, f.getString(sigKey)))
            assertFalse("$name /feeds sig over /logins", RequestSignature.verify(o.getString("alg"), o.getString("public_spki"), msg, f.getString(sigKey)))
            assertFalse("$name /logins sig over /feeds", RequestSignature.verify(o.getString("alg"), o.getString("public_spki"), feedsMsg, o.getString("sig")))
        }
    }

    private fun check(name: String) {
        val o = v.getJSONObject(name)
        assertTrue("$name sig", RequestSignature.verify(o.getString("alg"), o.getString("public_spki"), msg, o.getString("sig")))
        assertFalse("$name sig over ts+1", RequestSignature.verify(o.getString("alg"), o.getString("public_spki"), msg, o.getString("sig_over_ts_plus_1")))
    }
}
