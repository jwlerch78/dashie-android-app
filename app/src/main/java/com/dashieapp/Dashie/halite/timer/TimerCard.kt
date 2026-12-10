package com.dashieapp.Dashie.halite.timer

import android.content.Context
import android.graphics.PointF
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.dashieapp.Dashie.halite.preferences.DisplaySizeScale

/**
 * The running timer's gesture surface: drag-to-reposition, tap routing, and the Display Size
 * render transform. Everything visual belongs to [TimerCardRenderer].
 *
 * Uses Activity-level views (`FrameLayout.LayoutParams`) rather than WindowManager overlays, so no
 * SYSTEM_ALERT_WINDOW permission is needed.
 *
 * ## What moved out (board row 63)
 *
 * This file was 546 lines and owned both halves of the card: the drag machinery below AND two
 * layouts, two theme branches and three animators. A visual change could not be made without
 * editing around `dispatchTouchEvent`. The renderer now owns the pixels; this owns the finger.
 */
class TimerCard(
    context: Context,
    private val overlayContainer: ViewGroup,
    initialData: TimerData,
    private val onPositionChanged: (String, Int, Int) -> Unit,
    private val onPauseResume: (String) -> Unit,
    private val onCancel: (String) -> Unit,
    private val onMinimizeExpand: (String) -> Unit
) : FrameLayout(context) {

    companion object {
        private const val TAG = "TimerCard"

        /** The full card's design width — AlertCardChrome's 440, shared with the alert cards. */
        const val CARD_WIDTH_DP = 440

        /** The floating pill's design width. */
        const val PILL_WIDTH_DP = 240
    }

    private var timerData: TimerData = initialData
    val cardLayoutParams: FrameLayout.LayoutParams

    private val renderer = TimerCardRenderer(this, object : TimerCardRenderer.Callbacks {
        override fun onPauseResume() {
            Log.i(TAG, "⏱️ Pause/Resume for timer ${timerData.id}")
            this@TimerCard.onPauseResume(timerData.id)
        }

        override fun onCancel() {
            Log.i(TAG, "⏱️ Cancel for timer ${timerData.id}")
            this@TimerCard.onCancel(timerData.id)
        }

        override fun onMinimizeExpand() {
            Log.i(TAG, "⏱️ Minimize/Expand for timer ${timerData.id}")
            this@TimerCard.onMinimizeExpand(timerData.id)
        }
    })

    // Drag state
    private var isDragging = false
    private val dragOffset = PointF(0f, 0f)
    private var dragStartTime = 0L
    private var touchStartedOnButton = false

    // Current position (for drag handling)
    private var currentX = 0
    private var currentY = 0

    init {
        // 🔴 THE WIDTH LIVES HERE, NOT IN THE LAYOUTS. Both layouts are match_parent now, because
        // the same card has to be its design width on the dashboard AND fit the screensaver's
        // right sidebar, which is a PERCENTAGE of screen width and so differs per device. A
        // hard-coded width in the XML cannot do both — that is why the card ran off the edge of
        // the sidebar on the Samsung (John's screenshot, 2026-09-23).
        cardLayoutParams = FrameLayout.LayoutParams(
            naturalWidthPx(),
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        // Honor the widget_zoom knob (no-op at 100%). The card's content is XML-inflated, so scale
        // the whole view as a render transform — uniform (text + buttons + badge) without touching
        // the layout's sp values. Pivot top-left matches the TOP|START anchor so the card grows
        // down-right from its positioned corner rather than drifting off-screen.
        val zoomScale = DisplaySizeScale.scale(context)
        if (zoomScale != 1f) {
            pivotX = 0f
            pivotY = 0f
            scaleX = zoomScale
            scaleY = zoomScale
        }

        renderer.render(timerData)
    }

    /** Update timer data and refresh the display, re-inflating only if the shape changed. */
    fun updateTimer(newData: TimerData) {
        val shapeChanged = timerData.isMinimized != newData.isMinimized
        timerData = newData
        if (shapeChanged) renderer.render(timerData) else renderer.update(timerData)
    }

    /** Set position of the timer card using margins */
    fun setPosition(x: Int, y: Int) {
        currentX = x
        currentY = y
        cardLayoutParams.leftMargin = x
        cardLayoutParams.topMargin = y
        layoutParams = cardLayoutParams
        requestLayout()
    }

    /**
     * Is this touch on one of the renderer's controls?
     *
     * Hit-tests in SCREEN coordinates so the widget_zoom render-transform (scaleX/scaleY on this
     * card) is handled correctly. `getLocationOnScreen()` already reflects the scaled visual
     * position, and a control's visual size is its layout size times the card scale. An older
     * version mixed `event.x/y` (delivered in the card's UNSCALED local space) with scaled window
     * offsets, so once scaleX != 1 every hit-rect was misplaced and taps fell through to drag
     * handling. At scale 1.0 this is equivalent.
     */
    private fun isTouchOnButton(event: MotionEvent): Boolean {
        val s = scaleX.takeIf { it > 0f } ?: 1f
        val rawX = event.rawX
        val rawY = event.rawY

        for (button in renderer.interactiveViews) {
            if (button.visibility == VISIBLE) {
                val location = IntArray(2)
                button.getLocationOnScreen(location)
                val bw = button.width * s
                val bh = button.height * s

                if (rawX >= location[0] && rawX <= location[0] + bw &&
                    rawY >= location[1] && rawY <= location[1] + bh) {
                    Log.i(TAG, "⏱️ Touch detected on control: ${button.contentDescription}")
                    return true
                }
            }
        }
        return false
    }

    /**
     * Dispatch touch events - allows us to control whether children get events.
     *
     * 🔴 The tap-without-drag branch on ACTION_UP is the FLOATING PILL'S ONLY WAY BACK to the full
     * card. Option C carries no expand icon by design (*"a tap anywhere on the pill opens it"*), so
     * deleting or narrowing this leaves a minimized timer that can never be reopened — and the app
     * minimizes timers on its own at three. `TimerCardTapTest` fences it.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                touchStartedOnButton = isTouchOnButton(event)

                if (touchStartedOnButton) {
                    Log.i(TAG, "⏱️ Touch started on control - dispatching to children")
                    // Let the child control handle this touch sequence
                    return super.dispatchTouchEvent(event)
                }

                // Not on a control - handle for dragging
                isDragging = false
                dragStartTime = System.currentTimeMillis()

                // 🔴 RE-READ THE LIVE POSITION FIRST (John, 2026-09-23: *"when i go to drag it to a
                // new location, it 'jumps' to the left"*). currentX/currentY are this view's own
                // cached idea of where it is, written only by setPosition() and by dragging — but
                // ScreensaverPanelCoordinator.relayout() moves the card by writing layoutParams
                // directly and never touches them. After a trip through the screensaver sidebar
                // they name the OLD spot, so dragOffset is computed against a position the card is
                // not at, and the first MOVE teleports it there before following the finger.
                // ⚠️ The cache was not stale because of a missed update — it is a SECOND copy of a
                // fact the LayoutParams already own, so any mover that does not know about it
                // desynchronises it. Reading the truth at touch time removes that requirement.
                (layoutParams as? FrameLayout.LayoutParams)?.let {
                    currentX = it.leftMargin
                    currentY = it.topMargin
                }
                dragOffset.set(event.rawX - currentX, event.rawY - currentY)
                // Consume the event for dragging
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (touchStartedOnButton) {
                    // Pass to control
                    return super.dispatchTouchEvent(event)
                }

                val deltaX = Math.abs(event.rawX - (currentX + dragOffset.x))
                val deltaY = Math.abs(event.rawY - (currentY + dragOffset.y))

                // Start dragging if moved >10px
                if (!isDragging && (deltaX > 10 || deltaY > 10)) {
                    isDragging = true
                    Log.i(TAG, "⏱️ Started dragging (moved ${maxOf(deltaX, deltaY).toInt()}px)")
                }

                if (isDragging) {
                    val parentW = (parent as? ViewGroup)?.width ?: overlayContainer.width
                    val parentH = (parent as? ViewGroup)?.height ?: overlayContainer.height
                    // Use the SCALED footprint (Display Size renders the card via scaleX/scaleY
                    // from pivot 0,0) so the visible card — not its unscaled layout box — is what's
                    // kept on-screen.
                    val s = scaleX.takeIf { it > 0f } ?: 1f
                    val cardW = (width * s).toInt().coerceAtLeast(1)
                    val cardH = (height * s).toInt().coerceAtLeast(1)
                    // Keep at least 25% of the card visible on screen
                    val minVisible = (cardW * 0.25f).toInt()
                    currentX = (event.rawX - dragOffset.x).toInt()
                        .coerceIn(-cardW + minVisible, parentW - minVisible)
                    currentY = (event.rawY - dragOffset.y).toInt()
                        .coerceIn(0, parentH - minVisible)
                    cardLayoutParams.leftMargin = currentX
                    cardLayoutParams.topMargin = currentY
                    layoutParams = cardLayoutParams
                    requestLayout()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (touchStartedOnButton) {
                    // Pass to control
                    val result = super.dispatchTouchEvent(event)
                    touchStartedOnButton = false
                    return result
                }

                if (isDragging) {
                    onPositionChanged(timerData.id, currentX, currentY)
                    Log.i(TAG, "⏱️ Drag complete - timer ${timerData.id} at ($currentX, $currentY)")
                } else if (timerData.isMinimized && event.action == MotionEvent.ACTION_UP) {
                    Log.i(TAG, "⏱️ Tap on floating pill - expanding timer ${timerData.id}")
                    onMinimizeExpand(timerData.id)
                }
                isDragging = false
                touchStartedOnButton = false
                return true
            }
        }
        return super.dispatchTouchEvent(event)
    }

    /** Views the controls occupy — exposed for tests that drive the card without a real screen. */
    internal val controls: List<View> get() = renderer.interactiveViews

    /** Which shape is currently drawn. The manager positions and sizes the two differently. */
    val isMinimizedShape: Boolean get() = timerData.isMinimized

    /** This shape's DESIGN width in px, before any container constrains it. */
    fun naturalWidthPx(): Int {
        val dp = if (timerData.isMinimized) PILL_WIDTH_DP else CARD_WIDTH_DP
        return (dp * context.resources.displayMetrics.density).toInt()
    }

    /**
     * Set the drawn width, in px. [TimerOverlayManager] narrows the card to the screensaver
     * sidebar and restores it on the way back out.
     *
     * ⚠️ Never WIDER than the design width — a 240dp pill stretched across a 600dp sidebar is not
     * a pill. Narrower is fine; that is the whole point.
     */
    fun applyWidth(px: Int) {
        cardLayoutParams.width = minOf(px, naturalWidthPx()).coerceAtLeast(1)
        layoutParams = cardLayoutParams
        requestLayout()
    }

    /** Clean up resources */
    fun destroy() {
        renderer.destroy()
    }
}
