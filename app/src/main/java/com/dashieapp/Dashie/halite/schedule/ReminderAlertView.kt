package com.dashieapp.Dashie.halite.schedule

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.overlay.AlertCardChrome

/**
 * Full-screen, center-stage alert shown when a scheduled action fires. Stays up until the
 * user taps Dismiss. Added to the activity overlay container (no SYSTEM_ALERT_WINDOW),
 * mirroring TimerOverlayManager. High-contrast (dim scrim + dark card) so it reads on any
 * dashboard theme.
 *
 * Two modes:
 *  - Reminder/alarm (default): "REMINDER"/"ALARM" header, short text ALL-CAPS.
 *  - Announcement ([announcement] = true): a fired AI-turn's answer — "Dashie" header,
 *    natural-case body at a readable size, wider card, and scrollable so a longer answer
 *    (weather, a list) isn't clipped.
 *
 * ## Drawn by [AlertCardChrome] since 2026-09-22 (board row 63)
 *
 * The scrim, the panel, the icon, the eyebrow, the all-caps body, the muted lines and the primary
 * button all come from the chrome now — the same calls the two timer cards make. This file kept
 * its own copy of every one of them for a day after the chrome was extracted, which meant the
 * class written to prevent a second copy *was* the second copy. Nothing failed while that was
 * true, which is the point: drift between two hand-drawn cards shows up as a corner radius or a
 * shade of orange, and no test in this repo asserts either.
 *
 * What is deliberately NOT the chrome's, each for a reason that is about reminders and not about
 * cards, is marked inline below.
 */
