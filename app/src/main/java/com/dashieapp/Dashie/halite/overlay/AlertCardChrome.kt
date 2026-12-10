package com.dashieapp.Dashie.halite.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The dark centre-stage card every full-screen alert is drawn on: scrim, rounded panel, icon,
 * eyebrow, body, and a row of buttons.
 *
 * ## Why this is shared (board row 63)
 *
 * `ReminderAlertView` already drew this exact card. The timer's "Timer started" and its alarm are
 * the same card with a different label and different buttons — John's words for the start card
 * were *"the same size as the 'timer ended' alert"*, which is a statement that they are one shape,
 * not three. Drawn separately they would drift in the way that is hardest to notice and most
 * obvious on screen: a corner radius here, a scrim opacity there, three shades of the same orange.
 *
 * ⚠️ **This paragraph was true as an intention and false as a description for one day, and that is
 * worth leaving written down.** The chrome shipped with the two timer cards while
 * `ReminderAlertView` still drew its own `#1E1E1E` at radius 24 — so the file that exists to stop
 * a second copy WAS the second copy, under a doc comment asserting it wasn't. Nothing failed:
 * every test passed, both cards rendered, and the only way to notice was to go and check the claim.
 * A comment that says a seam is closed is not evidence that it is; `lint:discovery` does not read
 * prose, and neither does a green suite.
 *
 * 🔴 **It is ALWAYS DARK, in both themes** (John, 2026-09-22: *"Yes - always dark."*). The reminder
 * card was already hardcoded `#1E1E1E`; the timer card used to branch on the Android OS night mode,
 * which is not Dashie's theme — so a household on a light Dashie theme with the tablet OS in dark
 * mode already got a dark timer card on a light dashboard. One palette replaces an inconsistent
 * one. See `ScreensaverPreferences.brightnessWakeLux`'s neighbour note for the release-note line.
 *
 * ⚠️ Elevation is the CALLER's, not this class's: the ladder is a shared resource and every rung
 * is a decision about who may cover whom. Scrim opacity likewise — the start card replaces the
 * voice overlay's dim rather than stacking a second one on top of it.
 */
object AlertCardChrome {

    /** Panel, text and accent colors. Dark in both themes, on purpose — see the class doc. */
    const val CARD_BG = 0xFF1E1E1E.toInt()
    const val SCRIM = 0xB3000000.toInt()          // 70% black
    const val TEXT_PRIMARY = Color.WHITE
    const val TEXT_MUTED = 0xFF9E9E9E.toInt()
    const val BUTTON_QUIET_BG = 0xFF2E2E2E.toInt()

    const val WIDTH_DP = 440

    fun dp(v: View, value: Int): Int = dp(v.context, value)

    fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), context.resources.displayMetrics
        ).toInt()

    /**
     * The full-screen scrim root. [elevationDp] is the caller's rung on the ladder.
     *
     * `isClickable = true` swallows taps so they cannot fall through to the dashboard behind — a
     * modal that lets you press what it is covering is not a modal.
     */
    fun scrimRoot(context: Context, elevationDp: Int): FrameLayout =
        FrameLayout(context).apply { applyScrim(this, elevationDp) }

    /**
     * Make an EXISTING FrameLayout the scrim root.
     *
     * [ReminderAlertView] *is* its own FrameLayout rather than holding one, so it cannot take
     * [scrimRoot]'s return value — and without this it would keep its own copy of the three
     * values that decide what a modal is. `scrimRoot` now delegates here, so there is one
     * definition of "full-screen, 70% black, at this rung, swallows taps" and not two.
     */
    fun applyScrim(root: FrameLayout, elevationDp: Int) {
        root.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        )
        root.setBackgroundColor(SCRIM)
        root.elevation = dp(root.context, elevationDp).toFloat()
        root.isClickable = true
    }

    /** The rounded dark panel that holds the content. Add it to a [scrimRoot]. */
    fun card(context: Context): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(context, 36), dp(context, 32), dp(context, 36), dp(context, 32))
            background = GradientDrawable().apply {
                cornerRadius = dp(context, 24).toFloat()
                setColor(CARD_BG)
            }
        }

    /** Centre the [card] in the [root] at the standard width. */
    fun addCard(root: FrameLayout, card: View, widthDp: Int = WIDTH_DP) {
        root.addView(
            card,
            FrameLayout.LayoutParams(dp(root.context, widthDp), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )
    }

    /** The tinted glyph above the eyebrow (bell for a reminder, stopwatch for a timer). */
    fun icon(context: Context, resId: Int, tint: Int?): ImageView =
        ImageView(context).apply {
            setImageResource(resId)
            tint?.let { setColorFilter(it) }
        }

    /** Small spaced caps above the body — "REMINDER", "TIMER", "TIMER STARTED". */
    fun eyebrow(context: Context, text: String, color: Int, spaced: Boolean = true): TextView =
        TextView(context).apply {
            this.text = text
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            if (spaced) letterSpacing = 0.08f
        }

    /** The large all-caps line — the reminder text, or a timer's name. */
    fun title(context: Context, text: String): TextView =
        TextView(context).apply {
            this.text = text
            isAllCaps = true
            setTextColor(TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.18f)
        }

    /** Grey supporting line — a fired-at time, a hint, a queue counter. */
    fun muted(context: Context, text: String, sizeSp: Float = 14f): TextView =
        TextView(context).apply {
            this.text = text
            setTextColor(TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            gravity = Gravity.CENTER
        }

    /**
     * A card button. [primary] fills with [accent]; otherwise it is the quiet grey.
     * `isAllCaps = false` throughout — these read as words, not shouting.
     */
    fun button(context: Context, text: String, accent: Int, primary: Boolean, onClick: () -> Unit): Button =
        Button(context).apply {
            this.text = text
            isAllCaps = false
            setTextColor(TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (primary) 20f else 18f)
            val padH = if (primary) 56 else 24
            val padV = if (primary) 18 else 14
            setPadding(dp(context, padH), dp(context, padV), dp(context, padH), dp(context, padV))
            background = GradientDrawable().apply {
                cornerRadius = dp(context, if (primary) 16 else 14).toFloat()
                setColor(if (primary) accent else BUTTON_QUIET_BG)
            }
            isFocusable = true
            setOnClickListener { onClick() }
        }

    /** A horizontal row of equally-weighted buttons (the alarm's +1 min / +5 min pair). */
    fun buttonRow(context: Context, buttons: List<View>): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            buttons.forEachIndexed { i, b ->
                addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i > 0) marginStart = dp(context, 12)
                })
            }
        }

    /** Vertical spacing helper so callers do not each invent their own margins. */
    fun addWithTopMargin(parent: LinearLayout, child: View, topDp: Int, stretch: Boolean = false) {
        val width = if (stretch) LinearLayout.LayoutParams.MATCH_PARENT else LinearLayout.LayoutParams.WRAP_CONTENT
        parent.addView(child, LinearLayout.LayoutParams(width, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(parent.context, topDp)
        })
    }
}
