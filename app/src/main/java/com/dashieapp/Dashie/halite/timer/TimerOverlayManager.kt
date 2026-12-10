package com.dashieapp.Dashie.halite.timer

import android.content.Context
import android.util.Log
import android.view.View
import android.view.ViewGroup
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.screensaver.ScreensaverPanelCoordinator
import com.dashieapp.Dashie.halite.screensaver.ScreensaverPanelParticipant
import com.dashieapp.Dashie.halite.audio.AlertSoundService
import com.dashieapp.Dashie.halite.notify.FamilyAlertNotifier
import com.dashieapp.Dashie.webview.DashieJSBridge
import org.json.JSONObject

/**
 * Manages all timer overlay cards.
 * Handles creation, updates, removal, position persistence, and stacking.
 *
 * Now uses Activity-level views (ViewGroup) instead of WindowManager overlays,
 * eliminating the need for SYSTEM_ALERT_WINDOW permission.
 *
 * Implements [ScreensaverPanelParticipant] to show timer cards on the
 * screensaver overlay panel when the screensaver is active.
 */
class TimerOverlayManager(
    private val context: Context,
    private val overlayContainer: ViewGroup,
    private val prefs: HalitePreferences,
    private val jsBridgeProvider: () -> DashieJSBridge?,
    private val alertSoundService: AlertSoundService,
    /** Visibility gate — registers each TimerCard as OVERLAY_KIOSK_OR_FULL
     *  on creation, unregisters on dismissal. Force-hides cards on
     *  transition to OFF mode (login / logout) but doesn't force them
     *  visible in FULL/KIOSK — manager controls when to show. The
     *  underlying timer countdown is in-memory data and keeps ticking
     *  regardless of card visibility (see _TECHNICAL_DEBT.md for the
     *  app-restart persistence story). */
    private val visibilityGate: com.dashieapp.Dashie.halite.widgets.NativeWidgetVisibilityGate? = null,
    /** Owns the two CENTRE-STAGE moments — "timer started" and the ringing alarm — and the
     *  extend buttons on the second. Null on surfaces that have no overlay stage; the running
     *  card still works, so a missing coordinator degrades to today's behaviour rather than
     *  breaking the timer. Board row 63. */
    private val presentation: TimerPresentationCoordinator? = null
) : ScreensaverPanelParticipant {
    companion object {
        private const val TAG = "TimerOverlayMgr"
        private const val INITIAL_X = 50 // Top-right corner (from right edge)
        private const val INITIAL_Y = 50 // Top margin
        private const val STACK_SPACING = 12 // dp spacing between stacked timers

        /** Matches ScreensaverPanelCoordinator.MARGIN_DP — the sidebar's own inset. */
        private const val PANEL_MARGIN_DP = 8
    }

    // Re-resolve the JS bridge each call. After a memory-recovery WebView
    // recreation, MainWebViewRecreation builds a fresh DashieJSBridge — a
    // captured `private val jsBridge` would point at the destroyed bridge
    // and every minimize/expand/cancel would silently no-op. Provider
    // returns the current registry.jsBridge so calls always reach the live
    // bridge connected to the live WebView.
    private val jsBridge: DashieJSBridge?
        get() = jsBridgeProvider()

    private val timerCards = mutableMapOf<String, TimerCard>()

    /** Timer ids we've already sent a "timer done" family push for. updateTimer re-enters
     *  on every tick while the alarm rings, so we dedupe on the RUNNING→COMPLETED transition
     *  and clear the id in removeTimer so a reused slot can notify again. */
    private val notifiedTimerCompletions = mutableSetOf<String>()

    /** Screensaver panel coordinator — set after init by HaliteComponentRegistry */
    var coordinator: ScreensaverPanelCoordinator? = null

    /** Timer IDs whose cards are currently on the screensaver panel */
    private val cardsOnPanel = mutableSetOf<String>()

    // ── ScreensaverPanelParticipant ─────────────────────────────────

    override val participantId: String = "timer"
    override val participantPriority: Int = 0  // Highest priority (top of panel)

    override fun getScreensaverCardCount(): Int =
        cardsOnPanel.count { timerCards.containsKey(it) }

    override fun getScreensaverCards(): List<View> =
        cardsOnPanel.mapNotNull { timerCards[it] }

    override fun onPanelItemCountChanged(totalItems: Int) {
        if (cardsOnPanel.isEmpty()) return
        // Minimize timer cards when 3+ items on panel, expand otherwise
        for (id in cardsOnPanel) {
            val card = timerCards[id] ?: continue
            val data = getTimerData(card) ?: continue
            if (totalItems >= 3 && !data.isMinimized) {
                jsBridge?.minimizeTimer(id)
            } else if (totalItems < 3 && data.isMinimized) {
                jsBridge?.expandTimer(id)
            }
        }
    }

    // Aggregate timer state tracked for voice query access (updated on every create/update/remove)
    private var _hasAlarmPlaying = false
    private var _firstActiveRemaining: Int? = null

    /** True if any timer is in COMPLETED state (alarm ringing) */
    fun hasAlarmPlaying(): Boolean = _hasAlarmPlaying

    /** Remaining seconds of the first RUNNING timer, or null if none */
    fun getFirstActiveTimerRemaining(): Int? = _firstActiveRemaining

    /** Recalculate aggregate state from all tracked timer data */
    private fun refreshAggregateState(latestData: TimerData? = null) {
        // Use latestData if provided (avoids reflection for the just-updated card)
        // Fall back to reflection for other cards
        var foundAlarm = false
        var firstRemaining: Int? = null

        if (latestData != null) {
            if (latestData.state == TimerState.COMPLETED) foundAlarm = true
            if ((latestData.state == TimerState.RUNNING || latestData.state == TimerState.PAUSED) && firstRemaining == null) {
                firstRemaining = latestData.remainingSeconds
            }
        }

        // Check remaining cards (skip latestData's ID to avoid double-counting)
        for ((id, card) in timerCards) {
            if (latestData != null && id == latestData.id) continue
            val data = getTimerData(card) ?: continue
            if (data.state == TimerState.COMPLETED) foundAlarm = true
            if ((data.state == TimerState.RUNNING || data.state == TimerState.PAUSED) && firstRemaining == null) {
                firstRemaining = data.remainingSeconds
            }
        }

        _hasAlarmPlaying = foundAlarm
        _firstActiveRemaining = firstRemaining
    }

    /**
     * Create and display a new timer card
     */
    fun createTimer(timerData: TimerData) {
        if (timerCards.containsKey(timerData.id)) {
            Log.w(TAG, "Timer ${timerData.id} already exists, updating instead")
            updateTimer(timerData)
            return
        }

        Log.i(TAG, "⏱️ Creating timer card: id=${timerData.id}, slot=${timerData.slot}, label=${timerData.label}")
        presentation?.onTimerCreated(timerData)

        val card = TimerCard(
            context = context,
            overlayContainer = overlayContainer,
            initialData = timerData,
            onPositionChanged = ::saveTimerPosition,
            onPauseResume = ::handlePauseResume,
            onCancel = ::handleCancel,
            onMinimizeExpand = ::handleMinimizeExpand
        )
        // Register with the gate — force-hides on OFF mode (login screen /
        // logout). Countdown keeps running in TimerCard's internal state.
        visibilityGate?.register(
            card,
            com.dashieapp.Dashie.halite.widgets.NativeWidgetVisibilityGate.WidgetKind.OVERLAY_KIOSK_OR_FULL
        )

        // Decide target container: screensaver panel if active, else overlay container
        val targetPanel = if (coordinator?.isScreensaverActive == true) coordinator?.getPanel() else null

        if (targetPanel != null) {
            // Add to screensaver panel — coordinator handles layout
            try {
                constrainToPanel(card)
                targetPanel.addView(card, card.cardLayoutParams)
                timerCards[timerData.id] = card
                cardsOnPanel.add(timerData.id)
                refreshAggregateState(timerData)
                coordinator?.notifyCardAdded()
                Log.i(TAG, "⏱️ Timer card added to screensaver panel: ${timerData.id}")
            } catch (e: Exception) {
                Log.e(TAG, "❌ Failed to add timer card to screensaver panel", e)
            }
        } else {
            // Get saved position or calculate initial stacked position
            val position = getSavedPosition(timerData.id) ?: calculateInitialPosition(card)

            // Set position FIRST (sets margins in layoutParams)
            card.setPosition(position.first, position.second)

            // Add to overlay container (no SYSTEM_ALERT_WINDOW permission needed!)
            try {
                overlayContainer.addView(card, card.cardLayoutParams)
                timerCards[timerData.id] = card
                refreshAggregateState(timerData)
                Log.i(TAG, "⏱️ Timer card added to overlay container at (${position.first}, ${position.second})")
            } catch (e: Exception) {
                Log.e(TAG, "❌ Failed to add timer card to overlay container", e)
            }
        }
    }

    /**
     * Update an existing timer card
     */
    fun updateTimer(timerData: TimerData) {
        val card = timerCards[timerData.id]
        if (card == null) {
            Log.w(TAG, "Timer ${timerData.id} not found for update, creating instead")
            createTimer(timerData)
            return
        }

        Log.v(TAG, "⏱️ Updating timer ${timerData.id}: remaining=${timerData.remainingSeconds}s, state=${timerData.state}")
        val shapeChanged = card.isMinimizedShape != timerData.isMinimized
        card.updateTimer(timerData)

        // Expanding and minimizing are moves, not just resizes (John, 2026-09-23: the running
        // timer is central, "unless the user minimizes it into the floating timer"). A pill left
        // at the big card's centre would sit in the middle of the dashboard, which is the thing
        // minimizing is for getting away from.
        // ⚠️ Only when the user has NOT placed it themselves — a saved position is a
        // deliberate act and outranks both defaults.
        if (shapeChanged && getSavedPosition(timerData.id) == null) {
            val p = calculateInitialPosition(card)
            card.setPosition(p.first, p.second)
            Log.i(TAG, "⏱️ Timer ${timerData.id} ${if (timerData.isMinimized) "minimized → corner" else "expanded → centre"} (${p.first}, ${p.second})")
        }
        refreshAggregateState(timerData)

        // Start/stop alarm based on aggregate state
        if (_hasAlarmPlaying) {
            alertSoundService.startAlarm()
        } else {
            alertSoundService.stopAlarm()
        }

        // The RUNNING→COMPLETED edge — the alarm card AND the family push — belongs to the
        // coordinator, so "a timer finished" is decided in ONE place. When there is no
        // coordinator (no overlay stage) this manager still runs the old inline push, or a
        // finished timer would silently stop notifying anyone's phone.
        if (presentation != null) {
            presentation.onTimerUpdated(timerData)
        } else if (timerData.state == TimerState.COMPLETED && notifiedTimerCompletions.add(timerData.id)) {
            val label = timerData.label.trim()
            FamilyAlertNotifier.notifyFamily(
                source = FamilyAlertNotifier.SOURCE_TIMER,
                refId = timerData.id,
                title = if (label.isNotEmpty()) "Timer: $label" else "Timer done",
                body = if (label.isNotEmpty()) "\"$label\" is done" else "Your timer is done"
            )
        }
    }

    /**
     * Remove a timer card
     */
    fun removeTimer(timerId: String) {
        val card = timerCards.remove(timerId)
        if (card == null) {
            Log.w(TAG, "Timer $timerId not found for removal")
            return
        }

        Log.i(TAG, "⏱️ Removing timer card: $timerId")
        notifiedTimerCompletions.remove(timerId)
        presentation?.onTimerRemoved(timerId)
        val wasOnPanel = cardsOnPanel.remove(timerId)
        try {
            visibilityGate?.unregister(card)
            card.destroy()
            (card.parent as? ViewGroup)?.removeView(card)
        } catch (e: Exception) {
            Log.e(TAG, "❌ Failed to remove timer card", e)
        }
        if (wasOnPanel) {
            coordinator?.notifyCardRemoved()
        }
        refreshAggregateState()

        // Stop alarm if no more completed timers
        if (!_hasAlarmPlaying) {
            alertSoundService.stopAlarm()
        }
    }


    /**
     * Narrow a card to the screensaver's right sidebar.
     *
     * 🔴 WHY THIS EXISTS (John, 2026-09-23, from a screenshot of his own Samsung): the timer card
     * ran OFF THE RIGHT EDGE of the screensaver sidebar — the duration was clipped mid-word and
     * the third control was entirely off-screen. The sidebar is a PERCENTAGE of screen width
     * (`getFeedAreaWidth`, ~33% during the screensaver), so no fixed card width can fit every
     * device, and the card carried its dashboard width in unchanged.
     *
     * ⚠️ `constrainCardToPanel` already solved this — for VIDEO FEED cards only, as a PRIVATE
     * method of `VideoFeedOverlayManager`. Timer cards share the panel and never got it. Two
     * participants in one container, one of them clamped. Worth extracting if a third arrives.
     *
     * John's instruction was to put the LARGER design in the sidebar, not to shrink it back, so
     * this narrows the card to the sidebar rather than swapping in the pill.
     */
    private fun constrainToPanel(card: TimerCard) {
        val c = coordinator ?: return
        val avail = c.getFeedAreaWidth() - 2 * dpToPx(PANEL_MARGIN_DP)
        if (avail <= 0) return
        card.applyWidth(avail)
        Log.i(TAG, "\u23F1\uFE0F Timer card constrained to sidebar: ${avail}px (natural ${card.naturalWidthPx()}px)")
    }

    /** Restore the design width when a card goes back to the dashboard overlay. */
    private fun releasePanelConstraint(card: TimerCard) {
        card.applyWidth(card.naturalWidthPx())
    }

    /**
     * Calculate initial position for a new timer (stacked below existing timers)
     */
    private fun calculateInitialPosition(card: TimerCard): Pair<Int, Int> {
        // ⚠️ EXCLUDE THIS CARD. On the create path it is not in the map yet, but on the
        // minimize/expand reposition path it IS — and `timerCards.values.last()` would then be
        // the card itself, stacking it below its own bottom edge on every shape change.
        val others = timerCards.values.filter { it !== card }
        if (others.isEmpty()) {
            val dm = context.resources.displayMetrics
            val scale = com.dashieapp.Dashie.halite.preferences.DisplaySizeScale.scale(context)

            // MEASURE the card rather than computing from a width constant. The expanded card and
            // the pill are different shapes AND different heights, and the old code used a single
            // CARD_WIDTH_DP literal that had already been wrong once (it said 390 for a 360dp
            // card). A measured card cannot drift from the layout the way a constant does.
            // Scale is applied on top because Display Size renders the card via scaleX/scaleY from
            // pivot (0,0), so the VISIBLE footprint is measured × scale.
            // 🔴 WIDTH IS EXACTLY THE LAYOUT WIDTH, NOT A MEASURED ONE (John, 2026-09-23:
            // *"The timer itself isn't centered on the screen. it's offset to the right"*).
            // The card's root is `match_parent`, and its real width comes from cardLayoutParams,
            // which only the PARENT applies. Measuring the card directly with AT_MOST makes
            // LinearLayout resolve match_parent down to its CONTENT width - ~390px for a card
            // that draws 660px at this density - so `(screenWidth - w) / 2` was computed from a
            // width ~270px too small and pushed the card ~135px right of centre.
            // ⚠️ The measurement was not wrong, it answered a different question: "how wide does
            // this content need to be", not "how wide will this card be drawn". A plausible
            // number for the wrong quantity - it centred something, just not this card.
            // HEIGHT still measures, because the root is genuinely wrap_content vertically.
            val lpW = card.cardLayoutParams.width.takeIf { it > 0 } ?: card.naturalWidthPx()
            card.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(lpW, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(dm.heightPixels, android.view.View.MeasureSpec.AT_MOST))
            val w = (lpW * scale).toInt()
            val h = (card.measuredHeight * scale).toInt()

            return if (card.isMinimizedShape) {
                // Minimized: top-right, out of the way. This is where the running card used to
                // live, and it is the right home for the thing whose whole purpose is to be small.
                Pair((dm.widthPixels - w - dpToPx(INITIAL_X)).coerceAtLeast(0), dpToPx(INITIAL_Y))
            } else {
                // Expanded: CENTRED. John, 2026-09-23 — the corner card was "very hidden" in
                // dark mode, being a dark card at the edge of a dark dashboard.
                Pair(((dm.widthPixels - w) / 2).coerceAtLeast(0),
                     ((dm.heightPixels - h) / 2).coerceAtLeast(0))
            }
        }

        // Stack below the previous timer.
        // ⚠️ CLAMPED, which it did not need to be at 360×~200dp and does at 440×~470dp: two
        // expanded notification-format cards are taller than an 800dp screen, so an unclamped
        // stack puts the second one's controls below the bottom edge where they cannot be tapped.
        // Clamping overlaps them instead, which is visibly wrong rather than invisibly broken —
        // the user can drag them apart, and a card they can see is a card they can fix.
        val lastCard = others.last()
        val lastParams = lastCard.cardLayoutParams
        val dm = context.resources.displayMetrics
        val scale = com.dashieapp.Dashie.halite.preferences.DisplaySizeScale.scale(context)
        val h = (card.measuredHeight.takeIf { it > 0 } ?: lastCard.height) * scale
        val y = (lastParams.topMargin + lastCard.height + dpToPx(STACK_SPACING))
            .coerceAtMost((dm.heightPixels - h).toInt().coerceAtLeast(0))
        return Pair(lastParams.leftMargin, y)
    }

    /**
     * Get saved position for a timer ID, or null if not saved
     */
    private fun getSavedPosition(timerId: String): Pair<Int, Int>? {
        try {
            val positionsJson = JSONObject(prefs.display.timerPositions)
            if (positionsJson.has(timerId)) {
                val pos = positionsJson.getJSONObject(timerId)
                return Pair(pos.getInt("x"), pos.getInt("y"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse saved timer positions", e)
        }
        return null
    }

    /**
     * Save timer position to preferences
     */
    fun saveTimerPosition(timerId: String, x: Int, y: Int) {
        try {
            val positionsJson = JSONObject(prefs.display.timerPositions)
            positionsJson.put(timerId, JSONObject().apply {
                put("x", x)
                put("y", y)
            })
            prefs.display.timerPositions = positionsJson.toString()
            Log.d(TAG, "Saved position for timer $timerId: ($x, $y)")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save timer position", e)
        }
    }

    /**
     * Handle pause/resume button click
     */
    private fun handlePauseResume(timerId: String) {
        val timer = timerCards[timerId]?.let { getTimerData(it) }
        if (timer == null) {
            Log.w(TAG, "Timer $timerId not found for pause/resume")
            return
        }

        when (timer.state) {
            TimerState.PAUSED -> {
                Log.i(TAG, "⏱️ Resuming timer $timerId")
                jsBridge?.resumeTimer(timerId)
            }
            TimerState.RUNNING -> {
                Log.i(TAG, "⏱️ Pausing timer $timerId")
                jsBridge?.pauseTimer(timerId)
            }
            else -> {
                Log.w(TAG, "Timer $timerId in state ${timer.state}, cannot pause/resume")
            }
        }
    }

    /**
     * Handle cancel button click
     */
    private fun handleCancel(timerId: String) {
        Log.i(TAG, "⏱️ Cancelling timer $timerId")
        jsBridge?.cancelTimer(timerId)
        // Timer will be removed when JavaScript sends timer-cancelled event
    }

    /**
     * Handle minimize/expand button click
     */
    private fun handleMinimizeExpand(timerId: String) {
        val timer = timerCards[timerId]?.let { getTimerData(it) }
        if (timer == null) {
            Log.w(TAG, "Timer $timerId not found for minimize/expand")
            return
        }

        if (timer.isMinimized) {
            Log.i(TAG, "⏱️ Expanding timer $timerId")
            jsBridge?.expandTimer(timerId)
        } else {
            Log.i(TAG, "⏱️ Minimizing timer $timerId")
            jsBridge?.minimizeTimer(timerId)
        }
    }

    /**
     * Get timer data from a card (helper for reflection access)
     */
    private fun getTimerData(card: TimerCard): TimerData? {
        try {
            val field = TimerCard::class.java.getDeclaredField("timerData")
            field.isAccessible = true
            return field.get(card) as? TimerData
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get timerData via reflection", e)
            return null
        }
    }

    /**
     * Convert dp to pixels
     */
    private fun dpToPx(dp: Int): Int {
        return (dp * context.resources.displayMetrics.density).toInt()
    }

    // ── Screensaver Integration ────────────────────────────────────

    /**
     * Where a card goes when it comes back OFF the panel.
     *
     * 🔴 John, 2026-09-23: *"The timer itself isn't centered on the screen. it's offset to the
     * right."* Both deactivate paths re-added the card with `card.layoutParams`, whose comment says
     * it "preserves coordinator's position" — and that is exactly the bug for this card. The
     * position it preserves is the SIDEBAR's: `leftMargin = feedAreaStart + …`, roughly three
     * quarters of the way across the screen. Restoring the WIDTH without restoring the POSITION
     * leaves a full-width card wearing a sidebar's left margin.
     *
     * ⚠️ Preserving was right for the participant this was written for — a video feed card the
     * user had dragged somewhere. So the rule is not "always recompute": a SAVED position is the
     * user's own placement and still wins. Only a card that never had one gets re-centred.
     */
    private fun dashboardLayoutParams(id: String, card: TimerCard): android.widget.FrameLayout.LayoutParams {
        val (x, y) = getSavedPosition(id) ?: calculateInitialPosition(card)
        card.cardLayoutParams.leftMargin = x
        card.cardLayoutParams.topMargin = y
        return card.cardLayoutParams
    }

    /**
     * Called when screensaver activates.
     * Migrate all active timer cards from overlayContainer to the screensaver panel.
     */
    fun onScreensaverActivated() {
        val panel = coordinator?.getPanel() ?: return
        if (timerCards.isEmpty()) return

        Log.i(TAG, "⏱️ Screensaver activated — migrating ${timerCards.size} timer(s) to panel")
        for ((id, card) in timerCards) {
            if (cardsOnPanel.contains(id)) continue
            (card.parent as? ViewGroup)?.removeView(card)
            constrainToPanel(card)   // the sidebar is narrower than the dashboard
            panel.addView(card, card.cardLayoutParams)
            cardsOnPanel.add(id)
            coordinator?.notifyCardAdded()
        }
    }

    // ── Sidebar Integration ─────────────────────────────────────────

    override fun onSidebarActivated() {
        val panel = coordinator?.getPanel() ?: return
        if (timerCards.isEmpty()) return

        Log.i(TAG, "⏱️ Sidebar activated — migrating ${timerCards.size} timer(s) to panel")
        for ((id, card) in timerCards) {
            if (cardsOnPanel.contains(id)) continue
            (card.parent as? ViewGroup)?.removeView(card)
            constrainToPanel(card)   // the sidebar is narrower than the dashboard
            panel.addView(card, card.cardLayoutParams)
            cardsOnPanel.add(id)
            coordinator?.notifyCardAdded()
        }
    }

    override fun onSidebarDeactivated() {
        if (cardsOnPanel.isEmpty()) return
        Log.i(TAG, "⏱️ Sidebar deactivated — migrating ${cardsOnPanel.size} timer(s) back to overlayContainer")
        for (id in cardsOnPanel.toList()) {
            val card = timerCards[id] ?: continue
            (card.parent as? ViewGroup)?.removeView(card)
            releasePanelConstraint(card)   // back on the dashboard — restore the design width
            overlayContainer.addView(card, dashboardLayoutParams(id, card))
            coordinator?.notifyCardRemoved()
        }
        cardsOnPanel.clear()
    }

    /**
     * Called when screensaver deactivates.
     * Cards stay in place — coordinator handles removing background.
     */
    fun onScreensaverDeactivated() {
        if (cardsOnPanel.isEmpty()) return
        Log.i(TAG, "⏱️ Screensaver deactivated — migrating ${cardsOnPanel.size} timer(s) back to overlayContainer")
        for (id in cardsOnPanel.toList()) {
            val card = timerCards[id] ?: continue
            (card.parent as? ViewGroup)?.removeView(card)
            releasePanelConstraint(card)   // back on the dashboard — restore the design width
            overlayContainer.addView(card, dashboardLayoutParams(id, card))
        }
        cardsOnPanel.clear()
    }

    /**
     * Stop the alarm and cancel the completed timer(s).
     * Called from voice "stop alarm" command.
     */
    fun stopAlarm() {
        alertSoundService.stopAlarm()

        // Find and cancel all completed timers
        val completedIds = timerCards.entries
            .filter { (_, card) -> getTimerData(card)?.state == TimerState.COMPLETED }
            .map { it.key }

        for (timerId in completedIds) {
            Log.i(TAG, "⏱️ Cancelling completed timer $timerId via stop alarm")
            jsBridge?.cancelTimer(timerId)
        }
    }

    /**
     * Forward configuration change to all active timer cards.
     * Called when system dark/light mode changes so cards can re-render.
     */
    fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        for (card in timerCards.values) {
            card.dispatchConfigurationChanged(newConfig)
        }
    }

    /**
     * Cancel every timer + stop the alarm. Called on top-level navigation
     * (page reload or process restart simulated as reload) to prevent a
     * "ringing alarm with no card to dismiss" state. Without this, the
     * audio survives the reload (in-process AudioTrack) while the cards
     * get gate-hidden and aren't re-created — leaving the user with no
     * UI affordance to silence the alarm.
     *
     * Distinct from destroy(): manager stays alive, just clears all
     * in-memory timer state + audio.
     *
     * NOTE: this is the deliberate temporary behavior per
     * _TECHNICAL_DEBT.md "Timer Persistence Across App Restart" —
     * timers don't survive a reload today. When persistence ships, this
     * will be replaced with a rehydration path that restores cards and
     * recomputes alarm state from disk.
     */
    fun cancelAllTimers() {
        if (timerCards.isEmpty() && !alertSoundService.isAlarmPlaying()) return
        Log.i(TAG, "⏱️ cancelAllTimers: ${timerCards.size} card(s), alarmPlaying=${alertSoundService.isAlarmPlaying()}")
        alertSoundService.stopAlarm()
        timerCards.keys.toList().forEach { removeTimer(it) }
    }

    /**
     * Clean up all timer cards
     */
    fun destroy() {
        // AlertSoundService lifecycle is managed by HaliteComponentRegistry
        timerCards.keys.toList().forEach { timerId ->
            removeTimer(timerId)
        }
    }
}
