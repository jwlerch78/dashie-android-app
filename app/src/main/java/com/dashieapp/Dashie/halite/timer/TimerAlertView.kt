package com.dashieapp.Dashie.halite.timer

import android.content.Context
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.overlay.AlertCardChrome

/**
 * The card a finished timer puts on screen: stopwatch, "TIMER", the timer's name, and three ways
 * out — **+1 min**, **+5 min**, **Dismiss** (John, 2026-09-14, ruling 4).
 *
 * ## What this replaces
 *
 * Nothing. A finished timer's only visible signal was the time text flashing white/orange every
 * half second on the running card — which, with two timers minimized, is a flashing number on an
 * anonymous pill and no way to tell which one is ringing. Meanwhile a scheduled *reminder* nobody
 * was waiting on got a full-screen alert. This closes that gap by using the same alert.
 *
 * 📌 **Extending is the one thing a timer needs that a reminder does not** — which is why this is
 * not simply `ReminderAlertView` with a different string. The buttons call back into the JS timer
 * service through `extendTimer`, and that path restarts the SAME timer id rather than creating a
 * new one, so the card updates in place instead of a second card appearing beside a ringing one.
 *
 * ⚠️ **Elevation 300 dp, deliberately equal to the reminder alert** (ruling 3: an alarm may cover a
 * live voice conversation). A ringing alarm you cannot see is worse than an interrupted sentence,
 * and the sound already interrupts. [CenterStageHost][com.dashieapp.Dashie.halite.overlay.CenterStageHost]
 * keeps the two from ever occupying the stage at once.
 */
class TimerAlertView(
    context: Context,
    timerName: String,
    firedAtMs: Long,
    private val onExtend: (seconds: Int) -> Unit,
    private val onDismiss: () -> Unit,
) : FrameLayout(context) {

    companion object {
        const val ELEVATION_DP = 300
        private const val ONE_MINUTE = 60
        private const val FIVE_MINUTES = 300
    }

    private val queueBadge = AlertCardChrome.muted(context, "").apply { visibility = GONE }

    init {
        val orange = ContextCompat.getColor(context, R.color.dashie_orange)

        // Scrim, rung and tap-swallowing from ONE definition, shared with the reminder alert.
        // The tap-swallowing matters more here than anywhere: unlike the "started" card, this one
        // must NOT close on a stray touch — dismissing is what stops the looping sound, so it is a
        // decision, not a gesture.
        AlertCardChrome.applyScrim(this, ELEVATION_DP)

        val card = AlertCardChrome.card(context)

        card.addView(
            AlertCardChrome.icon(context, R.drawable.ic_stopwatch, orange),
            LinearLayout.LayoutParams(
                AlertCardChrome.dp(context, 52), AlertCardChrome.dp(context, 52)
            ).apply { bottomMargin = AlertCardChrome.dp(context, 8) }
        )
        card.addView(AlertCardChrome.eyebrow(context, "TIMER", orange))
        AlertCardChrome.addWithTopMargin(
            card,
            AlertCardChrome.title(context, timerName.ifBlank { "Timer" }),
            14
        )

        // When it went off. The card persists until dismissed, so "how long has this been ringing"
        // is a real question — the same reason ReminderAlertView carries one.
        val time = java.text.SimpleDateFormat("h:mm a", java.util.Locale.US)
            .format(java.util.Date(firedAtMs))
        AlertCardChrome.addWithTopMargin(card, AlertCardChrome.muted(context, time), 20)

        val extendRow = AlertCardChrome.buttonRow(context, listOf(
            AlertCardChrome.button(context, "+1 min", orange, primary = false) { onExtend(ONE_MINUTE) },
            AlertCardChrome.button(context, "+5 min", orange, primary = false) { onExtend(FIVE_MINUTES) },
        ))
        AlertCardChrome.addWithTopMargin(card, extendRow, 20, stretch = true)

        AlertCardChrome.addWithTopMargin(
            card,
            AlertCardChrome.button(context, "Dismiss", orange, primary = true) { onDismiss() },
            12
        )

        AlertCardChrome.addWithTopMargin(card, queueBadge, 12)
        AlertCardChrome.addCard(this, card)
    }

    /** "+N more" when other cards are waiting behind this one — same idiom as the reminder alert. */
    fun updateQueueBadge(waiting: Int) {
        queueBadge.visibility = if (waiting > 0) VISIBLE else GONE
        if (waiting > 0) queueBadge.text = "+$waiting more"
    }
}
