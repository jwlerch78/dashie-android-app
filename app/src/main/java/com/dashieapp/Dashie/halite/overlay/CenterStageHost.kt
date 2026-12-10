package com.dashieapp.Dashie.halite.overlay

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup

/**
 * The single owner of "which card holds the centre of the screen".
 *
 * Lifted, behaviour-for-behaviour, out of `ScheduledActionExecutor`, where it had grown around
 * fired reminders. Nothing here is new policy — it is the same queue, the same preemption rule and
 * the same demote timeout, with [StageCard] in place of the reminder-specific `Presentation` so a
 * finished timer's alarm can use it instead of growing a second copy. See [StageCard] for why.
 *
 * ## The rules, in the order they matter
 *
 * 1. **One card at a time.** A card arriving while the stage is busy waits in the queue, and the
 *    visible card is told how many are behind it so it can say so.
 * 2. **An alarm preempts a non-alarm.** Its noise only stops at its own Dismiss button, so it takes
 *    the stage — and the card it bumped goes to the FRONT of the queue, not the back, and comes
 *    back marked `replayed` so it does not sound twice. Nothing is lost.
 * 3. **An alarm never preempts another alarm**, because the user would lose the Dismiss button for
 *    a sound that is still playing.
 * 4. **A non-alarm demotes after its own timeout** and the next card takes the stage. Alarms are
 *    exempt: [StageCard.demoteAfterMs] is null for them.
 *
 * ⚠️ Every path that frees the stage goes through [advance], so a card cannot be left on screen
 * with nothing behind it and the queue cannot stall holding cards nobody will ever see.
 */
class CenterStageHost(
    private val containerProvider: () -> ViewGroup?,
) {
    companion object {
        private const val TAG = "CenterStage"
    }

    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<Entry>()
    private var current: Entry? = null
    private var currentView: View? = null

    /** A card plus the state the host keeps about it, so [StageCard] stays stateless. */
    private class Entry(val card: StageCard, var shown: Boolean = false)

    /** True while a card holds the stage. */
    fun isBusy(): Boolean = currentView != null

    /**
     * Offer a card to the stage. It is shown now, queued, or takes the stage from a quieter card.
     * Safe to call from any thread.
     */
    fun offer(card: StageCard) {
        main.post { offerOnMain(Entry(card)) }
    }

    private fun offerOnMain(entry: Entry) {
        val visible = current
        when {
            currentView == null -> present(entry)

            entry.card.isAlarm && visible != null && !visible.card.isAlarm -> {
                Log.i(TAG, "Alarm preempts the visible card — it is re-queued at the FRONT")
                queue.addFirst(visible)
                clearStage(notifyCard = true)
                present(entry)
            }

            else -> {
                queue.addLast(entry)
                Log.i(TAG, "Card queued behind the visible one (${queue.size} waiting)")
                current?.card?.onQueueDepthChanged(queue.size)
            }
        }
    }

    private fun present(entry: Entry) {
        val container = containerProvider()
        if (container == null) {
            // No overlay container yet (early boot). Do NOT hold the stage for a card that is not
            // showing — let the queue drain, or everything behind it is stuck forever.
            Log.w(TAG, "DROP: no overlay container — stage card skipped, draining queue")
            entry.card.onPresented(replayed = entry.shown)
            drainNext()
            return
        }

        val view = entry.card.createView(container) { advance() }
        if (view == null) {
            Log.w(TAG, "DROP: stage card declined to build a view — draining queue")
            drainNext()
            return
        }

        current = entry
        currentView = view
        container.addView(view)

        val replayed = entry.shown
        entry.shown = true
        entry.card.onPresented(replayed)
        entry.card.onQueueDepthChanged(queue.size)

        entry.card.demoteAfterMs?.let { delay ->
            main.postDelayed({
                // Identity-checked: a delayed demote must not evict a NEWER card in the slot.
                if (current === entry) {
                    Log.i(TAG, "Card held the stage for ${delay}ms — demoting")
                    entry.card.onDemoted()
                    advance()
                }
            }, delay)
        }
    }

    /** The visible card is finished (dismissed or demoted) — reveal whatever is next. */
    fun advance() {
        main.post {
            clearStage(notifyCard = true)
            drainNext()
        }
    }

    private fun drainNext() {
        queue.removeFirstOrNull()?.let {
            Log.i(TAG, "Revealing next card (${queue.size} still waiting)")
            present(it)
        }
    }

    /** Take the visible card off screen without touching the queue. */
    private fun clearStage(notifyCard: Boolean) {
        currentView?.let { v -> (v.parent as? ViewGroup)?.removeView(v) }
        if (notifyCard) current?.card?.onDismissed()
        currentView = null
        current = null
    }

    /** Drop everything — the visible card and every card waiting. */
    fun clearAll() {
        main.post {
            clearStage(notifyCard = true)
            queue.forEach { it.card.onDismissed() }
            queue.clear()
        }
    }
}
