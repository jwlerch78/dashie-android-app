package com.dashieapp.Dashie.halite.preferences

import android.webkit.WebView
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.settings.schema.SettingsCallbackRegistry
import com.dashieapp.Dashie.halite.settings.schema.wiring.SettingsCallbackWiring
import com.dashieapp.Dashie.webview.delegates.JsBridgeSystemDelegate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.File

/**
 * Row 182, 2026-09-06 — **`haOnlyDisplay` had no clearer at all**, so a device that signed in
 * from the HA view kept `showsDashboard = false` after it moved to the widgets dashboard.
 *
 * ## What was false, hand-tested by John rather than reasoned about
 *
 * Read off the Samsung staging slot (vc204, `run-as`): `layout_mode=widgets`,
 * `first_kiosk_to_widgets_auto_pin_done=true`, linked, active/core, `force_kiosk_mode=false`,
 * and **`ha_only_display=true`**. With the widgets dashboard on screen, the Control Center
 * dropped its entire Dashie Features section and the Display page hid Layout, Theme and
 * Animations — every one of them gated, correctly, on a flag that was lying.
 *
 * Two writers set it ([KioskSessionProvisioner][com.dashieapp.Dashie.halite.auth.KioskSessionProvisioner]
 * and `JsBridgeSystemDelegate.returnToKioskAfterSignIn`); a grep for a writer of `false`
 * returned **nothing**. The flag was sticky in one direction only.
 *
 * ## Why the auth site is in here, and why the two layout sites alone are not the fix
 *
 * The obvious repair is "clear it when the layout mode leaves kiosk", and that is necessary but
 * **would not have fixed John's device**. Its `first_kiosk_to_widgets_auto_pin_done=true` says
 * it went through `onDashieAuthComplete`, and the D.52 comment there already explains why: the
 * wizard's layout picker usually does not fire a layout change at all, because `widgets` is
 * already the default — so `setLayoutMode` early-returns and `SettingsCallbackWiring`'s
 * kiosk→widgets branch never runs. The auto-pin needed a site at the auth event for exactly
 * that reason. `haOnlyDisplay` had the identical hole and no site there.
 *
 * ## Three kinds of leg, deliberately
 *
 * ① the **transitions**, driven through the real call sites (a registry invoke and two bridge
 * calls) rather than by calling the clearer directly — a correct clearer nothing calls is this
 * codebase's recurring failure; ② the **negative controls**, because a clearer that fires on
 * entering kiosk, or on a household-provisioned kiosk's stray webapp auth, would be a worse bug
 * than the one it fixes; ③ one **source-level** leg for `MainActivity.maybeRestoreFromHaOnly`,
 * which cannot be driven here without standing up the Activity, and is honestly labelled as the
 * weaker instrument it is.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HaOnlyDisplayClearedTest {

    private lateinit var prefs: HalitePreferences
    private lateinit var account: AccountPreferences

    @Before fun setup() {
        ShadowLog.clear()
        ShadowLog.stream = null
        val ctx = RuntimeEnvironment.getApplication()
        prefs = HalitePreferences(ctx)
        account = prefs.account
        // The D2 shape, as measured on the Samsung: signed in, from the HA view.
        account.isLinked = true
        account.email = "charlielerch12@example.com"
        account.forceKioskMode = false
        account.kioskProvisionedSession = false
        account.haOnlyDisplay = true
        assertFalse(
            "precondition: the D2 shape must start with showsDashboard false — that is the " +
                "state Kiosk Real Login exists to express",
            account.showsDashboard
        )
    }

    private fun registry(): SettingsCallbackRegistry {
        val ctx = RuntimeEnvironment.getApplication()
        val registry = SettingsCallbackRegistry()
        SettingsCallbackWiring.registerCallbacks(
            registry,
            ctx,
            prefs,
            VoicePreferences(ctx),
            CameraPreferences(ctx),
            PowerPreferences(ctx),
            VideoFeedPreferences(ctx)
        )
        return registry
    }

    private fun delegate(): JsBridgeSystemDelegate {
        val ctx = RuntimeEnvironment.getApplication()
        // Named, not a trailing lambda: D-017 (B) added a trailing `settingsApplyInFlight`
        // parameter, and a trailing lambda binds to the LAST parameter, so `{ prefs }` silently
        // became the wrong argument. Naming it pins the intent against future parameter changes.
        return JsBridgeSystemDelegate(ctx, WebView(ctx), halitePrefs = { prefs })
    }

    // ── ① the transitions, through the real call sites ──────────────────────────

    @Test fun `native Settings moving the layout off kiosk shows the dashboard`() {
        prefs.display.layoutMode = "widgets"
        registry().invoke("notifyLayoutModeChanged")

        assertFalse("haOnlyDisplay must not survive the move to a dashboard layout",
            account.haOnlyDisplay)
        assertTrue("showsDashboard is the outcome the user sees — Control Center's Dashie " +
            "Features section and Display's Layout/Theme/Animations rows all hang off it",
            account.showsDashboard)
    }

    @Test fun `the wizard picker path clears it too`() {
        delegate().setLayoutMode("single_panel")

        assertFalse(account.haOnlyDisplay)
        assertTrue("both modes setLayoutMode accepts are dashboard modes — kiosk is rejected " +
            "before this point", account.showsDashboard)
    }

    @Test fun `the site John's device actually walked through — a full-dashboard sign-in`() {
        // No layout change at all: `widgets` is already the default, which is precisely why
        // the two layout-mode sites above would have left the Samsung broken.
        delegate().onDashieAuthComplete("charlielerch12@example.com")

        assertFalse(account.haOnlyDisplay)
        assertTrue("this is the row-182 repro: signed in from the HA view, then signed in for " +
            "the dashboard, with the layout mode never changing", account.showsDashboard)
    }

    // ── ② the negative controls ─────────────────────────────────────────────────

    @Test fun `entering kiosk does NOT clear it`() {
        prefs.display.layoutMode = "kiosk"
        registry().invoke("notifyLayoutModeChanged")

        assertTrue("a device moving INTO kiosk is displaying HA — the flag is telling the truth",
            account.haOnlyDisplay)
        assertFalse(account.showsDashboard)
    }

    @Test fun `a household-provisioned kiosk is not flipped by a webapp auth event`() {
        account.kioskProvisionedSession = true
        delegate().onDashieAuthComplete("household@example.com")

        assertTrue(
            "auth-initializer.js calls onDashieAuthComplete whenever the WEBAPP thinks it is " +
                "authenticated; that is not a layout event, and a provisioned kiosk's HA " +
                "display is not this login's to revoke",
            account.haOnlyDisplay
        )
        // Standing rule 2: the belt is a DROP, so assert the marker rather than trusting that
        // "nothing happened" would be visible to whoever debugs this on a device. A silent
        // decline and a decline that never ran look identical in a logcat.
        assertTrue(
            "the skip must announce itself with a grep-able DROP naming haOnlyDisplay",
            ShadowLog.getLogs().any {
                it.msg != null &&
                    it.msg.contains("DROP: not clearing haOnlyDisplay") &&
                    it.msg.contains("kiosk-PROVISIONED session")
            }
        )
    }

    @Test fun `and the ordinary case does NOT emit that DROP`() {
        // The other half of the pair: a marker that fires on every sign-in would be noise, and
        // the leg above could not tell the difference on its own.
        delegate().onDashieAuthComplete("charlielerch12@example.com")

        assertTrue(
            "no belt fired here, so nothing should claim one did",
            ShadowLog.getLogs().none {
                it.msg != null && it.msg.contains("DROP: not clearing haOnlyDisplay")
            }
        )
    }

    @Test fun `clearing is idempotent and quiet when there is nothing to clear`() {
        account.haOnlyDisplay = false
        assertFalse("no transition happened, so the caller must not be told one did",
            account.clearHaOnlyDisplay("test"))
        assertTrue("and a real transition reports itself",
            AccountPreferences(RuntimeEnvironment.getApplication())
                .also { it.haOnlyDisplay = true }
                .clearHaOnlyDisplay("test"))
    }

    // ── ③ the one site that cannot be driven from here ──────────────────────────

    @Test fun `the subscribe-back restore clears it too`() {
        // maybeRestoreFromHaOnly lives on MainActivity and needs the Activity, its prefs field
        // and a subscription seam; standing that up would test the scaffolding. This asserts
        // the property that was false — that the restore path touches the flag at all. It is a
        // weaker instrument than the legs above and is labelled so rather than dressed up.
        val src = source("app/src/main/java/com/dashieapp/Dashie/MainActivity.kt")
        val body = src.substringAfter("private fun maybeRestoreFromHaOnly()")
            .substringBefore("\n    }")
        assertTrue(
            "the restore clears forceKioskMode, sets layoutMode=widgets and toasts \"Loading " +
                "your dashboard…\" — showsDashboard must be able to agree with that promise",
            body.contains("clearHaOnlyDisplay(")
        )
    }

    private fun source(rel: String): String {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(4) {
            val f = File(dir, rel)
            if (f.isFile) return f.readText()
            dir = dir.parentFile ?: return@repeat
        }
        fail("could not locate $rel from ${System.getProperty("user.dir")}")
        return ""
    }
}
