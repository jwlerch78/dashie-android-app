package com.dashieapp.Dashie.halite.videofeed

import com.dashieapp.Dashie.util.PersistentLogRule
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * URL logins redacted in FREE TEXT, and at the PersistentLog sink (HC 10-15, O approved): that log is uploaded by
 * device_cmd → diagnostics_reports, so a camera login in any caller's line would reach a cloud table. Each leg asserts
 * the HOST survives, so a redactor that wiped the whole line could not pass.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StreamUrlRedactTextTest {
    private fun r(s: String) = StreamUrlSecrets.redactText(s)

    @Test fun a_login_inside_a_sentence_is_hidden_and_the_host_and_path_survive() {
        val out = r("opening rtsp://cam:s3cret@192.168.86.245:554/stream1 now")
        assertEquals("opening rtsp://***@192.168.86.245:554/stream1 now", out)
    }

    @Test fun the_json_escaped_form_a_rules_blob_serialises_to_is_hidden_too() {
        val out = r("""{"streamSourceUrl":"rtsp:\/\/cam:s3cret@10.0.0.5\/cam\/realmonitor"}""")
        assertFalse(out.contains("s3cret")); assertTrue(out.contains("10.0.0.5"))
    }

    @Test fun a_raw_at_inside_the_password_is_removed_whole_and_every_url_is_handled() {
        val out = r("a=rtsp://u:p@ss@h1/x b=http://me:pw@h2:8123/api")
        assertEquals("a=rtsp://***@h1/x b=http://***@h2:8123/api", out)
    }

    @Test fun text_without_a_login_is_unchanged() {
        val s = "PAGELOAD started url=https://dev.dashieapp.com/login/?x=1 and rtsp://10.0.0.2/s"
        assertEquals(s, r(s))
    }

    // Mutation: drop the redactText call in PersistentLog.log ⇒ red.
    // Initialized through PersistentLogRule, which resets it after (trap 291: a bare init leaks to every later test).
    @Test fun the_persistent_log_sink_never_stores_a_login() = PersistentLogRule.withInitialized {
        val marker = "hc-redact-probe-${System.nanoTime()}"
        PersistentLog.info("TEST", "$marker rtsp://planted:pa55word@cam-host.local:554/s1")
        var exported = ""
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            exported = PersistentLog.exportLogs()
            if (exported.contains(marker)) break
            Thread.sleep(20)
        }
        assertTrue("control: the line was written", exported.contains(marker))
        assertTrue("control: the host survives", exported.contains("cam-host.local:554/s1"))
        assertFalse("the login must not reach the uploaded log", exported.contains("pa55word") || exported.contains("planted:"))
    }
}
