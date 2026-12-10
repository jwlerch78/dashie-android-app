package com.dashieapp.Dashie.billing

import com.dashieapp.Dashie.billing.AmazonIapRestore.Decision
import com.dashieapp.Dashie.billing.AmazonIapRestore.Tally
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 211's decision table. Every case below is a real customer state, and case ① is the one
 * John's tablet was in on 2026-09-07: Amazon answers SUCCESSFUL with nothing in it, and the
 * shipped code had no branch for that at all — the dialog simply kept saying "Checking your
 * Amazon purchases…" until he gave up.
 *
 * ## Rule 9 — seven injections, RUN 2026-09-07, each restored from a file copy
 *
 * Negative control (unmodified source) clean before and after. Every injection reddened the
 * case(s) named and NOTHING else:
 *
 * | injection into `decide()` / `message()` | went red |
 * |---|---|
 * | drop the `considered == 0` branch | ① nothing-to-restore |
 * | delete the `granted > 0` branch | ② one receipt restores · ⑤ grant beside refusal |
 * | delete the `retryable > 0` branch | ③ unverifiable is a retry · ⑥ unknown outranks a no |
 * | `else` answers RETRY instead of REFUSED | ④ a refusal is a refusal |
 * | `!responseSuccessful -> NOTHING_FOUND` | ⑦ an SDK failure is not an absence |
 * | blank one customer message | ⑧ every decision speaks |
 * | `TIMEOUT_MS = 5_000L` | ⑨ the watchdog outlasts a verify |
 *
 * 📌 Two injections redden two cases each, reported rather than tidied: ②/⑤ and ③/⑥ are one
 * ordering property asked from both sides. No injection reddens ⑤ or ⑥ alone, and that is a
 * property of the code, not a gap in the tests — there is no way to break "a grant beside a
 * refusal restores" without also breaking "a grant restores".
 *
 * ⚠️ **The first run of this table was WRONG and is worth the sentence.** The harness parsed
 * the JUnit XML with a DOTALL regex; self-closing `<testcase/>` elements (every PASSING test)
 * are not consumed by it, so a passing name swallowed the next real failure and every
 * injection appeared to redden the same one test. It was caught only because the answer was
 * implausible — an injection into `decide()` cannot redden a `TIMEOUT_MS` assertion. A
 * plausible version of that mistake would have been recorded as fact.
 */
class AmazonIapRestoreTest {

    // ① THE ROW-211 CASE. Amazon answered, this Amazon account holds no Dashie purchase.
    //    Unreachable before the fix for a second reason worth remembering: with the
    //    incremental cursor an EMPTY reply meant "nothing new", not "nothing at all", so
    //    even a correct branch here would have been answering the wrong question.
    @Test
    fun `successful response with no receipts is a definite nothing-to-restore`() {
        assertEquals(
            Decision.NOTHING_FOUND,
            AmazonIapRestore.decide(true, Tally(considered = 0, granted = 0, retryable = 0, refused = 0)),
        )
    }

    // ② The happy path the button exists for.
    @Test
    fun `one verified receipt is a restore`() {
        assertEquals(
            Decision.GRANTED,
            AmazonIapRestore.decide(true, Tally(considered = 1, granted = 1, retryable = 0, refused = 0)),
        )
    }

    // ③ The server could not tell us. The receipt is left unfulfilled, so Amazon re-delivers.
    @Test
    fun `a receipt we could not verify is a retry, never a decline`() {
        assertEquals(
            Decision.RETRY,
            AmazonIapRestore.decide(true, Tally(considered = 1, granted = 0, retryable = 1, refused = 0)),
        )
    }

    // ④ A real answer with a reason: already linked to another Dashie account, or cancelled.
    @Test
    fun `a receipt the server refused is a refusal`() {
        assertEquals(
            Decision.REFUSED,
            AmazonIapRestore.decide(true, Tally(considered = 1, granted = 0, retryable = 0, refused = 1)),
        )
    }

    // ⑤ Two receipts, one grant. The customer owns Dashie; the other receipt is noise.
    @Test
    fun `one grant beside one refusal still restores`() {
        assertEquals(
            Decision.GRANTED,
            AmazonIapRestore.decide(true, Tally(considered = 2, granted = 1, retryable = 0, refused = 1)),
        )
    }

    // ⑥ The product rule stated as a test: an unknown outranks a no. Telling someone who has
    //    paid that we found nothing is the one outcome they cannot recover from.
    @Test
    fun `an unknown outranks a refusal - we never tell a payer no on a maybe`() {
        assertEquals(
            Decision.RETRY,
            AmazonIapRestore.decide(true, Tally(considered = 2, granted = 0, retryable = 1, refused = 1)),
        )
    }

    // ⑦ Amazon itself failed. Says nothing about what the customer owns, so it must not be
    //    reported as an absence.
    @Test
    fun `an unsuccessful SDK response is a retry even when receipts were seen`() {
        assertEquals(
            Decision.RETRY,
            AmazonIapRestore.decide(false, Tally(considered = 3, granted = 0, retryable = 0, refused = 3)),
        )
    }

    // ⑧ A decision with nothing to say IS row 211. Distinctness matters as much as presence:
    //    the customer's next action differs per outcome (buy / retry / contact support), and
    //    two branches sharing one sentence would collapse that back into a shrug.
    @Test
    fun `every decision has its own non-empty message`() {
        val messages = Decision.values().associateWith { AmazonIapRestore.message(it) }
        for ((decision, text) in messages) {
            assertTrue("$decision has no message — that is the row-211 dead end", text.isNotBlank())
        }
        val decisions = Decision.values()
        for (i in decisions.indices) {
            for (j in i + 1 until decisions.size) {
                assertNotEquals(
                    "${decisions[i]} and ${decisions[j]} say the same thing to the customer",
                    messages[decisions[i]], messages[decisions[j]],
                )
            }
        }
    }

    // ⑨ The watchdog guards work that can legitimately take ~30 s (AmazonIapVerifier allows
    //    10 s connect + 20 s read). A timeout shorter than the thing it guards does not catch
    //    a hang — it invents one, on a call that was about to succeed.
    @Test
    fun `the watchdog outlasts a single verify round trip`() {
        assertTrue(
            "TIMEOUT_MS=${AmazonIapRestore.TIMEOUT_MS} is not longer than the verifier's own " +
                "10s connect + 20s read budget — it would report a false failure",
            AmazonIapRestore.TIMEOUT_MS > 30_000L,
        )
    }
}
