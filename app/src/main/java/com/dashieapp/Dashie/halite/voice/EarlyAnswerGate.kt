package com.dashieapp.Dashie.halite.voice

import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * SPEAK FIRST, PICTURE SECOND (VH 2026-10-11; structure: dashieapp_staging
 * .reference/threads/VH-speak-first-structure-20261011.md).
 *
 * An image turn used to hold the whole spoken answer until the picture search returned (~2.4 s p50 on
 * the Samsung). When this device opts in, the brain sends a SUPPLEMENTAL picture turn's answer early
 * (`stage:"answer_ready"`), and the card follows in the final line. John, 2026-10-11: "an explicit
 * picture request should wait. A picture that supplements the answer can talk first." The server
 * decides which is which; this gate only handles the two lines of a turn that did go early.
 *
 * One gate per turn. The EARLY turn goes through the coordinator's NORMAL result handler ([deliver]),
 * so the credit/miss/dialog policy is never copied here. Once an early answer has been delivered, the
 * FINAL line is NOT delivered again (that would speak twice). It only:
 *  - attaches the card ([attachCard]), or
 *  - when no picture came (image_promise_broken, no card, or no final at all): logs a DROP and shows
 *    the on-screen fallback ([showNoPicture], given the early answer so the panel can keep its headline
 *    and put [NO_PICTURE_LINE] UNDER it: John 2026-10-11, "it should sit under the answer"). It is never spoken, because in a dialog the mic re-opens
 *    after speech and would hear Dashie's own line as the next question. Never silent either (rule 2):
 *    the user was told a picture was coming.
 * A turn that never went early passes straight through to [deliver], exactly as before.
 *
 * Both lines arrive on the same OkHttp reader thread in order; the atomics are belt and braces.
 */
class EarlyAnswerGate(
    private val deliver: (BrainConverseClient.Result?) -> Unit,
    private val attachCard: (JSONObject) -> Unit,
    private val showNoPicture: (BrainConverseClient.Result?) -> Unit,
    private val warn: (String) -> Unit = { PersistentLog.warn(TAG, it) },
    private val info: (String) -> Unit = { PersistentLog.info(TAG, it) },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val earlyDelivered = AtomicBoolean(false)
    @Volatile private var early: BrainConverseClient.Result? = null
    @Volatile private var earlyAtMs = 0L

    /** The brain's early answer. Delivered through the normal handler, once. */
    fun onEarly(early: BrainConverseClient.Result) {
        if (!earlyDelivered.compareAndSet(false, true)) {
            warn("DROP: a second early answer for one turn ignored")
            return
        }
        this.early = early
        earlyAtMs = clock()
        info("EARLY_ANSWER: speaking before the picture (pending=${early.imagePending})")
        deliver(early)
    }

    /** The final turn (null = the stream ended without one). */
    fun onFinal(final: BrainConverseClient.Result?) {
        if (!earlyDelivered.get()) { deliver(final); return }
        val sinceEarly = clock() - earlyAtMs
        if (final == null) {
            warn("DROP: picture promised but none arrived - no final turn after the early answer (+${sinceEarly}ms)")
            showNoPicture(early)
            return
        }
        val earlyVoice = early?.voice
        if (final.voice != earlyVoice) {
            warn("DROP: final voice differs from the early answer - not re-speaking (early='${earlyVoice?.take(60)}' final='${final.voice?.take(60)}')")
        }
        val card = final.card
        if (final.imagePromiseBroken || card == null) {
            warn("DROP: picture promised but none arrived (image_promise_broken=${final.imagePromiseBroken} card=${card != null}, +${sinceEarly}ms)")
            showNoPicture(early)
            return
        }
        info("EARLY_ANSWER: card attached +${sinceEarly}ms after the early answer")
        attachCard(card)
    }

    companion object {
        private const val TAG = "EarlyAnswerGate"
        /** The on-screen fallback line. Shown, never spoken (see the class header). */
        const val NO_PICTURE_LINE = "I couldn't find a picture of that."

        /** The panel's small text under the headline for a no-picture turn: the answer's own detail
         *  (same rule as a normal turn: non-blank and not just the spoken line), then [NO_PICTURE_LINE]. */
        fun noPictureDetail(early: BrainConverseClient.Result?): String =
            listOfNotNull(early?.text?.takeIf { it.isNotBlank() && it != early.voice }, NO_PICTURE_LINE).joinToString("\n\n")
    }
}
