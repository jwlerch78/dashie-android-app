package com.dashieapp.Dashie.halite.darkschedule

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * Light/Dark Mode's clock against the SHARED fixture (A, 11-18): `js/ui/themes/dark-schedule-state.fixture.json` in the
 * web repo, which `dark-schedule-state.js`'s test reads too. Two implementations of one clock (the native scheduler
 * here, the browser's in JS) held to one set of vectors - a JS_KOTLIN_CONTRACTS row - so they cannot drift apart.
 *
 * Without a web checkout this SKIPS, never passes (set DASHIE_STAGING_ROOT). A green does NOT prove the JS side agrees;
 * that is the JS test's half.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DarkModeScheduleFixtureTest {

    private fun fixture(): String? {
        val rel = "js/ui/themes/dark-schedule-state.fixture.json"
        val home = System.getProperty("user.home")
        val roots = listOfNotNull(System.getenv("DASHIE_STAGING_ROOT"), "../../dashieapp_staging", "../../../projects/dashieapp_staging",
            "$home/projects/dashieapp_staging", "$home/projects/worktrees/a-theme-web")
        return roots.map { File(it, rel) }.firstOrNull { it.exists() }?.readText()
    }

    @Test fun `every shared vector gives the same verdict here`() {
        val text = fixture()
        assumeTrue("SKIPPED: no web checkout with dark-schedule-state.fixture.json (set DASHIE_STAGING_ROOT)", text != null)
        val root = JSONObject(text!!)
        val zone = ZoneId.of(root.getString("zone"))
        val vectors = root.getJSONArray("vectors")
        assertTrue("control: the fixture should carry the DST and null cases, got ${vectors.length()}", vectors.length() >= 10)
        var withVerdict = 0
        for (i in 0 until vectors.length()) {
            val v = vectors.getJSONObject(i)
            val name = v.getString("name")
            val now = OffsetDateTime.parse(v.getString("now")).atZoneSameInstant(zone)
            val got = DarkModeScheduleState.evaluate(v.getString("darkAt"), v.getString("lightAt"), now)
            if (v.isNull("expect")) { assertNull(name, got); continue }
            withVerdict++
            val e = v.getJSONObject("expect")
            requireNotNull(got) { "$name: expected a verdict, got none" }
            assertEquals("$name: dark", e.getBoolean("dark"), got.dark)
            assertEquals("$name: since", OffsetDateTime.parse(e.getString("since")).toInstant(), got.since.toInstant())
            assertEquals("$name: next", OffsetDateTime.parse(e.getString("next")).toInstant(), got.next.toInstant())
        }
        assertTrue("control: some vectors must carry a verdict, or this compares only nulls", withVerdict >= 5)
    }
}
