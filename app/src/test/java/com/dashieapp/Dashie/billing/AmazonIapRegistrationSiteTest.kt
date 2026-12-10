package com.dashieapp.Dashie.billing

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Pins WHERE the Amazon IAP listener is registered — the whole of the 2026-09-09 purchase-hang fix.
 *
 * ## The defect this exists for
 *
 * `PurchasingService.purchase()` does not start Amazon's `PurchaseActivity` inline. It resolves
 * the intent, logs `found intent`, and ENQUEUES the start on the SDK's FOREGROUND task pipeline,
 * which drains only while the SDK believes an Activity is resumed. The SDK learns that from an
 * `ActivityLifecycleCallbacks` it installs **at `registerListener()`**.
 *
 * We registered LAZILY — on the first SDK call, i.e. at press time, from a MainActivity that was
 * already resumed. No resume ever followed registration, `currentActivity` stayed null, and the
 * start was parked in a pending queue forever, silently:
 * ```
 * ForegroundTaskPipeline: … No UI visible to execute task: …a.h.a$1@…,
 *     placing into pending queue until task is visible
 * ```
 * Measured on the Live-App-Testing (real Appstore) capture, 1 ms after `found intent`.
 *
 * ## 🔴 Why this is a SOURCE test, said plainly rather than dressed up
 *
 * The registration site is a line in `MainActivity.onCreate`. Driving it would need the Activity,
 * the Appstore SDK on the test classpath (it is an `amazonImplementation` dependency, so it is
 * not there) and a real Appstore to answer — i.e. it would test the scaffolding. This is a
 * WEAKER instrument than a behavioural leg and it is chosen deliberately, following
 * `HaOnlyDisplayClearedTest` ③, which faced the same wall on the same file.
 *
 * **What it can still do is the thing that actually went wrong:** `AmazonIapSeam.start()` existed,
 * was correct, and had ZERO production call sites for eight days. A test that asserts the call
 * site EXISTS is exactly the guard that was missing — the same shape as `planDisplay()` having no
 * callers (s13 cont.7) and the `AccountPageEditionTest` carve-out that auto-merged clean (s14
 * cont.5). Three instances in a week of "correct code that nothing calls".
 *
 * The device leg — Amazon's purchase screen appearing with no Back press — belongs on hardware
 * and is tracked separately. This does not stand in for it.
 */
class AmazonIapRegistrationSiteTest {

    private val mainActivity: String by lazy {
        source("app/src/main/java/com/dashieapp/Dashie/MainActivity.kt")
    }

    /** Body of `onCreate`, from its signature to the first line that closes at method indent. */
    private fun onCreateBody(): String =
        mainActivity.substringAfter("override fun onCreate(savedInstanceState: Bundle?)")
            .substringBefore("\n    }")

    private fun onResumeBody(): String =
        if (!mainActivity.contains("override fun onResume()")) ""
        else mainActivity.substringAfter("override fun onResume()").substringBefore("\n    }")

    // 🔴 THE LEG THIS CLASS EXISTS FOR. Deleting the call — or never adding it, which is what
    // happened for eight days — reddens here.
    @Test
    fun `the IAP listener is registered from onCreate`() {
        assertTrue(
            "AmazonIapSeam.start() must be called from MainActivity.onCreate. Without it the SDK " +
                "never installs its ActivityLifecycleCallbacks before the resume that matters, " +
                "and every purchase is parked in the FOREGROUND pipeline forever.",
            onCreateBody().contains("AmazonIapSeam.start(")
        )
    }

    // ⚠️ onResume is the plausible-looking place and it is WRONG: Activity.onResume() itself
    // dispatches the resume, so registering after super.onResume() misses the very resume we
    // need and works only from the SECOND one — which looks fixed to anyone who backgrounds the
    // app once. That is a fix that passes a casual device check and ships broken.
    @Test
    fun `registration is NOT moved to or duplicated in onResume`() {
        assertFalse(
            "registering in onResume misses the first resume (super.onResume dispatches it) and " +
                "re-registering per-resume throws \"Resource already registered\"",
            onResumeBody().contains("AmazonIapSeam.start(")
        )
    }

    // ⚠️ stop() clears the SDK callbacks but never clears `started`, and nothing can un-install
    // the lifecycle callbacks. Pairing the new onCreate registration with a stop() in onDestroy
    // would leave a seam that believes it is started and is not — a silent regression of exactly
    // the defect being fixed.
    @Test
    fun `registration is not paired with a stop that would strand the started flag`() {
        assertFalse(
            "AmazonIapSeam.stop() must not be wired into MainActivity — it clears callbacks " +
                "without clearing `started`",
            mainActivity.contains("AmazonIapSeam.stop(")
        )
    }

    // The call has to be reachable on every flavor MainActivity compiles for. The stub provides
    // the same signature as a no-op, which is what makes a bare call site legal in `main`.
    @Test
    fun `both flavors of the seam expose the start used by the call site`() {
        for (rel in listOf(
            "app/src/amazonIapImpl/java/com/dashieapp/Dashie/billing/AmazonIapSeam.kt",
            "app/src/amazonIapStub/java/com/dashieapp/Dashie/billing/AmazonIapSeam.kt",
        )) {
            assertTrue(
                "$rel must expose start(activity, jwtProvider) or MainActivity will not compile " +
                    "on that flavor",
                source(rel).contains("fun start(activity: Activity, jwtProvider: () -> String)")
            )
        }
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
