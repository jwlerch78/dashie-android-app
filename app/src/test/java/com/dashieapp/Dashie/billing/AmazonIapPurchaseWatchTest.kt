package com.dashieapp.Dashie.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Drives [AmazonIapPurchaseWatch] — the answer half of the purchase path.
 *
 * The defect these legs exist for: on 2026-09-09 John pressed Monthly on a Fire TV, Amazon
 * never called the listener, and the dialog sat on "Opening Amazon…" forever because the
 * purchase path had no watchdog at all (restore had one; row 211 fixed only that path).
 */
class AmazonIapPurchaseWatchTest {

    @Test
    fun `the watchdog decides the attempt when Amazon never answers`() {
        var decision: AmazonIapPurchaseWatch.Decision? = null
        val watch = AmazonIapPurchaseWatch.Watch { decision = it }

        assertTrue("the watchdog must be the one that decides an unanswered attempt", watch.timedOut())
        assertEquals(AmazonIapPurchaseWatch.Decision.TIMED_OUT, decision)
        assertTrue(watch.isFinished)
    }

    @Test
    fun `a real answer decides the attempt and the later watchdog is a no-op`() {
        val decisions = mutableListOf<AmazonIapPurchaseWatch.Decision>()
        val watch = AmazonIapPurchaseWatch.Watch { decisions += it }

        assertTrue(watch.answered())
        // The watchdog is still armed and WILL fire — a Handler callback cannot be un-posted
        // reliably once it is due. It must find the attempt already decided and do nothing.
        assertFalse("a late watchdog must not decide an attempt Amazon already answered", watch.timedOut())

        assertEquals(listOf(AmazonIapPurchaseWatch.Decision.ANSWERED), decisions)
    }

    // 🔴 THE LEG THIS CLASS EXISTS FOR. The watchdog and the listener race by construction.
    // A second delivery would apply a stale outcome over a real one — on this path, telling a
    // customer who just paid that their purchase failed.
    @Test
    fun `the callback is delivered EXACTLY once, whichever side wins`() {
        val calls = AtomicInteger(0)
        val watch = AmazonIapPurchaseWatch.Watch { calls.incrementAndGet() }

        watch.timedOut()
        watch.answered()
        watch.timedOut()
        watch.answered()

        assertEquals("exactly one delivery, no matter how many transitions are attempted", 1, calls.get())
    }

    @Test
    fun `exactly-once holds under a real race between the watchdog and the listener`() {
        repeat(200) {
            val calls = AtomicInteger(0)
            val watch = AmazonIapPurchaseWatch.Watch { calls.incrementAndGet() }
            val pool = Executors.newFixedThreadPool(2)
            val start = CountDownLatch(1)

            val a = pool.submit { start.await(); watch.answered() }
            val b = pool.submit { start.await(); watch.timedOut() }
            start.countDown()
            a.get(5, TimeUnit.SECONDS)
            b.get(5, TimeUnit.SECONDS)
            pool.shutdown()

            assertEquals("two threads raced and the callback fired twice", 1, calls.get())
        }
    }

    @Test
    fun `exactly one caller is told it won`() {
        val watch = AmazonIapPurchaseWatch.Watch { }
        val won = listOf(watch.answered(), watch.timedOut(), watch.answered()).count { it }
        assertEquals("the seam relies on this to know whether to deliver a result", 1, won)
    }

    // The timeout must outlast a human reading Amazon's dialog. 45 s — restore's value, and the
    // obvious thing to copy — would fire while a customer is mid-purchase and tell them it
    // failed. Pinned so that copy cannot happen silently.
    @Test
    fun `the purchase timeout is far longer than the restore timeout`() {
        assertTrue(
            "a purchase waits on a HUMAN in Amazon's dialog; restore waits only on our verifier",
            AmazonIapPurchaseWatch.TIMEOUT_MS >= 120_000L
        )
        assertTrue(
            AmazonIapPurchaseWatch.TIMEOUT_MS > AmazonIapRestore.TIMEOUT_MS
        )
    }

    // A timeout is NOT a decline: we may have been charged behind a dialog we never saw.
    @Test
    fun `the timeout message never claims the purchase failed and names the recovery`() {
        val msg = AmazonIapPurchaseWatch.TIMEOUT_MESSAGE.lowercase()
        for (forbidden in listOf("failed", "declined", "could not complete", "unsuccessful")) {
            assertFalse("a timeout must not be phrased as a decline: $forbidden", msg.contains(forbidden))
        }
        assertTrue("must name the recovery path", msg.contains("restore"))
    }

    // ── THE HANDOFF DEADLINE (John, 1.1.1d: "3 minutes is way too long") ──────────────────
    // The 180 s watchdog fired correctly, to the millisecond, and the experience was still bad
    // because all 180 s were spent on "Opening Amazon…" with nothing on screen. Amazon had
    // never taken the foreground, so no human was reading anything and the generosity bought
    // the customer nothing. These legs pin the second, shorter question.

