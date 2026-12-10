package com.dashieapp.Dashie.billing

import com.dashieapp.Dashie.billing.AmazonIapRestore.Decision
import com.dashieapp.Dashie.billing.AmazonIapRestore.Ledger
import com.dashieapp.Dashie.billing.AmazonIapRestore.ResultKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 211's SEQUENCING, driven as behaviour rather than read as source.
 *
 * ## What this covers that the other two files cannot
 *
 * [AmazonIapRestoreTest] pins the decision (which answer for which counts) and
 * [AmazonIapRestoreWiringTest] pins the wiring (that the seam asks the right question). This
 * pins the part in between, where the real risk lives: receipts verify over the network in
 * PARALLEL on OkHttp threads while pages arrive on the main thread, so "the run is over" is a
 * race, and every way of getting it wrong ends in the SAME customer-visible symptom row 211
 * exists to remove — a screen that says the wrong thing, or nothing.
 *
 * ## What it deliberately does NOT claim, and why it is not a fake SDK
 *
 * O's unit asked for "a fake SDK whose fulfilled receipt sits behind the cursor
 * (reset=false → empty, reset=true → the receipt)". A fake written here would encode OUR
 * belief about Amazon's cursor and then confirm it — an instrument that cannot reveal
 * (rule 10), and the belief is the very thing in question. So the cursor half is settled the
 * other way, by MEASUREMENT of Amazon's own code: `PurchaseUpdatesCommandBase.h()` and
 * `SandboxRequestHandler` in the linked SDK 3.0.9 both send `cursor = null` when reset is
 * true and the stored cursor when it is false, and the log line John's press produced matches
 * the sandbox handler's literals byte for byte. What no test here can show is that a real
 * Amazon account replays a FULFILLED receipt — that is standing rule 3 and needs the tablet.
 *
 * ## Rule 9 — six injections, RUN 2026-09-07, restored from a file copy each time
 *
 * Negative control clean before and after every one.
 *
 * | injection into `Ledger` | went red |
 * |---|---|
 * | `settle()` ignores `outstanding` | ② sealed page waits · ③ hasMore keeps the run open |
 * | `paging()` closes the page | ③ hasMore keeps the run open |
 * | `sealPage()` forgets to `settle()` | ① empty page answers · ④ watchdog cannot re-answer |
 * | `failed()` leaves the page open | ⑦ a failed response answers retry |
 * | drop `isFinished` from `finish()` | ④ only |
 * | drop `isFinished` from BOTH `finish()` and `settle()` | ④ · ⑥ late verify · ⑧ abandon |
 *
 * 🔴 **THIS FILE FOUND A REAL BUG IN THE FIX IT WAS WRITTEN FOR, and then a real flaw in
 * itself.** ① `failed()` did not clear `awaitingPage`, so an unsuccessful SDK response left
 * the run open until the 45 s watchdog — row 211's own symptom, re-created inside row 211's
 * fix, on the branch that only runs when something has already gone wrong. Review did not see
 * it; the test did, on its first run. ② Cases ⑥ and ⑧ then PASSED with both exactly-once
 * guards removed, because they never sealed the page and `awaitingPage` was quietly doing the
 * work — protection-shaped, asserting nothing. Both now seal first, and injection (F)
 * reddens all three exactly-once cases. Neither would have been found by adding assertions;
 * both came from asking what each injection was allowed to survive.
 */
class AmazonIapRestoreLedgerTest {

    private class Spy {
        val seen = mutableListOf<Decision>()
        val ledger = Ledger { seen += it }
        val only: Decision? get() = seen.singleOrNull()
    }

    /** ① The row-211 case end to end: Amazon answers, the page is empty, the customer is told
     *  so — once. Before the fix there was no callback at all to invoke here. */
    @Test
    fun `an empty page answers nothing-to-restore exactly once`() {
        val s = Spy()
        s.ledger.page(0)
        s.ledger.sealPage()
        assertEquals(Decision.NOTHING_FOUND, s.only)
    }

