package com.dashieapp.Dashie.halite.voice

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Speak first, picture second (VH 2026-10-11). Once an early answer was delivered, the final line
 * must never be delivered again (that speaks twice), and a missing picture must be LOUD and VISIBLE.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EarlyAnswerGateTest {
    private val delivered = mutableListOf<BrainConverseClient.Result?>()
    private val cards = mutableListOf<JSONObject>()
    private var noPicture = 0
    private var noPictureEarly: BrainConverseClient.Result? = null
    private val warns = mutableListOf<String>()
    private val gate = EarlyAnswerGate(
        deliver = { delivered.add(it) },
        attachCard = { cards.add(it) },
        showNoPicture = { noPicture++; noPictureEarly = it },
        warn = { warns.add(it) },
        info = { },
        clock = { 1_000L },
    )
    private fun r(voice: String?, card: JSONObject? = null, broken: Boolean = false, pending: Boolean = false) =
        BrainConverseClient.Result(voice = voice, text = null, action = null, card = card, imagePromiseBroken = broken, imagePending = pending)
    private val spider = JSONObject().put("type", "image").put("url", "https://x.test/s.jpg")

    @Test fun `control - a turn that never went early is delivered exactly as before`() {
        val f = r("Paris.")
        gate.onFinal(f)
        assertEquals(listOf<BrainConverseClient.Result?>(f), delivered)
        assertTrue(cards.isEmpty()); assertEquals(0, noPicture); assertTrue(warns.isEmpty())
    }

    @Test fun `control - a failed non-early turn (null) still reaches the handler for its apology`() {
        gate.onFinal(null)
        assertEquals(listOf<BrainConverseClient.Result?>(null), delivered)
    }

    @Test fun `early answer is delivered once, then the final only attaches the card`() {
        gate.onEarly(r("Eight legs. Here's one.", pending = true))
        gate.onFinal(r("Eight legs. Here's one.", card = spider))
        assertEquals("delivered (spoken) exactly once", 1, delivered.size)
        assertEquals(listOf(spider), cards)
        assertEquals(0, noPicture); assertTrue(warns.isEmpty())
    }

    @Test fun `picture never came - loud DROP and the visible fallback, nothing re-spoken`() {
        gate.onEarly(r("Eight legs. Here's one.", pending = true))
        gate.onFinal(r("Eight legs. Here's one.", broken = true))
        assertEquals(1, delivered.size); assertTrue(cards.isEmpty())
        assertEquals(1, noPicture)
        assertTrue(warns.single().startsWith("DROP: picture promised but none arrived"))
    }

    @Test fun `no picture - the fallback gets the EARLY answer, so the line sits under its headline`() {
        val e = r("Eight legs. Here's one.", pending = true)
        gate.onEarly(e)
        gate.onFinal(r("Eight legs. Here's one.", broken = true))
        assertTrue("the early answer is handed over, not null", noPictureEarly === e)
    }

    @Test fun `no-picture detail keeps the answer's own detail and appends the line`() {
        val withDetail = BrainConverseClient.Result(voice = "Eight legs.", text = "Spiders are arachnids.", action = null)
        assertEquals("Spiders are arachnids.\n\n${EarlyAnswerGate.NO_PICTURE_LINE}", EarlyAnswerGate.noPictureDetail(withDetail))
        // Same rule as a normal turn: a detail that only repeats the spoken line is not shown twice.
        assertEquals(EarlyAnswerGate.NO_PICTURE_LINE, EarlyAnswerGate.noPictureDetail(r("Eight legs.")))
        assertEquals(EarlyAnswerGate.NO_PICTURE_LINE, EarlyAnswerGate.noPictureDetail(null))
    }

    @Test fun `stream ended after the early answer - same fallback`() {
        gate.onEarly(r("Eight legs.", pending = true))
        gate.onFinal(null)
        assertEquals(1, delivered.size); assertEquals(1, noPicture)
        assertTrue(warns.single().contains("no final turn"))
    }

    @Test fun `a final whose voice differs is logged and NOT re-spoken, card still attached`() {
        gate.onEarly(r("Eight legs.", pending = true))
        gate.onFinal(r("Something else.", card = spider))
        assertEquals(1, delivered.size); assertEquals(listOf(spider), cards)
        assertTrue(warns.single().startsWith("DROP: final voice differs"))
    }

    @Test fun `a duplicate early line is dropped loudly`() {
        gate.onEarly(r("Eight legs.", pending = true))
        gate.onEarly(r("Eight legs.", pending = true))
        assertEquals(1, delivered.size)
        assertTrue(warns.single().startsWith("DROP: a second early answer"))
    }
}
