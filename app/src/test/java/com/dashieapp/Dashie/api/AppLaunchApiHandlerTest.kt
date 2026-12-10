package com.dashieapp.Dashie.api

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.api.handlers.AppLaunchApiHandler
import com.dashieapp.Dashie.halite.apps.AppLaunchController
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * The 2026-09-08 app-launch API unit: `startApplication` re-pointed at [AppLaunchController]
 * and a new `listApps`.
 *
 * The unit began as "add an `openApp` command" and that command was DROPPED — the launcher
 * already existed as `startApplication`, and adding a second would have shipped two HTTP
 * commands with different kiosk behaviour. So the tests here are about the re-point and the
 * one real defect it exposed, not about a new surface.
 *
 * ⚠️ RULE 9 — every assertion below was shown RED against the pre-fix code. Injections and the
 * failures they produced are recorded in X-status s6 cont.6.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppLaunchApiHandlerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        AppLaunchController.instance = null
    }

    /**
     * Register a fake launchable app with Robolectric's package manager.
     *
     * ⚠️ **This exists because the listApps legs were VACUOUS without it.** Robolectric's
     * package manager reports no launchable apps by default, so `apps` came back empty — and an
     * empty list is trivially sorted, has a matching count, and has no entry that could be
     * missing a field. Deleting the sort entirely left every leg green (rule-9 injection B,
     * X-status s6 cont.6). The fixture, not the assertions, was the problem.
     */
    private fun addLaunchableApp(packageName: String, label: String) {
        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                this.packageName = packageName
                name = "$packageName.MainActivity"
                applicationInfo = ApplicationInfo().apply { this.packageName = packageName }
            }
            nonLocalizedLabel = label
        }
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        Shadows.shadowOf(context.packageManager).addResolveInfoForIntent(intent, resolveInfo)
    }

    /** Deliberately registered out of alphabetical order, so a missing sort is visible. */
    private fun addThreeAppsOutOfOrder() {
        addLaunchableApp("com.example.zulu", "Zulu Player")
        addLaunchableApp("com.example.alpha", "Alpha Video")
        addLaunchableApp("com.example.mike", "Mike Music")
    }

    @After
    fun tearDown() {
        AppLaunchController.instance = null
    }

    // ── the defect the re-point exposed ─────────────────────────────────────

    /**
     * 🔴 THE FIELD-SHAPED DEFECT. The HTTP API sends a PACKAGE and no spoken query. When that
     * package is absent, the old code fell through to a label match on the empty query, which
     * resolved to null — so the caller was told *"I couldn't find an app called ''"*, naming
     * nothing it had asked about.
     *
     * RED before the fix: this returned `NotFound("")`.
     */
    @Test
    fun `a package that is not installed is reported as NOT INSTALLED, naming it`() {
        val controller = AppLaunchController(context)

        val result = controller.openApp(query = "", knownPackage = "com.example.definitely.absent")

        assertTrue(
            "an absent package must report NotInstalled, not NotFound — got $result",
            result is AppLaunchController.LaunchResult.NotInstalled
        )
        assertTrue(
            "the message must name what the caller asked for, not an empty string",
            result.message.contains("com.example.definitely.absent")
        )
        assertFalse(result.ok)
    }

    /**
     * THE OVER-CORRECTION CONTROL, and it guards a real behaviour: for VOICE, a curated package
     * that is absent MUST still fall through to a label match, because the curated packages are
     * the phone ones and Fire TV ships different packages for the same apps (row 168 — "open
     * Netflix" once answered "Netflix isn't installed" on a device with Netflix on screen).
     *
     * A query is present here, so the fall-through must still happen and the outcome must be
     * NotFound (nothing on this device matches), NOT the NotInstalled short-circuit above.
     */
    @Test
    fun `an absent package WITH a query still falls through to the label match`() {
        val controller = AppLaunchController(context)

        val result = controller.openApp(
            query = "some app nothing here is called",
            knownPackage = "com.example.definitely.absent"
        )

        assertTrue(
            "with a query present the dynamic matcher must still run — got $result",
            result is AppLaunchController.LaunchResult.NotFound
        )
    }

    // ── the bridge both service managers now share ──────────────────────────

    /**
     * An empty package answers `false` without throwing.
     *
     * ⚠️ **This does NOT prove the `isBlank()` guard, and rule-9 injection C showed why:**
     * deleting the guard left this leg green. With it gone, `""` falls through to
     * `getLaunchIntentForPackage("")`, which returns null, which yields `NotInstalled`, which is
     * also `ok == false`. The two paths are **behaviour-equivalent** at the return value, so no
     * assertion here can distinguish them — that is the rule-9 addendum's second kind of
     * surviving mutation, and the honest response is to say so rather than to keep inventing
     * assertions.
     *
     * The guard is kept anyway, for standing rule 2: it emits a distinctive
     * `DROP: … empty package` instead of a misleading `no launch intent for  — not installed`,
     * which is the difference between a field log that names the caller's mistake and one that
     * blames the device. What this leg genuinely covers is that neither path throws or hangs.
     */
    @Test
    fun `an empty package is answered false, not thrown`() {
        assertFalse(AppLaunchBridge.startApplication(context, "TestTag", ""))
        assertFalse(AppLaunchBridge.startApplication(context, "TestTag", "   "))
    }

    /**
     * With no controller wired — an HTTP request arriving before `VoiceComponentWiring` has run
     * — the bridge must still answer rather than hang or throw. It degrades to a launch without
     * the lock-task stop, which is what the two bare copies always did.
     *
     * The assertion is that it RETURNS (false, for an absent package), not that it launches.
     */
    @Test
    fun `the bridge answers when no controller is wired yet`() {
        AppLaunchController.instance = null

        assertFalse(AppLaunchBridge.startApplication(context, "TestTag", "com.example.absent"))
    }

    // ── listApps ────────────────────────────────────────────────────────────

    /**
     * Shape and internal consistency: `count` must equal the array length, or a caller paging on
     * `count` reads past the end.
     *
     * The non-empty assertion is load-bearing: without it every leg below passes on an empty
     * list, which is what injection B proved.
     */
    @Test
    fun `listApps returns a well-formed, self-consistent body`() {
        addThreeAppsOutOfOrder()

        val response = AppLaunchApiHandler(context).handleListApps()
        val json = JSONObject(response.data.bufferedReader().readText())

        assertEquals("OK", json.getString("status"))
        assertEquals(
            "an empty list would satisfy every other assertion here",
            3, json.getJSONArray("apps").length()
        )
        assertEquals(
            "count must match the array it describes",
            json.getInt("count"),
            json.getJSONArray("apps").length()
        )
    }

    /** Every entry carries both fields a dashboard button needs. */
    @Test
    fun `listApps entries carry package and label`() {
        addThreeAppsOutOfOrder()

        val json = JSONObject(
            AppLaunchApiHandler(context).handleListApps().data.bufferedReader().readText()
        )
        val apps = json.getJSONArray("apps")

        assertEquals(3, apps.length())
        for (i in 0 until apps.length()) {
            val entry = apps.getJSONObject(i)
            assertTrue("entry $i has no 'package'", entry.has("package"))
            assertTrue("entry $i has no 'label'", entry.has("label"))
            assertTrue("entry $i has an empty label", entry.getString("label").isNotEmpty())
        }
    }

    /**
     * Sorted by label, so two calls are diffable and the output is stable.
     *
     * The three fixtures are registered Zulu → Alpha → Mike specifically so an unsorted list
     * comes back in a different order than a sorted one. Asserted against the LITERAL expected
     * order rather than `labels.sorted()`, which is satisfied by any list compared to itself.
     */
    @Test
    fun `listApps is sorted by label`() {
        addThreeAppsOutOfOrder()

        val json = JSONObject(
            AppLaunchApiHandler(context).handleListApps().data.bufferedReader().readText()
        )
        val apps = json.getJSONArray("apps")
        val labels = (0 until apps.length()).map { apps.getJSONObject(it).getString("label") }

        assertEquals(
            listOf("Alpha Video", "Mike Music", "Zulu Player"),
            labels
        )
    }
}
