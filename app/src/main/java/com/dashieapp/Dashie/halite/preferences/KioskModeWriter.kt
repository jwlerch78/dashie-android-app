package com.dashieapp.Dashie.halite.preferences

import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * **The one writer for "this device is / is not in kiosk mode" (board D-017).**
 *
 * Kiosk mode is stored twice: `display.layoutMode == "kiosk"` and `account.forceKioskMode`.
 * `MainActivity.onCreate` treats `layoutMode` as the truth and re-derives the flag from it on
 * EVERY launch. So a writer that sets only the flag is undone by the next recreate:
 *
 * - The native *Settings → Account → Mode → Use Kiosk Mode* toggle wrote only the flag, so
 *   kiosk was lost on the next reboot, force-stop or memory kill.
 * - Turning that toggle OFF on a device whose `layoutMode` was already `"kiosk"` (entered via
 *   the Display layout picker or the ha_only path) cleared only the flag, so the next launch
 *   put the device BACK into kiosk.
 * - The JS `setForceKioskMode` bridge wrote only the flag and then called
 *   `activity.recreate()`, so it undid itself within a second.
 *
 * Both halves are written here together, and every toggle writer calls this instead of
 * assigning the flag (standing rule 1 — one writer, not a hand-mirrored pair per call site).
 *
 * Turning kiosk OFF moves `layoutMode` to `"widgets"` only when it is currently `"kiosk"`, so
 * a device already on another dashboard layout keeps it — the same default
 * `maybeRestoreFromHaOnly` uses. Clearing goes through [AccountPreferences.clearForcedKiosk],
 * which also clears `kioskFromHaOnly` (the device is no longer in kiosk by any route).
 *
 * ⚠️ `layout_mode` is cloud-synced. A stale cloud `"widgets"` applied back through
 * `JsBridgeSystemDelegate.setLayoutMode` still clears kiosk when the kiosk shell has no
 * synced baseline to protect the local edit — the same exposure the Display layout picker
 * already has. That path now logs `KIOSK_CLEARED_BY_JS_LAYOUT:` so it reports itself.
 */
object KioskModeWriter {

    private const val TAG = "KIOSK"

    /**
     * **D-017 (B): may a `setLayoutMode` write be allowed to take this device out of kiosk?**
     *
     * Pure, and separate from the setter that calls it, so the rule can be tested without a
     * `Context`, a `WebView` or SharedPreferences — and so that flipping it is a visible change to
     * a named rule rather than an edit inside a 900-line delegate.
     *
     * At the setter, a stale CLOUD replay and a USER picking a dashboard look identical. The only
     * thing that separates them is whether a cloud→Kotlin apply is in flight. John's Fire TV was
     * evicted from kiosk on every launch because nothing asked.
     *
     * ⚠️ BROAD form — John's explicit call, 2026-09-17, verbatim: **"broad"**. A deliberate remote
     * un-kiosk (console, another device) also arrives inside an apply and is refused too. A LOCAL
     * choice is never affected, because a local write is not an apply.
     */
    fun shouldRefuseCloudKioskClear(applyInFlight: Boolean, currentMode: String, incomingMode: String): Boolean =
        applyInFlight && currentMode == "kiosk" && incomingMode != "kiosk"

    fun set(display: DisplayPreferences, account: AccountPreferences, enabled: Boolean, reason: String) {
        val layoutBefore = display.layoutMode
        val flagBefore = account.forceKioskMode
        if (enabled) {
            display.layoutMode = "kiosk"
            account.forceKioskMode = true
        } else {
            if (layoutBefore == "kiosk") display.layoutMode = "widgets"
            account.clearForcedKiosk(reason)
        }
        PersistentLog.info(
            TAG,
            "KIOSKMODE: set enabled=$enabled — $reason; layoutMode $layoutBefore→${display.layoutMode}, " +
                "forceKioskMode $flagBefore→${account.forceKioskMode}"
        )
    }

    /**
     * Launch-time sync, called once from `MainActivity.onCreate`: `layoutMode` is the truth and
     * the flag follows it. Lives here rather than inline so MainActivity holds only the call.
     *
     * A CHANGE here means some writer set one half of kiosk mode without the other. That used to
     * be silent and looked like a lost setting, so it is logged loudly (standing rule 2).
     */
    fun rederiveFlag(display: DisplayPreferences, account: AccountPreferences) {
        val derived = display.layoutMode == "kiosk"
        if (account.forceKioskMode != derived) {
            PersistentLog.warn(
                TAG,
                "KIOSK_FLAG_REDERIVED: forceKioskMode ${account.forceKioskMode}→$derived from " +
                    "layoutMode=${display.layoutMode} — a writer set one without the other"
            )
        }
        account.forceKioskMode = derived
    }
}
