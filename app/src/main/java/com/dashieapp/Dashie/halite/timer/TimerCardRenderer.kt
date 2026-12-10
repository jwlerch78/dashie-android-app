package com.dashieapp.Dashie.halite.timer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.overlay.AlertCardChrome

/**
 * Draws the running timer — the full card and the floating pill — and nothing else.
 *
 * ## Why this is its own file (board row 63)
 *
 * [TimerCard] was 546 lines doing two unrelated jobs: it was a gesture surface (drag, hit-testing,
 * the Display Size render transform) AND the renderer for two layouts with their own animations.
 * Every visual change had to be made inside the drag code's blast radius. The gesture half stays
 * in [TimerCard]; everything that decides what a pixel looks like is here.
 *
 * ## 🔴 One palette, no theme branch (John, 2026-09-22: *"Yes - always dark."*)
 *
 * Both shapes are dark in both themes. What this replaces was not a coherent light theme: the old
 * card branched on `Configuration.UI_MODE_NIGHT_MASK` — the **Android OS** night mode, not Dashie's
 * own theme — so a household on a light Dashie theme with the tablet OS in dark mode already got a
 * dark timer card on a light dashboard. Two `applyThemeColors` branches and an
 * `onConfigurationChanged` re-render existed to serve that. All of it is gone.
 *
 * ⚠️ **This is user-visible and belongs in the 1.1.6 release note.** A household running the tablet
 * OS in light mode has a white timer card today and will get a dark one.
 *
 * ## Why the colors live in Kotlin and not in the layout XML
 *
 * The two layouts carry **structure and dimensions only**. Every color is in [Palette], so there is
 * one holder rather than a set of hex literals spread across two XML files and this class — and so
 * the panel and quiet-button shades can be *taken from* [AlertCardChrome] rather than re-typed next
 * to it. The centre-stage alert cards and the running card are one design system; a second copy of
 * `#1E1E1E` is how they stop being one. The cost is that Android Studio's layout preview shows the
 * cards uncolored, which is the right trade for two files nobody previews.
 */
