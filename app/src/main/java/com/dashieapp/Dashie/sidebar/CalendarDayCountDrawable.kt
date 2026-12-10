package com.dashieapp.Dashie.sidebar

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import com.dashieapp.Dashie.R

/**
 * The sidebar Week button's icon: the calendar outline ([R.drawable.ic_sidebar_calendar_frame]) with the
 * NUMBER OF DAYS the view shows drawn inside it (John, 2026-09-13 — the four vertical rules did not read
 * as "a week").
 *
 * ── Why a Drawable and not a TextView over the icon ──
 * `SidebarStripView` themes every icon with ONE colour filter on its ImageView (`applyTheme`) and sizes
 * every view icon through its layout params (`applyIconSize`). Living inside that same ImageView, this
 * icon inherits both with no new code path: [setColorFilter] hands the filter to the outline AND the
 * digits, and [draw] scales both from the bounds. A TextView overlay would need its own tint and its own
 * size rule — two more things to keep in step with every other icon.
 *
 * ── Where the number comes from ──
 * Today only the Week button selects an N-day view and it always selects 7, so the count is
 * [DEFAULT_DAY_COUNT] and is not persisted (John's OK, 2026-09-13). The future "press again to change the
 * number of days" feature sets [dayCount] and owns saving the last choice.
 */
class CalendarDayCountDrawable(
    context: Context,
    dayCount: Int = DEFAULT_DAY_COUNT,
) : Drawable() {

    companion object {
        /** A full week — the Week button's only selection today. */
        const val DEFAULT_DAY_COUNT = 7
        const val MIN_DAYS = 1
        /** Two digits is the most the body fits legibly. */
        const val MAX_DAYS = 31

        /** The outline's 24-unit viewport; every measure below is in these units. */
        private const val VIEWPORT = 24f

        /** Vertical centre of the free body: header rule at y 9, bottom edge at y 21. */
        const val BODY_CENTER_Y = 15f

        /** Digit size in viewport units: one digit fills the body; two step down to fit its width. */
        const val TEXT_SIZE_ONE_DIGIT = 11f
        const val TEXT_SIZE_TWO_DIGITS = 9f

        fun clamp(days: Int): Int = days.coerceIn(MIN_DAYS, MAX_DAYS)
    }

    private val frame: Drawable =
        requireNotNull(ContextCompat.getDrawable(context, R.drawable.ic_sidebar_calendar_frame)).mutate()

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        // White like the outline's stroke, so an untinted icon matches it; the theme filter recolours both.
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    private var appliedFilter: ColorFilter? = null

    /** The number shown, clamped to [MIN_DAYS]..[MAX_DAYS]. */
    var dayCount: Int = clamp(dayCount)
        set(value) {
            val clamped = clamp(value)
            if (clamped != field) {
                field = clamped
                invalidateSelf()
            }
        }

    val label: String get() = dayCount.toString()

    override fun onBoundsChange(bounds: Rect) {
        frame.bounds = bounds
    }

    override fun draw(canvas: Canvas) {
        frame.draw(canvas)
        val b = bounds
        if (b.isEmpty) return
        val unit = b.height() / VIEWPORT
        textPaint.textSize = (if (label.length > 1) TEXT_SIZE_TWO_DIGITS else TEXT_SIZE_ONE_DIGIT) * unit
        // Centre the glyph box, not the baseline, on the body centre.
        val metrics = textPaint.fontMetrics
        val baseline = b.top + BODY_CENTER_Y * unit - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText(label, b.exactCenterX(), baseline, textPaint)
    }

    override fun setAlpha(alpha: Int) {
        frame.alpha = alpha
        textPaint.alpha = alpha
        invalidateSelf()
    }

    /** The theme tint: applied to the outline AND the digits, or the number stays white in light mode. */
    override fun setColorFilter(colorFilter: ColorFilter?) {
        appliedFilter = colorFilter
        frame.colorFilter = colorFilter
        textPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    override fun getColorFilter(): ColorFilter? = appliedFilter

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getIntrinsicWidth(): Int = frame.intrinsicWidth

    override fun getIntrinsicHeight(): Int = frame.intrinsicHeight
}
