package com.dashieapp.Dashie.billing

/**
 * What "RESTORE MY PURCHASE" should tell the customer, decided from counts alone.
 *
 * ## Row 211 — the defect this exists to close (2026-09-07, found by John's own hand)
 *
 * The restore button spun on "Checking your Amazon purchases…" forever. Two independent
 * causes, and the second is the one that made it a dead end rather than a slow screen:
 *
 *  1. **The request asked the wrong question.** `restorePurchases()` called
 *     `getPurchaseUpdates(false)`, which returns only purchases *after the stored cursor* —
 *     so a receipt already delivered and fulfilled can never come back. The button failed
 *     exactly the customer it exists for: Amazon says paid, Dashie says not.
 *  2. **There was no result path at all.** `restorePurchases()` took no callback and
 *     `onPurchaseUpdatesResponse` never called one, so *every* outcome — including a
 *     completely successful restore — left the dialog on "Checking…". Not a missing
 *     timeout: a missing answer.
 *
 * This object is the answer half. Pure and framework-free on purpose, the same shape as
 * [AmazonIapFocus] and for the same reason: the DECISION is unit-testable on the JVM, and
 * the seam is left holding only "apply what this returned".
 *
 * 🔴 WHAT IT DELIBERATELY DOES NOT DO: build the [AmazonIapResult] itself. A restore that
 * succeeds must hand back the verifier's OWN `Granted`, because that carries the row-196
 * entitlement payload verbatim; a synthesised `Granted(null, null)` would silently drop the
 * one field that lets the device learn it paid. Same for `Refused`, whose message is the
 * server's own text naming the support path. So this returns a [Decision] and the seam
 * prefers the captured result wherever it has one.
 */
object AmazonIapRestore {

    /**
     * Watchdog for a response that never arrives. 45 s and not less, because the thing it
     * guards is slower than it looks: [AmazonIapVerifier]'s client allows 10 s to connect
     * plus 20 s to read, so ONE receipt can legitimately take ~30 s, and receipts verify in
     * parallel so more of them do not multiply it. A watchdog shorter than the work it
     * guards does not report a hang — it reports a false failure on a call that was about to
     * succeed, which is the same lie in the other direction.
     */
    const val TIMEOUT_MS = 45_000L

    enum class Decision {
        /** At least one receipt verified into an entitlement. */
        GRANTED,

        /** Amazon answered, and this Amazon account has nothing to restore. */
        NOTHING_FOUND,

        /** We could not find out. NEVER shown as a decline — the customer may have paid. */
        RETRY,

        /** Amazon answered, we saw the purchase, and it cannot apply to this Dashie account. */
        REFUSED,

        /** Nothing came back before [TIMEOUT_MS]. A [RETRY] in substance, distinct in message
         *  and in the log so a real hang is not filed as a network blip. */
        TIMED_OUT,
    }

    /** One restore's verification results. `considered` counts every receipt Amazon returned,
     *  including canceled ones — a canceled subscription is a refusal, not an absence. */
    data class Tally(
        val considered: Int,
        val granted: Int,
        val retryable: Int,
        val refused: Int,
    )

    /**
     * @param responseSuccessful the SDK's own `PurchaseUpdatesResponse.RequestStatus`.
     *
     * The ORDER of these branches is the product decision, not style:
     * `retryable` outranks `refused` and `NOTHING_FOUND` because telling someone who has paid
     * that we found nothing is unrecoverable from their side — they buy again, or they leave.
     */
    fun decide(responseSuccessful: Boolean, tally: Tally): Decision = when {
        // Amazon itself failed us. Says nothing about whether the customer owns anything.
        !responseSuccessful -> Decision.RETRY
        // One grant is a restore, even if a second receipt was refused alongside it.
        tally.granted > 0 -> Decision.GRANTED
        // "We do not know" — never a no.
        tally.retryable > 0 -> Decision.RETRY
        // Amazon answered SUCCESSFUL and handed us nothing: there is genuinely no Dashie
        // purchase on this Amazon account. Reachable only when the request asked for the
        // FULL history (reset=true) — with the incremental cursor this branch was a lie.
        tally.considered == 0 -> Decision.NOTHING_FOUND
        else -> Decision.REFUSED
    }

