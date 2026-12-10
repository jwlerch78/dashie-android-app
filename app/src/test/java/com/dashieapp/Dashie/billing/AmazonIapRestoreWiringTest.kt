package com.dashieapp.Dashie.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROW 211 — the half of the fix that lives in the seam and cannot be driven from the JVM.
 *
 * The two shipped defects, both observed on the tablet on 2026-09-07:
 *
 *  1. `restorePurchases()` asked `getPurchaseUpdates(false)` — only purchases AFTER the
 *     stored cursor — so a receipt Amazon had already delivered could never come back. The
 *     button failed exactly the customer it exists for.
 *  2. It took no callback, so no outcome — success included — ever reached the screen.
 *
 * ## Why source, and why that is honest here
 *
 * See [KotlinSourceProbe]: the SDK is an `amazonImplementation` dependency, absent from the
 * unit-test classpath, reached only through statics. There is no `getPurchaseUpdates` to
 * observe from a test. What IS exactly checkable is the boolean that was wrong, and where.
 *
 * 🔴 The claim these legs do NOT make: that a real Amazon account replays a fulfilled receipt
 * on `reset=true`. That is standing rule 3 and it needs the tablet. What is MEASURED (from
 * the SDK bytecode of the linked 3.0.9, both request paths — `PurchaseUpdatesCommandBase.h()`
 * for production and `SandboxRequestHandler` for App Tester) is that `reset=true` sends
 * `cursor = null` and `reset=false` sends the stored cursor. The device press is still owed.
 *
 * ## Rule 10 — these legs SHOWN DETECTING the real defect (2026-09-07, measured)
 *
 * Run against the pre-fix source (`app/…/AmazonIapSeam.kt` at the parent commit, i.e. the
 * artifact John pressed): **7 of the 8 legs go RED.** That is not a designed injection — it
 * is the shipped bug, so these legs are shown catching the thing they exist for rather than a
 * mutation invented to suit them.
 *
 * ⚠️ **Leg ② PASSES on the pre-fix source, and must be read as the weaker kind.** The paging
 * continuation was ALWAYS `false`; it was never the defect. Leg ② is a prospective guard
 * against the mirror-image mistake, so it needs its own injection — flipping that one call to
 * `true` reddens ② **and ③** (the count leg sees two full-history calls), and nothing else.
 * Both were run and restored from a file copy, and both reddening is reported rather than
 * tidied: no injection reddens ② alone, because ③ is deliberately the wider net.
 */
class AmazonIapRestoreWiringTest {

    private val seamSrc: String get() =
        KotlinSourceProbe.read("src/amazonIapImpl/java/com/dashieapp/Dashie/billing/AmazonIapSeam.kt")

    private val stubSrc: String get() =
        KotlinSourceProbe.read("src/amazonIapStub/java/com/dashieapp/Dashie/billing/AmazonIapSeam.kt")

    private val dialogSrc: String get() =
        KotlinSourceProbe.read("src/amazonIapImpl/java/com/dashieapp/Dashie/billing/AmazonIapPurchaseDialog.kt")

    /** ① The defect itself. Red the moment anyone puts `false` back. */
    @Test
    fun `restorePurchases asks Amazon for the FULL purchase history`() {
        val body = KotlinSourceProbe.body(seamSrc, "restorePurchases")
        assertTrue(
            "restorePurchases() does not call getPurchaseUpdates(true). With `false` the SDK " +
                "sends the stored cursor, so a receipt Amazon has already delivered is never " +
                "returned — that is row 211, and it fails the only customer who presses this.",
            body.contains("getPurchaseUpdates(true)"),
        )
        assertTrue(
            "restorePurchases() still contains a getPurchaseUpdates(false) call — the " +
                "incremental cursor cannot restore a completed purchase.",
            !body.contains("getPurchaseUpdates(false)"),
        )
    }

    /**
     * ② The mirror-image mistake, pinned BEFORE anyone makes it. The `hasMore` continuation
     * must stay `false`: it fetches the NEXT page using the cursor the previous page moved.
     * `true` there restarts from the beginning and pages forever. The two calls are one
     * character apart and mean opposite things, which is exactly when a helpful cleanup does
     * the damage.
     */
    @Test
    fun `the hasMore continuation stays incremental`() {
        val body = KotlinSourceProbe.body(seamSrc, "onPurchaseUpdatesResponse", indent = 8)
        val hasMoreAt = body.indexOf("hasMore()")
        assertTrue("onPurchaseUpdatesResponse no longer pages — update this test", hasMoreAt >= 0)
        val tail = body.substring(hasMoreAt)
        assertTrue(
            "the hasMore continuation does not call getPurchaseUpdates(false). Using `true` " +
                "here restarts the history from the beginning on every page — an infinite loop " +
                "that looks like a fix.",
            tail.contains("getPurchaseUpdates(false)") && !tail.contains("getPurchaseUpdates(true)"),
        )
    }

