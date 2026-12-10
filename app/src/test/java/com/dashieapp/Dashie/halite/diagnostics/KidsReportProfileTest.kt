package com.dashieapp.Dashie.halite.diagnostics

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.api.DashieApiServer
import com.dashieapp.Dashie.util.PersistentLogRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * BUGS D-434: a Dashie Kids report never carries the child's installed apps or FOCUS_STEALER lines naming other apps.
 * Asserted on the BUILT report strings (what is sent), not at the log site, with the family profile as the control.
 *
 * 🔴 KIDS_SECTIONS pins the EXACT section set of a Kids diagnostics block. A collector added to collectAll() reds it,
 * and whoever adds one decides on purpose whether a kid tablet may send it (O 10-22: a gate, not an architecture).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidsReportProfileTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val before = KidsReportProfile.kidsApp

    @Before fun installKidGame() {
        val pi = PackageInfo().apply {
            packageName = KID_GAME
            applicationInfo = ApplicationInfo().apply { packageName = KID_GAME; flags = 0 }
        }
        shadowOf(ctx.packageManager).installPackage(pi)
    }

    // These legs pin the Kids FILTER (both Kids variants). The store build's log-free reports are pinned in
    // KidsStoreReportTest; without this the KidsProd variant would run these legs against the store's marker.
    private val beforeStore = KidsReportProfile.kidsStore
    @Before fun notStore() { KidsReportProfile.kidsStore = false }
    @After fun restore() { KidsReportProfile.kidsApp = before; KidsReportProfile.kidsStore = beforeStore }

    private fun sections(report: String) = report.lines()
        .map { it.trim() }
        .filter { HEADER.matches(it) }
        .map { it.replace(Regex("\\(\\d+\\)"), "(n)") }

    // Mutation: drop the kidsApp branch in collectAll() -> USER-INSTALLED APPS joins the Kids set and this reds.
    @Test fun `Kids diagnostics carry exactly the pinned sections, and the family profile adds installed apps (CONTROL)`() {
        KidsReportProfile.kidsApp = true
        val kids = CrashDiagnosticsCollector.collectAll(ctx)
        assertEquals(KIDS_SECTIONS, sections(kids))
        assertFalse("a Kids report names the child's app", KID_GAME in kids)

        KidsReportProfile.kidsApp = false
        val family = CrashDiagnosticsCollector.collectAll(ctx)
        assertEquals(KIDS_SECTIONS + "─── USER-INSTALLED APPS (n) ───", sections(family))
        assertTrue("control: the family report lists installed apps", KID_GAME in family)
    }

    // Mutation: put PersistentLog.exportRecentLogs back in buildReport / buildCrashReport, or a raw export back in
    // DashieApiServer.diagnosticsLogBody -> that Kids leg reds.
    @Test fun `built abnormal-exit and crash reports carry no focus-stealer line and no installed app in Kids (CONTROL)`() =
        PersistentLogRule.withInitialized {
            PersistentLog.info(KidsReportProfile.FOCUS_STEALER_TAG, "  12:00:00.000 $KID_GAME/MainActivity")
            PersistentLog.info("CONTROL", "ordinary line")
            waitForLog("ordinary line")

            for (kids in listOf(true, false)) {
                KidsReportProfile.kidsApp = kids
                val abnormal = AbnormalExitReporter.buildReport(
                    ctx, ExitReasonAnalyzer.ExitAnalysis.Signal("test"), 1, 1, 0, 0, 0, 0, 0
                )
                val crash = withCrashContext { CrashHandler.buildCrashReport(Thread.currentThread(), noTrace) }
                // :2323 /logs can be unauthenticated on the LAN (pwd=none): no copy leaves the device (O 10-22).
                val lanFull = DashieApiServer.diagnosticsLogBody(null)
                val lanTail = DashieApiServer.diagnosticsLogBody(50)
                for ((name, r) in listOf("abnormal-exit" to abnormal, "crash" to crash, ":2323 full" to lanFull, ":2323 tail" to lanTail)) {
                    assertTrue("$name: the log tail is in the report at all", "ordinary line" in r)
                    assertEquals("$name kids=$kids: FOCUS_STEALER ${r.lines().filter { KidsReportProfile.FOCUS_STEALER_TAG in it }}", !kids, KidsReportProfile.FOCUS_STEALER_TAG in r)
                    assertEquals("$name kids=$kids: installed app", !kids, KID_GAME in r)
                }
            }
        }

    // Mutation: drop the kidsApp return in logFocusStealersForPriorPause -> the Kids leg logs a line and reds.
    // Control: the family profile reaches its "permission not granted" line, so the call does run to logging.
    @Test fun `the focus-stealer collector writes nothing in Kids (CONTROL)`() = PersistentLogRule.withInitialized {
        for (kids in listOf(true, false)) {
            KidsReportProfile.kidsApp = kids
            CrashDiagnosticsCollector.recordPauseStart(ctx)
            CrashDiagnosticsCollector.logFocusStealersForPriorPause(ctx)
            PersistentLog.info("CONTROL", "after kids=$kids")
            waitForLog("after kids=$kids")
            val lines = PersistentLog.exportLogs().lines().count { KidsReportProfile.FOCUS_STEALER_TAG in it }
            assertEquals("kids=$kids", if (kids) 0 else 1, lines)
        }
    }

    // The crash report prints the throwable's stack, which names this test's methods: an empty stack keeps the probe
    // from matching itself (it did, once, before this).
    private val noTrace = RuntimeException("t").apply { stackTrace = emptyArray() }

    private fun waitForLog(text: String) {
        val deadline = System.currentTimeMillis() + 5_000
        while (text !in PersistentLog.exportLogs()) {
            check(System.currentTimeMillis() < deadline) { "PersistentLog never wrote '$text'" }
            Thread.sleep(20)
        }
    }

    /** buildCrashReport reads CrashHandler's appContext, which only install() sets; set it without installing. */
    private fun <T> withCrashContext(block: () -> T): T {
        val f = CrashHandler::class.java.getDeclaredField("appContext").apply { isAccessible = true }
        val prev = f.get(null)
        f.set(null, ctx)
        try { return block() } finally { f.set(null, prev) }
    }

    companion object {
        private const val KID_GAME = "com.example.kidgame"
        private val HEADER = Regex("^(─── .+ ───|=== .+ ===)$")
        // Read from the built report on 2026-10-22 (KS) and accepted as what a kid tablet may send: device and app state,
        // our own sessions and exits. Adding a section here is a privacy decision, not a test fix.
        private val KIDS_SECTIONS = listOf(
            "─── SYSTEM PERMISSIONS & STATE ───",
            "─── RUNTIME STATE (at time of kill) ───",
            "─── WEBVIEW REFRESH STATE ───",
            "─── SESSION TIMING ───",
            "─── LIFECYCLE AUDIT (last 30 events) ───",
            "─── APP SETTINGS (crash-relevant) ───",
            "=== Process Exit Reasons ===",
        )
    }
}
