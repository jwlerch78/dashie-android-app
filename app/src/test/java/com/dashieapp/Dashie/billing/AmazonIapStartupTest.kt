package com.dashieapp.Dashie.billing

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The crash this closes, observed on a Fire TV on 2026-09-04 (Thread N, U7a):
 *
 *   java.lang.IllegalStateException: You must register a PurchasingListener before
 *   invoking this operation
 *       at com.amazon.device.iap.PurchasingService.getProductData
 *       at ...SubscribeUi.showPurchaseSubscriptionFlow      ← R8 inlined AmazonIapSeam:69
 *       at ...onReceive                                     ← ACTION_DASHIE_TRIAL_EXPIRED_SUBSCRIBE
 *   FATAL EXCEPTION: main → the app process died → the Fire TV dropped to the app grid.
 *
 * `AmazonIapSeam.start()` registers the listener, asks Amazon who is signed in, and
 * re-delivers unfulfilled receipts. **Nothing in the tree ever called it.** So the first
 * SDK call from the purchase dialog threw, and pressing the one button we offer a
 * trial-expired Amazon customer killed the app.
 *
 * ## Why this is a SOURCE test and not a behavioural one
 *
 * The failure is "an SDK call happened before registration". The SDK is an
 * `amazonImplementation` dependency that throws from a static, so there is nothing to
 * inject and no seam to fake without rewriting the seam around the test. What IS checkable,
 * cheaply and exactly, is the invariant the crash violated: **every seam function that
 * touches `PurchasingService` must first ensure the listener is registered.** That is a
 * property of the source, it is the property that was false, and it fails loudly the moment
 * someone adds a fifth SDK entry point and forgets — which is precisely how this one arrived.
 *
 * 📌 The lesson worth keeping beside it: my artifact gate already asserted the SDK was in the
 * dex AND that `ResponseReceiver` was declared in the manifest, and both were TRUE while the
 * app could not take a payment. **Present-and-declared is not registered-and-running.**
 */
class AmazonIapStartupTest {

    /**
     * The reader lives in [KotlinSourceProbe] since 2026-09-07, when the row-207 legs needed
     * the same "body of this function, comments stripped" and a second copy would have been a
     * hand-mirror (standing rule 1). The scar that made comment-stripping non-negotiable is
     * recorded there: without it, a function's body runs to the next `fun` head and swallows
     * the KDoc of the function AFTER it, so this test once reported `isSupported()` — a
     * one-line `= true` — as calling the SDK. A test that invents offenders gets its real
     * ones ignored.
     */
    private val seamSrc: String get() =
        KotlinSourceProbe.read("src/amazonIapImpl/java/com/dashieapp/Dashie/billing/AmazonIapSeam.kt")

    private fun functions(raw: String) = KotlinSourceProbe.functions(raw)

    @Test
    fun `every SDK-touching seam function ensures the listener is registered first`() {
        val src = seamSrc
        // `start` IS the registrar; `ensureStarted` is the guard itself.
        // `start`/`startInternal` ARE the registrar — requiring them to call the guard would
        // be circular. `ensureStarted` is the guard itself.
        val exempt = setOf("start", "startInternal", "ensureStarted")
        val offenders = mutableListOf<String>()

        for ((name, body) in functions(src)) {
            if (name in exempt) continue
            val sdkAt = body.indexOf("PurchasingService.")
            if (sdkAt < 0) continue
            val guardAt = body.indexOf("ensureStarted(")
            if (guardAt < 0) {
                offenders += "$name() calls PurchasingService with NO ensureStarted() at all"
            } else if (guardAt > sdkAt) {
                offenders += "$name() calls PurchasingService BEFORE ensureStarted()"
            }
        }

        assertTrue(
            "An SDK call can run before the PurchasingListener is registered — that is the " +
                "2026-09-04 crash. Offenders:\n  " + offenders.joinToString("\n  "),
            offenders.isEmpty(),
        )
    }