    /** What a single receipt's verification came back as. The seam keeps the verbatim
     *  [AmazonIapResult]; the ledger only ever needs to know which pile it lands in. */
    enum class ResultKind { GRANT, RETRYABLE, REFUSAL }

    /**
     * The SEQUENCING half of a restore, extracted so it can be driven from a JVM test.
     *
     * This is where a row-211 fix could quietly re-break, and none of it is visible to the
     * source legs: receipts verify over the network in PARALLEL on OkHttp threads while pages
     * arrive on the main thread, so "the run is over" is a race, not a line of code. Three
     * ways to get it wrong, each of which looks fine while reading:
     *
     *  - finish while a verification is still outstanding → the customer is told "nothing to
     *    restore" a beat before their grant lands;
     *  - finish at the end of page 1 when `hasMore` promised a page 2 → same lie, later;
     *  - finish twice → the callback fires twice, and on the Granted path that dismisses a
     *    dialog that is already gone.
     *
     * [onFinish] is invoked EXACTLY ONCE, ever. `awaitingPage` starts true so a run cannot
     * complete before its first page is sealed.
     */
    class Ledger(private val onFinish: (Decision) -> Unit) {
        private var considered = 0
        private var granted = 0
        private var retryable = 0
        private var refused = 0
        private var outstanding = 0
        private var awaitingPage = true
        private var responseFailed = false

        var isFinished: Boolean = false
            private set

        /** A page arrived with [receiptCount] receipts, each of which will report back. */
        fun page(receiptCount: Int) {
            considered += receiptCount
            outstanding += receiptCount
        }

        fun result(kind: ResultKind) {
            outstanding -= 1
            when (kind) {
                ResultKind.GRANT -> granted += 1
                ResultKind.RETRYABLE -> retryable += 1
                ResultKind.REFUSAL -> refused += 1
            }
            settle()
        }

        /**
         * The SDK answered with something other than SUCCESSFUL.
         *
         * 🔴 `awaitingPage = false` is load-bearing and was MISSING in the first version of
         * this ledger — caught by its own test, not by review. Without it a failed response
         * left the run open (the page it was waiting for is never coming), so the customer sat
         * on "Checking your Amazon purchases…" until the 45 s watchdog: row 211's exact
         * symptom, re-created inside row 211's own fix, on the branch that only fires when
         * something has already gone wrong.
         */
        fun failed() {
            responseFailed = true
            awaitingPage = false
            settle()
        }

        /** `hasMore` — another page is coming, so the run stays open across it. */
        fun paging() { awaitingPage = true }

        /** The last page of this response is fully accounted for. */
        fun sealPage() {
            awaitingPage = false
            settle()
        }

        fun timedOut() = finish(Decision.TIMED_OUT)

        /** Torn down with nothing known — still an answer, never a dropped callback. */
        fun abandon() = finish(Decision.RETRY)

        private fun settle() {
            if (isFinished || awaitingPage || outstanding > 0) return
            finish(decide(!responseFailed, Tally(considered, granted, retryable, refused)))
        }

        private fun finish(decision: Decision) {
            if (isFinished) return
            isFinished = true
            onFinish(decision)
        }
    }

    /**
     * Fallback copy. Used when the seam has no captured result to prefer — and every branch
     * has one, because a decision with nothing to say is how row 211 looked from the sofa.
     */
    fun message(decision: Decision): String = when (decision) {
        Decision.GRANTED ->
            "Your Dashie subscription has been restored."
        Decision.NOTHING_FOUND ->
            "We didn't find a Dashie subscription on this Amazon account. If you bought one " +
                "with a different Amazon account, sign in to that account on this device."
        Decision.RETRY ->
            "We couldn't check your Amazon purchases just now. Your purchase is safe — " +
                "please try again in a moment."
        Decision.REFUSED ->
            "That Amazon purchase couldn't be applied to this Dashie account."
        Decision.TIMED_OUT ->
            "The Amazon Appstore didn't answer. Your purchase is safe — please try again."
    }
}
