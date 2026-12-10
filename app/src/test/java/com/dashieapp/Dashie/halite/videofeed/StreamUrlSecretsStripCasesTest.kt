package com.dashieapp.Dashie.halite.videofeed

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest

/**
 * The Kotlin half of JS_KOTLIN_CONTRACTS row 214 (HC 2026-10-15): dashieapp_staging
 * tools/smart-home-fixtures/url-login-strip-cases.json, byte-copied here and sha-pinned. [StreamUrlSecrets.strip] must
 * give each case's `stripped`, exactly as js/utils/url-logins.js stripUrlLogins() does (url-logins.test.js).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StreamUrlSecretsStripCasesTest {
    private val sha = "94fe670466c515e6591cf1d53cd15c70cd9200558bfa5f906c730bd750189aec"
    private val bytes = javaClass.classLoader!!.getResourceAsStream("smart-home/url-login-strip-cases.json")!!.readBytes()

    @Test fun the_cases_are_the_shared_file() {
        val got = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("url-login-strip-cases.json differs from dashieapp_staging's copy", sha, got)
    }

    @Test fun every_case_strips_exactly_as_the_js_half_must() {
        val cases = JSONObject(String(bytes)).getJSONArray("cases")
        assertTrue("control: the fixture was read", cases.length() >= 7)
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            assertEquals(c.getString("url"), c.getString("stripped"), StreamUrlSecrets.strip(c.getString("url")))
        }
    }
}
