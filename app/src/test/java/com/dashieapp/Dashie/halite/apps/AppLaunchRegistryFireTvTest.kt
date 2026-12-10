package com.dashieapp.Dashie.halite.apps

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Row 168 — "open Netflix" on a Fire TV.
 *
 * ## The defect, measured on the Guest Office Fire TV (.41) before this test existed
 * The curated registry maps `netflix` → `com.netflix.mediaclient`, the PHONE / Google-TV package.
 * Fire TV ships **`com.netflix.ninja`** instead — installed, launchable
 * (`resolve-activity` → `com.netflix.ninja/.MainActivity`), and its APK's `application-label` is
 * literally **`Netflix`** (read with `aapt2 dump badging`, not assumed). Same story for YouTube:
 * curated `com.google.android.youtube` absent, `com.amazon.firetv.youtube` present.
 *
 * So the dynamic label matcher would have found the right app every time — and the curated list
 * was the only thing stopping it. Saying "open Netflix" answered **"Netflix isn't installed"** on a
 * device with Netflix on screen. John was about to advertise that phrase.
 *
 * ## Why the fix had to be in TWO places
 * The curated hit short-circuited at both levels: `AppLaunchRegistry.resolve()` returned on
 * `matchKnownApp` before its own dynamic branch, and `AppLaunchController.openApp` never called
 * `resolve()` at all when the classifier had supplied a curated package. **Fixing either alone
 * leaves the bug**, which is why the controller's branch is asserted here too.
 *
 * **Rule 9 — shown RED by restoring the shipped behaviour (recorded in A-status s184):** making
 * `resolve()` return unconditionally on the curated match reds `aCuratedAppFallsBackToThe
 * PlatformVariant`, which is the .41 case exactly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppLaunchRegistryFireTvTest {

    private val context = RuntimeEnvironment.getApplication()

    /** Register a launchable app with a display label, the way a real device reports one. */
    private fun installLaunchable(pkg: String, label: String, leanback: Boolean = true) {
        val spm = shadowOf(context.packageManager)
        spm.installPackage(PackageInfo().apply {
            packageName = pkg
            applicationInfo = ApplicationInfo().apply {
                packageName = pkg
                nonLocalizedLabel = label
                flags = ApplicationInfo.FLAG_INSTALLED
            }
        })
        val component = ComponentName(pkg, "$pkg.MainActivity")
        spm.addActivityIfNotPresent(component)
        spm.addOrUpdateActivity(ActivityInfo().apply {
            packageName = pkg
            name = "$pkg.MainActivity"
            nonLocalizedLabel = label
            applicationInfo = ApplicationInfo().apply {
                packageName = pkg
                nonLocalizedLabel = label
            }
        })
        // ⚠️ Always register CATEGORY_LAUNCHER as well as the leanback category. `isInstalled()`
        // goes through `getLaunchIntentForPackage`, which resolves on CATEGORY_INFO/LAUNCHER —
        // a leanback-only registration leaves it null, so the curated FAST PATH never fires and
        // a test meaning to pin it silently exercises the fallback instead. Found by the rule-9
        // mutation below: `aCuratedAppThatIsInstalledStillWinsDirectly` was green for the wrong
        // reason until this line registered both.
        val filter = android.content.IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            if (leanback) addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        }
        spm.addIntentFilterForActivity(component, filter)
    }

    // ── the .41 case ─────────────────────────────────────────────────
    @Test
    fun aCuratedAppFallsBackToThePlatformVariant() {
        // Fire TV shape: the curated package is ABSENT, the platform variant is present.
        installLaunchable("com.netflix.ninja", "Netflix")

        val resolved = AppLaunchRegistry.resolve(context, "netflix")

        assertNotNull(
            "'netflix' must still resolve when the curated package is absent — the platform " +
                "variant is installed and labelled Netflix. Returning null (or installed=false) " +
                "is the row-168 defect: 'Netflix isn't installed' on a device showing Netflix.",
            resolved
        )
        assertEquals("com.netflix.ninja", resolved!!.packageName)
        assertTrue("the fallback must report it as installed", resolved.installed)
    }

    // ── the fast path must not regress ───────────────────────────────
    @Test
    fun aCuratedAppThatIsInstalledStillWinsDirectly() {
        installLaunchable("com.netflix.mediaclient", "Netflix")

        val resolved = AppLaunchRegistry.resolve(context, "netflix")

        assertEquals(
            "when the curated package IS installed it must win immediately — that is the " +
                "unambiguous path, and it is what keeps 'youtube tv' from resolving to 'youtube'",
            "com.netflix.mediaclient", resolved?.packageName
        )
        assertTrue(resolved!!.installed)
    }

    // ── absence must still be reportable ─────────────────────────────
    @Test
    fun aCuratedAppWithNoVariantAtAllStillResolvesToNothing() {
        // Nothing Netflix-shaped installed: the honest answer is still "no".
        val resolved = AppLaunchRegistry.resolve(context, "netflix")
        assertNull(
            "with neither the curated package nor any same-labelled app installed, resolve() must " +
                "return null so the caller can say it isn't installed. The fix must not turn a " +
                "genuine absence into a false positive.",
            resolved
        )
    }

    @Test
    fun anUnknownNameResolvesToNothing() {
        installLaunchable("com.netflix.ninja", "Netflix")
        assertNull(AppLaunchRegistry.resolve(context, "some app nobody has"), )
    }

    // ── the controller's half of the short-circuit ───────────────────
    /**
     * Pins the SECOND short-circuit at the source. `AppLaunchController.openApp` needs an Activity
     * and a live toast/launch path, so this asserts the shape of the branch rather than driving
     * it: a curated package must be trusted only when `isInstalled`, otherwise the code must fall
     * through to `resolve()`. Fixing `resolve()` alone leaves the bug, because the controller
     * never reaches it.
     */
    @Test
    fun theControllerDoesNotTrustACuratedPackageWithoutCheckingItIsInstalled() {
        val src = sequenceOf(
            "src/main/java/com/dashieapp/Dashie/halite/apps/AppLaunchController.kt",
            "app/src/main/java/com/dashieapp/Dashie/halite/apps/AppLaunchController.kt",
            "../app/src/main/java/com/dashieapp/Dashie/halite/apps/AppLaunchController.kt",
        ).map { java.io.File(it) }.firstOrNull { it.isFile }?.readText()
            ?: throw AssertionError("BLIND: cannot locate AppLaunchController.kt — nothing was checked, which is NOT a pass")

        assertTrue(
            "BLIND: openApp's known-package branch did not parse — the anchor moved",
            src.contains("knownPackage.isNotEmpty()")
        )
        assertTrue(
            "AppLaunchController trusts a curated package without checking it is installed. That " +
                "is the second half of row 168: resolve() never runs, so the label fallback " +
                "cannot save a Fire TV. The branch must be " +
                "`knownPackage.isNotEmpty() && AppLaunchRegistry.isInstalled(...)`.",
            src.contains("knownPackage.isNotEmpty() && AppLaunchRegistry.isInstalled(")
        )
    }
}