    @Test
    fun `an attempt Amazon never fronts is decided at the handoff deadline`() {
        var decision: AmazonIapPurchaseWatch.Decision? = null
        val watch = AmazonIapPurchaseWatch.Watch { decision = it }

        assertTrue("nothing was ever shown — decide it now, not in three minutes", watch.handoffDeadlineReached())
        assertEquals(AmazonIapPurchaseWatch.Decision.NEVER_HANDED_OFF, decision)
        assertTrue(watch.isFinished)
    }

    // 🔴 THE SAFETY LEG. A customer mid-purchase inside Amazon's dialog must never be
    // interrupted by the short deadline — that would be the false-failure-on-a-real-purchase
    // this class's doc warns about, arriving through the fix for the opposite problem.
    @Test
    fun `the handoff deadline is a no-op once Amazon has the foreground`() {
        val decisions = mutableListOf<AmazonIapPurchaseWatch.Decision>()
        val watch = AmazonIapPurchaseWatch.Watch { decisions += it }

        watch.handedOff()
        assertFalse(
            "a human deciding inside Amazon's UI must not be cut off after 8 seconds",
            watch.handoffDeadlineReached()
        )
        assertTrue("the attempt is still live for the long watchdog", decisions.isEmpty())
        assertFalse(watch.isFinished)

        // …and the long watchdog still owns it.
        assertTrue(watch.timedOut())
        assertEquals(listOf(AmazonIapPurchaseWatch.Decision.TIMED_OUT), decisions)
    }

    @Test
    fun `handoff does not decide the attempt by itself`() {
        val decisions = mutableListOf<AmazonIapPurchaseWatch.Decision>()
        val watch = AmazonIapPurchaseWatch.Watch { decisions += it }

        watch.handedOff()
        watch.handedOff() // idempotent — the seam may observe it more than once
        assertTrue(watch.hasHandedOff)
        assertTrue("handing off is a state change, not an outcome", decisions.isEmpty())
    }

    @Test
    fun `a real answer still wins over a later handoff deadline`() {
        val decisions = mutableListOf<AmazonIapPurchaseWatch.Decision>()
        val watch = AmazonIapPurchaseWatch.Watch { decisions += it }

        assertTrue(watch.answered())
        assertFalse(watch.handoffDeadlineReached())
        assertEquals(listOf(AmazonIapPurchaseWatch.Decision.ANSWERED), decisions)
    }

    // The handoff wait answers "did anything appear", not "is the human done" — so it must be
    // far shorter than TIMEOUT_MS, and long enough to survive a foreground handoff on the
    // slowest box we ship to. Pinned so neither number drifts into the other's job.
    @Test
    fun `the handoff deadline is far shorter than the purchase timeout`() {
        assertTrue(
            "nothing on screen means nobody is reading — do not be generous here",
            AmazonIapPurchaseWatch.HANDOFF_TIMEOUT_MS <= 15_000L
        )
        assertTrue(
            "must outlast a real foreground handoff on a slow Fire TV",
            AmazonIapPurchaseWatch.HANDOFF_TIMEOUT_MS >= 5_000L
        )
        assertTrue(
            AmazonIapPurchaseWatch.HANDOFF_TIMEOUT_MS < AmazonIapPurchaseWatch.TIMEOUT_MS
        )
    }

    // 🔴 JOHN'S WORDING, chosen by him 2026-09-09. These legs pin the PROPERTIES he chose it
    // for, not the sentence itself — a future copy edit is fine, dropping one of these is not.
    //
    // 📌 I had drafted "…so nothing was charged", arguing the claim was safe because nothing was
    // ever presented to confirm. He declined to make it, and he is right: it is an assertion
    // about Amazon's billing state inferred from our own window focus, in the money path. The
    // absence of that claim is now a DELIBERATE property and is asserted below, so nobody
    // "helpfully" restores the stronger sentence later.
    @Test
    fun `the never-handed-off message asks for a retry and claims nothing about billing`() {
        val msg = AmazonIapPurchaseWatch.NEVER_HANDED_OFF_MESSAGE.lowercase()
        assertTrue("must ask for the action that can actually work", msg.contains("try again"))
        assertFalse(
            "there is nothing to restore — pointing at Restore would imply a purchase exists",
            msg.contains("restore")
        )
        assertFalse(
            "must NOT assert a billing outcome we infer only from our own window focus",
            msg.contains("charged")
        )
        for (forbidden in listOf("failed", "declined", "unsuccessful")) {
            assertFalse("still not a decline: $forbidden", msg.contains(forbidden))
        }
    }
}
