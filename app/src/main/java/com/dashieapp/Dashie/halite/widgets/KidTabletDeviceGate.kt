package com.dashieapp.Dashie.halite.widgets

import android.util.Log

/**
 * **Is THIS DEVICE a kid tablet?** A device fact, pushed by the web shell. It is NOT a role.
 *
 * 🔴 **Device-keyed, not role-keyed. Read this before touching it.** [ShellRoleGate] says *who is
 * acting* (`kid`, or the credential role when a grown-up acts). This says *what the device is*, and
 * it stays true while a grown-up acts on a kid tablet. John ruled on 2026-09-27 that the kid chrome
 * (My stuff in place of the hamburger, the avatar switcher, the portrait bottom bar in single panel)
 * is keyed on the DEVICE for whoever is acting, and that the hamburger does not return for a
 * grown-up. Deriving it from the role would hand a grown-up on a kid tablet the family-dashboard
 * chrome, which is what that ruling removed. (Kid-tablet build plan
 * `.reference/build-plans/20260927_KID_TABLET_DASHBOARD_SHELL.md` §7b, ruling 13.)
 *
 * ## Why a push and not a preference
 * The value is `display.kidsMode`, web-owned with ONE writer (`setDeviceMode()` in
 * `js/utils/device-mode.js`) and deliberately `DUMP_EXEMPT` with no Kotlin pref. A Kotlin copy
 * would be a second holder of it. So, like [ShellRoleGate], this is an in-memory surface: JS
 * asserts it, Kotlin gates its chrome on it, nothing persists, nothing writes back.
 *
 * ## It arrives LATE, so consumers must re-apply on change
 * JS pushes this at the end of `initializeCore`. Anything that computed chrome before then computed
 * it with `false`. [onChanged] exists so those surfaces recompute (D-124's lesson: a value applied
 * once, with its input arriving afterwards and nothing recomputing it, stays wrong until something
 * unrelated happens).
 *
 * ## Sign-out resets this (SignOutUiReset.resetKidState), and why the old "harmless" note was wrong
 * This header used to call an in-process sign-out's stale `true` harmless, because "the signed-out
 * screen shows NO chrome". **That was false for every HA-configured device** (John, 2026-10-06: the
 * kid sidebar stuck after signing out of a Fire tablet). `ACTION_DASHIE_SIGN_OUT` reloads the KIOSK
 * SHELL; with real HA that is the HA dashboard, Kotlin moves the gate to KIOSK, and the sidebar
 * (KIOSK_OR_FULL) draws, reading this bit. A reset on JS `uiMode=off` would not have helped either:
 * that sign-out never sends one, so ShellRoleGate's belt did not run on it.
 * The portrait bottom bar was NOT affected, but only because `usesPortraitBottomBar` also requires
 * `showsDashboard`, not because of the gate. And `shouldRefuseCloudLayoutChange` (below) is a consumer
 * that gates something other than chrome.
 * The other two de-auth paths, account delete (`JsBridgeSystemDelegate.clearAccountDataLocal`) and
 * server revoke (`KioskJwtRefresher.endSession`), reset it through providers wired in SensorComponentWiring.
 *
 * ## Default: false — except in Dashie Kids, where it is TRUE BY BUILD
 * Never reported (an old webapp) reads as "not a kid tablet": the family-dashboard chrome, which is
 * today's behaviour on every device. The compatible direction, as for [ShellRoleGate].
 * In the dashieKids* flavors (`BuildConfig.KIDS_APP`, BW-STRUCTURE-dashie-kids-boot.md A2) the device IS a kid
 * tablet whatever the page says: it starts true and answered, and a `false` (a page push, the sign-out reset) is
 * refused loudly. Nothing waits for the page, so D-280's "kid mode only after a restart" cannot happen there.
 */
class KidTabletDeviceGate(private val kidsApp: Boolean = com.dashieapp.Dashie.BuildConfig.KIDS_APP) {

    @Volatile
    var isKidTablet: Boolean = kidsApp
        private set

    /** Fired on an actual transition, so chrome computed before the push can recompute. */
    var onChanged: ((Boolean) -> Unit)? = null

    /** More listeners (the kid lock, B2): [onChanged] is a single slot MainActivity owns. */
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(Boolean) -> Unit>()
    fun addListener(l: (Boolean) -> Unit) { listeners += l }

    /**
     * Has the page answered in THIS process (or sign-out reset it)? Until it has, the kid lock reads the persisted
     * copy instead (KidLockController.kidTabletNow) - otherwise every fresh start (a recents swipe-away, a reboot, an
     * update) left a kid tablet UNLOCKED for the ~10 s before the page pushed this bit (Fire, 10-10).
     */
    @Volatile
    var answered: Boolean = kidsApp
        private set

    fun set(value: Boolean) {
        if (kidsApp && !value) {
            Log.w(TAG, "DROP: KIDTABLET refusing false in Dashie Kids - a kid tablet by build (KIDS_APP)")
            return
        }
        val firstAnswer = !answered
        answered = true
        if (isKidTablet == value) {
            // No transition, but the kid lock was reading the persisted copy until now: let it re-read. Only
            // [listeners] (the kid lock); [onChanged] stays transition-only for the chrome.
            if (firstAnswer) listeners.forEach { it(value) }
            return
        }
        val previous = isKidTablet
        isKidTablet = value
        Log.i(TAG, "KIDTABLET: device kid-tablet bit $previous -> $value (device fact, not a role)")
        onChanged?.invoke(value)
        listeners.forEach { it(value) }
    }

    companion object {
        private const val TAG = "KidTabletDeviceGate"

        /** The only layout a kid tablet may be in (John, 2026-09-27: "single panel is forced for kids"). */
        const val KID_TABLET_LAYOUT_MODE = "single_panel"

        /**
         * Must a JS-originated `setLayoutMode(incomingMode)` be refused on this device? Kid-tablet
         * build plan §3, task 1.4. Same shape as D-017's `KioskModeWriter.shouldRefuseCloudKioskClear`,
         * and it sits beside it in `JsBridgeSystemDelegate.setLayoutMode`: at that setter a stale CLOUD
         * replay and a user choice look identical, and only "is a cloud→Kotlin apply in flight"
         * separates them. A LOCAL choice (the Display dialog) writes the pref directly and never
         * reaches that setter, so leaving kid mode is never refused here. Pure, for unit tests.
         */
        fun shouldRefuseCloudLayoutChange(applyInFlight: Boolean, isKidTablet: Boolean, incomingMode: String): Boolean =
            applyInFlight && isKidTablet && incomingMode != KID_TABLET_LAYOUT_MODE
    }
}
