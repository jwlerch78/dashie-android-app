package com.dashieapp.Dashie.sidebar

import android.graphics.Rect
import kotlin.math.roundToInt

/**
 * Where a popout goes when it opens directly BELOW a rect rather than beside the sidebar strip — the Event
 * Theme chooser under the header's game-day banner (John via Y, 2026-09-13). Pure, so the placement is
 * tested rather than eyeballed; [SidebarPopoutManager.showPopoutBelowRect] applies it.
 *
 * The popout is scaled from its TOP-CENTRE (pivot), so:
 *  - its top stays exactly [Result.top] at any scale — it never grows up over the banner;
 *  - its visual centre stays the layout centre, which is what is clamped inside the screen;
 *  - its visual height is `layoutHeight × scale`, which is what is capped above the screen bottom.
 */
object PopoutBelowRect {

    /** @property layoutHeight null = wrap content; otherwise the capped layout height (the root scrolls). */
    data class Result(val left: Int, val top: Int, val layoutHeight: Int?)

    fun compute(
        anchor: Rect,
        popupWidth: Int,
        popupHeight: Int,
        scale: Float,
        screenWidth: Int,
        screenHeight: Int,
        gapPx: Int,
        safeMarginPx: Int,
    ): Result {
        val visualWidth = popupWidth * scale
        val minCentre = safeMarginPx + visualWidth / 2f
        val maxCentre = screenWidth - safeMarginPx - visualWidth / 2f
        val centre = if (maxCentre < minCentre) screenWidth / 2f else anchor.exactCenterX().coerceIn(minCentre, maxCentre)
        val left = (centre - popupWidth / 2f).roundToInt()

        val top = anchor.bottom + gapPx
        val maxVisualHeight = (screenHeight - safeMarginPx - top).coerceAtLeast(0)
        val layoutHeight = if (popupHeight * scale > maxVisualHeight) {
            (maxVisualHeight / scale).toInt().coerceAtLeast(1)
        } else {
            null
        }
        return Result(left, top, layoutHeight)
    }
}
