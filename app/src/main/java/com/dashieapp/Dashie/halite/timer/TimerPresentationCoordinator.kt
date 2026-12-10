package com.dashieapp.Dashie.halite.timer

import android.util.Log
import android.view.View
import android.view.ViewGroup
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.notify.FamilyAlertNotifier
import com.dashieapp.Dashie.halite.overlay.CenterStageHost
import com.dashieapp.Dashie.halite.overlay.StageCard
import com.dashieapp.Dashie.webview.DashieJSBridge

/**
 * Owns the two centre-stage moments in a timer's life — it started, and it finished — and the
 * extend buttons on the second one.
 *
 * ## Why this is not in TimerOverlayManager
 *
 * That class owns the *running* card: where it sits, how cards stack, the screensaver panel, drag
 * positions. The centre-stage moments are a different job with a different owner
 * ([CenterStageHost]) and a different lifetime, and folding them in would push a 519-line manager
 * past its band while mixing "where does this card live on the dashboard" with "who may cover the
 * whole screen right now".
 *
 * 📌 The RUNNING→COMPLETED transition and its family push moved here with the alarm, so the
 * "a timer finished" decision is made in ONE place instead of the manager deciding for the phone
 * push and this class deciding for the screen.
 */
class TimerPresentationCoordinator(
    private val stageHost: CenterStageHost,
    private val jsBridgeProvider: () -> DashieJSBridge?,
) {
    companion object {
        private const val TAG = "TimerPresentation"
    }

    /**
     * Timer ids already announced as finished. `updateTimer` re-enters on every tick while the
     * alarm rings, so the alarm card and the family push must both fire on the TRANSITION only —
     * otherwise a ringing timer posts a notification per second.
     */
    private val announcedCompletions = mutableSetOf<String>()

    /** Live alarm cards by timer id, so an extend can take its own card off the stage. */
    private val alarmCards = mutableMapOf<String, TimerAlarmCard>()

    // ── started ──────────────────────────────────────────────────────────────────────────────

    /**
     * A timer was just created.
     *
     * 🔴 DELIBERATELY DOES NOTHING (John, 2026-09-23): *"The timer started doesn't need a
     * tick-down and transition to the timer. We can just put the timer up."*
     *
     * There used to be a "TIMER STARTED" courtesy card here that held the centre of the screen for
     * ~3s and then handed over to the running card. It existed to answer *did it start?* — but
     * since the running card became the full notification format it answers that question by
     * itself, immediately and permanently. Two cards in sequence for one event was the transition
     * John is describing, and the second one was always the real answer.
     *
     * ⚠️ KEPT AS A NO-OP RATHER THAN DELETED FROM THE CALL SITE. `TimerOverlayManager` calls
     * this on every create, and the hook is the natural home for anything that should happen when
     * a timer starts. Removing the method would move that decision into the caller, where the next
     * person adding a start-time behaviour would not find this reasoning.
     */
    fun onTimerCreated(data: TimerData) {
        Log.i(TAG, "timer created id=${data.id} name=${displayName(data)} — no start card by design")
    }

    // ── finished ─────────────────────────────────────────────────────────────────────────────

    /**
     * Called on every timer update. Acts only on the RUNNING→COMPLETED edge.
     * Returns true if this update was the transition (the caller may skip its own alarm handling).
     */
    fun onTimerUpdated(data: TimerData): Boolean {
        if (data.state != TimerState.COMPLETED) {
            // A timer that left COMPLETED (extended, or cancelled and reused) may announce again.
            announcedCompletions.remove(data.id)
            alarmCards.remove(data.id)
            return false
        }
        if (!announcedCompletions.add(data.id)) return false

        Log.i(TAG, "ALARM requested id=${data.id}")
        PersistentLog.info("TIMER", "timer finished: id=${data.id} name=${displayName(data)}")

        val card = TimerAlarmCard(data)
        alarmCards[data.id] = card
        stageHost.offer(card)

        val label = displayName(data)
        FamilyAlertNotifier.notifyFamily(
            source = FamilyAlertNotifier.SOURCE_TIMER,
            refId = data.id,
            title = if (label.isNotBlank()) "Timer: $label" else "Timer done",
            body = if (label.isNotBlank()) "\"$label\" is done" else "Your timer is done"
        )
        return true
    }

    /** The timer is gone — drop any bookkeeping so a reused slot can announce again. */
    fun onTimerRemoved(timerId: String) {
        announcedCompletions.remove(timerId)
        alarmCards.remove(timerId)
    }

    fun hasAlarmShowing(): Boolean = alarmCards.isNotEmpty()

    // ── the cards ────────────────────────────────────────────────────────────────────────────

    private fun displayName(data: TimerData): String {
        val desc = data.description?.takeIf { it.isNotBlank() && it != "null" }
        if (desc != null) return desc
        val label = data.label.takeIf { it.isNotEmpty() && it != "null" } ?: "Timer ${data.slot}"
        return label.substringBefore(" (")
    }

    /** The ringing card: holds the stage until the user acts, and may bump a quieter card. */
    private inner class TimerAlarmCard(private val data: TimerData) : StageCard {
        override val isAlarm = true
        /** Never demoted: Dismiss is what stops the sound, so it must stay until the user acts. */
        override val demoteAfterMs: Long? = null

        private var view: TimerAlertView? = null

        override fun createView(container: ViewGroup, onDismiss: () -> Unit): View {
            val v = TimerAlertView(
                context = container.context,
                timerName = displayName(data),
                firedAtMs = System.currentTimeMillis(),
                onExtend = { seconds ->
                    val bridge = jsBridgeProvider()
                    if (bridge == null) {
                        // Loud: a dead extend button on a ringing alarm is the worst silent drop
                        // in this feature — the sound keeps going and the button does nothing.
                        PersistentLog.warn("TIMER", "DROP: extend +${seconds}s — no JS bridge, id=${data.id}")
                    } else {
                        Log.i(TAG, "EXTEND id=${data.id} by ${seconds}s")
                        PersistentLog.info("TIMER", "timer extended: id=${data.id} by ${seconds}s")
                        bridge.extendTimer(data.id, seconds)
                    }
                    // Leave the stage either way. On success the timer is running again and the
                    // running card is the right surface; on failure a stuck modal helps nobody.
                    onDismiss()
                },
                onDismiss = {
                    Log.i(TAG, "DISMISS id=${data.id}")
                    jsBridgeProvider()?.cancelTimer(data.id)
                        ?: PersistentLog.warn("TIMER", "DROP: dismiss — no JS bridge, id=${data.id}")
                    onDismiss()
                },
            )
            view = v
            return v
        }

        override fun onQueueDepthChanged(waiting: Int) { view?.updateQueueBadge(waiting) }

        override fun onDismissed() {
            view = null
            alarmCards.remove(data.id)
        }
    }
}
