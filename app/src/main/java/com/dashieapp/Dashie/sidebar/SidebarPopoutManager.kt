package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/**
 * Creates and positions popout views for sidebar popouts.
 *
 * Popouts are added directly to the Activity's decor view (not a PopupWindow)
 * so they share the Activity's full-screen touch region. PopupWindows have a
 * separate window that can't receive touches in the nav bar area, even with
 * setDecorFitsSystemWindows(false). Using the Activity's view hierarchy avoids
 * this limitation.
 *
 * Each popout appears to the right of the sidebar strip, vertically
 * centered on the anchor button or bottom-aligned.
 */
class SidebarPopoutManager(
    private val activity: Activity
) {
    // Support callers that pass Context (it must be an Activity)
    constructor(context: android.content.Context) : this(context as Activity)

    companion object {
        private const val TAG = "PopoutManager"
        private const val GAP_DP = 8
    }

    private var popoutView: View? = null
    private var backdropView: View? = null
    private var popoutId: String? = null
    private var stripPanelRef: View? = null
    private var anchorButtonRef: View? = null
    private var alignmentMode: Alignment = Alignment.CENTER_ON_ANCHOR
    private var dismissCallback: (() -> Unit)? = null

    /** The one child popout beside the active popout (see [SidebarFlyout]). Closed whenever the parent is. */
    val flyout = SidebarFlyout(activity)

    /** Open [layoutResId] as a flyout beside the active popout's [row]. NoRoom when no popout is open. */
    fun openFlyout(layoutResId: Int, row: View, flyoutId: String, beforeMeasure: (View) -> Unit = {}): SidebarFlyout.Result {
        val parent = popoutView ?: return SidebarFlyout.Result.NoRoom.also {
            Log.w(TAG, "DROP: FLYOUT $flyoutId requested with no popout open - caller falls back")
        }
        return flyout.open(layoutResId, parent, row, flyoutId, beforeMeasure)
    }

    val isPopoutVisible: Boolean get() = popoutView?.parent != null
    val currentPopoutId: String? get() = popoutId

    /** Get the active popout's content view (for re-theming after dark mode toggle). */
    val activeContentView: View? get() = popoutView

    enum class Alignment {
        /** Bottom of popout aligns with bottom of strip panel.
         *  Used by the landscape sidebar's hamburger popout. */
        BOTTOM,
        /** Popout is vertically centered on the anchor button.
         *  Used by the landscape sidebar's volume + brightness popouts. */
        CENTER_ON_ANCHOR,
        /** Popout sits ABOVE the strip panel, left edge aligned with
         *  the anchor button's left edge. Used by the portrait bottom
         *  bar's hamburger popout — pins to the start (left) edge so
         *  the popout extends rightward from the leftmost button. */
        ABOVE_ANCHOR_START,
        /** Popout sits ABOVE the strip panel, horizontally centered on
         *  the anchor button. Used by the portrait bottom bar's
         *  volume + brightness popouts. */
        ABOVE_ANCHOR_CENTER
    }

    private fun isAboveAlignment(a: Alignment): Boolean =
        a == Alignment.ABOVE_ANCHOR_START || a == Alignment.ABOVE_ANCHOR_CENTER

    /** The decor view where we add popout views */
    private val decorView: FrameLayout
        get() = activity.window.decorView as FrameLayout

    /**
     * The bottom a popout aligns to: **the strip's own bottom, unmodified.**
     *
     * 🔴 **ROWS 183 / 205 — THE CLAMP THAT USED TO LIVE HERE IS REVERTED (2026-09-07, John's word:
     * *"Let's revert it so the popup is in the right place again."*). It was built on a premise
     * nobody ever tested, and the premise is false.**
     *
     * ## The premise
     *
     * Rounds 3–6 all rested on one unstated assumption: **that the bottom band of the screen — the
     * strip of pixels the system bars occupy — is DEAD SPACE, where a popout row would be neither
     * visible nor touchable.** From that, everything followed: the strip is laid out to 789 in a
     * 736-px window, the last 53 px is one 52-px `popout_hamburger.xml` row, that row is Control
     * Center, therefore Control Center is unreachable, therefore clamp. The arithmetic was right.
     * **The premise was never measured.**
     *
     * ## The measurement, 2026-09-07 — it is false on both devices
     *
     * | | |
     * |---|---|
     * | **Samsung `R9JT10FWLQE`** | John's own finger: `TAP-DOWN at (1043,1137)` — **9 px beyond that device's declared `app=1128` frame** — delivered to the app |
     * | **Fire `GN43T4035025014Q`** | John's own finger: `TAP-DOWN at (719,763)` — **27 px inside the 64-px band** — delivered to the app |
     * | corroboration | four injected `input tap`s at y=770/795 on the Fire, agreeing with his finger on the same device and band |
     *
     * Every one of those taps was reported by the inset APIs as landing in a `tappableBottom=64`
     * (Fire) / `72` (Samsung) dead zone. **They all reached the app.** So the band is live, no
     * popout row was ever unreachable, and **a centre tap on the "3 px" Control Center row would
     * have worked all along** — it was *drawn* clipped, not made untouchable.
     *
     * ## What the clamp actually cost
     *
     * Round 5 (2026-09-06) clamped the popout to `decorH − ignVis` and thereby took **~60 px of
     * LIVE touch area** off John's Samsung — a real, user-visible regression on his daily device,
     * introduced to defend against a hazard that does not exist. Round 6 changed the input and
     * measured identically on both devices, so it was that same regression under a new name.
     *
     * 📌 **The whole line produced six rounds, one user-visible regression, and zero underlying
     * bugs.** John's summary is the sharpest statement of why, and it belongs here rather than in a
     * status file: ***"we were chasing a UI bug when that UI has been tested by actual human hands
     * for months."*** Row 183 was opened from a synthetic rig state (`ha_only` + `force_kiosk_mode`
     * + a deliberately unresolvable HA URL), was never reproduced by a user, and its own row still
     * said *"not established whether this is a real product gap"* while six rounds were spent on it.
     *
     * ⚠️ **Do not re-add a clamp here without measuring the premise first** — a `TAP-DOWN` in the
     * band, on the device you care about, before any code. The diagnostics below are left in place
     * precisely so that costs one log line rather than another six rounds.
     */
    private fun alignmentBottom(rawStripBottom: Int): Int {
        val bound = readBound()

        // 🔬 DIAGNOSTIC ONLY — nothing below changes the returned value. Kept because these lines
        // are what falsified four rounds of fixes, and because a future reader who genuinely does
        // hit an unreachable popout needs the numbers in hand rather than a fresh instrumentation
        // round. `clamped=false` is now unconditional and true by construction.
        Log.i(TAG, "POPOUT-BOUND raw=$rawStripBottom bound=$rawStripBottom clamped=false " +
            "(reverted 09-07; diagnostic usable=${bound.usable} [${bound.note}]) (rows 183/205)")
        logBoundCandidates()
        if (bound.usable in 1 until rawStripBottom) {
            // Deliberately NOT a `DROP:` any more: nothing is being dropped. This is the number the
            // old clamp WOULD have removed, printed so the counterfactual stays visible on a device
            // where someone suspects a real reachability problem.
            Log.i(TAG, "POPOUT-BOUND note: the reverted clamp would have cut " +
                "${rawStripBottom - bound.usable}px here; measured 09-07, that band accepts touch " +
                "on both test devices, so the popout keeps it (rows 183/205)")
        }
        return rawStripBottom
    }

    /**
     * 🔬 **ROUND 4 — a MEASUREMENT, not a fix. This function changes no behaviour and is not
     * consulted by anything; it prints, and that is all it does.**
     *
     * Rounds 1, 2 and 3 each shipped the most plausible source of the app-frame bottom and each
     * came back from N's device wrong. Round 3's own log settled both of its inputs at once —
     * `POPOUT-BOUND raw=789 usable=800 chosen=789 clamped=false`, and since
     * `insetDerived = decorH − insetBottom` would have produced **736** had `insetBottom` been 64,
     * that single line proves **`frame.bottom == 800` AND `getInsets(systemBars()).bottom == 0`**
     * on that hardware. `dumpsys window` insists the app frame is **736** (`cur=1280x800`,
     * `app=1280x736`), and the accessibility dump clips the Control Center row at 736 — so the
     * quantity exists and is observable; we have simply been asking the wrong APIs for it.
     *
     * A fourth guess costs N exactly the same device walk as a measurement and can come back
     * uninformative. **A measurement cannot.** So this prints every candidate side by side, once
     * per reposition, and round 5 becomes a one-line change chosen by the numbers rather than by
     * plausibility.
     *
     * Two named hypotheses this is built to settle (both **untested** — that is the point):
     *  - **N's:** `getInsets(systemBars())` reports 0 for bars that are currently *hidden*
     *    (immersive / edge-to-edge), while `getInsetsIgnoringVisibility(systemBars())` reports
     *    their layout size regardless. If so the second reads 64 where the first reads 0.
     *  - **O's:** `app=1280x736` is what `Display.getSize()` / `WindowMetrics` report, as against
     *    `getRealSize()` = 800 — i.e. read the app frame directly instead of deriving it.
     *
     * Everything is individually guarded: one unavailable API must not cost us the other readings,
     * which is the whole value of doing them together.
     */
    private fun logBoundCandidates() {
        fun safe(label: String, read: () -> Any?): String =
            try { "$label=${read()}" } catch (e: Throwable) { "$label=ERR(${e.javaClass.simpleName})" }

        val parts = mutableListOf<String>()

        parts += safe("decorH") { decorView.height }
        parts += safe("contentH") { activity.findViewById<View>(android.R.id.content)?.height }

        parts += safe("frameBottom") {
            val r = android.graphics.Rect(); decorView.getWindowVisibleDisplayFrame(r); r.bottom
        }

        val wi = try { decorView.rootWindowInsets } catch (e: Throwable) { null }
        parts += "rootInsets=${if (wi == null) "NULL" else "present"}"

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            parts += safe("sysBarsBottom") {
                wi?.getInsets(android.view.WindowInsets.Type.systemBars())?.bottom
            }
            // 🔴 N's hypothesis lives or dies on this one being 64 where the line above is 0.
            parts += safe("sysBarsIgnVisBottom") {
                wi?.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars())?.bottom
            }
            parts += safe("navBarBottom") {
                wi?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom
            }
            parts += safe("navBarIgnVisBottom") {
                wi?.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars())?.bottom
            }
        } else {
            parts += safe("systemWindowInsetBottom") {
                @Suppress("DEPRECATION") wi?.systemWindowInsetBottom
            }
        }

        // ── O's hypothesis: read the app frame directly rather than deriving it from insets.
        val display = try {
            @Suppress("DEPRECATION") activity.windowManager.defaultDisplay
        } catch (e: Throwable) { null }
        // ⚠️ Report NULL rather than the Point's default 0 when there is no Display. A 0 here would
        // be a reading that means "not looked" wearing the clothes of a measurement — the exact
        // failure this whole round exists to stop, and it would look like a plausible answer.
        parts += safe("displayGetSizeY") {
            val d = display
            if (d == null) "NULL" else {
                val p = android.graphics.Point()
                @Suppress("DEPRECATION") d.getSize(p)
                p.y
            }
        }
        parts += safe("displayGetRealSizeY") {
            val d = display
            if (d == null) "NULL" else {
                val p = android.graphics.Point()
                @Suppress("DEPRECATION") d.getRealSize(p)
                p.y
            }
        }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            parts += safe("winMetricsBoundsBottom") {
                activity.windowManager.currentWindowMetrics.bounds.bottom
            }
            parts += safe("winMetricsInsetBottom") {
                activity.windowManager.currentWindowMetrics.windowInsets
                    .getInsets(android.view.WindowInsets.Type.systemBars()).bottom
            }
            parts += safe("winMetricsIgnVisBottom") {
                activity.windowManager.currentWindowMetrics.windowInsets
                    .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars()).bottom
            }

            // 🔬 ROW 205 — the candidates above CANNOT discriminate the two devices. Measured
            // 2026-09-07: the Fire tablet (bar hidden but OCCUPYING 64 px) and a Samsung tablet
            // in immersive kiosk (bar hidden, occupying NOTHING) print the SAME SHAPE for every
            // one of them — sysBars 0/0, ignVis 64/72, frameBottom == decorH on both, and
            // displayGetSize excluding the bar height on both (736 of 800; 1128 of 1200). So the
            // deprecated Display.getSize() call, which round 5 kept "as evidence", does not
            // discriminate either — that hypothesis is dead.
            //
            // The two devices differ in where a FINGER CAN LAND, not in any inset above. These
            // two are the APIs made for exactly that question:
            //   tappableElement — 0 when a bar is hidden or transient (nothing blocking touch),
            //                     the bar height when it genuinely occupies. THE candidate.
            //   systemGestures  — the control: it reports a gesture zone regardless, so if BOTH
            //                     move together we are reading "a bar exists", not "touch is
            //                     blocked", and neither is the discriminator.
            // Read them on both devices before any fix; the numbers pick the bound, not us.
            parts += safe("tappableBottom") {
                activity.windowManager.currentWindowMetrics.windowInsets
                    .getInsets(android.view.WindowInsets.Type.tappableElement()).bottom
            }
            // 🔴 ROUND 6 reads `tappableElement` off the DECOR's insets, not off
            // `currentWindowMetrics` — so print the decor's own value too. Two different inset
            // objects agreed at 64 on the Fire tablet (`currentWindowMetrics` here and
            // `webView.rootWindowInsets` in TouchDebug's TAP-DOWN line), but "agreed on two
            // objects" is not "agreed on the third", and the bound is computed from the third.
            // Without this the fix's own input would be the one number nobody had read.
            parts += safe("tappableBottomDecor") {
                wi?.getInsets(android.view.WindowInsets.Type.tappableElement())?.bottom
            }
            parts += safe("gestureBottom") {
                activity.windowManager.currentWindowMetrics.windowInsets
                    .getInsets(android.view.WindowInsets.Type.systemGestures()).bottom
            }
        }

        Log.i(TAG, "POPOUT-BOUND-CANDIDATES ${parts.joinToString(" ")} (row 183 round 4 measurement)")
    }

    /**
     * 🔴 **The bound that matters, and my first fix used the wrong one** (row 183, corrected
     * 2026-09-06 after it FAILED N's device check).
     *
     * I clamped to `decorView.height`. On the 1280×800 Fire tablet the decor is the whole screen
     * (~800), so `789 < 800` never tripped and the clamp was a no-op — N's build carried the code
     * and the `DROP:` line never appeared, with the popout byte-identically broken. **A clamp to a
     * bound that is never exceeded is not a clamp.**
     *
     * The popout IS added to the decor, which is exactly why the decor is the wrong bound: that
     * choice is deliberate (see the class header — a `PopupWindow` cannot take touches in the nav
     * bar area), and it means a child *may* be positioned under the system bars, where it is
     * neither visible nor touchable.
     *
     * 🔴 **And `android.R.id.content` is ALSO the wrong bound — round 2, also FAILED on device.**
     * This app draws behind the system bars, so the content view measures the full **800** too:
     * `min(800, 800)` never clamped, and 789 sailed through a second time. `dumpsys window` gives
     * the two numbers that matter — `cur=1280x800` (the display) and `app=1280x736` (the app
     * frame); the 64 px between them is the nav bar. **No view's raw height carries that
     * distinction**, which is the whole lesson: the bound is a property of the WINDOW, not of any
     * view in it.
     *
     * So it comes from the window itself, two ways, and takes the smaller:
     *  - `getWindowVisibleDisplayFrame` — what the window manager says is on screen;
     *  - `decorHeight − systemBars().bottom` — the same quantity from the other direction, with
     *    the pre-API-30 `systemWindowInsetBottom` path behind it.
     *
     * Either alone would do on N's tablet; both are read because they disagree on some OEMs and
     * the smaller is the one the user can actually touch. Falls back to the decor only when
     * neither is available, which is the pre-row-183 behaviour and no worse than it.
     *
     * 📌 Two numbers, one squeeze, and they are not the same quantity — worth keeping straight
     * because chasing either alone misleads: **53** = 789 − 736, the band of the popout that sits
     * below the usable area; **61** = 541 − 480, the difference between what the content wanted
     * and what it was measured at. The first is what this method fixes.
     *
     * ⚠️ **Test coverage, stated exactly.** This method READS; `PopoutBound` DECIDES, and only the
     * deciding half is under test (`PopoutBoundTest`, both device shapes, with the injection
     * recorded). Robolectric 4.14.1 has no inset setter at all — `ShadowViewRootImpl` exposes only
     * `getWindowInsets` — so **which API is read here is provable on a device and nowhere else.**
     * `PopoutAlignmentBottomTest` covers the visible-frame path through Robolectric's own display
     * config; do not cite either class as proof that `tappableElement` is the value being read.
     *
     * 🔴 **ROUND 6 replaced `getInsetsIgnoringVisibility(systemBars())` with
     * `getInsets(tappableElement())`** — the reasoning, the measurement and the falsifiable
     * prediction are all in `PopoutBound`'s KDoc, which is where the decision now lives.
     */
    private fun usableBottom(): Int = readBound().usable

    /** The three window readings plus round 5's, for the decision and for the log line. */
    private fun readBound(): PopoutBound.Result {
        val decorH = decorView.height
        if (decorH <= 0) return PopoutBound.compute(0, 0, 0, 0)

        // ── the visible display frame: what the window manager says is on screen
        val frame = android.graphics.Rect()
        decorView.getWindowVisibleDisplayFrame(frame)

        val wi = decorView.rootWindowInsets
        val tappable: Int
        val ignVis: Int
        if (wi != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            tappable = wi.getInsets(android.view.WindowInsets.Type.tappableElement()).bottom
            ignVis = wi.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars()).bottom
        } else {
            // ⚠️ UNCHANGED FROM ROUND 5, and NOT equivalent — stated so this fix is not read as
            // complete for every device. `systemWindowInsetBottom` is a VISIBLE inset, so a
            // pre-API-30 device in this same state reads 0 and goes unclamped exactly as before.
            // There is no `tappableElement` before R and no ignoring-visibility variant either, so
            // there is nothing to swap in. `Display.getSize()` would corroborate (it reported 736
            // on the Fire tablet) but it is deprecated on the shipped levels and is kept as
            // evidence, not as a source.
            @Suppress("DEPRECATION")
            val legacy = wi?.systemWindowInsetBottom ?: 0
            tappable = legacy
            ignVis = legacy
        }

        return PopoutBound.compute(decorH, frame.bottom, tappable, ignVis)
    }

    /**
     * Show a popout anchored to the given button, or dismiss if same popout is already showing.
     * Returns the inflated content view, or null if dismissed.
     *
     * @param beforeMeasure fills the inflated view BEFORE its height is measured. 🔴 A popout whose
     *   rows are added after this returns is placed for its EMPTY height and then CLIPPED: the view
     *   is attached with `topMargin = stripBottom − emptyHeight` and WRAP_CONTENT, so its laid-out
     *   height caps at the space below that margin, and [repositionActivePopout] reads that capped
     *   height back and settles on it. Found on the Samsung (A s196): the Event Theme chooser drew
     *   177 px — title and one team — with the second team and "No theme today" unreachable. The
     *   HAMBURGER hits it too (plan 214ff3a13 A6/A7): its `bind` shows rows that inflate `gone` (Edit
     *   Layout; the Event Theme row too, until it was removed), so it binds here via [HamburgerPopout.show].
     *   Volume and brightness pass nothing.
     */
    fun togglePopout(
        layoutResId: Int,
        anchorButton: View,
        stripPanel: View,
        popoutId: String,
        alignment: Alignment = Alignment.CENTER_ON_ANCHOR,
        showBackdrop: Boolean = true,
        onDismiss: () -> Unit = {},
        beforeMeasure: (View) -> Unit = {}
    ): View? {
        // Toggle off if same popout
        if (this.popoutId == popoutId && popoutView != null) {
            dismissPopout()
            return null
        }
        dismissPopout()

        val inflater = LayoutInflater.from(activity)
        val tempParent = FrameLayout(activity)
        val contentView = inflater.inflate(layoutResId, tempParent, false)
        beforeMeasure(contentView)

        // Calculate position using getLocationInWindow (we're in the same window now)
        val density = activity.resources.displayMetrics.density
        val gap = (GAP_DP * density).toInt()

        val stripLoc = IntArray(2)
        stripPanel.getLocationInWindow(stripLoc)
        val anchorLoc = IntArray(2)
        anchorButton.getLocationInWindow(anchorLoc)
        val screenWidth = activity.resources.displayMetrics.widthPixels
        val safeMargin = (16 * density).toInt()

        // X position depends on alignment family:
        //   BOTTOM / CENTER_ON_ANCHOR: popout sits to the RIGHT of the
        //     strip (landscape sidebar at left edge of screen).
        //   ABOVE_ANCHOR_*: popout sits ABOVE the strip (portrait bottom
        //     bar); X comes from the anchor button's position with the
        //     final adjustment applied AFTER popoutWidth is known.
        val xRightOfStrip = stripLoc[0] + stripPanel.width + gap
        val isAbove = isAboveAlignment(alignment)
        // For above-alignment we don't know xPos yet — pick a provisional
        // value (anchor start). Final xPos is recomputed after we know
        // popoutWidth.
        val xPos = if (isAbove) anchorLoc[0] else xRightOfStrip

        // Cap popout width to the space available next to the anchor.
        // On narrow-portrait devices (Lenovo Smart Clock 2 class) the popout's intrinsic
        // width (e.g. 400dp volume popout) can exceed the visible area, causing the right
        // edge to be clipped behind the screen. With a capped width, the HorizontalScrollView
        // inside takes over and the user can swipe to reach the clipped controls.
        // For above-alignment the popout floats above the bar so it can use almost the
        // full screen width — only the safe-margin on each side is reserved.
        val maxPopupWidth = if (isAbove) {
            (screenWidth - 2 * safeMargin).coerceAtLeast((120 * density).toInt())
        } else {
            (screenWidth - xRightOfStrip - safeMargin).coerceAtLeast((120 * density).toInt())
        }

        // Use the root view's specified width (e.g. 286dp), fall back to wrap_content, then
        // clamp to available space. If the layout declares wrap_content, measure against
        // the max to discover content's natural width and cap at our max.
        val lp = contentView.layoutParams
        val declaredWidth = lp?.width ?: ViewGroup.LayoutParams.WRAP_CONTENT
        val popupWidth: Int = when {
            declaredWidth > 0 && declaredWidth > maxPopupWidth -> maxPopupWidth
            declaredWidth > 0 -> declaredWidth
            else -> {
                // Wrap_content root — measure to get natural width, then cap
                contentView.measure(
                    View.MeasureSpec.makeMeasureSpec(maxPopupWidth, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                val natural = contentView.measuredWidth
                if (natural > maxPopupWidth || natural == 0) maxPopupWidth else natural
            }
        }

        // Re-measure height with the final width so positioning math uses real height
        val widthSpec = View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY)
        contentView.measure(
            widthSpec,
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popupHeight = contentView.measuredHeight

        val topMargin = (8 * density).toInt()
        val stripBottom = alignmentBottom(stripLoc[1] + stripPanel.height)
        val stripTop = stripLoc[1]

        var yPos: Int
        var finalHeight = popupHeight
        // xPos is recomputed for above-alignment now that popupWidth is known.
        var finalX = xPos

        when (alignment) {
            Alignment.BOTTOM -> {
                yPos = stripBottom - popupHeight
            }
            Alignment.ABOVE_ANCHOR_START -> {
                // Popout floats above the (horizontal) bar, left-aligned with
                // anchor. Anchored to anchor.left so the leftmost button's
                // popout pins to the bar's start edge.
                yPos = stripTop - popupHeight - gap
                finalX = anchorLoc[0]
            }
            Alignment.ABOVE_ANCHOR_CENTER -> {
                yPos = stripTop - popupHeight - gap
                val anchorCenterX = anchorLoc[0] + anchorButton.width / 2
                finalX = anchorCenterX - popupWidth / 2
            }
            else -> {
                // CENTER_ON_ANCHOR — landscape sidebar's volume/brightness.
                val anchorCenter = anchorLoc[1] + anchorButton.height / 2
                yPos = anchorCenter - popupHeight / 2
            }
        }

        if (isAboveAlignment(alignment)) {
            // Clamp X within screen bounds with safe-margin on both sides,
            // then clamp Y so the popout doesn't run off the top edge.
            val maxLeft = (screenWidth - popupWidth - safeMargin).coerceAtLeast(safeMargin)
            finalX = finalX.coerceIn(safeMargin, maxLeft)
            yPos = yPos.coerceAtLeast(topMargin)
        } else {
            // Vertical-strip alignments: cap height if it exceeds available space
            val maxHeight = stripBottom - topMargin
            if (popupHeight > maxHeight) {
                finalHeight = maxHeight
                yPos = topMargin
            } else {
                val maxTop = stripBottom - popupHeight
                yPos = yPos.coerceIn(topMargin, maxTop.coerceAtLeast(topMargin))
            }
        }

        Log.i(TAG, "togglePopout($popoutId) popupH=${popupHeight}px stripBot=$stripBottom " +
            "yPos=$yPos popBot=${yPos + finalHeight}")

        // Add a semi-transparent dim backdrop to intercept outside touches and dismiss.
        // When showBackdrop=false (e.g. onboarding tips), skip the backdrop entirely
        // so touches pass through to the WebView (tip card buttons need to be tappable).
        val backdrop = if (showBackdrop) {
            View(activity).apply {
                setBackgroundColor(0x66000000.toInt()) // 40% black dim
                setOnClickListener { dismissPopout() }
                isFocusable = false
                // D-003b: the dismiss click must not ALSO actuate whatever Home
                // Assistant has underneath. Measured leaking at raw(849,419) with a
                // popout open — clicking away from a menu is the most natural
                // gesture there is, and it was arming HA controls.
                consumeMouseButtonPresses()
            }
        } else null
        backdrop?.let {
            decorView.addView(it, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }

        // Add the content view with WRAP_CONTENT height initially.
        // The caller's bind() may change section visibility (e.g. locked vs unlocked),
        // so we let the view size itself, then repositionActivePopout() adjusts position.
        val contentLp = FrameLayout.LayoutParams(popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = finalX
            this.topMargin = yPos
        }
        decorView.addView(contentView, contentLp)
        // D-003b: same generic-motion leak as the strip. gohamstergo armed his house
        // alarm clicking a popout, so this is the surface the reported harm came from.
        contentView.consumeMouseButtonPresses()

        popoutView = contentView
        backdropView = backdrop
        this.popoutId = popoutId
        stripPanelRef = stripPanel
        anchorButtonRef = anchorButton
        alignmentMode = alignment
        dismissCallback = onDismiss

        // Reposition after layout with actual rendered height
        contentView.post {
            repositionActivePopout()
        }
        return contentView
    }

    /**
     * Show a popout directly BELOW a rect in window px — the Event Theme chooser opened from the header's
     * game-day banner (John via Y, 2026-09-13). Every other placement here anchors to the sidebar strip;
     * this one anchors to a web element, so it takes the rect rather than views. Placement is
     * [PopoutBelowRect] (pure, tested).
     *
     * Scale is applied HERE, from the top-centre: `NativeSidebarController.applyPopoutScale` pivots at the
     * bottom-left (a strip popout grows away from the strip), which would grow this modal UP over the banner
     * it belongs under. [repositionActivePopout] leaves it alone (no strip reference).
     *
     * @param beforeMeasure fills the rows BEFORE measuring — the 177-px lesson in [togglePopout].
     * @return the content view, or null when the same popout was showing (toggle off).
     */
    fun showPopoutBelowRect(
        layoutResId: Int,
        anchor: android.graphics.Rect,
        popoutId: String,
        scale: Float = 1f,
        onDismiss: () -> Unit = {},
        beforeMeasure: (View) -> Unit = {},
    ): View? {
        if (this.popoutId == popoutId && popoutView != null) {
            dismissPopout()
            return null
        }
        dismissPopout()

        val contentView = LayoutInflater.from(activity).inflate(layoutResId, FrameLayout(activity), false)
        beforeMeasure(contentView)

        val density = activity.resources.displayMetrics.density
        val gap = (GAP_DP * density).toInt()
        val safeMargin = (16 * density).toInt()
        val screenWidth = decorView.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels
        val screenHeight = decorView.height.takeIf { it > 0 } ?: activity.resources.displayMetrics.heightPixels

        val maxWidth = (screenWidth - 2 * safeMargin).coerceAtLeast((120 * density).toInt())
        val declaredWidth = contentView.layoutParams?.width ?: ViewGroup.LayoutParams.WRAP_CONTENT
        val popupWidth = if (declaredWidth > 0) minOf(declaredWidth, maxWidth) else {
            contentView.measure(
                View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            contentView.measuredWidth.takeIf { it in 1..maxWidth } ?: maxWidth
        }
        contentView.measure(
            View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popupHeight = contentView.measuredHeight

        val placement = PopoutBelowRect.compute(
            anchor, popupWidth, popupHeight, scale, screenWidth, screenHeight, gap, safeMargin
        )
        Log.i(TAG, "showPopoutBelowRect($popoutId) anchor=$anchor popup=${popupWidth}x$popupHeight scale=$scale " +
            "-> left=${placement.left} top=${placement.top} layoutH=${placement.layoutHeight ?: "wrap"} " +
            "screen=${screenWidth}x$screenHeight")

        val backdrop = View(activity).apply {
            setBackgroundColor(0x66000000.toInt())
            setOnClickListener { dismissPopout() }
            isFocusable = false
            // D-003b: second backdrop path — same dismiss-click leak.
            consumeMouseButtonPresses()
        }
        decorView.addView(backdrop, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        contentView.pivotX = popupWidth / 2f
        contentView.pivotY = 0f
        contentView.scaleX = scale
        contentView.scaleY = scale
        decorView.addView(contentView, FrameLayout.LayoutParams(
            popupWidth, placement.layoutHeight ?: ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            leftMargin = placement.left
            topMargin = placement.top
        })
        // D-003b: popouts leak mouse BTN_PRESS to the WebView exactly as the strip
        // did. This is the SECOND mount path — both need it, which is why the
        // consume lives in a shared helper rather than being written twice.
        contentView.consumeMouseButtonPresses()

        popoutView = contentView
        backdropView = backdrop
        this.popoutId = popoutId
        stripPanelRef = null
        anchorButtonRef = null
        dismissCallback = onDismiss
        return contentView
    }

    /**
     * Reposition the active popout using its actual rendered height.
     * Called automatically after show and can be called after dynamic content changes.
     */
    fun repositionActivePopout() {
        val contentView = popoutView ?: return
        val stripPanel = stripPanelRef ?: return

        val popupHeight = contentView.height
        val popupWidth = contentView.width
        if (popupHeight <= 0) return

        val density = activity.resources.displayMetrics.density
        val gap = (GAP_DP * density).toInt()
        val screenWidth = activity.resources.displayMetrics.widthPixels
        val safeMargin = (16 * density).toInt()

        val stripLoc = IntArray(2)
        stripPanel.getLocationInWindow(stripLoc)
        val stripBottom = alignmentBottom(stripLoc[1] + stripPanel.height)
        val stripTop = stripLoc[1]

        val topMargin = (8 * density).toInt()
        val maxHeight = stripBottom - topMargin

        var xPos: Int
        var yPos: Int
        var constrainedHeight: Int = ViewGroup.LayoutParams.WRAP_CONTENT

        if (isAboveAlignment(alignmentMode)) {
            val anchor = anchorButtonRef
            val anchorLoc = IntArray(2)
            anchor?.getLocationInWindow(anchorLoc)
            yPos = (stripTop - popupHeight - gap).coerceAtLeast(topMargin)
            xPos = if (anchor != null && alignmentMode == Alignment.ABOVE_ANCHOR_CENTER) {
                anchorLoc[0] + anchor.width / 2 - popupWidth / 2
            } else if (anchor != null) {
                anchorLoc[0]
            } else {
                safeMargin
            }
            val maxLeft = (screenWidth - popupWidth - safeMargin).coerceAtLeast(safeMargin)
            xPos = xPos.coerceIn(safeMargin, maxLeft)
        } else {
            xPos = stripLoc[0] + stripPanel.width + gap
            if (popupHeight > maxHeight) {
                yPos = topMargin
                constrainedHeight = maxHeight
            } else if (alignmentMode == Alignment.BOTTOM) {
                yPos = stripBottom - popupHeight
            } else {
                // CENTER_ON_ANCHOR: center popout vertically on the anchor button
                val anchor = anchorButtonRef
                if (anchor != null) {
                    val anchorLoc = IntArray(2)
                    anchor.getLocationInWindow(anchorLoc)
                    val anchorCenter = anchorLoc[1] + anchor.height / 2
                    yPos = anchorCenter - popupHeight / 2
                    // Clamp within strip bounds
                    val maxTop = stripBottom - popupHeight
                    yPos = yPos.coerceIn(topMargin, maxTop.coerceAtLeast(topMargin))
                } else {
                    val maxTop = stripBottom - popupHeight
                    yPos = maxTop.coerceAtLeast(topMargin)
                }
            }
        }

        Log.i(TAG, "reposition popupH=$popupHeight stripBot=$stripBottom yPos=$yPos xPos=$xPos " +
            "popBot=${yPos + popupHeight} align=$alignmentMode")

        val lp = contentView.layoutParams as? FrameLayout.LayoutParams ?: return
        lp.leftMargin = xPos
        lp.topMargin = yPos
        lp.height = constrainedHeight
        contentView.layoutParams = lp
        // A flyout follows its parent; posted, so it reads the parent's position after this layout.
        if (flyout.isOpen) contentView.post { flyout.reposition() }
    }

    fun dismissPopout() {
        // The parent never closes without its flyout: John, 10-20 — "everything should close".
        flyout.close("its parent popout closed")
        val content = popoutView
        val backdrop = backdropView
        val callback = dismissCallback

        popoutView = null
        backdropView = null
        popoutId = null
        stripPanelRef = null
        anchorButtonRef = null
        dismissCallback = null

        if (content?.parent != null) {
            (content.parent as? ViewGroup)?.removeView(content)
        }
        if (backdrop?.parent != null) {
            (backdrop.parent as? ViewGroup)?.removeView(backdrop)
        }
        callback?.invoke()
    }
}
