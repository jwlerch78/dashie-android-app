package com.dashieapp.Dashie.halite.smarthome.tplink

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * TplinkControl against a FAKE DEVICE that runs the real KLAP handshake and session (so a wrong key is refused by the
 * same proof check a real plug makes) and a fake legacy plug. Refusal legs first (HC structure §1). The reply shapes are
 * the plugin's `perform` replies (dashie-home-plugin.json).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TplinkControlTest {
    private val account = TplinkKeys.derive("owner@example.com", "Fixture-NOT-REAL-1")
    private val other = TplinkKeys.derive("someone-else@example.com", "Fixture-NOT-REAL-2")

    /** A SMART.* dimmer bound to [bound] keys, speaking KLAP v2. Holds its own state; answers get/set_device_info. */
    private inner class FakeSmartDevice(private val bound: TplinkKeys, var on: Boolean = false, var brightness: Int = 50) : KlapTransport {
        private var session: KlapSession? = null
        private var local = ByteArray(0)
        private val remote = ByteArray(16) { (0xA0 + it).toByte() }
        var requests = 0
        var refuseNextSet = false
        var handshake2Sent = 0

        override fun post(path: String, query: String?, body: ByteArray, cookie: String?): KlapTransport.Reply = when (path) {
            "/app/handshake1" -> {
                local = body
                KlapTransport.Reply(200, remote + KlapHandshake.serverProof(2, local, remote, bound.klap2), "TP_SESSIONID=abc")
            }
            "/app/handshake2" -> {
                handshake2Sent++
                val ok = body.contentEquals(KlapHandshake.clientProof(2, local, remote, bound.klap2))
                if (ok) session = KlapSession(local, remote, bound.klap2)
                KlapTransport.Reply(if (ok) 200 else 403, ByteArray(0), null)
            }
            "/app/request" -> {
                requests++
                val s = session!!
                val seq = query!!.removePrefix("seq=").toInt()
                val req = JSONObject(String(s.decrypt(seq, body)))
                val reply = when (req.getString("method")) {
                    "get_device_info" -> JSONObject().put("error_code", 0).put("result", JSONObject().put("device_on", on)
                        .put("brightness", brightness).put("nickname", android.util.Base64.encodeToString("Boys lights".toByteArray(), android.util.Base64.NO_WRAP)))
                    "set_device_info" -> if (refuseNextSet) { refuseNextSet = false; JSONObject().put("error_code", -1008) } else {
                        val p = req.getJSONObject("params")
                        if (p.has("device_on")) on = p.getBoolean("device_on")
                        if (p.has("brightness")) brightness = p.getInt("brightness")
                        JSONObject().put("error_code", 0)
                    }
                    else -> JSONObject().put("error_code", -1)
                }
                KlapTransport.Reply(200, s.payload(reply.toString().toByteArray(), seq), null)
            }
            else -> KlapTransport.Reply(404, ByteArray(0), null)
        }
    }

    private fun args(action: String, value: Any? = null, via: String = "klap", family: String = "smart") = JSONObject()
        .put("scope", "owner-1").put("ip", "192.168.86.243").put("via", via).put("lv", 2).put("family", family)
        .put("action", action).apply { if (value != null) put("value", value) }

    private fun control(dev: KlapTransport, keys: TplinkKeys?) = TplinkControl(keysFor = { keys }, klapTransport = { dev })

    // ---- refusals first ----

    @Test fun no_keys_on_a_bound_device_is_not_signed_in_and_nothing_is_switched() {
        val dev = FakeSmartDevice(account)
        val r = control(dev, null).perform(args("relay", true), "widget")
        assertEquals("""{"ok":false,"reason":"not_signed_in"}""", r.toString())
        assertFalse(dev.on); assertEquals(0, dev.requests)
        assertEquals("no guess is ever sent in handshake2", 0, dev.handshake2Sent)
    }

    @Test fun keys_for_another_account_are_wrong_sign_in_and_nothing_is_switched() {
        val dev = FakeSmartDevice(account)
        val r = control(dev, other).perform(args("relay", true), "widget")
        assertEquals("""{"ok":false,"reason":"wrong_sign_in"}""", r.toString())
        assertFalse(dev.on); assertEquals(0, dev.handshake2Sent)
    }

    @Test fun no_answer_is_unreachable() {
        val dead = object : KlapTransport { override fun post(path: String, query: String?, body: ByteArray, cookie: String?) = throw IOException("timeout") }
        assertEquals("""{"ok":false,"reason":"unreachable"}""", control(dead, account).perform(args("read"), "widget").toString())
    }

    @Test fun a_device_that_refuses_the_set_is_device_error_not_a_switched_light() {
        val dev = FakeSmartDevice(account).apply { refuseNextSet = true }
        assertEquals("""{"ok":false,"reason":"device_error"}""", control(dev, account).perform(args("relay", true), "widget").toString())
        assertFalse(dev.on)
    }

    @Test fun malformed_requests_are_refused_before_any_packet() {
        val dev = FakeSmartDevice(account)
        val c = control(dev, account)
        for (bad in listOf(args("relay", "yes"), args("toggle", true), args("relay", true, via = "cloud"),
            args("relay", true, family = "zigbee"), args("relay", true).put("ip", "camera.local"), args("brightness"))) {
            assertEquals(bad.toString(), """{"ok":false,"reason":"device_error"}""", c.perform(bad, "widget").toString())
        }
        assertEquals(0, dev.handshake2Sent + dev.requests)
    }

    // ---- what works ----

    @Test fun relay_on_returns_the_state_READ_BACK_from_the_device() {
        val dev = FakeSmartDevice(account)
        val r = control(dev, account).perform(args("relay", true), "widget")
        assertTrue(dev.on)
        assertEquals("""{"ok":true,"state":{"on":true,"brightness":50,"alias":"Boys lights"}}""", r.toString())
        assertEquals("one set + one read-back", 2, dev.requests)
    }

    @Test fun brightness_is_clamped_and_read_back() {
        val dev = FakeSmartDevice(account, on = true)
        val r = control(dev, account).perform(args("brightness", 140), "widget")
        assertEquals(100, dev.brightness)
        assertEquals(100, r.getJSONObject("state").getInt("brightness"))
    }

    @Test fun a_read_switches_nothing() {
        val dev = FakeSmartDevice(account, on = true)
        val r = control(dev, account).perform(args("read"), "widget")
        assertTrue(r.getBoolean("ok")); assertTrue(dev.on); assertEquals(1, dev.requests)
    }

    @Test fun an_unbound_device_takes_kasa_default_keys_with_no_sign_in() {
        val dev = FakeSmartDevice(TplinkKeys.KASA_DEFAULT)
        assertTrue(control(dev, null).perform(args("relay", true), "widget").getBoolean("ok"))
        assertTrue(dev.on)
    }

    @Test fun legacy_plug_over_xor_needs_no_keys_and_reads_back() {
        var relay = 0
        val plug = KasaLegacyClient { _, frame ->
            val req = JSONObject(String(KasaXor.decrypt(frame.copyOfRange(4, frame.size))))
            val sys = req.getJSONObject("system")
            val reply = if (sys.has("set_relay_state")) {
                relay = sys.getJSONObject("set_relay_state").getInt("state")
                """{"system":{"set_relay_state":{"err_code":0}}}"""
            } else """{"system":{"get_sysinfo":{"alias":"Office switch","relay_state":$relay,"err_code":0}}}"""
            KasaXor.frameTcp(reply.toByteArray())
        }
        val c = TplinkControl(keysFor = { error("a legacy plug must never ask for keys") }, legacy = plug)
        val r = c.perform(args("relay", true, via = "legacy", family = "iot").put("lv", JSONObject.NULL), "widget")
        assertEquals(1, relay)
        assertEquals("""{"ok":true,"state":{"on":true,"alias":"Office switch"}}""", r.toString())
    }
}
