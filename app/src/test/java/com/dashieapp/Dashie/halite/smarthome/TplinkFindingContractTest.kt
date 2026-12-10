package com.dashieapp.Dashie.halite.smarthome

import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceClassifier
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.TplinkProbe
import com.dashieapp.Dashie.halite.smarthome.household.HomeDeviceRecord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest

/**
 * Contract row 169, second writer (Smart Home phone-first plan §3, 2026-10-08): the iPhone now finds TP-Link devices
 * too, and the household list must key each plug the same way whichever device found it, or a tablet and a phone
 * list it twice. Raw replies in, `{device_key, record}` out, from ONE fixture read here and by the phone's
 * js/data/smart-home/finding-normaliser.js (dashieapp_staging tools/smart-home-fixtures/tplink-findings.json).
 * The tablet is the reference: if this test and the fixture disagree, the fixture is wrong.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TplinkFindingContractTest {

    /** Same constant as finding-normaliser.test.js. Re-copy the file rather than "fixing" this. */
    private val fixtureSha256 = "2130aed95a1410c0f41b3d561f3871758da5c9dcb05b36cf742419585efaf4d5"

    private fun fixture(): JSONArray {
        val bytes = javaClass.classLoader!!.getResourceAsStream("smart-home/tplink-findings.json")!!.readBytes()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("tplink-findings.json differs from dashieapp_staging's copy", fixtureSha256, hash)
        return JSONObject(String(bytes)).getJSONArray("cases")
    }

    private fun canon(v: Any?): Any? = when (v) {
        is JSONObject -> v.keys().asSequence().sorted().associateWith { canon(v.get(it)) }
        is JSONArray -> (0 until v.length()).map { canon(v.get(it)) }
        else -> v
    }

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun every_raw_reply_becomes_the_same_row_the_phone_must_write() {
        val cases = fixture()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val name = c.getString("name")
            val bytes = hex(c.getString("reply"))
            val finding = if (c.getString("source") == "tplink-legacy") TplinkProbe.parseLegacy(c.getString("ip"), bytes)
                else TplinkProbe.parseNew(c.getString("ip"), bytes)
            if (c.isNull("expected")) { assertNull(name, finding); continue }
            val row = HomeDeviceRecord.toRow(DeviceClassifier.classify(finding!!))
            assertEquals(name, canon(c.getJSONObject("expected")), canon(row))
        }
    }
}
