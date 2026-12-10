package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.view.MotionEvent
import android.view.View
import com.dashieapp.Dashie.R

/**
 * Stop a MOUSE click on a native overlay from also actuating the WebView beneath.
 *
 * ## D-003b (GitHub #3, gohamstergo) — the measurement, not a theory
 *
 * gohamstergo, 09-05: *"When clicking (via USB mouse) on buttons on the Dashie
 * sidebar, it seems to click-through and interact with the HA Dashboard beneath"*
 * — and *"i just armed my house alarm when sending diagnostics XD."*
 *
 * 🔑 **A mouse click on these overlays never travels the TOUCH channel at all.**
 * An on-device dispatch probe (Fire TV Stick 4K Max, Fire OS / Android 7.1.2)
 * recorded, for a single click at raw(75,701):
 *
 * ```
 * GENERIC panel     BTN_PRESS MOUSE btn=1 clickable=true
 * GENERIC backdrop  BTN_PRESS MOUSE btn=1 clickable=true
 * GENERIC stripRoot BTN_PRESS MOUSE btn=1 clickable=false
 * GENERIC WEBVIEW   BTN_PRESS MOUSE btn=1 clickable=true
 * ```
 *
 * **Not one `TOUCH … DOWN` line on any view.** The mouse delivers
 * `ACTION_BUTTON_PRESS` via [View.onGenericMotionEvent], and generic-motion
 * pointer events are offered to every view in the chain rather than stopping at
 * the first that handles them.
 *
 * ⚠️ **Which is why `android:clickable="true"` did not fix it** (`b1fec641`, kept
 * — it closes a real but SEPARATE hole where the strip's dead zones consumed no
 * TOUCH). `clickable` governs `onTouchEvent` only. The probe proves it directly:
 * `backdrop` is `clickable=true` and passes `BTN_PRESS` straight through.
 *
 * It is equally why a finger never reproduces this (touch channel, consumed
 * correctly) and why `input mouse tap` could not reproduce it on the Fire tablet
 * on 09-24 — that synthesises touch-path events, so the negative was structurally
 * incapable of finding this defect.
 *
 * ## What it consumes, and what it deliberately does not
 *
 * Only `ACTION_BUTTON_PRESS`/`ACTION_BUTTON_RELEASE` — the events that ACTUATE
 * something underneath. Hover and scroll pass through untouched: hover reaching
 * HA is harmless (it highlights; it does not arm an alarm), and swallowing scroll
 * would break the wheel over a popout or over the strip's icon column on short
 * screens (Echo Show 5).
 *
 * ## 🔴 Ordering hazard — this cost a full test cycle
 *
 * A View holds exactly ONE `OnGenericMotionListener`. [SidebarDispatchProbe]
 * attaches a non-consuming one for diagnosis, so **this must be applied AFTER the
 * probe** or the probe silently replaces it — which is precisely what happened at
 * 15:16 on 09-25: a build with the fix installed measured as unfixed because the
 * instrument had overwritten the thing it was measuring.
 */
fun View.consumeMouseButtonPresses() {
    setOnGenericMotionListener { _, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_BUTTON_PRESS,
            MotionEvent.ACTION_BUTTON_RELEASE -> true
            else -> false
        }
    }
}


/**
 * Every native overlay that is drawn INSIDE the main window, over the HA WebView.
 *
 * ## Why a list and not a tree walk
 *
 * The tempting generic fix — "consume if any visible sibling above the WebView
 * contains this point" — is wrong here. Several of these are full-screen
 * containers that are `VISIBLE` while being visually empty or transparent
 * (`overlayContainer`, `widgetContainer`), so a blanket rule would swallow every
 * mouse click on Home Assistant. The blocking set has to be chosen, not derived.
 *
 * ## Why it is safe to apply these at startup regardless of visibility
 *
 * Most start `GONE`. A `GONE` view receives no input at all, so attaching early
 * costs nothing and the consume begins the instant the overlay is shown — no
 * show/hide bookkeeping to drift out of sync.
 *
 * ## 🔴 Exempted deliberately — do not "fix" these by adding them
 *
 *  - `rootLayout` / `dashboardWebView` — the WebView IS the thing underneath;
 *    consuming here would make Home Assistant permanently inert to a mouse.
 *  - Leaf children of a listed overlay (`screenDimClock`, `creditLowPillText`,
 *    `haDisconnectedIcon`, …) — their parent already consumes, and generic-motion
 *    events stop there.
 *
 * Kept honest by `NativeOverlaysConsumeMouseTest`, which fails when a new
 * overlay-shaped id appears in `activity_main.xml` and is neither listed here nor
 * named in the test's exemptions.
 */
private val NATIVE_OVERLAY_IDS = intArrayOf(
    R.id.splashOverlay,
    R.id.widgetContainer,
    R.id.overlayContainer,
    R.id.screenDimOverlay,
    R.id.screensaverOverlayPanel,
    R.id.creditLowPill,
    R.id.haDisconnectedIndicator,
    R.id.inlineHaLoginBackButton,
    R.id.sidebarBackgroundStrip
)

/**
 * Apply [consumeMouseButtonPresses] to every native overlay in the main window.
 *
 * D-003b: a mouse click on any of these reaches `dashboardWebView` underneath and
 * actuates Home Assistant, because `ACTION_BUTTON_PRESS` travels the generic-motion
 * channel and is offered to every view in the chain. Measured on a Fire TV Stick
 * 4K Max; see [consumeMouseButtonPresses] for the probe output.
 *
 * The sidebar strip and the popouts are wired at their own construction sites
 * (they are built after this runs); everything else is covered here.
 */
fun applyMouseButtonConsumeToOverlays(activity: Activity) {
    var wired = 0
    NATIVE_OVERLAY_IDS.forEach { id ->
        val v = activity.findViewById<View>(id)
        if (v == null) {
            // No silent drops: a renamed or removed overlay id must not quietly
            // un-wire this. A miss here looks identical to the fix not working.
            android.util.Log.w("MouseConsume", "DROP: overlay id ${
                runCatching { activity.resources.getResourceEntryName(id) }.getOrElse { "0x%x".format(id) }
            } not found — mouse clicks on it will reach the WebView")
        } else {
            v.consumeMouseButtonPresses(); wired++
        }
    }
    android.util.Log.i("MouseConsume", "consume wired on $wired/${NATIVE_OVERLAY_IDS.size} overlays")
}
