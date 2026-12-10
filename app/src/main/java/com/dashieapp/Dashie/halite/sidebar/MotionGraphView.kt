package com.dashieapp.Dashie.halite.sidebar

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

/**
 * Custom view that displays a real-time motion score graph.
 * Shows the last 5 seconds of motion data with:
 * - X axis: time in seconds (0-5)
 * - Y axis: motion score percentage (0-20%)
 * - Dotted horizontal line showing current threshold
 * - Filled area under the motion curve
 */
class MotionGraphView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        private const val GRAPH_DURATION_MS = 5000L  // Show last 5 seconds
        private const val MAX_DATA_POINTS = 100     // Max points to store
        private const val Y_AXIS_MAX = 20.0         // Max Y value (20%)
        // Shared by onDraw and valueAtY so a drag lands on the line the user sees.
        private const val PADDING_TOP = 12f
        private const val PADDING_BOTTOM = 20f      // Space for X axis label
    }

    // Data storage: timestamp to motion score
    private val dataPoints = mutableListOf<Pair<Long, Double>>()

    // Current threshold, in whatever unit the caller is plotting (percent for the camera
    // dialog, lux for the light one).
    private var thresholdPercent: Double = 5.0

    /**
     * Y-axis ceiling and threshold label, both settable so ONE view can serve two calibrations
     * (board D-027). Defaults reproduce the camera dialog exactly — percent scores capped at 20%
     * — so adding the light dialog cannot move a pixel in the camera one.
     */
    private var yAxisMax: Double = Y_AXIS_MAX
    private var thresholdLabel: (Double) -> String = { "${String.format("%.1f", it)}%" }

    // Paints
    private val linePaint = Paint().apply {
        color = Color.parseColor("#FF9500")  // Dashie orange
        strokeWidth = 2f
        style = Paint.Style.STROKE
        isAntiAlias = true
    }

    private val fillPaint = Paint().apply {
        color = Color.parseColor("#40FF9500")  // Dashie orange with 25% alpha
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val thresholdPaint = Paint().apply {
        color = Color.parseColor("#4CAF50")  // Green
        strokeWidth = 1.5f
        style = Paint.Style.STROKE
        isAntiAlias = true
        pathEffect = DashPathEffect(floatArrayOf(6f, 6f), 0f)  // Dotted line
    }

    private val axisPaint = Paint().apply {
        color = Color.parseColor("#666666")  // Gray
        strokeWidth = 1f
        style = Paint.Style.STROKE
        isAntiAlias = true
    }

    private val labelPaint = Paint().apply {
        color = Color.parseColor("#999999")  // Light gray
        textSize = 14f  // Smaller font
        isAntiAlias = true
    }

    private val thresholdLabelPaint = Paint().apply {
        color = Color.parseColor("#4CAF50")  // Green
        textSize = 12f  // Smaller font
        isAntiAlias = true
    }

    private val linePath = Path()
    private val fillPath = Path()

    /**
     * Add a new motion score data point.
     * @param score Motion score percentage (0-100)
     */
    fun addDataPoint(score: Double) {
        val now = System.currentTimeMillis()
        dataPoints.add(Pair(now, score))

        // Remove old data points (older than 5 seconds)
        val cutoff = now - GRAPH_DURATION_MS
        dataPoints.removeAll { it.first < cutoff }

        // Limit total points for performance
        while (dataPoints.size > MAX_DATA_POINTS) {
            dataPoints.removeAt(0)
        }

        invalidate()
    }

    /**
     * Plot in a different unit and range. Call before feeding data.
     *
     * @param max Y-axis ceiling in the caller's unit.
     * @param label renders the threshold caption — e.g. `{ "${it.toInt()} lux" }`.
     *
     * ⚠️ Additive on purpose: the camera dialog calls neither of these and keeps percent/20.0.
     */
    fun setScale(max: Double, label: (Double) -> String) {
        yAxisMax = max
        thresholdLabel = label
        invalidate()
    }

    /** Set the threshold line in the caller's own unit (lux), rather than tenths of a percent. */
    fun setThresholdValue(value: Double) {
        thresholdPercent = value
        invalidate()
    }

    /**
     * Set the threshold line position.
     * @param thresholdTenths Threshold in tenths (e.g., 50 for 5.0%)
     */
    fun setThreshold(thresholdTenths: Int) {
        thresholdPercent = thresholdTenths / 10.0
        invalidate()
    }

    /**
     * The value a touch at [touchY] corresponds to, clamped to the axis.
     *
     * 🔴 THE GEOMETRY LIVES HERE AND ONLY HERE (board D-027). The light calibration dialog lets
     * the user DRAG the threshold line, which needs the inverse of the y mapping in [onDraw].
     * Computing it in the dialog would be a second copy of this view's padding constants — and
     * the first time someone nudged the padding, the line would land where the finger was not.
     * Kept in sync by construction: both directions read the same fields.
     */
    fun valueAtY(touchY: Float): Double {
        val graphTop = PADDING_TOP
        val graphBottom = height.toFloat() - PADDING_BOTTOM
        val graphHeight = (graphBottom - graphTop).coerceAtLeast(1f)
        val fraction = ((graphBottom - touchY) / graphHeight).coerceIn(0f, 1f)
        return fraction * yAxisMax
    }

    /**
     * Clear all data points.
     */
    fun clear() {
        dataPoints.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()
        val paddingLeft = 8f   // Minimal left padding
        val paddingRight = 8f  // Minimal right padding
        val paddingTop = PADDING_TOP
        val paddingBottom = PADDING_BOTTOM
        val yLabelWidth = 18f  // Space for Y axis labels
        val graphLeft = paddingLeft + yLabelWidth
        val graphRight = w - paddingRight
        val graphTop = paddingTop
        val graphBottom = h - paddingBottom
        val graphWidth = graphRight - graphLeft
        val graphHeight = graphBottom - graphTop

        // Draw Y axis
        canvas.drawLine(graphLeft, graphTop, graphLeft, graphBottom, axisPaint)

        // Draw X axis
        canvas.drawLine(graphLeft, graphBottom, graphRight, graphBottom, axisPaint)

        // Draw Y axis labels (0%, 10%, 20%) - smaller, closer to axis
        labelPaint.textAlign = Paint.Align.RIGHT
        // 🔴 Y LABELS FOLLOW yAxisMax. They used to be the literals "0"/"10"/"20", which was fine
        // while 20.0 was the only scale — and became a LIE the moment the light dialog set 500:
        // the axis read 0–20 while the trace was plotted against 0–500, so a user reading the
        // graph would have mis-set the very threshold this dialog exists to set. Caught by
        // looking at the rendered dialog on a device, not by reading this file.
        val midLabel = (yAxisMax / 2)
        fun axisLabel(v: Double) = if (v >= 10) v.toInt().toString() else String.format("%.1f", v)
        canvas.drawText("0", graphLeft - 3f, graphBottom + 4f, labelPaint)
        canvas.drawText(axisLabel(midLabel), graphLeft - 3f, graphTop + graphHeight / 2 + 4f, labelPaint)
        canvas.drawText(axisLabel(yAxisMax), graphLeft - 3f, graphTop + 4f, labelPaint)

        // X axis label: "5s" sits on the RIGHT, which is the OLDEST edge — five seconds ago.
        // Time runs right-to-left in this graph; see the x mapping below.
        labelPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("5s", graphRight, graphBottom + 14f, labelPaint)

        // Draw threshold line
        val thresholdY = graphBottom - (thresholdPercent / yAxisMax * graphHeight).toFloat()
        if (thresholdY >= graphTop && thresholdY <= graphBottom) {
            canvas.drawLine(graphLeft, thresholdY, graphRight, thresholdY, thresholdPaint)
            // Draw threshold label inside graph area, on the right
            thresholdLabelPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(thresholdLabel(thresholdPercent), graphRight - 3f, thresholdY - 3f, thresholdLabelPaint)
        }

        // Draw motion data
        if (dataPoints.size >= 2) {
            val now = System.currentTimeMillis()
            val startTime = now - GRAPH_DURATION_MS

            linePath.reset()
            fillPath.reset()
            var firstPoint = true

            for ((timestamp, score) in dataPoints) {
                // Calculate X position (time)
                val timeOffset = timestamp - startTime
                val xPercent = timeOffset.toFloat() / GRAPH_DURATION_MS
                // 🔴 NEWEST DATA IS ON THE LEFT, AND THAT IS DELIBERATE (John, 2026-09-21).
                // The newest sample has timeOffset ≈ GRAPH_DURATION_MS ⇒ xPercent ≈ 1 ⇒ x ≈
                // graphLeft. The old comment here read "Invert so newer is on right", which is
                // the opposite of what this line does, and the "5s" label above was annotated
                // "(newer data)" on the oldest edge — so BOTH comments described a graph that
                // was never drawn.
                // ⚠️ Do not "fix" this to right-to-left. It was ruled on for consistency with the
                // camera calibration dialog, and this view is shared: reversing it silently
                // changes both dialogs at once.
                val x = graphLeft + (1 - xPercent) * graphWidth

                // Calculate Y position (score, capped at Y_AXIS_MAX)
                val cappedScore = score.coerceAtMost(yAxisMax)
                val y = graphBottom - (cappedScore / yAxisMax * graphHeight).toFloat()

                if (firstPoint) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, graphBottom)
                    fillPath.lineTo(x, y)
                    firstPoint = false
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }

            // Close fill path
            if (dataPoints.isNotEmpty()) {
                val lastPoint = dataPoints.last()
                val lastTimeOffset = lastPoint.first - startTime
                val lastXPercent = lastTimeOffset.toFloat() / GRAPH_DURATION_MS
                val lastX = graphLeft + (1 - lastXPercent) * graphWidth
                fillPath.lineTo(lastX, graphBottom)
                fillPath.close()
            }

            // Draw fill first, then line on top
            canvas.drawPath(fillPath, fillPaint)
            canvas.drawPath(linePath, linePaint)
        }
    }
}
