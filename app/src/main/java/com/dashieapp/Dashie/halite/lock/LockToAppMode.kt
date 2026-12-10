package com.dashieapp.Dashie.halite.lock

/**
 * How a lock holds the screen on this device (MainKioskController.startLockToApp).
 *
 * 🔴 Fire OS: immersive re-hide ONLY, for the dashboard lock AND the kid lock (John, 10-10: "We have a mechanism
 * for a locked fire tablet already that works without pinning"). The bars are hidden and, when a swipe brings them
 * back, hidden again after 100 ms (ImmersiveModeController HIDE_DELAY_FAST_MS), re-applied on every resume and focus
 * return, with system dialogs closed on focus loss.
 *
 * B2 step 4 (4ef4c6275) made the Fire PIN for the kid lock. On the Fire (GN43T4035025014Q, vc360, 10-10) that was
 * worse for confining a child, not better: Fire OS shows "App is pinned" with a NO THANKS button on EVERY pin (a kid
 * tapped it -> not pinned, `screen pinning did not engage within 30075 ms`), and with no device screen-lock PIN,
 * holding Back + Overview unpins. So [kidLock] is deliberately NOT an input here; LockToAppModeTest pins that.
 * Other Android tablets keep pinning. Backstop for a kid who gets out anyway: KidTakeBack at lock time.
 */
object LockToAppMode {
    fun immersiveOnly(manufacturer: String, @Suppress("UNUSED_PARAMETER") kidLock: Boolean): Boolean =
        manufacturer.equals("Amazon", ignoreCase = true)
}
