package com.dashieapp.Dashie.halite.kidboot

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The kid fast boot's pure decisions (plan §8): which boots postpone the deferred-init block, the gate that
 * runs it exactly once with the reason named, and the handover state Kotlin passes between the two WebViews.
 * Each leg names the mutation that turns it red.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidBootTest {

    /** A gate whose "main looper" is a list we drain by hand. */
    private class Harness(postpone: Boolean, cap: Long = 1500L) {
        val posted = mutableListOf<Runnable>()
        val delayed = mutableListOf<Pair<Runnable, Long>>()
        val marks = mutableListOf<String>()
        var runs = 0
        val gate = DeferredInitGate(
            postpone = postpone, capMs = cap,
            post = { posted += it },
            postDelayed = { r, ms -> delayed += r to ms },
            mark = { marks += it },
        )
        fun submit() = gate.submit { runs += 1 }
    }

    // 🔒 John, 2026-09-30: dev only, COMPILE-TIME. Run in EVERY variant (testStagingDebugUnitTest and
    // testProdDebugUnitTest): with every switch forced on in the prefs, only an allowing build turns anything on.
    // Mutation: drop `allowed &&` (or the postponement's `!allowed`) ⇒ red in the prod variant.
    @Test fun theBuildDecidesWhateverThePrefsSay() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences(KidBootPreferences.PREFS_NAME, android.content.Context.MODE_PRIVATE).edit()
            .putBoolean(KidBootPreferences.KEY_LAYER_ENABLED, true)
            .putString(KidBootPreferences.KEY_POSTPONE_SCOPE, KidBootPreferences.SCOPE_ALL)
            .putBoolean(KidBootPreferences.KEY_BUNDLE_ENABLED, true).commit()
        val p = KidBootPreferences(ctx)
        val allowed = com.dashieapp.Dashie.BuildConfig.KID_FAST_BOOT_ALLOWED
        assertEquals(allowed, p.layerEnabled)
        assertEquals(if (allowed) "all" else "off", p.postponeScope)
        assertEquals(allowed, p.bundleEnabled)
    }

    // Mutation: set KID_FAST_BOOT_ALLOWED true in prod (or false in staging) ⇒ red in that variant.
    @Test fun onlyTheDevFlavorsAllowIt() {
        val flavor = com.dashieapp.Dashie.BuildConfig.FLAVOR
        assertEquals("flavor $flavor", flavor in setOf("local", "staging"), com.dashieapp.Dashie.BuildConfig.KID_FAST_BOOT_ALLOWED)
    }

    // Dashie Kids (BW-STRUCTURE-dashie-kids-boot.md A1/A2). Mutation: KIDS_APP true on a family flavor ⇒ red there.
    @Test fun onlyTheKidsFlavorsAreDashieKids() {
        val flavor = com.dashieapp.Dashie.BuildConfig.FLAVOR
        assertEquals("flavor $flavor", flavor in setOf("dashieKidsStaging", "dashieKidsProd"), com.dashieapp.Dashie.BuildConfig.KIDS_APP)
    }

    // The two kid bundles never meet in one APK (KS-STRUCTURE-dashie-kids-a3-wiring.md §1): the fast layer's downloaded
    // set serves a second WebView over a dashboard Dashie Kids does not have. Mutation: allow the fast boot in a kids
    // flavor ⇒ red in that variant.
    @Test fun dashieKidsNeverHasTheFastLayer() {
        val b = com.dashieapp.Dashie.BuildConfig.KIDS_APP to com.dashieapp.Dashie.BuildConfig.KID_FAST_BOOT_ALLOWED
        assertFalse("KIDS_APP=${b.first} KID_FAST_BOOT_ALLOWED=${b.second}", b.first && b.second)
    }

    // A kid tablet BY BUILD: true from the start, answered, and a false (page or sign-out reset) refused.
    // Mutation: drop the refusal ⇒ red (the kid chrome and the lock would switch off in Dashie Kids).
    @Test fun inDashieKidsTheDeviceGateIsAKidTabletByBuild() {
        val g = com.dashieapp.Dashie.halite.widgets.KidTabletDeviceGate(kidsApp = true)
        assertTrue(g.isKidTablet); assertTrue(g.answered)
        g.set(false)
        assertTrue("false refused", g.isKidTablet)
        val family = com.dashieapp.Dashie.halite.widgets.KidTabletDeviceGate(kidsApp = false)
        assertFalse(family.isKidTablet); assertFalse(family.answered)
        family.set(true); family.set(false)
        assertFalse("a family build still follows the page", family.isKidTablet)
    }

    // Mutation: scope "kid_only" postpones on every device ⇒ red (a family dashboard would change).
    @Test fun postponeScope() {
        assertFalse(KidBootPreferences.shouldPostpone("off", true))
        assertFalse(KidBootPreferences.shouldPostpone("kid_only", false))
        assertTrue(KidBootPreferences.shouldPostpone("kid_only", true))
        assertTrue(KidBootPreferences.shouldPostpone("all", false))
        assertFalse(KidBootPreferences.shouldPostpone("junk", true))
    }

    // Mutation: not-postponed path runs synchronously or skips the post ⇒ red (the old ordering must hold).
    @Test fun notPostponedIsTheOldPostExactlyOnce() {
        val h = Harness(postpone = false)
        h.submit()
        assertEquals(0, h.runs)
        assertEquals(1, h.posted.size)
        assertTrue(h.delayed.isEmpty())
        h.gate.release(DeferredInitGate.RELEASE_PAGE_STARTED)
        assertEquals("release is a no-op when not postponing", 0, h.runs)
        h.posted.single().run()
        assertEquals(1, h.runs)
        assertEquals(listOf("deferred-block:run reason=not-postponed"), h.marks)
    }

    // Mutation: run on the first release AND the cap ⇒ red (the block would initialise twice).
    @Test fun postponedRunsOnceOnTheFirstReleaseAndNamesIt() {
        val h = Harness(postpone = true, cap = 10_000L)
        h.submit()
        assertEquals(0, h.runs)
        assertEquals(10_000L, h.delayed.single().second)
        h.gate.release(DeferredInitGate.RELEASE_PAGE_STARTED)
        assertEquals(1, h.runs)
        h.delayed.single().first.run()
        h.gate.release(DeferredInitGate.RELEASE_KID_PAINTED)
        assertEquals(1, h.runs)
        assertEquals(listOf("deferred-block:postponed cap=10000ms", "deferred-block:run reason=page-started"), h.marks)
    }

    // Mutation: drop the cap post ⇒ red (a boot whose release never comes would never build its sidebar).
    @Test fun theCapRunsItWhenNothingElseDoes() {
        val h = Harness(postpone = true)
        h.submit()
        h.delayed.single().first.run()
        assertEquals(1, h.runs)
        assertEquals("deferred-block:run reason=cap", h.marks.last())
    }

    @Test fun aReleaseBeforeSubmitDoesNotLoseTheBlock() {
        val h = Harness(postpone = true)
        h.gate.release(DeferredInitGate.RELEASE_PAGE_STARTED)
        h.submit()
        assertEquals(0, h.runs)
        h.delayed.single().first.run()
        assertEquals(1, h.runs)
    }

    @Test fun aSecondSubmitIsIgnored() {
        val h = Harness(postpone = true)
        h.submit()
        h.gate.submit { error("second block must not run") }
        h.gate.release("x")
        assertEquals(1, h.runs)
    }

    // Mutation: pass the raw evaluateJavascript result through ⇒ red (the dashboard would get a quoted string).
    @Test fun handoverStateIsUnwrappedAndValidated() {
        val raw = JSONObject.quote("""{"chosen":true,"view":"chores","held":[{"kind":"parents"}]}""")
        val out = JSONObject(KidFastLayer.parseState(raw)!!)
        assertTrue(out.getBoolean("chosen"))
        assertEquals("chores", out.getString("view"))
        assertEquals("parents", out.getJSONArray("held").getJSONObject(0).getString("kind"))
        assertNull(KidFastLayer.parseState("null"))
        assertNull(KidFastLayer.parseState(null))
        assertNull(KidFastLayer.parseState(JSONObject.quote("not json")))
        assertNull("a non-string result is refused", KidFastLayer.parseState("""{"chosen":true}"""))
    }

    @Test fun abandonedStateCarriesTheReason() {
        val s = JSONObject(KidFastLayer.abandonedState("paint-timeout 5000ms"))
        assertTrue(s.getBoolean("abandoned"))
        assertEquals("paint-timeout 5000ms", s.getString("reason"))
    }

    @Test fun originOfKeepsSchemeHostAndPortOnly() {
        assertEquals("https://dev.dashieapp.com", KidBootCoordinator.originOf("https://dev.dashieapp.com/login/?x=1"))
        assertEquals("http://localhost:3000", KidBootCoordinator.originOf("http://localhost:3000/"))
        assertNull(KidBootCoordinator.originOf(""))
        assertNull(KidBootCoordinator.originOf(null))
        assertNull(KidBootCoordinator.originOf("not a url"))
    }

    // Mutation: stamp markAt with "now" instead of the arrival time ⇒ red (a main-thread stall inflates every layer mark).
    @Test fun markAtStampsTheArrivalTimeNotTheLogTime() {
        com.dashieapp.Dashie.halite.diagnostics.BootPerf.start()
        val t0 = android.os.SystemClock.elapsedRealtime()
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(300))
        val arrived = android.os.SystemClock.elapsedRealtime()
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(900))
        val line = com.dashieapp.Dashie.halite.diagnostics.BootPerf.markAt("kid-layer:js-start", arrived)
        assertEquals("[+${arrived - t0}ms] (logged +900ms later) kid-layer:js-start", line)
    }

    // Mutation: make mainWebView() call itself (the vc290/291 bug) ⇒ red with a StackOverflowError, not a device crash.
    @Test fun theLayerCallbacksReachTheDashboardWebView() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val coordinator = KidBootCoordinator(activity, null)
        val dashboard = android.webkit.WebView(activity)
        val callbacks = coordinator.layerCallbacks()
        assertNull("before attachMain there is no dashboard WebView", callbacks.mainWebView())
        coordinator.attachMain({ dashboard }, null, null)
        assertTrue(callbacks.mainWebView() === dashboard)
        callbacks.onLayerPainted("menu:first")
        callbacks.onLayerAbandoned()
    }

    // Mutation: release on every paint under first_paint ⇒ red; release on the menu under chores ⇒ red.
    @Test fun whichPaintReleasesTheBlock() {
        assertTrue(KidBootPreferences.releasesOnPaint("first_paint", "menu:first"))
        assertTrue(KidBootPreferences.releasesOnPaint("first_paint", "picker:first"))
        assertFalse(KidBootPreferences.releasesOnPaint("first_paint", "chores"))
        assertFalse(KidBootPreferences.releasesOnPaint("chores", "menu:first"))
        assertTrue(KidBootPreferences.releasesOnPaint("chores", "chores"))
        assertTrue("chores can also be the first paint", KidBootPreferences.releasesOnPaint("chores", "chores:first"))
        assertFalse("an unknown setting falls back to chores, the default", KidBootPreferences.releasesOnPaint("junk", "menu:first"))
        assertTrue(KidBootPreferences.releasesOnPaint("junk", "chores"))
    }
}
