package com.dashieapp.Dashie.halite.theming.overlay

import android.os.Handler
import com.dashieapp.Dashie.halite.theming.overlay.ThemeOverlayPayload.Element
import com.dashieapp.Dashie.halite.theming.overlay.ThemeOverlayPayload.Step
import com.dashieapp.Dashie.halite.theming.overlay.ThemeOverlayPayloadKeys.MovementType

/**
 * Walks a payload's sequence forever, one element at a time — a port of `startRotationSequence` /
 * `executeRotationStep` / `showRotationElement` in `theme-overlay-visibility-manager.js`, same rules:
 *  - a shown element lasts `max(slot, movement)`, so a mover always finishes its travel;
 *  - the NEXT step starts the moment that ends, and the fade-out overlaps it;
 *  - an element that is not loaded yet is skipped after [SKIP_MS] (JS: "not loaded yet - skipping").
 * Plus one native rule: while [canShow] is false (screen asleep, screensaver, a JS modal, not full mode)
 * a show step is skipped the same way, so nothing is attached or decoded in the dark.
 *
 * View-free: [show] does the drawing and hands back what to hide, so the timing can be tested alone.
 */
class ThemeOverlaySequencer(
    private val payload: ThemeOverlayPayload,
    private val handler: Handler,
    private val isLoaded: (String) -> Boolean,
    private val canShow: () -> Boolean,
    private val show: (Element) -> Shown,
    private val onPauseChanged: (paused: Boolean) -> Unit = {}
) {
    fun interface Shown { fun hide(immediate: Boolean) }

    private val token = Any()
    private var index = 0
    private var current: Shown? = null
    private var running = false
    private var paused = false

    fun start() {
        if (running) return
        running = true
        index = 0
        runStep()
    }

    /** Stops the walk and removes whatever is on screen at once. Idempotent. */
    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(token)
        current?.hide(true)
        current = null
    }

    private fun runStep() {
        if (!running) return
        when (val step = payload.sequence[index]) {
            is Step.Blank -> later(step.durationS * 1000) { advance() }
            is Step.Show -> {
                val el = payload.elements.getValue(step.elementId)
                val allowed = canShow()
                if (allowed == paused) { paused = !allowed; onPauseChanged(paused) }
                if (!allowed || !isLoaded(el.id)) { later(SKIP_MS.toDouble()) { advance() }; return }
                val shown = show(el)
                current = shown
                val movementS = if (el.movement.type != MovementType.NONE) el.movement.durationS else 0.0
                later(maxOf(step.durationS, movementS) * 1000) {
                    current = null
                    advance()          // next step first, so the fade runs during it, as in JS
                    shown.hide(false)
                }
            }
        }
    }

    private fun advance() {
        index = (index + 1) % payload.sequence.size
        runStep()
    }

    private fun later(ms: Double, block: () -> Unit) {
        handler.postAtTime({ if (running) block() }, token, android.os.SystemClock.uptimeMillis() + ms.toLong())
    }

    companion object {
        const val SKIP_MS = 100L
    }
}
