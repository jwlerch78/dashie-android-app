package com.dashieapp.Dashie.halite.schedule

import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.View
import android.view.ViewGroup
import com.dashieapp.Dashie.halite.TtsManager
import com.dashieapp.Dashie.halite.audio.AlertSoundService
import com.dashieapp.Dashie.halite.overlay.CenterStageHost
import com.dashieapp.Dashie.halite.overlay.StageCard

/**
 * Performs a scheduled action when it fires. NOTIFY = a center-stage on-screen alert that
 * stays until dismissed, plus sound (a single chime for "reminder", a looped alarm for
 * "alarm") and a spoken line. This is the "notification path" the tools contract calls out
 * — it runs with no conversation in scope, so it speaks via the native [TtsManager] and
 * renders into the activity overlay container (no SYSTEM_ALERT_WINDOW), mirroring
 * TimerOverlayManager.
 *
 * Handles are read through providers so this is robust to component init-ordering and
 * WebView recreation (mirrors the repo's `*Provider` idiom).
 */
class ScheduledActionExecutor(
    private val alertSoundProvider: () -> AlertSoundService?,
    private val ttsProvider: () -> TtsManager?,
    private val overlayContainerProvider: () -> ViewGroup?,
    /** The ONE owner of the centre of the screen (board row 63). This class used to own a private
     *  copy of the queue/preempt/demote policy; the timer's alarm is a second centre-stage modal,
     *  so the policy moved to [CenterStageHost] and this became its first caller rather than the
     *  timer growing a parallel copy. Behaviour is unchanged — see CenterStageHostTest. */
    private val stageHost: CenterStageHost,
    private val chimeName: String = DEFAULT_CHIME
) {
    private val main = Handler(Looper.getMainLooper())
    // One bottom-right corner slot, shared by error cards and DEMOTED fired cards — a new
    // corner card replaces the previous one (they'd overlap in the same corner otherwise).
    private var currentCorner: View? = null

    /** One presentation of a fired action — everything needed to show (and sound) it later.
     *  [withSound] false = chime/TTS already happened (announcements are pre-spoken by the
     *  pipeline; a card re-queued by an alarm preempt already played on first show). */
    private data class Presentation(
        val action: ScheduledAction,
        val isAlarm: Boolean,
        val announcement: Boolean = false,
        val haCommand: Boolean = false,
        val title: String? = null,
        val firedAtMs: Long = System.currentTimeMillis(),
        val withSound: Boolean = true,
    )

    // FIRED-CARD QUEUE (item 13, John 2026-07-18): ONE fired card holds the stage at a time.
    // A fire arriving while a card is up WAITS here (the visible card shows a "+N more"
    // badge); dismiss or the demote timeout reveals the next. Previously a second fire
    // REPLACED the visible card — the first fire's outcome was silently lost.
    // The queue, the preemption rule and the demote clock now live in CenterStageHost.

    fun execute(action: ScheduledAction) {
        Log.i(TAG, "NOTIFY ${action.id}: \"${action.notifyText}\"")
        main.post {
            offer(Presentation(action, isAlarm = action.vernacular == ScheduledAction.VERNACULAR_ALARM))
        }
    }

    /** Hand a fired action to the shared stage. Everything about WHO is visible is the host's. */
    private fun offer(p: Presentation) {
        stageHost.offer(ReminderStageCard(p))
    }

    /**
     * One fired action, as the centre stage sees it.
     *
     * ⚠️ `replayed` is what used to be `withSound = false` on a re-queued presentation: a card
     * bumped by an alarm comes back WITHOUT chiming again, or one interruption sounds like two
     * separate events. The host sets it; this class must not sound on a replay.
     */
    private inner class ReminderStageCard(private val p: Presentation) : StageCard {
        override val isAlarm: Boolean = p.isAlarm

        /** Alarms are exempt from demotion: the modal's Dismiss is what stops the looping sound. */
        override val demoteAfterMs: Long? = if (p.isAlarm) null else DEMOTE_TO_CORNER_MS

        private var view: ReminderAlertView? = null

        override fun createView(container: ViewGroup, onDismiss: () -> Unit): View {
            // No title on plain NOTIFY reminders — the body IS the request text ("CHECK THE
            // OVEN"), so a label title just duplicated it (2026-07-18). Announcement/HA
            // cards keep theirs via [title]: their body is the OUTCOME and needs the context.
            val v = ReminderAlertView(
                container.context, p.action, p.announcement, p.haCommand,
                title = p.title, firedAtMs = p.firedAtMs, onDismiss = onDismiss
            )
            view = v
            return v
        }

        override fun onPresented(replayed: Boolean) {
            if (replayed || !p.withSound || p.announcement) return
            val sound = alertSoundProvider()
            if (p.isAlarm) sound?.startAlarm() else sound?.playChime(chimeName)
            // Brief gap so the sound doesn't clip the first TTS syllable.
            main.postDelayed({ speak(spokenLine(p.action)) }, CHIME_TO_SPEECH_GAP_MS)
        }

        override fun onQueueDepthChanged(waiting: Int) { view?.updateQueueBadge(waiting) }

        /** Demote: centre-stage modal → small bottom-right card, scrim gone, trace kept until ✕. */
        override fun onDemoted() {
            val summary = buildString {
                p.title?.takeIf { it.isNotBlank() }?.let { append("\u201C").append(it).append("\u201D \u2014 ") }
                append(p.action.notifyText.ifBlank { if (p.announcement) "Done" else "Reminder" })
            }
            showCornerCard(summary, p.haCommand, p.firedAtMs, dismissAfterMs = null)
        }

        override fun onDismissed() {
            view = null
            if (p.isAlarm) alertSoundProvider()?.stopAlarm()
        }
    }

    /**
     * Visual-only reminder card for a fired AI-turn (WS5-a): the voice pipeline
     * already spoke the answer, so this shows the SAME reminder chrome (no chime,
     * no TTS) so a scheduled callback reads as a notification, not a conversation.
     *
     * STAYS UP until the user taps Dismiss (2026-07-18) — a fired card that
     * auto-vanished while you were out of the room left no trace the action ran,
     * which is why it now also carries a fired-at timestamp. [title] is the LLM-set
     * label of the original request ("Turn off the string lights") so the outcome
     * ("Turned off the switch") reads with its context.
     */
    fun showAnnouncementCard(
        text: String?,
        isHaCommand: Boolean = false,
        title: String? = null,
        firedAtMs: Long = System.currentTimeMillis(),
    ) {
        val body = text?.takeIf { it.isNotBlank() } ?: return
        main.post {
            val action = ScheduledAction(
                id = "ann_${System.identityHashCode(body)}",
                createdAt = 0L, fireAtEpochMs = 0L, notifyText = body,
            )
            offer(Presentation(action, isAlarm = false, announcement = true, haCommand = isHaCommand,
                title = title, firedAtMs = firedAtMs, withSound = false))
        }
    }

    /**
     * A scheduled action FAILED — small dismissible card, bottom-right (not the center-stage
     * modal: a failure is "you should know", not a demand). Its own view + handle, so it can't
     * be clobbered by (or clobber) a success card.
     *
     * This exists because the AI-turn failure path used to draw NOTHING — it only spoke "Sorry,
     * I couldn't process that", so a scheduled check that failed while you were out of the room
     * (or muted) left zero trace.
     */
    fun showErrorCard(
        text: String?,
        isHaCommand: Boolean = false,
        occurredAtMs: Long = System.currentTimeMillis(),
        dismissAfterMs: Long = ERROR_DISMISS_MS,
    ) {
        val body = text?.takeIf { it.isNotBlank() } ?: return
        Log.w(TAG, "Scheduled action error card: \"$body\"")
        showCornerCard(body, isHaCommand, occurredAtMs, dismissAfterMs)
    }

    /** Bottom-right corner card (ScheduledErrorCard chrome) — used for failures (timed) and as
     *  the DEMOTED resting state of a fired card ([dismissAfterMs] = null → stays until ✕). */
    private fun showCornerCard(message: String, isHaCommand: Boolean, atMs: Long, dismissAfterMs: Long?) {
        main.post {
            val container = overlayContainerProvider()
            if (container == null) {
                Log.w(TAG, "No overlay container — corner card skipped")
                return@post
            }
            dismissCorner()
            val view = ScheduledErrorCard(container.context, message, isHaCommand, atMs) { dismissCorner() }
            currentCorner = view
            container.addView(view)
            // Identity-checked so a delayed dismiss can't kill a NEWER card in the slot.
            if (dismissAfterMs != null) {
                main.postDelayed({ if (currentCorner === view) dismissCorner() }, dismissAfterMs)
            }
        }
    }

    private fun dismissCorner() {
        currentCorner?.let { v -> (v.parent as? ViewGroup)?.removeView(v) }
        currentCorner = null
    }


    private fun speak(text: String) {
        val tts = ttsProvider()?.getTts()
        if (tts == null) {
            Log.w(TAG, "TTS unavailable — cannot speak: $text")
            return
        }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID)
    }

    private fun spokenLine(action: ScheduledAction): String {
        val label = action.notifyText.ifBlank { "this is your reminder" }
        val prefix = action.vernacular.replaceFirstChar { it.uppercase() }
        return "$prefix: $label"
    }

    companion object {
        private const val TAG = "ScheduledActionExecutor"
        private const val DEFAULT_CHIME = "notify_bell_tap"
        private const val CHIME_TO_SPEECH_GAP_MS = 700L
        private const val UTTERANCE_ID = "scheduled_action"

        // Fired SUCCESS cards never fully vanish on their own (2026-07-18): the modal
        // holds the stage briefly, then DEMOTES to a persistent bottom-right corner card
        // (scrim gone) that stays until ✕ — attention first, trace forever.
        const val DEMOTE_TO_CORNER_MS = 45_000L
        // A failure's small corner card keeps a (long) window so it can't become furniture.
        const val ERROR_DISMISS_MS = 60_000L
    }
}
