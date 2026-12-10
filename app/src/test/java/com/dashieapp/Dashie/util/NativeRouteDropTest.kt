package com.dashieapp.Dashie.util

import android.app.Activity
import android.content.Intent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import com.dashieapp.Dashie.MainControlCenterFactory
import com.dashieapp.Dashie.controlcenter.ControlCenterOverlay
import com.dashieapp.Dashie.controlcenter.ControlCenterStateProvider
import com.dashieapp.Dashie.sidebar.callbacks.SidebarLockCallbacks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.File

/**
 * Row 183, 2026-09-06 — **the route to Settings had several guards in a row and every one was
 * silent.**
 *
 * N observed Settings unreachable on an HA-only device with HA down. X traced both branches
 * (`9b26cec59`) and **could not make the code do it** — the mechanism that looked responsible
 * (`OVERLAY_FULL_ONLY` + `WebViewRetryManager`) does not apply, because the kiosk shell loads from
 * APK assets, `onKioskShellReady` disables retries, and iframe navigations never reach the gate.
 *
 * So the observation stands unexplained, and *that* is the defect this file addresses: a tap that
 * produces no log and no screen is indistinguishable from a tap that never happened. Nobody can
 * say which guard declined — or whether any did.
 *
 * ## What is asserted, and what is deliberately NOT
 *
 * These are **markers, not guards**. Every leg checks that a site still declines *exactly as
 * before* **and** now says so. A leg that only checked the log would pass if someone turned a
 * marker into a repair, which would be a worse bug than the silence: the log would then describe
 * a path the user never took.
 *
 * Each leg drives the **real** call site — the production factory, the production overlay's
 * `initialize()`, the production callbacks object — rather than asserting on source text. The one
 * exception is labelled as the weaker instrument it is.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NativeRouteDropTest {

    private lateinit var activity: Activity

    /** Every line drop() wrote, exactly once each. NOT logcat: PersistentLog writes each line there 1× or 2× depending
     *  on whether anything initialized it (see NativeRouteDrop.sink), so a logcat count depends on test order. */
    private val recorded = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val realSink = NativeRouteDrop.sink

    @Before fun setup() {
        ShadowLog.clear()
        ShadowLog.stream = null
        recorded.clear()
        NativeRouteDrop.sink = { recorded += it }
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    }

    @org.junit.After fun restoreSink() { NativeRouteDrop.sink = realSink }

    private fun marks(): List<String> = recorded.filter { it.contains(NativeRouteDrop.MARKER) }

    // O 10-17: drops must outlive the Fire's rotating logcat, so the REAL sink goes through PersistentLog.
    // 🔴 This leg must NOT call PersistentLog.init: init is process-wide and changes how many logcat copies every LATER
    // test in the sandbox sees (AccountSwitchGuardTest counts its lines there; it went 1 -> 3 when an earlier version of
    // this leg initialized it). So it accepts either proof that the line went THROUGH PersistentLog: its uninitialized
    // fallback line, or the line in dashie_events.log when something else already initialized it.
    // Mutation: make the sink `{ android.util.Log.w("NativeRouteDrop", it) }` => neither appears => red.
    @Test fun `a drop goes through PersistentLog, the durable record`() {
        NativeRouteDrop.sink = realSink
        val site = "ks-durable-probe-${System.nanoTime()}"
        NativeRouteDrop.drop(site = site, lost = "nothing", effect = "a test line")
        val line = "${NativeRouteDrop.MARKER} $site"
        fun viaFallback() = ShadowLog.getLogsForTag("PersistentLog").any {
            it.msg.startsWith("PersistentLog not initialized") && it.msg.contains(line)
        }
        fun viaFile() = com.dashieapp.Dashie.halite.diagnostics.PersistentLog.exportLogs().contains(line)
        val deadline = System.currentTimeMillis() + 5_000
        var ok = viaFallback() || viaFile()
        while (!ok && System.currentTimeMillis() < deadline) { Thread.sleep(20); ok = viaFallback() || viaFile() }
        assertTrue("the drop line went through PersistentLog", ok)
    }

    private fun markNaming(site: String): String? = marks().firstOrNull { it.contains(site) }

    /** The launcher is a required non-null parameter and is never touched on the declining path. */
    private fun noopLauncher(): ActivityResultLauncher<Intent> =
        object : ActivityResultLauncher<Intent>() {
            override fun launch(input: Intent?, options: androidx.core.app.ActivityOptionsCompat?) {}
            override fun unregister() {}
            override fun getContract(): ActivityResultContract<Intent, *> =
                androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
        }

    // ── ① the factory: the first guard on the route ─────────────────────────────

    @Test fun `the factory declining names itself`() {
        val result = MainControlCenterFactory.create(
            activity = activity,
            halitePrefsProvider = { null },          // the decision under test
            haliteRegistryProvider = { null },
            haliteScreenControllerProvider = { null },
            dashieServiceManagerProvider = { null },
            dialogHostProvider = { null },
            webViewProvider = { null },
            jsBridgeProvider = { null },
            settingsActivityLauncher = noopLauncher()
        )

        assertNull("behaviour is unchanged — it still declines", result)
        val m = markNaming("MainControlCenterFactory.create")
        assertTrue("the decline must name the site, the lost value and the effect — " +
            "'halitePrefs is null' is what a debugger needs and what nobody could see",
            m != null && m.contains("halitePrefs is null") && m.contains("NOT built"))
    }

    // ── ② the overlay: the guard that leaves a LIVE but unbound object ──────────

    @Test fun `an overlay with no view tree names itself`() {
        // A bare Activity has no ccOverlayRoot, which is exactly the shape of the guard.
        val overlay = ControlCenterOverlay(
            activity = activity,
            stateProvider = ControlCenterStateProvider(
                context = activity,
                prefsProvider = { null },
                rtspRunningProvider = { false },
                wakeWordModelManagerProvider = { null },
                apiBindFailedProvider = { Pair(false, 2323) }
            ),
            onNavigateToSettings = {},
            onOpenNativeDialog = {},
            onResetScreenTimers = {},
            onDismiss = {}
        )

        overlay.initialize()

        val m = markNaming("ControlCenterOverlay.initialize")
        assertTrue("this is the nastiest of the set — the object survives and looks healthy, so " +
            "the marker is the only way to tell an unbound overlay from a working one",
            m != null && m.contains("ccOverlayRoot") && m.contains("show() will do nothing"))
    }

    // ── ③ the lock callbacks: three intents, three distinguishable lines ────────

    @Test fun `every lock entry names its own intent, not a shared one`() {
        val cb = SidebarLockCallbacks(halitePrefsProvider = { null }, dialogHostProvider = { null })

        cb.showLockDialog()
        cb.showUnlockDialog()
        cb.showPinRecoveryDialog()

        assertEquals("three taps, three lines", 3, marks().size)
        // showLock and showUnlock call the SAME host method, so a lazy implementation would emit
        // one indistinguishable line for both — and on a locked kiosk the unlock path is the
        // recovery path. They must be told apart.
        assertTrue(markNaming("showLockDialog")?.contains("cannot LOCK") == true)
        assertTrue(markNaming("showUnlockDialog")?.contains("cannot UNLOCK") == true)
        assertTrue(markNaming("showPinRecoveryDialog")?.contains("forgotten PIN") == true)
    }

    @Test fun `a lock entry WITH a dialog host stays quiet`() {
        // The negative control for ③, and the one that stops the marker becoming noise: a working
        // device must not log a route drop on every lock tap.
        //
        // A REAL host, not a fake: NativeDialogHost is a concrete class and there is no mocking
        // framework on this classpath. What is under test is only the `?:` branch — whether the
        // provider returned null — so the dialog's own behaviour is deliberately out of scope and
        // any throw from actually showing one is swallowed. Asserting the marker's ABSENCE is the
        // whole property; asserting the dialog appeared would be testing Robolectric.
        val host = com.dashieapp.Dashie.halite.NativeDialogHost(
            activity = activity,
            halitePrefs = com.dashieapp.Dashie.halite.HalitePreferences(activity),
            webViewProvider = { android.webkit.WebView(activity) },
            screenDimmerProvider = { null }
        )

        runCatching { SidebarLockCallbacks({ null }, { host }).showLockDialog() }

        assertTrue("a working route must be silent — a marker that fires on every lock tap is " +
            "noise, and noise is what makes the real one unreadable", marks().isEmpty())
    }

    // ── ④ the two Control Center routes must stay DISTINGUISHABLE ───────────────

    @Test fun `the sidebar and jsBridge routes do not produce the same line`() {
        NativeRouteDrop.controlCenterShowOrDrop("sidebar", null)
        NativeRouteDrop.controlCenterShowOrDrop("jsBridge", null)

        assertEquals(2, marks().size)
        // ⚠️ Asserted on the SITE field specifically, not merely "the two lines differ somewhere".
        // Measured, not assumed: dropping `route` from the site string left both lines still
        // distinguishable via their `effect` text, so the weaker assertion stayed GREEN while the
        // field a debugger actually greps had gone identical. The site is the addressable part.
        val sites = marks().map { it.substringAfter(NativeRouteDrop.MARKER).substringBefore(" — ").trim() }
        assertTrue("'which route did the user take' is the question the marker exists to answer, " +
            "and the SITE is where that answer has to live — found $sites",
            sites.any { it.contains("sidebar") } && sites.any { it.contains("jsBridge") })
        assertEquals("two routes, two distinct sites", 2, sites.toSet().size)
    }

    @Test fun `a present overlay is shown and nothing is logged`() {
        var shown = 0
        NativeRouteDrop.controlCenterShowOrDrop("sidebar") { shown++ }

        assertEquals("behaviour unchanged on the working path", 1, shown)
        assertTrue("a marker that fires when the route WORKS is noise", marks().isEmpty())
    }

    // ── ⑤ the site that cannot be driven from here ──────────────────────────────

    @Test fun `both MainActivity routes are wired to the shared writer`() {
        // Driving these needs a fully-built MainActivity, and standing one up would test the
        // scaffolding. This asserts the property that was false — that both `?.show()` call sites
        // consult the shared writer at all. It is a weaker instrument than the legs above and is
        // labelled so rather than dressed up. A correct writer nothing calls is this codebase's
        // recurring failure.
        val src = source("app/src/main/java/com/dashieapp/Dashie/MainActivity.kt")
        assertEquals("both Control Center routes must go through ccShowOrDrop — covering one of " +
            "two identical routes only halves the ambiguity row 183 is stuck in",
            2, Regex("""ccShowOrDrop\("""").findAll(src).count())
        assertTrue("and no bare `?.show()` may remain on either route",
            !src.contains("controlCenterShow = { controlCenterOverlay?.show() }"))
    }

    private fun source(rel: String): String {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(4) {
            val f = File(dir, rel)
            if (f.isFile) return f.readText()
            dir = dir.parentFile ?: return@repeat
        }
        throw AssertionError("could not locate $rel from ${System.getProperty("user.dir")}")
    }
}
