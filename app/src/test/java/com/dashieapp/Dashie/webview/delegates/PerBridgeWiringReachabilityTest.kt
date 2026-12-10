package com.dashieapp.Dashie.webview.delegates

import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * The frozen-counts CLASS invariant, as an assertion instead of a habit.
 *
 * Four sites have now had the same defect: a callback assigned on a **per-bridge** object by code
 * that runs **once**, so the nightly WebView recreation silently retargets it at a dead delegate
 * and the surface keeps its last value all day. Sites 1-3 (Control Center counts + the calendar
 * reauth listener) were found by a field report of confidently wrong numbers; site 4 (the music
 * profile family list) was found by sweeping for the shape. Nothing has ever *checked* it.
 *
 * The rule the four share: **a per-bridge assignment must be reachable from a function that runs
 * on every bridge** — `MainActivity.applyJsBridgeCallbacks()` for activity-owned wiring, or
 * `HaliteComponentWiring.wireAll()` for registry-owned wiring. Both re-run from
 * `MainWebViewRecreation`. Anything reached only from `initializeX()` runs once and is the defect.
 *
 * This pins the site-4 call site. It is a narrow guard, not the general sweep — a general one
 * needs to know which objects are per-bridge, which is not decidable from a grep. What it does
 * buy is that the specific fix cannot be quietly reverted to the one-shot call site it came from.
 *
 * ⚠️ **Rule 10 — this instrument reports BLIND rather than green when it cannot read its
 * anchors.** A source-scanning check that silently matches nothing looks exactly like a pass, and
 * that failure mode has shipped in this repo more than once (`lint:kid-allowlist` exit 2, the
 * versionCode sweep that read a comment). Both anchor files are asserted readable and non-trivial
 * before any conclusion is drawn.
 */
class PerBridgeWiringReachabilityTest {

    private fun sourceFile(relative: String): File {
        // Gradle runs unit tests with the module dir as CWD, but do not rely on it.
        val candidates = listOf("", "app/", "../app/", "../")
        for (prefix in candidates) {
            val f = File("$prefix$relative")
            if (f.isFile) return f
        }
        fail(
            "BLIND: cannot locate $relative from ${File("").absolutePath}. " +
                "Nothing was compared — this is NOT a pass."
        )
        error("unreachable")
    }

    @Test
    fun theMusicProfileFamilyWiringIsReachedFromWireAll() {
        val wiring = sourceFile("src/main/java/com/dashieapp/Dashie/halite/HaliteComponentWiring.kt")
            .readText()
        val init = sourceFile("src/main/java/com/dashieapp/Dashie/halite/registry/MediaComponentInit.kt")
            .readText()

        // Blind-guards: prove we are reading the files we think we are, before concluding.
        assertTrue(
            "BLIND: HaliteComponentWiring.kt does not contain wireAll — the anchor moved",
            wiring.contains("fun wireAll(")
        )
        assertTrue(
            "BLIND: MediaComponentInit.kt does not declare loadFamilyMembersForMusicProfile — " +
                "the anchor moved",
            init.contains("fun HaliteComponentRegistry.loadFamilyMembersForMusicProfile()")
        )

        val wireAllBody = wiring.substringAfter("fun wireAll(").substringBefore("\n    }")
        assertTrue(
            "Frozen-counts site 4 has regressed: loadFamilyMembersForMusicProfile() is no longer " +
                "reached from wireAll(), so it will not be re-applied when the nightly WebView " +
                "recreation builds a new bridge — the music profile family list will freeze " +
                "silently, which is exactly the defect need 120 fixed.",
            wireAllBody.contains("loadFamilyMembersForMusicProfile()")
        )
    }

    /**
     * Pins the production wiring to the SHAPE the fan-out tests simulate.
     *
     * `FamilyMembersFanoutTest` exercises the delegate through a helper that mirrors
     * `loadFamilyMembersForMusicProfile()`; it cannot call the real thing, which needs an
     * Activity, a WebView and prefs. That gap is where a simulation quietly stops describing
     * production — so the two facts the simulation depends on are asserted against the source
     * directly: the music consumer uses the persistent slot, and it does NOT touch the
     * Settings-owned one. Reintroducing the chain reds this even though every behavioural
     * test would still pass.
     */
    @Test
    fun theMusicConsumerUsesThePersistentSlotAndDoesNotChain() {
        val init = sourceFile("src/main/java/com/dashieapp/Dashie/halite/registry/MediaComponentInit.kt")
            .readText()
        val fn = init.substringAfter("fun HaliteComponentRegistry.loadFamilyMembersForMusicProfile()")
            .substringBefore("\n}")
        assertTrue(
            "BLIND: loadFamilyMembersForMusicProfile's body did not parse — the anchor moved",
            fn.contains("musicProfileManager")
        )
        assertTrue(
            "the music profile must be wired through the persistent onFamilyMembersUpdated slot",
            fn.contains("onFamilyMembersUpdated =")
        )
        // ⚠️ NOT a bare search for "onFamilyMembersLoaded": the body legitimately contains
        // `window.DashieNative.onFamilyMembersLoaded(...)` inside the JS it evaluates — that is
        // the @JavascriptInterface ENTRY POINT that delivers the data, not the Kotlin slot. The
        // first draft of this assertion failed on exactly that, which is the difference between
        // a predicate that names the defect and one that merely matches its name.
        assertTrue(
            "loadFamilyMembersForMusicProfile assigns the Kotlin onFamilyMembersLoaded slot — " +
                "the CHAIN is back. That slot is re-assigned by FamilySettings on every Family " +
                "page open, so the music profile list will silently stop updating the first time " +
                "a user opens Settings → Family. Use the persistent slot; see need 120.",
            !fn.contains("delegate.onFamilyMembersLoaded") &&
                !fn.contains("existingCallback")
        )
    }

    @Test
    fun theOneShotInitializerDoesNotAlsoCallIt() {
        val init = sourceFile("src/main/java/com/dashieapp/Dashie/halite/registry/MediaComponentInit.kt")
            .readText()

        val initializer = init.substringAfter("fun HaliteComponentRegistry.initializeMusicPlayer()")
            .substringBefore("\n}")
        assertTrue(
            "BLIND: initializeMusicPlayer's body did not parse — the anchor moved",
            initializer.contains("musicPlayerManager =")
        )
        assertTrue(
            "initializeMusicPlayer() calls loadFamilyMembersForMusicProfile() again. Harmless for " +
                "correctness (the wiring is an idempotent assignment) but it re-triggers the JS " +
                "family load on every boot for no benefit, and it is the one-shot call site the " +
                "defect came from — keep the single call site in wireAll().",
            !initializer.contains("loadFamilyMembersForMusicProfile()")
        )
    }
}
