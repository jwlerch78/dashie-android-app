package com.dashieapp.Dashie.sidebar.callbacks

import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.NativeDialogHost
import com.dashieapp.Dashie.sidebar.NativeSidebarController
import com.dashieapp.Dashie.util.NativeRouteDrop

/**
 * The sidebar's kiosk-lock entries.
 *
 * 🔇 **Row 183 (rule 2), 2026-09-06.** All three dialog calls were `dialogHostProvider()?.…` — so
 * with no dialog host the user taps Lock, or Unlock, or Forgot PIN, and **nothing happens and
 * nothing is logged.** On a locked kiosk that is not a cosmetic gap: the unlock prompt is how the
 * device is recovered, and a silent refusal is indistinguishable from a dead touchscreen.
 *
 * Markers only — the behaviour is unchanged, each call still declines exactly as before.
 */
class SidebarLockCallbacks(
    private val halitePrefsProvider: () -> HalitePreferences?,
    private val dialogHostProvider: () -> NativeDialogHost?
) : NativeSidebarController.LockCallbacks {

    override fun isAppLocked(): Boolean = halitePrefsProvider()?.lock?.isLocked ?: false

    override fun showLockDialog() {
        dialogHostProvider()?.showLockDialogFromBridge() ?: drop("showLockDialog", "cannot LOCK")
    }

    override fun showUnlockDialog() {
        // Distinct from showLockDialog above even though they call the same host method: they are
        // different user intents, and on a locked device this is the recovery path.
        dialogHostProvider()?.showLockDialogFromBridge() ?: drop("showUnlockDialog", "cannot UNLOCK")
    }

    override fun showPinRecoveryDialog() {
        dialogHostProvider()?.showPinRecoveryDialogFromBridge()
            ?: drop("showPinRecoveryDialog", "cannot recover a forgotten PIN")
    }

    private fun drop(which: String, effect: String) = NativeRouteDrop.drop(
        site = "SidebarLockCallbacks.$which",
        lost = "dialogHost is null",
        effect = "$effect — the tap produces no dialog"
    )
}