class TimerCardRenderer(
    private val root: ViewGroup,
    private val callbacks: Callbacks
) {

    /** What the card's controls ask the world to do. [TimerCard] supplies the timer id. */
    interface Callbacks {
        fun onPauseResume()
        fun onCancel()
        fun onMinimizeExpand()
    }

    /**
     * Every color the running timer uses, dark-only.
     *
     * The panel and the quiet button are [AlertCardChrome]'s, deliberately: the running card, the
     * "Timer started" card and the alarm are the same surface at three sizes.
     */
    object Palette {
        val CARD_BG = AlertCardChrome.CARD_BG                  // #1E1E1E
        val BUTTON_QUIET = AlertCardChrome.BUTTON_QUIET_BG     // #2E2E2E
        val TEXT_PRIMARY = AlertCardChrome.TEXT_PRIMARY        // white

        /** The pill floats over the dashboard, so it is 95% opaque and carries a hairline edge. */
        const val FLOAT_BG = 0xF21E1E1E.toInt()
        const val FLOAT_BORDER = 0xFF3A3A3A.toInt()

        /** Card label grey. Lighter than the alert card's muted line — it is a heading, not an aside. */
        const val LABEL = 0xFFB0B0B0.toInt()

        /** The "(5 MIN)" suffix, a step quieter than the name it follows. */
        const val LABEL_SUFFIX = 0xFF8A8A8A.toInt()

        const val PROGRESS_TRACK = 0xFF333333.toInt()

        /** The completed-state flash, unchanged from the card this replaces. */
        const val FLASH = 0xFFFF6B00.toInt()
    }

    private val context: Context = root.context
    private val accent: Int = ContextCompat.getColor(context, R.color.dashie_orange)

    private var isFloat = false
    private var timeText: TextView? = null
    private var progressBar: ProgressBar? = null
    private var pauseResume: TextView? = null

    /** Views that must receive a tap rather than start a drag. Empty on the pill — see [TimerCard]. */
    var interactiveViews: List<View> = emptyList()
        private set

    private var pulsingAnimator: ValueAnimator? = null
    private var flashingAnimator: ValueAnimator? = null

    /** Inflate the shape [data] calls for. Call when the shape changes; [update] for everything else. */
    fun render(data: TimerData) {
        stopPulsing()
        stopFlashing()
        root.removeAllViews()
        isFloat = data.isMinimized
        if (isFloat) renderFloat(data) else renderExpanded(data)
        update(data)
    }

    /** Refresh text, progress and animation state without re-inflating. */
    fun update(data: TimerData) {
        timeText?.text = data.formatTime()
        progressBar?.progress = data.remainingPercent()
        if (!isFloat) applyPauseResumeAffordance(data)
        applyStateAnimation(data)
    }

    fun destroy() {
        stopPulsing()
        stopFlashing()
    }

    // ── the full card ────────────────────────────────────────────────────────────────────────

    private fun renderExpanded(data: TimerData) {
        val view = LayoutInflater.from(context).inflate(R.layout.timer_card_expanded, root, true)
        val card = view.findViewById<LinearLayout>(R.id.timer_card_content)
        surface(card, radiusDp = 24, fill = Palette.CARD_BG, borderColor = null)

        view.findViewById<android.widget.ImageView>(R.id.timer_icon).setColorFilter(accent)

        // "TIMER 1" with "5 MIN" beneath it, beside the icon (John, 2026-09-23). They were one
        // "TIMER 1 · 5 MIN" line; splitting them is what lets the header sit next to the icon
        // instead of under it.
        view.findViewById<TextView>(R.id.timer_eyebrow).apply {
            text = slotFor(data)
            setTextColor(accent)
        }

        // The duration is HIDDEN, not blank, when the JS label carries no parenthetical — an
        // empty TextView would still take its line and its 3dp margin, pushing "TIMER 1" off the
        // icon's centre for exactly the timers that have least to say.
        view.findViewById<TextView>(R.id.timer_duration).apply {
            val d = durationFor(data)
            if (d == null) visibility = View.GONE else {
                visibility = View.VISIBLE
                text = d
                setTextColor(accent)
            }
        }

        // The user's NAME for it. Hidden when there isn't one — an unnamed timer would otherwise
        // repeat "TIMER 1" twice, once as the eyebrow and once as a 30sp heading.
        view.findViewById<TextView>(R.id.timer_label).apply {
            val named = describedName(data)
            if (named == null) visibility = View.GONE else {
                visibility = View.VISIBLE
                text = named
                setTextColor(Palette.TEXT_PRIMARY)
            }
        }

        timeText = view.findViewById<TextView>(R.id.timer_time).apply {
            setTextColor(Palette.TEXT_PRIMARY)
        }

        pauseResume = control(view, R.id.timer_pause_resume, primary = true) { callbacks.onPauseResume() }
        val cancel = control(view, R.id.timer_cancel, primary = false) { callbacks.onCancel() }
        val minimize = control(view, R.id.timer_minimize, primary = false) { callbacks.onMinimizeExpand() }
        interactiveViews = listOf(pauseResume!!, cancel, minimize)

        progressBar = progress(view, R.id.timer_progress)
    }

    /**
     * One of the row-of-three controls (ruling 1: *"All three controls sit together, each labeled"*).
     *
     * They are `TextView`s with a `drawableTop`, not `Button`s: a themed `Button` carries its own
     * insets and minimum width, which would break a row of three equal-weight cells at 360 dp.
     */
    private fun control(root: View, id: Int, primary: Boolean, onClick: () -> Unit): TextView =
        root.findViewById<TextView>(id).apply {
            setTextColor(Palette.TEXT_PRIMARY)
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(Palette.TEXT_PRIMARY)
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (primary) accent else Palette.BUTTON_QUIET)
            }
            setOnClickListener { onClick() }
        }

    /** Pause ⇄ Resume is a label change as well as an icon change — a labeled control has to say so. */
    private fun applyPauseResumeAffordance(data: TimerData) {
        val paused = data.state == TimerState.PAUSED
        pauseResume?.apply {
            text = context.getString(if (paused) R.string.timer_resume else R.string.timer_pause)
            // ⚠️ TOP, matching the XML's drawableTop. Argument order is (start, top, end,
            // bottom) and this call OVERWRITES whatever the XML set, so this view's drawable
            // position is decided HERE, not in the layout. When these two disagree, Pause alone
            // renders differently from Cancel and Minimize and only a screenshot shows it.
            setCompoundDrawablesRelativeWithIntrinsicBounds(
                0, if (paused) R.drawable.ic_play else R.drawable.ic_pause, 0, 0
            )
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(Palette.TEXT_PRIMARY)
        }
    }

    // ── the floating pill (ruling 2, option C) ───────────────────────────────────────────────

    /**
     * 🔴 **No expand button, on purpose** — the design's words: *"a tap anywhere on the pill opens
     * it, so it carries no icon."* That makes [TimerCard]'s tap-without-drag handling load-bearing:
     * it is the pill's ONLY way back to the full card. `TimerCardTapTest` fences it.
     */
    private fun renderFloat(data: TimerData) {
        val view = LayoutInflater.from(context).inflate(R.layout.timer_card_float, root, true)
        val pill = view.findViewById<LinearLayout>(R.id.timer_float_content)
        surface(pill, radiusDp = 14, fill = Palette.FLOAT_BG, borderColor = Palette.FLOAT_BORDER)

        view.findViewById<TextView>(R.id.timer_slot_badge_float).apply {
            text = data.slot.toString()
            setTextColor(Palette.TEXT_PRIMARY)
        }
        view.findViewById<TextView>(R.id.timer_label_float).apply {
            text = nameOf(data)
            setTextColor(Palette.LABEL)
        }
        timeText = view.findViewById<TextView>(R.id.timer_time_float).apply {
            setTextColor(Palette.TEXT_PRIMARY)
        }
        progressBar = progress(view, R.id.timer_progress_float)
        pauseResume = null
        interactiveViews = emptyList()
    }

    // ── shared drawing ───────────────────────────────────────────────────────────────────────

    /**
     * The rounded panel. `clipToOutline` is what keeps the progress bar's bottom corners inside the
     * card's radius — the CSS design gets this from `overflow: hidden`, and without it the bar
     * draws a square edge past a rounded one.
     */
    private fun surface(view: View, radiusDp: Int, fill: Int, borderColor: Int?) {
        view.background = GradientDrawable().apply {
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
            borderColor?.let { setStroke(dp(1), it) }
        }
        view.clipToOutline = true
    }

    /** Track + accent fill, built here so the two bars cannot drift apart. */
    private fun progress(root: View, id: Int): ProgressBar =
        root.findViewById<ProgressBar>(id).apply {
            max = 100
            isIndeterminate = false
            progressDrawable = LayerDrawable(
                arrayOf(
                    GradientDrawable().apply { setColor(Palette.PROGRESS_TRACK) },
                    ClipDrawable(
                        GradientDrawable().apply { setColor(accent) },
                        Gravity.START,
                        ClipDrawable.HORIZONTAL
                    )
                )
            ).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
        }

    /** "PASTA" — the user's name for it, else "Timer 3". Uppercase; the design sets it in caps. */
    private fun nameOf(data: TimerData): String {
        val described = data.description?.takeIf { it.isNotEmpty() && it != "null" }
        if (described != null) return described.uppercase()
        val label = data.label.takeIf { it.isNotEmpty() && it != "null" } ?: "Timer ${data.slot}"
        return label.substringBefore(" (").uppercase()
    }

    /** The user's own name for this timer, or null when they never gave it one. */
    private fun describedName(data: TimerData): String? =
        data.description?.takeIf { it.isNotEmpty() && it != "null" }?.uppercase()

    /** "TIMER 1" — the slot, which is the card's heading when the user gave it no name. */
    private fun slotFor(data: TimerData): String = "TIMER ${data.slot}"

    /**
     * "5 MIN" — the duration the timer was SET for, or null when the JS label carries no
     * parenthetical to read it out of.
     *
     * ⚠️ Null and "" are deliberately the same answer here. A label of `"Pasta ()"` yields an
     * empty duration, and rendering that as a visible empty line is indistinguishable from a
     * layout bug — so the caller hides the view in both cases rather than trusting the string.
     */
    private fun durationFor(data: TimerData): String? {
        val parenIdx = data.label.indexOf(" (")
        if (parenIdx < 0) return null
        return data.label.substring(parenIdx + 2).removeSuffix(")").trim().uppercase()
            .takeIf { it.isNotEmpty() }
    }

    // ── state animations (A2: paused keeps today's slow pulse) ───────────────────────────────

    private fun applyStateAnimation(data: TimerData) {
        when (data.state) {
            TimerState.PAUSED -> { stopFlashing(); startPulsing() }
            TimerState.COMPLETED -> { stopPulsing(); root.alpha = 1f; startFlashing() }
            else -> { stopPulsing(); stopFlashing(); root.alpha = 1f }
        }
    }

    private fun startPulsing() {
        if (pulsingAnimator?.isRunning == true) return
        pulsingAnimator = ValueAnimator.ofFloat(0.4f, 1.0f).apply {
            duration = 2000
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener { timeText?.alpha = it.animatedValue as Float }
            start()
        }
    }

    private fun stopPulsing() {
        pulsingAnimator?.cancel()
        pulsingAnimator = null
        timeText?.alpha = 1f
    }

    private fun startFlashing() {
        if (flashingAnimator?.isRunning == true) return
        flashingAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 500
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener {
                val fraction = it.animatedValue as Float
                timeText?.setTextColor(if (fraction < 0.5f) Palette.TEXT_PRIMARY else Palette.FLASH)
            }
            start()
        }
    }

    private fun stopFlashing() {
        flashingAnimator?.cancel()
        flashingAnimator = null
        timeText?.setTextColor(Palette.TEXT_PRIMARY)
    }

    private fun dp(value: Int): Int = AlertCardChrome.dp(context, value)
}
