package com.dashieapp.Dashie.halite.diagnostics

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import java.io.File

/**
 * [BackgroundLaunchExemption.mayLaunchFromBackground] - the ONE answer to "may Dashie start an Activity from the
 * background", overlay ONLY (BW1 arm ④, 2026-10-11). Each leg names the mutation that turns it red.
 *
 * ⚠️ What these legs cannot prove: whether Android actually honours the start. That is the platform's answer and only a
 * device gives it (traps 212). These pin OUR decision and its inputs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackgroundLaunchExemptionTest {

    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    private fun code(rel: String): String = File("src/main/java/com/dashieapp/Dashie/$rel").readText()
        .replace(Regex("(?s)/\\*.*?\\*/"), "").replace(Regex("//[^\n]*"), "")

    // Mutation: return true unconditionally -> red.
    @Test fun `overlay off - may not launch from the background`() {
        ShadowSettings.setCanDrawOverlays(false)
        assertFalse(BackgroundLaunchExemption.mayLaunchFromBackground(ctx))
    }

    @Test fun `overlay on - may launch from the background`() {
        ShadowSettings.setCanDrawOverlays(true)
        assertTrue(BackgroundLaunchExemption.mayLaunchFromBackground(ctx))
    }

    // Mutation: put `|| isHomeApp(context)` back -> red. Read from source because Robolectric cannot grant the Home role
    // in a way RoleManager reports, so a behavioural leg could not tell the two predicates apart.
    @Test fun `the Home role is not an input to the decision (measured useless on Android 14)`() {
        val body = Regex("fun mayLaunchFromBackground\\([^)]*\\)[^=]*=([^\n]*)")
            .find(code("halite/diagnostics/BackgroundLaunchExemption.kt"))?.groupValues?.get(1)?.trim()
        assertEquals("canDrawOverlays(context)", body)
    }

    // Mutation: re-add `fun isExempt` beside the new predicate -> red. Two names answering two questions is the shape
    // that caused this (O, 10-11).
    @Test fun `isExempt is gone, not left beside the new predicate`() {
        val src = code("halite/diagnostics/BackgroundLaunchExemption.kt")
        assertFalse(src.contains("fun isExempt("))
    }

    // Mutation: restore "or make Dashie the Home app" -> red. John 10-11: not practical for a family (adb on Fire OS).
    @Test fun `the fix hint names only the overlay`() {
        assertFalse(BackgroundLaunchExemption.FIX_HINT, BackgroundLaunchExemption.FIX_HINT.contains("Home", ignoreCase = true))
        assertTrue(BackgroundLaunchExemption.FIX_HINT.contains("Display over other apps"))
    }

    // The reported fact survives as data: a decline must still be able to say homeApp=true.
    @Test fun `describe still reports the Home role`() {
        assertTrue(BackgroundLaunchExemption.describe(ctx).contains("homeApp="))
    }

    // The kill/no-kill gate (the one caller where a wrong TRUE is exit(0) with no route back, condition 1), and A's
    // condition 5: its skip must be a DROP that names homeApp (via describe), so a Home-only device that skipped a
    // restart it could have made is visible in the field.
    // Mutation: gate performRestartApp on canDrawOverlays||isHomeApp, or drop describe from the DROP -> red.
    @Test fun `performRestartApp gates the kill on mayLaunchFromBackground and its DROP names homeApp`() {
        val src = code("MainLifecycleHandler.kt")
        val fn = src.substring(src.indexOf("fun performRestartApp("), src.indexOf("performSoftRestartApp()", src.indexOf("fun performRestartApp(")))
        assertTrue("gate must be !exemption.mayLaunchFromBackground(activity)", fn.contains("!exemption.mayLaunchFromBackground(activity)"))
        assertFalse(fn.contains("isHomeApp("))
        assertTrue(fn.contains("DROP: RESTART_DOWNGRADED"))
        assertTrue("the DROP must carry describe() so it reads homeApp=", fn.contains("exemption.describe(activity)"))
    }

    // Every background-launch DECISION asks the one predicate; nothing outside this object ORs the Home role into one.
    // Mutation: a caller computing `canDrawOverlays(x) || isHomeApp(x)` -> red.
    @Test fun `no caller rebuilds overlay-or-Home itself`() {
        val root = File("src/main/java/com/dashieapp/Dashie")
        val offenders = root.walkTopDown().filter { it.extension == "kt" && it.name != "BackgroundLaunchExemption.kt" }
            .filter { f -> val c = f.readText().replace(Regex("//[^\n]*"), "")
                Regex("canDrawOverlays\\([^)]*\\)\\s*\\|\\|\\s*[\\w.]*isHomeApp\\(|isHomeApp\\([^)]*\\)\\s*\\|\\|\\s*[\\w.]*canDrawOverlays\\(").containsMatchIn(c) }
            .map { it.name }.toList()
        assertEquals(emptyList<String>(), offenders)
    }

    // John 10-11 ("Yes"): the Permissions page has no "Home screen" row. It promised "it always comes back", which the
    // Home role does not deliver after a background kill (arm ④). Mutation: re-add Row("home", ...) -> red.
    @Test fun `the Permissions page offers no Home screen row`() {
        val src = code("halite/settings/permissions/PermissionsCatalog.kt")
        assertFalse(Regex("Row\\(\\s*\"home\"").containsMatchIn(src))
        assertFalse(src.contains("ROLE_HOME"))
    }
}
