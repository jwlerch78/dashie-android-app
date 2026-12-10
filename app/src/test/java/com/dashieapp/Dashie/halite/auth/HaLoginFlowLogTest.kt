package com.dashieapp.Dashie.halite.auth

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * D-476: HaLoginActivity logged the raw login-flow body, whose `result` is the HA auth code, at Log.d, which ships in
 * release. The description keeps the step's shape and drops every value. The fixture shapes are HA's documented
 * login_flow replies; the code is a made-up literal, never a real one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HaLoginFlowLogTest {
    private val code = "fake-auth-code-7f3c91"
    private val completed = JSONObject().put("version", 1).put("type", "create_entry").put("flow_id", "f1")
        .put("handler", JSONObject.wrap(listOf("homeassistant", null))).put("result", code)

    @Test fun a_completed_step_is_described_without_its_auth_code() {
        assertTrue("control: the fixture carries the code, so its absence below means something", code in completed.toString())
        val d = HaLoginFlowLog.describe(completed)
        assertFalse(d, code in d)
        assertEquals("type=create_entry step_id=- keys=[flow_id, handler, result, type, version]", d)
    }

    @Test fun an_mfa_step_keeps_the_step_name_the_log_is_for() {
        val mfa = JSONObject().put("type", "form").put("step_id", "mfa").put("flow_id", "f2")
        assertEquals("type=form step_id=mfa keys=[flow_id, step_id, type]", HaLoginFlowLog.describe(mfa))
    }

    /** Both 200 paths that can carry `result` log through the description; the raw-body lines are gone (source read). */
    @Test fun the_two_result_bearing_log_lines_use_the_description() {
        val src = File("src/main/java/com/dashieapp/Dashie/halite/HaLoginActivity.kt").readText()
        assertFalse(src.contains("\"Credentials response: \$response\""))
        assertFalse(src.contains("\"MFA response: \$response\""))
        assertEquals(2, Regex("""response: \$\{com\.dashieapp\.Dashie\.halite\.auth\.HaLoginFlowLog\.describe\(json\)\}""").findAll(src).count())
    }
}
