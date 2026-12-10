package com.dashieapp.Dashie.sidebar

import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.dashieapp.Dashie.R

/**
 * Handles hamburger menu popout logic.
 *
 * Two mutually exclusive sections:
 * - Unlocked: Pin/Unpin, Connect to Mobile, Theme, Edit Layout, Lock, Sleep, Reload, Exit, Control Center
 *   (Theme opens the game-day/holiday chooser - John 2026-10-18 asked for it HERE as well as from the
 *   header's game-day banner, which stays. It is not the pre-vc233 Event Theme row: that one carried a
 *   one-tap toggle which no longer exists. See ThemeRowOpener.)
 * - Locked: Reload, Sleep, Unlock App
 */
class HamburgerPopout(
    /**
     * Whether a kid profile is acting, read at BIND time. A provider rather than a `bind`
     * parameter on purpose: there are two bind call sites, and the first version of this
     * passed the role at one of them only — the unit tests were green, the gate logic was
     * correct, and on the device every restricted row was still there. One seam cannot be
     * half-wired.
     */
    private val isKidRole: () -> Boolean = { false },
    private val onAction: (HamburgerAction) -> Unit
) {
    /**
     * @param opensFlyout the row opens a [SidebarFlyout] BESIDE this menu, so the menu must stay open when it
     *   is tapped. Every other row closes the menu first. 🔴 Found on the Samsung 2026-10-20: the controller
     *   closed the menu for EVERY action before dispatching, so the Theme flyout had no parent and silently fell
     *   back to replacing the menu - green in every unit test, because they called the flyout directly.
     */
    enum class HamburgerAction(val opensFlyout: Boolean = false) {
        PIN, EDIT_LAYOUT, LOCK, SLEEP, RELOAD, EXIT, CONTROL_CENTER, UNLOCK, PIN_RECOVERY,
        // The theme entry John asked to be reachable from here (2026-10-18) - ThemeRowOpener; since 10-20 it
        // opens the chooser beside the menu ("a separate menu to the right").
        THEME(opensFlyout = true),
        // Show a QR pointing the user's phone at the public Console URL so
        // they can manage their account from their phone (§9c).
        CONNECT_MOBILE,
    }

    /**
     * Bind click handlers and update UI for lock/pin state.
     */
    companion object {
        private const val TAG = "HamburgerPopout"
        /** This popout's id in [SidebarPopoutManager]; read by [ThemeRowOpener] to find its flyout's parent. */
        const val POPOUT_ID = "hamburger"

        /**
         * Which popout row(s) each action owns.
         *
         * The kid filter DERIVES its hidden set from [KidTabletGate.BLOCKED_ACTIONS] through
         * this map rather than repeating it as a second list of R.ids. Those two lists were
         * hand-written and had to agree: add an action to the blocked set, forget its row,
         * and the row stays on screen while the tap is refused — a dead control, which is
         * worse than either half alone. One list is now derived from the other, so they
         * cannot disagree.
         *
         * RELOAD and SLEEP carry two rows each: the locked section has its own copies under
         * different ids. PIN_RECOVERY is absent on purpose — it has no row, it is a
         * long-press on the logo.
         */
        val ROW_IDS_BY_ACTION: Map<HamburgerAction, List<Int>> = mapOf(
            HamburgerAction.CONTROL_CENTER to listOf(R.id.popoutItemControlCenter),
            HamburgerAction.LOCK to listOf(R.id.popoutItemLock),
            HamburgerAction.PIN to listOf(R.id.popoutItemPin),
            HamburgerAction.EXIT to listOf(R.id.popoutItemExit),
            HamburgerAction.RELOAD to listOf(R.id.popoutItemReload, R.id.popoutItemReloadLocked),
            HamburgerAction.SLEEP to listOf(R.id.popoutItemSleep, R.id.popoutItemSleepLocked),
            HamburgerAction.EDIT_LAYOUT to listOf(R.id.popoutItemEditLayout),
            HamburgerAction.CONNECT_MOBILE to listOf(R.id.popoutItemConnectMobile),
            HamburgerAction.THEME to listOf(R.id.popoutItemTheme),
            HamburgerAction.UNLOCK to listOf(R.id.popoutItemUnlock)
        )
    }

    fun bind(
        contentView: View,
        isLocked: Boolean,
        isPinned: Boolean,
        layoutMode: String = "widgets"
    ) {
        val unlockedSection = contentView.findViewById<LinearLayout>(R.id.popoutUnlockedSection)
        val lockedSection = contentView.findViewById<LinearLayout>(R.id.popoutLockedSection)

        // Pin/Unpin and Lock are advanced controls — visible when HA is enabled
        // OR the user has opted into Advanced Tablet Controls. For everyone
        // else the sidebar stays pinned and the lock action is hidden.
        //
        // 🔴 A custom-URL ("host your own dashboard") device counts too. It has
        // haEnabled=false by design, but it is every bit as much a wall-mounted
        // kiosk as an HA one — so gating on haEnabled alone silently removed
        // Unpin Sidebar and Lock Tablet from exactly the devices that need them
        // (found on a Fire tablet, 2026-08-18). haEnabled answers "does this
        // device talk to Home Assistant", not "is this an advanced device".
        val conn = com.dashieapp.Dashie.halite.preferences.ConnectionPreferences(
            contentView.context
        )
        val advancedItemsVisible =
            conn.haEnabled || conn.advancedTabletControlsEnabled || conn.isCustomUrlKiosk

        // Log touch events on the root to see what's arriving
        contentView.setOnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                val loc = IntArray(2)
                v.getLocationOnScreen(loc)
                Log.w(TAG, "🔍 ROOT touch DOWN at screen(${event.rawX.toInt()},${event.rawY.toInt()}) " +
                    "view(${event.x.toInt()},${event.y.toInt()}) " +
                    "rootBounds=[${loc[0]},${loc[1]} → ${loc[0]+v.width},${loc[1]+v.height}]")
            }
            false
        }

        // Logo: 5-second long press triggers PIN recovery
        attachLogoPinRecovery(contentView.findViewById(R.id.popoutLogoWrapper))

        if (isLocked) {
            unlockedSection.visibility = View.GONE
            lockedSection.visibility = View.VISIBLE
            bindLockedSection(contentView)
        } else {
            unlockedSection.visibility = View.VISIBLE
            lockedSection.visibility = View.GONE
            bindUnlockedSection(contentView, isPinned, layoutMode, advancedItemsVisible)
        }

        // Kid tablet: remove the rows a child may not use. Applied AFTER the section
        // binders so it wins over whatever they made visible, and applied to the locked
        // section too — a locked kid tablet still shows Reload/Sleep there.
        if (isKidRole()) applyKidRestrictions(contentView)
    }

    /**
     * Open the hamburger popout, bound. The ONE route for both callers (the strip button and the Control
     * Center onboarding tip), so the bind cannot drift back to after the measure at one of them.
     *
     * Plan 214ff3a13 A6/A7: [bind] shows rows that inflate `gone` (Edit Layout). Bound after
     * [SidebarPopoutManager.togglePopout] measures, the popout is placed for its shorter height, clips, and
     * Control Center (the last row) falls off the bottom — the chooser's `0bf3c7a8` defect.
     */
    fun show(
        manager: SidebarPopoutManager, anchor: View, panel: View, alignment: SidebarPopoutManager.Alignment,
        isLocked: Boolean, isPinned: Boolean, layoutMode: String, showBackdrop: Boolean = true
    ): View? {
        return manager.togglePopout(
            R.layout.popout_hamburger, anchor, panel, POPOUT_ID, alignment = alignment, showBackdrop = showBackdrop,
            beforeMeasure = { bind(it, isLocked, isPinned, layoutMode) }
        )
    }

    /**
     * Hide the rows a kid profile has no use for, and detach their listeners so a stale
     * reference cannot fire one. The paired half is KidTabletGate.BLOCKED_ACTIONS, which
     * refuses the same ACTIONS — rows here, actions there, matching the web shell's own
     * menu/nav-guard split.
     *
     * Screen-simplification, not containment (John, 2026-09-03): nothing that merely
     * exits or refreshes the app is hidden.
     */
    private fun applyKidRestrictions(view: View) {
        // Derived from the action set, never repeated. Exit / Reload / Sleep are absent
        // from that set by John's 2026-09-03 ruling (a kid must be able to leave the app),
        // so their rows stay — including the locked section's own copies.
        val blockedRows = KidTabletGate.BLOCKED_ACTIONS.flatMap { action ->
            val ids = ROW_IDS_BY_ACTION[action]
            if (ids == null) {
                // Loud rather than silent: a blocked action with no row mapping means the
                // row stays on screen and only the tap is refused — a dead control.
                Log.w(TAG, "DROP: $action is blocked for kids but has no row in ROW_IDS_BY_ACTION - its row cannot be hidden")
                emptyList()
            } else ids
        }
        var changed = 0
        var alreadyHidden = 0
        blockedRows.forEach { id ->
            view.findViewById<View>(id)?.let { row ->
                if (row.visibility != View.GONE) changed++ else alreadyHidden++
                row.visibility = View.GONE
                row.setOnClickListener(null)
            }
        }
        // ⚠️ Report BOTH numbers. The first version logged only the count it changed, and on
        // 2026-09-04 that read as a partial restriction on a real device: Pin and Lock are
        // already GONE whenever advancedItemsVisible is false (no HA, no advanced tablet
        // controls), so a correct run hid exactly ONE row and looked like a failure. It cost a
        // diagnosis cycle and a question to John that had no bearing. A number that invites a
        // wrong conclusion is a defect in the instrument, not in the reader.
        Log.i(TAG, "KIDGATE: hamburger restricted for kid profile - hid $changed, already hidden $alreadyHidden, blocked set ${blockedRows.size} (0 reachable)")
    }

    private fun bindUnlockedSection(view: View, isPinned: Boolean, layoutMode: String, advancedItemsVisible: Boolean) {
        // Pin/Unpin (advanced control — sidebar is always pinned otherwise)
        val pinItem = view.findViewById<View>(R.id.popoutItemPin)
        if (advancedItemsVisible) {
            val pinLabel = view.findViewById<TextView>(R.id.popoutLabelPin)
            val pinIcon = view.findViewById<ImageView>(R.id.popoutIconPin)
            pinLabel.text = if (isPinned) "Unpin Sidebar" else "Pin Sidebar"
            pinIcon.setImageResource(if (isPinned) R.drawable.ic_unpin else R.drawable.ic_pin)
            pinItem.visibility = View.VISIBLE
            pinItem.setOnClickListener { onAction(HamburgerAction.PIN) }
        } else {
            pinItem.visibility = View.GONE
        }

        // Connect to Mobile (TV-side QR launcher for the public Console).
        // Visible whenever the user is signed in to a Dashie account — i.e.,
        // not visible in HA-only kiosk mode where there's no Dashie account
        // to manage. Mirrors the same gating logic used elsewhere for
        // Dashie-account-only surfaces.
        //
        // Amazon Appstore IAP compliance: the QR resolves to /console which
        // is a payment-capable page (subscription management). Per Amazon's
        // Developer Services Agreement, in-app surfaces cannot direct users
        // to external payment methods — so the entry is hidden entirely on
        // the amazon flavor (Spotify-style: app works, but no in-app path
        // to web billing).
        val connectMobileItem = view.findViewById<View>(R.id.popoutItemConnectMobile)
        val isAmazonFlavor = com.dashieapp.Dashie.BuildConfig.FLAVOR == "amazon"
        if (isSignedInToDashieAccount(view) && !isAmazonFlavor) {
            connectMobileItem.visibility = View.VISIBLE
            connectMobileItem.setOnClickListener { onAction(HamburgerAction.CONNECT_MOBILE) }
        } else {
            connectMobileItem.visibility = View.GONE
        }

        // Theme (John, 2026-10-18): always visible, because the row is never dead - ThemeRowOpener falls
        // through to Settings > Display > Theme when the event chooser is not allowed on this account.
        // No account/HA gate: a theme exists in every mode, kiosk included.
        view.findViewById<View>(R.id.popoutItemTheme).setOnClickListener { onAction(HamburgerAction.THEME) }

        // Edit Layout (only visible on debug builds AND canvas dev mode)
        val editLayoutItem = view.findViewById<View>(R.id.popoutItemEditLayout)
        if (com.dashieapp.Dashie.BuildConfig.DEBUG && layoutMode == "canvas") {
            editLayoutItem.visibility = View.VISIBLE
            editLayoutItem.setOnClickListener {
                onAction(HamburgerAction.EDIT_LAYOUT)
            }
        } else {
            editLayoutItem.visibility = View.GONE
        }

        // Lock (advanced control — hidden for users without HA or Advanced Tablet Controls)
        val lockItem = view.findViewById<View>(R.id.popoutItemLock)
        if (advancedItemsVisible) {
            lockItem.visibility = View.VISIBLE
            lockItem.setOnClickListener { onAction(HamburgerAction.LOCK) }
        } else {
            lockItem.visibility = View.GONE
        }

        // Sleep
        view.findViewById<View>(R.id.popoutItemSleep).setOnClickListener {
            onAction(HamburgerAction.SLEEP)
        }

        // Reload
        view.findViewById<View>(R.id.popoutItemReload).setOnClickListener {
            onAction(HamburgerAction.RELOAD)
        }

        // Exit
        view.findViewById<View>(R.id.popoutItemExit).setOnClickListener {
            onAction(HamburgerAction.EXIT)
        }

        // Control Center
        val ccItem = view.findViewById<View>(R.id.popoutItemControlCenter)
        ccItem.setOnClickListener {
            onAction(HamburgerAction.CONTROL_CENTER)
        }
        addTouchLogger(ccItem, "ControlCenter")
        // Default focus to Control Center (most common action)
        ccItem.post { ccItem.requestFocus() }

        // Also log Exit (second to last) for comparison
        addTouchLogger(view.findViewById(R.id.popoutItemExit), "Exit")
    }

    private fun bindLockedSection(view: View) {
        view.findViewById<View>(R.id.popoutItemReloadLocked).setOnClickListener {
            onAction(HamburgerAction.RELOAD)
        }
        view.findViewById<View>(R.id.popoutItemSleepLocked).setOnClickListener {
            onAction(HamburgerAction.SLEEP)
        }
        val unlockItem = view.findViewById<View>(R.id.popoutItemUnlock)
        unlockItem.setOnClickListener {
            onAction(HamburgerAction.UNLOCK)
        }
        addTouchLogger(unlockItem, "Unlock")
        // Default focus to Unlock (primary action)
        unlockItem.post { unlockItem.requestFocus() }
    }

    /**
     * Whether a Dashie account is linked on this device. The "Connect to
     * Mobile" entry only makes sense when there's an account to manage —
     * pure HA-only kiosk-mode users don't have a dashieapp.com account, so
     * we hide the entry for them.
     */
    private fun isSignedInToDashieAccount(view: View): Boolean {
        return com.dashieapp.Dashie.halite.preferences.AccountPreferences(view.context).isLinked
    }

    /**
     * Attach a 5-second long press on the logo that triggers PIN recovery.
     * Matches JS attachLongPress(logoWrapper, () => DashieNative.showPinRecoveryDialog(), 5000).
     */
    private fun attachLogoPinRecovery(view: View) {
        var timer: android.os.Handler? = null
        var runnable: Runnable? = null

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    val h = android.os.Handler(android.os.Looper.getMainLooper())
                    val r = Runnable { onAction(HamburgerAction.PIN_RECOVERY) }
                    timer = h
                    runnable = r
                    h.postDelayed(r, 5000L)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_MOVE -> {
                    runnable?.let { timer?.removeCallbacks(it) }
                    timer = null
                    runnable = null
                }
            }
            false
        }
    }

    /**
     * Add touch event logging to a view for debugging bottom-edge touch issues.
     */
    private fun addTouchLogger(view: View, label: String) {
        view.setOnTouchListener { v, event ->
            val loc = IntArray(2)
            v.getLocationOnScreen(loc)
            val screenBottom = v.resources.displayMetrics.heightPixels
            val viewBottom = loc[1] + v.height
            val distFromScreenBottom = screenBottom - event.rawY.toInt()
            when (event.action) {
                MotionEvent.ACTION_DOWN -> Log.w(TAG, "🔍 $label DOWN raw(${event.rawX.toInt()},${event.rawY.toInt()}) " +
                    "viewBounds=[${loc[0]},${loc[1]}→${loc[0]+v.width},${viewBottom}] " +
                    "screenH=$screenBottom distFromBottom=$distFromScreenBottom")
                MotionEvent.ACTION_UP -> Log.w(TAG, "🔍 $label UP raw(${event.rawX.toInt()},${event.rawY.toInt()}) distFromBottom=$distFromScreenBottom")
                MotionEvent.ACTION_CANCEL -> Log.w(TAG, "🔍 $label CANCEL — touch was intercepted!")
            }
            false // don't consume
        }
    }
}