class ReminderAlertView(
    context: Context,
    action: ScheduledAction,
    private val announcement: Boolean = false,
    private val haCommand: Boolean = false,
    // LLM-set label of the ORIGINAL request ("Turn off the string lights") — shown as the card
    // title above the icon so the outcome ("Turned off the switch") reads with its context.
    private val title: String? = null,
    // When the action FIRED — cards persist until dismissed, so "when did this happen" matters.
    private val firedAtMs: Long = System.currentTimeMillis(),
    private val onDismiss: () -> Unit
) : FrameLayout(context) {

    private fun dp(v: Int): Int = AlertCardChrome.dp(context, v)

    // Declared BEFORE init so the init block can add it to the card (Kotlin initializes
    // properties and init blocks in declaration order).
    private val queueBadge = AlertCardChrome.muted(context, "").apply { visibility = GONE }

    init {
        // Full-screen, 70% black, at rung 300, swallowing taps. One definition, shared with the
        // timer alarm — this view IS the FrameLayout, hence applyScrim rather than scrimRoot().
        AlertCardChrome.applyScrim(this, ELEVATION_DP)

        val orange = ContextCompat.getColor(context, R.color.dashie_orange)
        val isAlarm = action.vernacular == ScheduledAction.VERNACULAR_ALARM

        val card = AlertCardChrome.card(context)

        // LLM-set request title, above the icon — QUOTED, so it reads as what was asked
        // ("Turn off the dining room light") next to the outcome body ("Turned off the light").
        // NOT AlertCardChrome.title(): that one is the 30sp ALL-CAPS body line. This is a quieter
        // 22sp natural-case line ABOVE the icon, and all-capsing a sentence the user spoke would
        // shout it back at them.
        title?.takeIf { it.isNotBlank() }?.let { t ->
            card.addView(TextView(context).apply {
                text = "“$t”"
                setTextColor(AlertCardChrome.TEXT_PRIMARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) })
        }

        // The HA brand logo keeps its own color; the bell takes the accent. Passing a null tint is
        // how the chrome says "this glyph owns its palette".
        val iconRes = if (haCommand) R.drawable.icon_homeassistant_blue else R.drawable.ic_alert_bell
        card.addView(
            AlertCardChrome.icon(context, iconRes, if (haCommand) null else orange),
            LinearLayout.LayoutParams(dp(52), dp(52)).apply { bottomMargin = dp(8) }
        )

        // No "Home Assistant" text under the HA logo — the logo alone says it (2026-07-18).
        if (!haCommand) {
            val eyebrowText = when {
                announcement -> "Dashie"
                isAlarm -> "ALARM"
                else -> "REMINDER"
            }
            // Letter-spacing is for SPACED CAPS. "Dashie" is a word, not a label, so it is unspaced.
            card.addView(AlertCardChrome.eyebrow(context, eyebrowText, orange, spaced = !announcement))
        }

        val bodyText = action.notifyText.ifBlank {
            when {
                announcement -> "…"
                isAlarm -> "Alarm"
                else -> "Reminder"
            }
        }

        if (announcement) {
            // NOT AlertCardChrome.title(): an announcement is prose, not a label. Natural case at
            // 24sp in the regular weight, and LEFT-aligned when it is Dashie's own answer, because
            // centring body copy reads badly once it runs past a line. An HA ack is always ONE
            // short line ("Turned on String Lights"), so that one stays centred in the 600dp card.
            val body = TextView(context).apply {
                text = bodyText
                setTextColor(AlertCardChrome.TEXT_PRIMARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                typeface = Typeface.DEFAULT
                gravity = if (haCommand) Gravity.CENTER else Gravity.START
                setLineSpacing(0f, 1.18f)
                setPadding(0, dp(14), 0, dp(28))
            }
            // Cap height so a long answer scrolls instead of overflowing the screen.
            val scroll = object : ScrollView(context) {
                override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                    super.onMeasure(
                        widthSpec,
                        MeasureSpec.makeMeasureSpec(dp(480), MeasureSpec.AT_MOST)
                    )
                }
            }.apply { isVerticalScrollBarEnabled = true }
            scroll.addView(body)
            card.addView(scroll, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        } else {
            card.addView(AlertCardChrome.title(context, bodyText).apply {
                setPadding(0, dp(14), 0, dp(28))
            })
        }

        // Fired-at timestamp — the card stays up until dismissed, so say WHEN it happened.
        val time = java.text.SimpleDateFormat("h:mm a", java.util.Locale.US)
            .format(java.util.Date(firedAtMs))
        card.addView(AlertCardChrome.muted(context, time).apply { setPadding(0, 0, 0, dp(16)) })

        card.addView(
            AlertCardChrome.button(context, "Dismiss", orange, primary = true) { onDismiss() }.apply {
                // ⚠️ DELIBERATELY UNDOING the chrome's default, and not as a tidy-up. The chrome
                // makes buttons focusable for the timer alarm, whose +1 min / +5 min / Dismiss row
                // has to be walkable with a Fire TV remote. This card has never had a focusable
                // child, and a focusable view inside a full-screen overlay can take focus off the
                // WebView behind it. Making that change while refactoring would bury a behaviour
                // change in a no-op commit. If the reminder card SHOULD be remote-dismissible —
                // and it probably should — that is its own change, with its own device leg.
                isFocusable = false
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        // Fired-card queue counter (item 13, John 2026-07-18): when more fires are waiting
        // behind this card, say so — dismiss/timeout reveals the next one.
        card.addView(queueBadge, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        // An announcement can be a paragraph, so it gets the wider card; everything else takes the
        // chrome's standard width — the one John called "the same size as the timer ended alert".
        AlertCardChrome.addCard(
            this, card, if (announcement) ANNOUNCEMENT_WIDTH_DP else AlertCardChrome.WIDTH_DP)
    }

    /** Show/refresh the "+N more" counter for fires waiting in the queue behind this card. */
    fun updateQueueBadge(waiting: Int) {
        queueBadge.visibility = if (waiting > 0) VISIBLE else GONE
        if (waiting > 0) queueBadge.text = "+$waiting more"
    }

    companion object {
        /** Rung 300 — above the screensaver/sleep dim (200) and the voice overlay (230). */
        private const val ELEVATION_DP = 300

        /** Prose needs more line than a label does. */
        private const val ANNOUNCEMENT_WIDTH_DP = 600
    }
}
