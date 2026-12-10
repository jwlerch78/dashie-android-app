package com.dashieapp.Dashie.halite.smarthome.ha

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest

/**
 * The tablet's HaClient against the two files the iPhone's HaClient.swift is held to (dashieapp_staging
 * tools/smart-home-fixtures/, byte-copied here and sha-pinned): `dashie-home-plugin.json` (every haInventory/haPerform
 * reply, compared as canonical JSON) and `ha-perform-vectors.json` (which service a call becomes, how a state reads,
 * what confirms an action). A not_controllable case must also open NO socket.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HaPluginContractTest {
    private fun bytes(n: String) = javaClass.classLoader!!.getResourceAsStream("smart-home/$n")!!.readBytes()
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val plugin = JSONObject(String(bytes("dashie-home-plugin.json")))
    private val vectors = JSONObject(String(bytes("ha-perform-vectors.json")))

    /**
     * Every reason the tablet can refuse with is a reason the FIXTURE defines (O's gate, 10-14): a Refusal added in
     * Kotlin with no fixture key would reach the page as a reason with no tile words. Plus the control: the two
     * tablet-only reasons split 10-14 are both present, and not_this_ha no longer claims the household cause.
     */
    @org.junit.Test fun every_tablet_refusal_is_a_fixture_reason() {
        val reasons = plugin.getJSONObject("reasons")
        TabletHa.Refusal.values().forEach { r ->
            org.junit.Assert.assertTrue("Refusal.$r has no key in dashie-home-plugin.json reasons", reasons.has(r.name.lowercase()))
        }
        org.junit.Assert.assertTrue(reasons.getString("not_household").startsWith("TABLET ONLY"))
        org.junit.Assert.assertFalse("not_this_ha must name ONE cause", reasons.getString("not_this_ha").contains("household"))
    }

    /** Sorted keys, recursively: the fixture's own convention, so field ORDER never matters but names and values do. */
    private fun canon(v: Any?): String = when (v) {
        is JSONObject -> v.keys().asSequence().sorted().joinToString(",", "{", "}") { "\"$it\":${canon(v.get(it))}" }
        is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canon(v.get(it)) }
        is String -> JSONObject.quote(v)
        else -> v.toString()
    }
    private fun value(o: JSONObject): Any? = o.opt("value").takeUnless { it == JSONObject.NULL }
    private fun reply(method: String, case: String) = plugin.getJSONObject("methods").getJSONObject(method).getJSONObject("replies").getJSONObject(case)

    /** A fake HA: answers each command type from [answers]; a Throwable answer is thrown. Counts every run. */
    private class FakeHa(val answers: Map<String, Any>) : HaSocket {
        var runs = 0
        val sent = mutableListOf<JSONObject>()
        override fun run(base: String, accessToken: String, commands: List<JSONObject>): List<Any?> {
            runs++; sent += commands
            return commands.map { c -> when (val a = answers[c.getString("type")]) { is Exception -> throw a; else -> a } }
        }
    }
    private fun client(ha: FakeHa) = HaClient(ha, settleMs = listOf(0))
    private fun states(vararg s: JSONObject) = JSONArray(s.toList())

    @Test fun the_fixtures_are_the_shipped_files() {
        assertEquals("dashie-home-plugin.json differs from dashieapp_staging's", "ec2c6789319996d53805812ab2d61ddf9fe62db7fbfa9797efa598a02e898546", sha(bytes("dashie-home-plugin.json")))
        assertEquals("ha-perform-vectors.json differs from dashieapp_staging's", "5c6a47c7262ca580800f877bb7070e11999edeb8ed3dfd36ead12b824d61bfaa", sha(bytes("ha-perform-vectors.json")))
    }

    // ── ha-perform-vectors.json ──
    @Test fun every_call_maps_to_its_service_or_is_refused_without_a_socket() {
        val cases = vectors.getJSONArray("service")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val eid = c.getString("entityId"); val action = c.getString("action")
            val got = HaClient.service(eid.substringBefore('.'), action, value(c)).takeIf { eid.substringBefore('.') in HaClient.CONTROLLABLE }
            if (c.get("call") == "not_controllable") {
                assertNull("$eid $action ${value(c)}", got)
                val ha = FakeHa(emptyMap())
                assertEquals("not_controllable", client(ha).perform("http://ha", "t", eid, action, value(c)).reason)
                assertEquals("$eid $action: nothing may be sent", 0, ha.runs)
            } else {
                val want = c.getJSONObject("call")
                assertNotNull("$eid $action", got)
                assertEquals("$eid $action", want.getString("service"), got!!.service)
                assertEquals("$eid $action", canon(want.getJSONObject("service_data")), canon(got.data))
            }
        }
    }

    @Test fun every_state_reads_as_the_vectors_say() {
        val cases = vectors.getJSONArray("state")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            assertEquals(c.getJSONObject("raw").toString(), canon(c.getJSONObject("reads")), canon(HaReplies.toJson(HaClient.entityState(c.getJSONObject("raw")))))
        }
    }

    @Test fun a_read_back_confirms_only_what_the_vectors_say() {
        val cases = vectors.getJSONArray("expect")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val s = c.getJSONObject("state")
            val st = HaReplies.State(s.getBoolean("on"), if (s.has("brightness")) s.getInt("brightness") else null, s.optString("word").ifEmpty { null })
            val svc = HaClient.service(c.getString("entityId").substringBefore('.'), c.getString("action"), value(c))!!
            assertEquals("case $i ${c.getString("action")} $s", c.getBoolean("confirms"), svc.expect(st))
        }
    }

    // ── dashie-home-plugin.json: haPerform replies ──
    private fun light(on: Boolean, b: Int? = null) = JSONObject().put("entity_id", "light.x").put("state", if (on) "on" else "off")
        .put("attributes", JSONObject().apply { b?.let { put("brightness", it) } })

    @Test fun ha_perform_replies_match_the_fixture() {
        val dimmer = client(FakeHa(mapOf("call_service" to JSONObject.NULL, "get_states" to states(light(true, 102)))))
            .perform("http://ha", "t", "light.x", "brightness", 40)
        assertEquals(canon(reply("haPerform", "ok_dimmer")), canon(HaReplies.toJson(dimmer)))

        val sw = JSONObject().put("entity_id", "switch.x").put("state", "off").put("attributes", JSONObject())
        val off = client(FakeHa(mapOf("call_service" to JSONObject.NULL, "get_states" to states(sw)))).perform("http://ha", "t", "switch.x", "relay", false)
        assertEquals(canon(reply("haPerform", "ok_switch")), canon(HaReplies.toJson(off)))

        val door = JSONObject().put("entity_id", "cover.g").put("state", "opening").put("last_changed", "2026-10-13T23:00:00+00:00").put("attributes", JSONObject())
        val garage = client(FakeHa(mapOf("call_service" to JSONObject.NULL, "get_states" to states(door)))).perform("http://ha", "t", "cover.g", "cover_open", null)
        assertEquals(canon(reply("haPerform", "ok_garage")), canon(HaReplies.toJson(garage)))

        for ((case, err) in listOf("ha_signed_out" to HaAuthRejected(), "unreachable" to HaUnreachable("x"), "device_error" to Exception("x"))) {
            val r = client(FakeHa(mapOf("call_service" to err))).perform("http://ha", "t", "light.x", "relay", true)
            assertEquals(case, canon(reply("haPerform", case)), canon(HaReplies.toJson(r)))
        }
        assertEquals(canon(reply("haPerform", "not_controllable")), canon(HaReplies.toJson(client(FakeHa(emptyMap())).perform("http://ha", "t", "lock.x", "relay", true))))
    }

    @Test fun a_state_that_never_confirms_still_replies_with_what_HA_said() {
        // The settle loop ends on the last read; the reply carries HA's word, not the requested one.
        val r = client(FakeHa(mapOf("call_service" to JSONObject.NULL, "get_states" to states(light(false))))).perform("http://ha", "t", "light.x", "relay", true)
        assertEquals(false, r.state?.on)
        val gone = client(FakeHa(mapOf("call_service" to JSONObject.NULL, "get_states" to states()))).perform("http://ha", "t", "light.x", "relay", true)
        assertEquals("device_error", gone.reason)
    }

    // ── dashie-home-plugin.json: haInventory replies ──
    @Test fun ha_inventory_replies_match_the_fixture() {
        val areas = JSONArray().put(JSONObject().put("area_id", "dining_room").put("name", "Dining Room"))
        val devices = JSONArray().put(JSONObject().put("id", "dev0000000000000000000000000001").put("manufacturer", "Zooz").put("model", "ZEN72").put("area_id", "dining_room"))
        val reg = JSONArray()
            .put(JSONObject().put("id", "0a1b2c3d4e5f40718293a4b5c6d7e8f9").put("entity_id", "light.dining_chandelier").put("device_id", "dev0000000000000000000000000001")
                .put("name", JSONObject.NULL).put("original_name", "Dining chandelier").put("disabled_by", JSONObject.NULL).put("hidden_by", JSONObject.NULL))
            .put(JSONObject().put("id", "ffff").put("entity_id", "light.attic").put("disabled_by", "user").put("hidden_by", JSONObject.NULL))
        val st = states(JSONObject().put("entity_id", "light.dining_chandelier").put("state", "on").put("attributes", JSONObject().put("brightness", 102)),
            JSONObject().put("entity_id", "sun.sun").put("state", "above_horizon").put("attributes", JSONObject()))
        val ok = client(FakeHa(mapOf("config/area_registry/list" to areas, "config/device_registry/list" to devices,
            "config/entity_registry/list" to reg, "get_states" to st))).inventory("http://ha", "t")
        assertEquals(canon(reply("haInventory", "ok")), canon(HaReplies.toJson(ok)))

        for ((case, err) in listOf("ha_signed_out" to HaAuthRejected(), "unreachable" to HaUnreachable("x"), "device_error" to Exception("x"))) {
            val r = client(FakeHa(mapOf("config/area_registry/list" to err))).inventory("http://ha", "t")
            assertEquals(case, canon(reply("haInventory", case)), canon(HaReplies.toJson(r)))
        }
    }
}
