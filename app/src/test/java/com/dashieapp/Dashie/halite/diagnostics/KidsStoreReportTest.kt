package com.dashieapp.Dashie.halite.diagnostics

import com.dashieapp.Dashie.util.PersistentLogRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Dashie Kids STORE build: crash/ANR reports carry no app log and no HA dashboard config (John 10-23, D-C: "Strip the
 * log excerpt"; IR row 16). Mutations: drop the kidsStore branch in scrub -> the store legs red; answer true in
 * lovelaceConfigAllowed -> the config leg reds. CONTROL: kidsStore=false keeps the log (staging stays debuggable).
 * FLOOR: what the profile returns. That CrashHandler / AbnormalExitReporter build their tails through it is pinned by
 * KidsReportProfileTest's built-report leg; what reaches dashboard-telemetry is the vc462 device read.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidsStoreReportTest {
    private val before = KidsReportProfile.kidsStore
    @After fun restore() { KidsReportProfile.kidsStore = before }

    private fun logLine(text: String) {
        PersistentLog.info("KIDSTORE-TEST", text)
        val deadline = System.currentTimeMillis() + 5_000
        while (text !in PersistentLog.exportLogs() && System.currentTimeMillis() < deadline) Thread.sleep(20)
    }

    @Test fun `store build - every log export is the marker alone`() = PersistentLogRule.withInitialized {
        logLine("kid name Emma opened chores")
        KidsReportProfile.kidsStore = true
        assertEquals(KidsReportProfile.LOG_OMITTED, KidsReportProfile.logTail(100))
        assertEquals(KidsReportProfile.LOG_OMITTED, KidsReportProfile.fullLog())
        assertEquals(KidsReportProfile.LOG_OMITTED, KidsReportProfile.diagnosticBuffer())
    }

    @Test fun `CONTROL - not the store build, the log is still there`() = PersistentLogRule.withInitialized {
        logLine("control line 7f3a")
        KidsReportProfile.kidsStore = false
        assertTrue(KidsReportProfile.logTail(100).contains("control line 7f3a"))
        assertFalse(KidsReportProfile.logTail(100).contains(KidsReportProfile.LOG_OMITTED))
    }

    @Test fun `the HA dashboard config is never attached from the store build`() {
        KidsReportProfile.kidsStore = true
        assertFalse(KidsReportProfile.lovelaceConfigAllowed())
        KidsReportProfile.kidsStore = false
        assertTrue("CONTROL", KidsReportProfile.lovelaceConfigAllowed())
        val src = java.io.File("src/main/java/com/dashieapp/Dashie/halite/diagnostics/CrashReportUploader.kt").readText()
        assertTrue("the uploader consults it", src.contains("KidsReportProfile.lovelaceConfigAllowed()"))
    }
}
