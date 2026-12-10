package com.dashieapp.Dashie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Board row 224 — "Exit app" only backgrounds the app.
 *
 * ## The defect this guards
 *
 * `MainKioskController.exitAppSafely()` ends with `killProcess(myPid())`. Android restarts any
 * `START_STICKY` service whose process died — **with a fresh process** — so a sticky service
 * that was not stopped first turns "exit" into "the app comes back a couple of seconds later".
 *
 * Measured on a Samsung tablet, vc211, 2026-09-09, with `DashieKeepAliveService` unstopped:
 * ```
 * 12:34:12.900  ActivityManager: Scheduling restart of crashed service …DashieKeepAliveService
 * 12:34:14.623  ActivityManager: Start proc 4746:…staging for service {…DashieKeepAliveService}
 * ```
 * Evidence: `.reference/evidence/evidence-X-s7-row224-PREFIX-samsung-20260909.txt`.
 *
 * The cleanup that *should* have covered it lived in `MainActivity.onDestroy` (:2228) — and
 * **`onDestroy` never runs on this path**: the last lifecycle callback is `onPause`, and the
 * 500 ms kill lands before `onStop`/`onDestroy` are delivered. So the list in
 * [MainKioskController.STICKY_SERVICES_TO_STOP_ON_EXIT] is the only thing standing between a
 * newly-added sticky service and a silent regression of row 224.
 *
 * ## Why this is a SOURCE SCAN and not a behavioural test
 *
 * The behavioural test — construct the controller, call `exitAppSafely()`, assert both services
 * were stopped — is the obvious one and it is a **trap**: `exitAppSafely` posts
 * `Process.killProcess(Process.myPid())`. Robolectric's paused looper makes that dormant *today*,
 * but a later `shadowOf(getMainLooper()).idle()` anywhere in that test would **kill the test JVM**,
 * and a suite that dies reads as infrastructure flakiness rather than as a finding. A test that
 * can destroy its own runner is worse protection than none. So this file never constructs a
 * controller and never invokes the exit path; it reads the declared list off the companion.
 *
 * ## Rule 9 — the injection this file was written against
 *
 * Delete the `DashieKeepAliveService` entry from
 * [MainKioskController.STICKY_SERVICES_TO_STOP_ON_EXIT] ⇒ `everyStickyServiceIsStoppedOnExit`
 * goes red naming that class. Restoring it greens. Verified before this file was committed.
 *
 * ⚠️ [sourceScanFindsTheServicesItIsSupposedToScan] exists because the scan is the instrument,
 * and an instrument that silently finds nothing PASSES every other assertion in this file
 * vacuously — the "fixture with no apps in it" failure. It asserts the scan's own denominator.
 */
class StickyServiceExitCoverageTest {

    /** Gradle runs unit tests with the module directory as the working dir. */
    private val sourceRoot = File("src/main/java")

    /**
     * Files declaring `return START_STICKY`, mapped to their class name.
     *
     * Deliberately matches the RETURN, not a bare mention: `CrashRecovery.kt` and
     * `SleepPreferences.kt` discuss START_STICKY in comments without being services, and
     * `MainKioskController` itself now names it in a KDoc.
     */
    private fun stickyServiceClassNames(): List<String> {
        if (!sourceRoot.isDirectory) {
            fail(
                "Source root ${sourceRoot.absolutePath} not found — the scan cannot run, so this " +
                "test proves nothing. Fix the path rather than deleting the test."
            )
        }
        val returnsSticky = Regex("""return\s+START_STICKY""")
        return sourceRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { returnsSticky.containsMatchIn(it.readText()) }
            .map { it.nameWithoutExtension }
            .sorted()
            .toList()
    }

    /**
     * The instrument's own control. If the scan finds nothing, every other assertion here is
     * vacuously true — so assert the denominator before trusting the comparison.
     */
    @Test
    fun sourceScanFindsTheServicesItIsSupposedToScan() {
        val found = stickyServiceClassNames()
        assertTrue(
            "The START_STICKY source scan found NOTHING. Either the regex, the source layout or " +
            "the working directory changed. Until this passes, everyStickyServiceIsStoppedOnExit " +
            "is measuring nothing. Found: $found",
            found.isNotEmpty()
        )
        // Pin the known population so a scan that starts matching the wrong thing (a comment, a
        // test fixture) is visible as a CHANGE rather than absorbed silently.
        assertEquals(
            "The set of START_STICKY services changed. If a service was added, add it to " +
            "MainKioskController.STICKY_SERVICES_TO_STOP_ON_EXIT too — that is the point of " +
            "this file. If one was removed, update this expectation.",
            listOf("DashieApiService", "DashieKeepAliveService"),
            found
        )
    }

    /**
     * 🔴 The row-224 guard: every sticky service must be stopped before the process is killed.
     */
    @Test
    fun everyStickyServiceIsStoppedOnExit() {
        val declared = MainKioskController.STICKY_SERVICES_TO_STOP_ON_EXIT
            .map { it.second.simpleName }
            .sorted()
        val missing = stickyServiceClassNames() - declared.toSet()

        assertTrue(
            "START_STICKY service(s) $missing are not stopped by exitAppSafely(). Android will " +
            "restart each one in a FRESH PROCESS after killProcess(), so 'Exit app' will leave " +
            "the app running — board row 224, reproduced on a Samsung 2026-09-09. Add them to " +
            "MainKioskController.STICKY_SERVICES_TO_STOP_ON_EXIT.",
            missing.isEmpty()
        )
    }

    /**
     * The list must not name a service that is not sticky: stopping one is harmless, but a stale
     * entry makes the list stop describing "the things that would resurrect us" and the next
     * reader cannot trust it.
     */
    @Test
    fun theListDoesNotNameNonStickyServices() {
        val sticky = stickyServiceClassNames().toSet()
        val declared = MainKioskController.STICKY_SERVICES_TO_STOP_ON_EXIT.map { it.second.simpleName }
        val stale = declared - sticky

        assertTrue(
            "STICKY_SERVICES_TO_STOP_ON_EXIT names $stale, which no longer return START_STICKY. " +
            "Remove them so the list keeps meaning what its KDoc says.",
            stale.isEmpty()
        )
    }
}
