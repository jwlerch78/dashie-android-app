package com.dashieapp.Dashie.halite.widgets

import android.util.Log

/**
 * Hide every gated native surface when the account signs out.
 *
 * ## Why this exists as its own call rather than as a consequence
 *
 * The sign-out handler clears the account, wipes cookies and storage, and then navigates
 * the WebView to the signed-out URL. The native widget gate was never told anything: it
 * dropped to OFF only as a *side effect* of that navigation, through
 * `DashieWebViewClient.onPageLoadStarted` → [NativeWidgetVisibilityGate.onTopLevelNavigationStarted].
 *
 * That is an implicit dependency with no assertion behind it. Sign-out is the one moment
 * where "the previous account's surfaces must be gone" is a hard requirement, and it was
 * resting on a hook in a different file firing for a navigation that the handler itself
 * schedules several async callbacks later. Anything that changes the navigation — a URL
 * that resolves to the current page, a client swap, an early return in the cleanup chain —
 * silently leaves the last account's weather and photo cards painted on screen.
 *
 * So the handler now says it directly. The navigation hook still runs and is still correct;
 * this is belt to its braces, and it makes the requirement greppable from the sign-out path
 * instead of inferrable from two hops away.
 *
 * ⚠️ **STRUCTURAL FIX, CAUSE UNPROVEN (2026-09-04).** Written while investigating John's
 * Fire TV `.41` report — native weather + photo cards still painted over the post-logout
 * setup screen. It is a real gap on its own terms and has **not** been shown to be that
 * defect: the captured log does not reach the logout, so what set or left the gate at FULL
 * is still unknown. Do not record this as the cause of the `.41` report.
 */
object SignOutUiReset {

    private const val TAG = "SignOutUiReset"

    /**
     * Force [gate] to OFF so every FULL- and KIOSK-gated surface hides.
     *
     * OFF, not "whatever the next screen wants": at this point the account is already
     * cleared, so no signed-in surface is legitimate, and the next screen's own bootstrap
     * (JS `setUiMode`, or Kotlin's kiosk-shell decision) asserts the mode it needs. That
     * ordering is the same one the navigation hook relies on.
     *
     * A null gate is logged rather than ignored: it means the registry was not up, which on
     * a sign-out is worth seeing, since the surfaces it would have hidden are exactly the
     * ones a user would then report as stuck.
     */
    fun apply(
        gate: NativeWidgetVisibilityGate?,
        kidTabletDeviceGate: KidTabletDeviceGate?,
        shellRoleGate: ShellRoleGate?
    ) {
        // Before the gate, and independent of it: a missing gate must not also strand the kid state.
        resetKidState(kidTabletDeviceGate, shellRoleGate)
        if (gate == null) {
            Log.w(TAG, "DROP: sign-out could not reset the native widget gate — no registry; any painted surfaces stay until the next navigation")
            // D-029 lesson: this path was logcat-only, so John's 09-09 report could never be
            // settled from an uploaded diagnostics report. PersistentLog survives.
            com.dashieapp.Dashie.halite.diagnostics.PersistentLog.warn(
                TAG, "DROP: sign-out could not reset the native widget gate — no registry"
            )
            return
        }
        Log.i(TAG, "Sign-out — forcing native widget gate to OFF (was ${gate.getMode()})")
        com.dashieapp.Dashie.halite.diagnostics.PersistentLog.info(
            TAG, "SIGNOUT_GATE_RESET: forcing native widget gate to OFF (was ${gate.getMode()})"
        )
        gate.setUiMode(NativeWidgetVisibilityGate.UiMode.OFF)
    }

    /**
     * Forget the kid-tablet DEVICE bit and the shell ROLE the ended session told us.
     *
     * 🔴 John, 2026-10-06: *"i just signed out of the fire tablet kids mode. incidentally it left the
     * sidebar in kids mode and it's stuck there."* Both holders are in-memory, set only by JS pushes,
     * and the only thing that ever reset either was ShellRoleGate's row-173 belt, which listens for
     * JS `setUiMode('off')`. **This sign-out never sends it.** On a device with real HA it reloads
     * the KIOSK SHELL, and Kotlin moves the gate itself (OFF here, then KIOSK in
     * `MainActivity.onKioskShellLoaded`); the kiosk JS never calls setUiMode. So the belt never ran,
     * the kid ROLE survived sign-out as well as the device bit, and the KIOSK_OR_FULL sidebar drew
     * the kid chrome (My stuff + switcher, force-pinned) over the HA dashboard until a restart.
     *
     * Direction: this only ever UN-restricts (false / UNKNOWN both read as "not a kid"), the same
     * direction as the belt. It does not touch John's 09-27 ruling 13 (kid chrome is device-keyed and
     * stays for a grown-up acting on a kid tablet): that ruling is about a SIGNED-IN session, and a
     * signed-out kiosk shell is not one. The next signed-in boot's push re-asserts both.
     */
    fun resetKidState(kidTabletDeviceGate: KidTabletDeviceGate?, shellRoleGate: ShellRoleGate?) {
        if (kidTabletDeviceGate == null || shellRoleGate == null) {
            Log.w(TAG, "DROP: sign-out could not reset kid state — no registry; kid chrome may stay until restart")
            com.dashieapp.Dashie.halite.diagnostics.PersistentLog.warn(
                TAG, "DROP: sign-out could not reset kid state — no registry"
            )
        }
        val wasKidTablet = kidTabletDeviceGate?.isKidTablet
        val wasKid = shellRoleGate?.isKid()
        com.dashieapp.Dashie.halite.diagnostics.PersistentLog.info(
            TAG, "SIGNOUT_KID_RESET: kid-tablet bit $wasKidTablet -> false, kid role $wasKid -> UNKNOWN"
        )
        kidTabletDeviceGate?.set(false)
        shellRoleGate?.setRole(ShellRoleGate.Role.UNKNOWN)
    }
}