    /**
     * ③ Exactly one full-history request exists in the seam, and it is the restore. Written as
     * a count rather than a presence check because the startup heal call
     * (`startInternal` → `getPurchaseUpdates(false)`) must NOT become a full replay: every app
     * launch would then re-verify the customer's entire purchase history against our server.
     */
    @Test
    fun `only the restore path asks for the full history`() {
        val src = KotlinSourceProbe.stripComments(seamSrc)
        assertEquals(
            "getPurchaseUpdates(true) appears somewhere other than restorePurchases(). Only a " +
                "customer-initiated restore should replay the whole history.",
            1, Regex(Regex.escape("getPurchaseUpdates(true)")).findAll(src).count(),
        )
        val body = KotlinSourceProbe.body(seamSrc, "restorePurchases")
        assertTrue("the one full-history call is not inside restorePurchases()",
            body.contains("getPurchaseUpdates(true)"))
    }

    /** ④ The second defect: an outcome that never reaches the customer. */
    @Test
    fun `restorePurchases takes a result callback on BOTH sides of the seam`() {
        assertTrue(
            "the amazon seam's restorePurchases() takes no callback — a restore that cannot " +
                "answer leaves the dialog on 'Checking your Amazon purchases…' forever, which " +
                "is what row 211 looked like from the sofa.",
            Regex("""fun restorePurchases\(\s*onResult:""").containsMatchIn(KotlinSourceProbe.stripComments(seamSrc)),
        )
        assertTrue(
            "the STUB's restorePurchases() takes no callback. A stub that logs and says nothing " +
                "back reproduces the same dead end on every non-amazon flavor.",
            Regex("""fun restorePurchases\(\s*onResult:""").containsMatchIn(KotlinSourceProbe.stripComments(stubSrc)),
        )
        assertTrue(
            "the stub never invokes its callback — see above; the log line is for us, the " +
                "callback is for the customer.",
            KotlinSourceProbe.body(stubSrc, "restorePurchases").contains("onResult("),
        )
    }

    /** ⑤ The SDK-unavailable path was a bare `return` — a silent dead end on the recovery
     *  path, on precisely the sideloaded/reviewer devices where the SDK refuses. */
    @Test
    fun `restorePurchases answers even when the SDK will not start`() {
        val body = KotlinSourceProbe.body(seamSrc, "restorePurchases")
        val guardAt = body.indexOf("ensureStarted(")
        val sdkAt = body.indexOf("PurchasingService.")
        assertTrue("restorePurchases() no longer guards the SDK — update this test",
            guardAt in 0 until sdkAt)
        val guardBlock = body.substring(guardAt, sdkAt)
        assertTrue(
            "the !ensureStarted branch returns without invoking onResult — the caller's " +
                "spinner runs forever on exactly the devices where the SDK refuses.",
            guardBlock.contains("onResult("),
        )
    }

    /** ⑥ The watchdog. Without it, an SDK response that simply never arrives is again a
     *  permanent spinner — the same customer-visible symptom by a different route. */
    @Test
    fun `a restore is bounded in time`() {
        val src = KotlinSourceProbe.stripComments(seamSrc)
        assertTrue(
            "nothing arms AmazonIapRestore.TIMEOUT_MS — a response that never arrives is a " +
                "permanent 'Checking your Amazon purchases…' all over again.",
            src.contains("AmazonIapRestore.TIMEOUT_MS") && src.contains("postDelayed"),
        )
        assertTrue(
            "the watchdog is never cancelled — a late finish would fire the callback twice.",
            src.contains("removeCallbacks"),
        )
    }

    /**
     * ⑦ The non-SUCCESSFUL branch used to be a bare `return` (standing rule 2). It is the most
     * consequential silent drop in the file: when the restore hung, our own log carried NOT ONE
     * LINE about it, and the whole diagnosis had to be read out of Amazon's SDK logging.
     */
    @Test
    fun `a failed purchase-updates response is loud`() {
        val body = KotlinSourceProbe.body(seamSrc, "onPurchaseUpdatesResponse", indent = 8)
        val statusAt = body.indexOf("requestStatus !=")
        assertTrue("the status guard has gone — update this test", statusAt >= 0)
        // The branch is everything between the guard and its `return`. Bounded by the return
        // rather than by a line count, so reformatting cannot quietly widen or narrow it.
        val returnAt = body.indexOf("return", statusAt)
        assertTrue("the status guard no longer returns — update this test", returnAt > statusAt)
        val branch = body.substring(statusAt, returnAt)
        assertTrue(
            "the non-SUCCESSFUL branch of onPurchaseUpdatesResponse returns without a DROP. " +
                "That silence is why row 211 could only be diagnosed from Amazon's own log.",
            branch.contains("DROP:"),
        )
    }

    /** ⑧ And the dialog has to actually pass a callback — a fixed seam wired to an unchanged
     *  call site is the authored-but-unreached failure this house keeps paying for. */
    @Test
    fun `the dialog's Restore button routes its outcome back to the screen`() {
        val src = KotlinSourceProbe.stripComments(dialogSrc)
        val at = src.indexOf("AmazonIapSeam.restorePurchases")
        assertTrue("the dialog no longer calls restorePurchases — update this test", at >= 0)
        val call = src.substring(at, minOf(at + 260, src.length))
        assertTrue(
            "the dialog calls restorePurchases and ignores the result. The status text it sets " +
                "just above would then be the last thing that ever happens on that screen.",
            call.contains("finish("),
        )
    }
}