    /**
     * ② THE RACE. The page is sealed while a verification is still in flight. Finishing here
     * would tell a customer "we found nothing" a beat before their grant lands — the same lie
     * row 211 told, arriving by a different road.
     */
    @Test
    fun `a sealed page does not finish while a verification is outstanding`() {
        val s = Spy()
        s.ledger.page(1)
        s.ledger.sealPage()
        assertNull("finished with a verification still outstanding", s.seen.firstOrNull())
        assertTrue(!s.ledger.isFinished)

        s.ledger.result(ResultKind.GRANT)
        assertEquals(Decision.GRANTED, s.only)
    }

    /** ③ Paged history. `hasMore` promises another page, so page 1 completing is not the run
     *  completing — and a restore asking for the FULL history is exactly when paging happens. */
    @Test
    fun `a hasMore continuation keeps the run open`() {
        val s = Spy()
        s.ledger.page(1)
        s.ledger.paging()
        s.ledger.result(ResultKind.REFUSAL)
        assertNull("finished at the end of page 1 with a page 2 promised", s.seen.firstOrNull())

        s.ledger.page(1)
        s.ledger.sealPage()
        s.ledger.result(ResultKind.GRANT)
        assertEquals(Decision.GRANTED, s.only)
    }

    /** ④ Exactly once. A late watchdog on a run that already answered would fire the callback
     *  a second time — and on the Granted path the dialog it dismisses is already gone. */
    @Test
    fun `the watchdog cannot answer a run that already finished`() {
        val s = Spy()
        s.ledger.page(0)
        s.ledger.sealPage()
        s.ledger.timedOut()
        assertEquals(listOf(Decision.NOTHING_FOUND), s.seen)
    }

    /** ⑤ And the reverse: a response that never arrives still gets an answer. This is the
     *  branch that did not exist at all — the spinner ran until John gave up. */
    @Test
    fun `a run that hears nothing times out rather than hanging`() {
        val s = Spy()
        s.ledger.page(1)
        s.ledger.timedOut()
        assertEquals(Decision.TIMED_OUT, s.only)
    }

    /**
     * ⑥ A result arriving AFTER the watchdog must not answer again. Real: the verify was slow,
     * not lost, and OkHttp will still call back.
     *
     * ⚠️ `sealPage()` here is not scene-setting — it is what makes this case MEAN anything.
     * Written without it (page → timedOut → result) the test passed even with BOTH
     * exactly-once guards removed, because `awaitingPage` was still true and `settle()` bailed
     * on that instead. It was protection-shaped and asserted nothing; injection (F) is what
     * exposed it. Sealing the page removes the other guard from the picture so the
     * exactly-once property is the only thing left standing between this and a second answer.
     */
    @Test
    fun `a late verification cannot answer after the watchdog`() {
        val s = Spy()
        s.ledger.page(1)
        s.ledger.sealPage()
        s.ledger.timedOut()
        s.ledger.result(ResultKind.GRANT)
        assertEquals(listOf(Decision.TIMED_OUT), s.seen)
    }

    /** ⑦ An unsuccessful SDK response is a retry, and it is delivered rather than swallowed —
     *  the bare `return` this replaces is why the hang produced no line of ours. */
    @Test
    fun `a failed SDK response answers retry`() {
        val s = Spy()
        s.ledger.failed()
        assertEquals(Decision.RETRY, s.only)
    }

    /** ⑧ Teardown is still an answer. `stop()` has no callers today, which is exactly the shape
     *  that produced the 2026-09-04 crash — so it is kept correct rather than trusted. */
    @Test
    fun `abandoning a run answers once and never twice`() {
        val s = Spy()
        s.ledger.page(2)
        s.ledger.sealPage() // see ⑥: without this the case is guarded by awaitingPage instead
        s.ledger.abandon()
        s.ledger.result(ResultKind.GRANT)
        s.ledger.result(ResultKind.GRANT)
        assertEquals(listOf(Decision.RETRY), s.seen)
    }
}
