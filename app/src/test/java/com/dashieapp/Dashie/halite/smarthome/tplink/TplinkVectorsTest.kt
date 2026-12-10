package com.dashieapp.Dashie.halite.smarthome.tplink

import org.json.JSONArray
import org.json.JSONObject
import org.junit.AfterClass
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest

/**
 * The THIRD copy of KLAP/XOR (Swift `DashieHomeCore`, JS `tools/smart-home-fixtures/tplink-crypto.mjs`, and this Kotlin
 * package) held to ONE file: `tplink-protocol-vectors.json`, generated from python-kasa, byte-identical here and
 * sha-pinned (JS_KOTLIN_CONTRACTS row for the tablet TP-Link client). Re-copy the file rather than "fixing" the pin.
 *
 * 🔴 O condition 4: this cannot pass vacuously. Every value leaf of the file is either ASSERTED by a leg below or listed
 * in [DOC_LEAVES] (prose); [every_vector_in_the_file_was_asserted] fails on any leaf nobody checked, so a vector added to
 * the file without a Kotlin leg reds here instead of passing quietly. It prints both counts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TplinkVectorsTest {
    private fun hx(s: String) = hexToBytes(s)
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    /** Read a vector by path AND record that it was asserted. */
    private fun v(path: String): Any {
        read.add(path)
        var cur: Any = root
        for (p in path.split('.')) cur = if (cur is JSONArray) cur.get(p.toInt()) else (cur as JSONObject).get(p)
        // An object asserted WHOLE (smart params, compared through the rebuilt request bytes) asserts every leaf in it.
        if (cur is JSONObject || cur is JSONArray) leaves(cur, path, read)
        return cur
    }
    private fun s(path: String) = v(path) as String
    private fun n(path: String) = (v(path) as Number).toLong()

    private val local get() = hx(s("seeds.local"))
    private val remote get() = hx(s("seeds.remote"))
    private fun auth(ver: Int) = TplinkKeys.derive(s("credentials.user"), s("credentials.password")).forVersion(ver)!!

    @Test fun the_fixture_is_byte_identical_to_dashieapp_stagings() {
        val hash = MessageDigest.getInstance("SHA-256").digest(BYTES).joinToString("") { "%02x".format(it) }
        assertEquals("tplink-protocol-vectors.json differs from dashieapp_staging's copy", FIXTURE_SHA256, hash)
    }

    @Test fun klap_v1_matches_python_kasa() = klap("klapV1", 1)
    @Test fun klap_v2_matches_python_kasa() = klap("klapV2", 2)

    private fun klap(name: String, ver: Int) {
        val a = auth(ver)
        assertEquals(s("$name.authHash"), a.hex())
        assertEquals(s("$name.handshake1ServerProof"), KlapHandshake.serverProof(ver, local, remote, a).hex())
        assertEquals(s("$name.handshake2Payload"), KlapHandshake.clientProof(ver, local, remote, a).hex())
        val sess = KlapSession(local, remote, a)
        assertEquals(s("$name.session.key"), sess.key.hex())
        assertEquals(s("$name.session.iv12"), sess.iv12.hex())
        assertEquals(n("$name.session.startSeq"), sess.seq.toLong())
        assertEquals(s("$name.session.sig28"), sess.sig.hex())
        val (seq, payload) = sess.encrypt(s("$name.session.request").toByteArray())
        assertEquals(n("$name.session.requestSeq"), seq.toLong())
        assertEquals(s("$name.session.requestPayload"), payload.hex())
        assertEquals(s("$name.session.response"), String(sess.decrypt(seq, hx(s("$name.session.responsePayload")))))
    }

    @Test fun kasa_default_keys_and_the_two_versions_differ() {
        assertEquals(s("kasaDefaultCredentials.klapV1AuthHash"), TplinkKeys.KASA_DEFAULT.klap1.hex())
        assertEquals(s("kasaDefaultCredentials.klapV2AuthHash"), TplinkKeys.KASA_DEFAULT.klap2.hex())
        assertNotEquals(s("klapV1.authHash"), s("klapV2.authHash"))
    }

    @Test fun positive_control_a_one_character_password_change_changes_the_key() {
        val other = TplinkKeys.derive(s("credentials.user"), s("credentials.password").replaceFirst('5', '6'))
        assertNotEquals(s("klapV2.authHash"), other.klap2.hex())
    }

    @Test fun a_tampered_reply_is_refused_not_decrypted() {
        val sess = KlapSession(local, remote, auth(2))
        val (seq, _) = sess.encrypt(s("klapV2.session.request").toByteArray())
        val bad = hx(s("klapV2.session.responsePayload")).also { it[40] = (it[40].toInt() xor 1).toByte() }
        assertTrue(runCatching { sess.decrypt(seq, bad) }.exceptionOrNull() is KlapSignatureException)
    }

    @Test fun smart_exchanges_rebuild_and_re_encrypt_byte_for_byte_in_one_v2_session() {
        val ex = v("smart.exchanges") as JSONArray
        assertTrue("blindness leg: the file carries the 4+ exchanges this test was written for", ex.length() >= 4)
        val cmds = CommandSet.Smart(now = { n("smart.requestTimeMilis") }, terminalUuid = s("smart.terminalUuid"))
        val sess = KlapSession(local, remote, auth(2))
        for (i in 0 until ex.length()) {
            val p = "smart.exchanges.$i"
            val method = s("$p.method")
            val params = (v("$p.params")).let { if (it == JSONObject.NULL) null else it.toString() }
            val request = s("$p.request")
            // The builder itself, not just the cipher: the tablet must SEND what python-kasa sends.
            assertEquals("$method request bytes", request, String(cmds.request(method, params)))
            val (seq, payload) = sess.encrypt(request.toByteArray())
            assertEquals("$method seq", n("$p.requestSeq"), seq.toLong())
            assertEquals("$method payload", s("$p.requestPayload"), payload.hex())
            val reply = sess.decrypt(seq, hx(s("$p.responsePayload")))
            assertEquals(s("$p.response"), String(reply))
        }
        val first = cmds.state(s("smart.exchanges.0.response").toByteArray())!!
        assertEquals("Fixture Dimmer", first.alias)
        assertFalse("the error exchange is a device error, not a state", cmds.ok(s("smart.exchanges.${ex.length() - 1}.response").toByteArray()))
    }

    @Test fun legacy_xor_query_framed_command_and_reply() {
        assertEquals(s("xor.udpDiscoveryQuery"), KasaXor.encrypt("""{"system":{"get_sysinfo":{}}}""".toByteArray()).hex())
        assertEquals(s("xor.tcpSetRelayOn"), KasaXor.frameTcp(s("xor.tcpSetRelayOnPlain").toByteArray()).hex())
        assertEquals(s("xor.tcpSetRelayOnPlain"), String(CommandSet.Iot.relay(true)))
        assertEquals(s("xor.sysinfoReplyPlain"), String(KasaXor.decrypt(hx(s("xor.sysinfoReplyUdp")))))
        assertArrayEquals(hx(s("xor.udpDiscoveryQuery")), KasaXor.encrypt(KasaXor.decrypt(hx(s("xor.udpDiscoveryQuery")))))
    }

    @Test fun discovery_20002_query_matches_the_probe() {
        assertEquals(s("discovery20002.query"),
            com.dashieapp.Dashie.halite.smarthome.discovery.probes.TplinkProbe.NEW_QUERY.hex())
        assertEquals(n("discovery20002.port"), com.dashieapp.Dashie.halite.smarthome.discovery.probes.TplinkProbe.NEW_PORT.toLong())
        assertEquals(16L, n("discovery20002.replyHeaderLength"))
    }

    companion object {
        /** Same file as dashieapp_staging tools/smart-home-fixtures/tplink-protocol-vectors.json. */
        private const val FIXTURE_SHA256 = "72ceeb5dd34818a3e2d3f9cad13dab87489e7ebc35e9621104b6bd20b827df9a"
        private val BYTES = TplinkVectorsTest::class.java.classLoader!!.getResourceAsStream("smart-home/tplink-protocol-vectors.json")!!.readBytes()
        private val root = JSONObject(String(BYTES))
        private val read = java.util.Collections.synchronizedSet(HashSet<String>())

        /** Prose, not vectors: the only leaves allowed to go unasserted. Anything else in the file must be read above. */
        private val DOC_LEAVES = setOf("_about", "generator.python-kasa", "kasaDefaultCredentials._why", "loginVersion._rule",
            "smart._about", "discovery20002._about", "xor.tcpPrefix")

        private fun leaves(o: Any, prefix: String, out: MutableSet<String>) {
            when (o) {
                is JSONObject -> o.keys().forEach { leaves(o.get(it), if (prefix.isEmpty()) it else "$prefix.$it", out) }
                is JSONArray -> for (i in 0 until o.length()) leaves(o.get(i), "$prefix.$i", out)
                else -> out.add(prefix)
            }
        }

        /** Runs after every leg in the class: the count check (O condition 4). */
        @AfterClass @JvmStatic fun every_vector_in_the_file_was_asserted() {
            val all = HashSet<String>().also { leaves(root, "", it) }
            val vectors = all - DOC_LEAVES
            val unread = vectors - read - setOf("smart.exchanges")
            // smart.exchanges is an array: its leaves are counted individually (smart.exchanges.N.field).
            println("TPLINK_VECTORS asserted=${(read intersect vectors).size} of ${vectors.size} vector leaves (+${DOC_LEAVES.size} prose)")
            assertTrue("vector leaves no Kotlin leg asserted (a skipped or new vector is a FAIL): ${unread.sorted()}", unread.isEmpty())
            assertTrue("prose leaves that no longer exist: ${(DOC_LEAVES - all).sorted()}", (DOC_LEAVES - all).isEmpty())
        }
    }
}
