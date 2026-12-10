package com.dashieapp.Dashie.util

import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * Board D-028 — the Settings "Restart" crash on API 27 when Dashie is the home app.
 *
 * ## What these legs can and cannot prove
 *
 * The real defect is an `IllegalArgumentException` thrown by the **framework**
 * (`ActivityStarter.setTaskFromReuseOrCreateNewTask`) when a `CLEAR_TASK` restart
 * crosses from the home stack into the standard stack. **Robolectric does not model
 * activity stacks, so it cannot throw that.** Nothing here reproduces the bug.
 *
 * ⚠️ So these legs assert the *response* to the throw, not the throw itself — that is
 * why [restart] takes a `starter` seam. They prove the fallback is selected, is the
 * CrashRecovery alarm shape, and is loud. They do **not** prove the fast path is
 * actually refused on a real API-27 home-app device; only that device (or an API-27
 * arm64 emulator with Dashie set as home) can establish that, and until it does the
 * fix is a candidate, not a verified one.
 *
 * Stating that here rather than in a status file because the next person to read this
 * file is the one at risk of over-reading a green run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AppRestarterTest {

    private companion object {
        /** Files allowed to set FLAG_ACTIVITY_CLEAR_TASK themselves; each reason is on the census leg. */
        val EXEMPT = setOf("AppRestarter.kt", "CrashRecovery.kt", "MainLifecycleHandler.kt", "StickyRestartRelaunch.kt")
    }

    private lateinit var activity: Activity

    @Before
    fun setUp() {
        ShadowLog.stream = System.out
        activity = Robolectric.buildActivity(Activity::class.java).create().get()
    }

    private fun pendingAlarm(): AlarmManager.AlarmClockInfo? = null

    private fun scheduledAlarmCount(): Int {
        val am = RuntimeEnvironment.getApplication()
            .getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return shadowOf(am).scheduledAlarms.size
    }

    // ── Fast path ────────────────────────────────────────────────────────────

    @Test
    fun `fast path starts MainActivity with NEW_TASK and CLEAR_TASK`() {
        var started: Intent? = null
        AppRestarter.restart(activity, "unit") { started = it }

        assertNotNull("restart must start an intent", started)
        val flags = started!!.flags
        assertTrue(
            "NEW_TASK must be set",
            flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0
        )
        assertTrue(
            "CLEAR_TASK must be set",
            flags and Intent.FLAG_ACTIVITY_CLEAR_TASK != 0
        )
    }

    @Test
    fun `fast path schedules NO alarm — the deferral is the fallback, not the default`() {
        val before = scheduledAlarmCount()
        AppRestarter.restart(activity, "unit") { /* succeeds */ }
        assertEquals(
            "a successful direct start must not also schedule a relaunch",
            before,
            scheduledAlarmCount()
        )
    }

    // ── Fallback path — the legs that matter ─────────────────────────────────

    @Test
    fun `when the direct start is refused, the restart still happens via an alarm`() {
        val before = scheduledAlarmCount()

        AppRestarter.restart(activity, "unit") {
            throw IllegalArgumentException(
                "setTaskFromReuseOrCreateNewTask: task=Task{1 #12 A=com.dashieapp.Dashie} " +
                    "is in a different stack (1) than the parent of r=ActivityRecord{MainActivity}"
            )
        }

        assertEquals(
            "the cross-stack refusal must fall back to a deferred relaunch, not propagate",
            before + 1,
            scheduledAlarmCount()
        )
    }

    @Test
    fun `the fallback is loud — a DROP marker names it`() {
        AppRestarter.restart(activity, "unit") {
            throw IllegalArgumentException("setTaskFromReuseOrCreateNewTask: different stack")
        }

        val logged = ShadowLog.getLogs().any {
            it.msg != null && it.msg.contains("DROP:") && it.msg.contains("restart")
        }
        assertTrue(
            "taking the fallback silently would be an unobservable behaviour change",
            logged
        )
    }

    // ── Source pin: the reported call site actually uses the helper ──────────

    /**
     * D-028 commit 2. The helper is worthless if the crash site does not call it, and
     * that is not something the other legs can see — they exercise [AppRestarter] in
     * isolation. This reads the real file.
     *
     * ⚠️ A source pin tests the TEXT, not the behaviour. It cannot tell you the restart
     * works; it can only tell you nobody quietly put a raw `startActivity` back.
     */
    @Test
    fun `the reported crash site calls AppRestarter and not a raw startActivity`() {
        val src = java.io.File(
            "src/main/java/com/dashieapp/Dashie/halite/settings/schema/wiring/" +
                "SettingsCallbackWiring.kt"
        )
        assertTrue("expected to find ${src.absolutePath}", src.exists())
        val body = src.readText()

        val dialogFn = body.substringAfter("private fun showRestartDialog(")
            .substringBefore("\n    private fun ")

        assertTrue(
            "showRestartDialog must restart via AppRestarter (D-028)",
            dialogFn.contains("AppRestarter.restart(")
        )
        assertTrue(
            "showRestartDialog must NOT start MainActivity directly — that is the D-028 crash",
            !dialogFn.contains("activity.startActivity(")
        )
    }

    // ── D-028 (3/3): the other launch sites ─────────────────────────────────

    @Test
    fun `startClearTask keeps the caller's destination and owns the flags`() {
        // MainHaliteSetup re-enters SETTINGS, not the dashboard. The throw is a property of the
        // launch, not the destination, so that site needs the same guard without being rewritten
        // to go somewhere else.
        val target = Intent("com.dashieapp.test.SOMEWHERE").putExtra("navigate_to", "ha_url")
        var started: Intent? = null

        AppRestarter.startClearTask(activity, target, "unit") { started = it }

        assertNotNull(started)
        assertEquals("the caller's extra must survive", "ha_url", started!!.getStringExtra("navigate_to"))
        assertEquals("the caller's action must survive", "com.dashieapp.test.SOMEWHERE", started!!.action)
        assertTrue("NEW_TASK is set by the helper, never half-set by a caller",
            started!!.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue("CLEAR_TASK is set by the helper",
            started!!.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK != 0)
    }

    @Test
    fun `a refused startClearTask defers the SAME destination, not the dashboard`() {
        // A fallback that silently sent the user somewhere else would be its own defect.
        val before = scheduledAlarmCount()
        val target = Intent("com.dashieapp.test.SOMEWHERE")

        AppRestarter.startClearTask(activity, target, "unit") {
            throw IllegalArgumentException("setTaskFromReuseOrCreateNewTask: different stack (1)")
        }

        assertEquals(before + 1, scheduledAlarmCount())
        val am = RuntimeEnvironment.getApplication()
            .getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val scheduled = shadowOf(am).scheduledAlarms.last()
        val pending = shadowOf(scheduled.operation).savedIntent
        assertEquals("the deferred relaunch must go where the caller asked",
            "com.dashieapp.test.SOMEWHERE", pending.action)
    }

    /**
     * The census leg. D-028's finding was never one crash site — it was TWELVE hand-mirrored
     * copies of one launch, none with a try/catch. This fails when a new one appears.
     *
     * The four exempt files do NOT do the activity-to-activity launch this guards:
     *  - AppRestarter itself owns the launch.
     *  - CrashRecovery + MainLifecycleHandler restart via an AlarmManager alarm AFTER the
     *    process exits, which is the deferred shape this helper falls back TO. There is no
     *    activity stack to disagree with at that point.
     *  - StickyRestartRelaunch launches from a SERVICE after a START_STICKY restart (no Activity in the
     *    process, so none to finish and no source stack to disagree with), inside its own try/catch, with a
     *    notification fallback and an outcome check (ForegroundLaunchCheck). That is a different operation that
     *    merely shares the flags: AppRestarter's fallback is an AlarmManager start, which Android 14 refuses from
     *    the background just like a direct one, and AppRestarter finishes an Activity that does not exist here.
     *    (This launch lived in DashieApiService until BW1 moved it, 2b1cba5b2. The exemption must follow the code,
     *    which is why the stale-exemption leg below exists: the old row kept exempting a file with no launch left.)
     */
    @Test
    fun `no hand-rolled CLEAR_TASK restart survives outside the helper`() {
        val root = java.io.File("src/main/java/com/dashieapp/Dashie")
        assertTrue("expected the source tree at ${root.absolutePath}", root.isDirectory)
        val exempt = EXEMPT
        val offenders = root.walkTopDown()
            .filter { it.extension == "kt" && it.name !in exempt }
            .filter { f ->
                val code = f.readText().lines().joinToString("\n") { it.substringBefore("//") }
                code.contains("FLAG_ACTIVITY_CLEAR_TASK")
            }
            .map { it.name }
            .toList()

        assertEquals("these files hand-roll the D-028 launch instead of calling AppRestarter: $offenders",
            emptyList<String>(), offenders)
    }

    /**
     * An exemption names a file that DOES the launch for a stated reason. When the launch moves out of it, the row
     * must move too: a row left behind exempts a file that no longer needs it, and silently covers it if a hand-rolled
     * launch ever comes back there. Found 2026-10-11, when DashieApiService's launch moved to StickyRestartRelaunch.
     */
    @Test
    fun `every exempt file still contains the launch it is exempt for`() {
        val root = java.io.File("src/main/java/com/dashieapp/Dashie")
        val byName = root.walkTopDown().filter { it.extension == "kt" }.associateBy { it.name }
        val stale = EXEMPT.filter { name ->
            val f = byName[name] ?: return@filter true
            !f.readText().lines().joinToString("\n") { it.substringBefore("//") }.contains("FLAG_ACTIVITY_CLEAR_TASK")
        }
        assertEquals("these exemptions no longer cover a CLEAR_TASK launch; delete or move the row: $stale",
            emptyList<String>(), stale)
    }

    @Test
    fun `an unrelated failure is NOT swallowed by the fallback`() {
        val before = scheduledAlarmCount()
        var threw = false
        try {
            AppRestarter.restart(activity, "unit") {
                throw SecurityException("not the cross-stack fault")
            }
        } catch (e: SecurityException) {
            threw = true
        }

        assertTrue("an unrelated exception must propagate, not be absorbed", threw)
        assertEquals(
            "an unrelated failure must not schedule a relaunch",
            before,
            scheduledAlarmCount()
        )
    }
}