    /**
     * The narrower half, pinned separately because it is the exact line that threw.
     * `loadProducts` is what the purchase dialog calls the instant it opens, so it is the
     * first SDK call any real user reaches.
     */
    @Test
    fun `loadProducts - the call that actually crashed - is guarded`() {
        val body = KotlinSourceProbe.body(seamSrc, "loadProducts")
        assertTrue(
            "loadProducts() reaches PurchasingService.getProductData without ensureStarted(); " +
                "this is the exact call that threw IllegalStateException on the Fire TV.",
            body.indexOf("ensureStarted(") in 0 until body.indexOf("PurchasingService."),
        )
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // THE SECOND CRASH — Fire TV `.41`, vc201, 2026-09-04 22:23:52, U7a re-walk.
    //
    // The fix above WORKED and moved the failure one layer deeper:
    //
    //   vc199:  IllegalStateException "must register a PurchasingListener first"
    //             at PurchasingService.getProductData
    //   vc201:  NullPointerException "throw with null exception"
    //             at com.amazon.android.framework.h.h.e      ← THROW SITE, inside the SDK
    //             at ...PurchasingService.registerListener
    //             at ...SubscribeUi.showPurchaseSubscriptionFlow(SourceFile:57)
    //
    // 🔴 READ THE STACK CAREFULLY — it was misread once already. The NPE originates FOUR
    // frames inside Amazon's obfuscated framework; `showPurchaseSubscriptionFlow` is the
    // CALLER (R8 inlined `ensureStarted` into it), not the throw site. "throw with null
    // exception" is ART's wording for `throw null` — an SDK assertion throwing a null
    // Throwable. There is no nullable of OURS on that path, and auditing our nullables
    // would have been a green test proving nothing.
    //
    // Why the SDK refuses here: `.41` is a SIDELOADED build with no App Tester
    // (`com.amazon.venezia` present; `com.amazon.sdktestclient` and
    // /sdcard/amazon.sdktester.json both absent), so registerListener has nothing to bind
    // to. That is an ENVIRONMENT we do not control — Amazon's own reviewer runs on a device
    // we do not control either — so the app must survive it with a message, not die.
    //
    // ⚠️ These are SOURCE tests for the same reason the two above are, and the reason is
    // sharper here: the throw happens inside an `amazonImplementation` dependency that is
    // not on the unit-test classpath at all. A JVM test "reproducing this stack" cannot be
    // written honestly. What IS exactly checkable is the invariant that was false.
    // ─────────────────────────────────────────────────────────────────────────────

    @Test
    fun `every SDK call in the registrar is inside a try-catch`() {
        val body = KotlinSourceProbe.body(seamSrc, "startInternal")

        val firstSdk = body.indexOf("PurchasingService.")
        assertTrue("startInternal() no longer calls the SDK — update this test", firstSdk >= 0)

        val tryAt = body.indexOf("try")
        val catchAt = body.indexOf("catch")
        assertTrue(
            "startInternal() calls PurchasingService OUTSIDE a try/catch. The Amazon SDK threw " +
                "a null Throwable from inside registerListener on a sideloaded Fire TV and killed " +
                "the app. An SDK that refuses must produce a loud DROP and a Retryable result — " +
                "never an uncaught throw on the main thread from a broadcast receiver.",
            tryAt in 0 until firstSdk && catchAt > firstSdk,
        )
    }

    @Test
    fun `started is set only AFTER the SDK accepts registration`() {
        val body = KotlinSourceProbe.body(seamSrc, "startInternal")

        val flagAt = Regex("""started\s*=\s*true""").find(body)?.range?.first ?: -1
        val registerAt = body.indexOf("PurchasingService.registerListener")
        assertTrue("startInternal() no longer sets started/registers — update this test",
            flagAt >= 0 && registerAt >= 0)

        assertTrue(
            "startInternal() sets `started = true` BEFORE registerListener returns. When the SDK " +
                "throws, the flag is left true, so the NEXT press sees started==true, skips " +
                "registration entirely and goes straight to getProductData — landing back on " +
                "vc199's crash. The retry fails DIFFERENTLY from the first press, which is how " +
                "this stays confusing. Set the flag only once the SDK has accepted.",
            flagAt > registerAt,
        )
    }
}
