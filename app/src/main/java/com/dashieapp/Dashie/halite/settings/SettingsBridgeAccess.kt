package com.dashieapp.Dashie.halite.settings

import android.util.Log
import android.webkit.WebView
import com.dashieapp.Dashie.webview.delegates.JsBridgeSettingsDataDelegate

/**
 * Loud resolvers for the two things every native Settings screen needs from MainActivity: the
 * dashboard WebView (to run a JS write) and the JS bridge's settings-data delegate (to hear the
 * answer). **BACKLOG 37 / need 139.**
 *
 * ## What this changes, and what it deliberately does not
 * Nothing about behaviour. Every call site still bails on null exactly as before. What was missing
 * is that it bailed in SILENCE — `val wv = SettingsActivity.webViewRef?.get() ?: return` — so a
 * settings screen that could not reach JS looked identical to one that had nothing to do. Standing
 * rule 2: every dispatch fallthrough logs a distinctive `DROP:` marker naming what was lost.
 *
 * ## Why one shared resolver instead of a log line at each of the 15 sites
 * Standing rule 1 — share the first copy rather than hand-mirroring it. Fifteen hand-written WARN
 * blocks would drift the first time the diagnosis changed, and the diagnosis has ALREADY changed
 * once (see below). One resolver means the reasoning lives in one place and every screen gets the
 * correction for free.
 *
 * ## 🔴 The reason the log line does NOT say "GC-cleared WeakReference"
 * BACKLOG 37 names two modes, and mode ② was *"GC-cleared WeakReference + null-swallowing
 * `?: return`"* — Debbie Elmer's calendar-toggle defect (2026-08-29). **That mode can no longer
 * happen through this path.** `SettingsActivity.webViewRef` is now a DERIVED accessor that builds
 * a fresh `WeakReference` from a live provider on every call, so it cannot observe a collected
 * referent. Writing "the WeakReference was collected" into these markers would hand the next
 * debugger a cause that the source fix already removed — a decision outliving the reason that
 * justified it. The marker names the causes that are actually live:
 *
 *  · **provider absent** — `SettingsActivity.webViewProvider` is null. Either Settings is closing
 *    (it is nulled in `onDestroy`, deliberately, to bound the strong hold) and this is a late
 *    callback, which is harmless; or Settings was opened by a **launch route that never handed the
 *    provider over**, which is a real defect and the one that made the native Account page render
 *    empty from the JS route (fixed at the launcher, s183 — the same class this sweep is about).
 *  · **WebView gone** — the provider is set but returns null; MainActivity's WebView no longer
 *    exists.
 *  · **no bridge** — `SettingsActivity.jsBridgeRef` is null, so JS can reach us but we cannot hear
 *    the reply.
 *
 * If a marker below fires while a Settings screen is on screen and populated with nothing, that is
 * the defect — not a race.
 */
private const val TAG = "SettingsBridge"

/**
 * The dashboard WebView, or null with a `DROP:` WARN naming the site and the write that was lost.
 *
 * @param site  where this ran, e.g. `"FamilySettings.loadFamilyMembersFromJs"`.
 * @param lost  what did not happen, in the reader's terms, e.g. `"the family member list request"`.
 */
internal fun settingsWebViewOrDrop(site: String, lost: String): WebView? {
    val provider = SettingsActivity.webViewProvider
    if (provider == null) {
        Log.w(
            TAG,
            "DROP: $site — no WebView provider, so $lost never reached JS. " +
                "Either Settings is closing (provider is nulled in onDestroy — harmless late " +
                "callback), or this Settings screen was launched by a route that never handed the " +
                "provider over, which is a defect and leaves the screen silently empty."
        )
        return null
    }
    val wv = provider.invoke()
    if (wv == null) {
        Log.w(
            TAG,
            "DROP: $site — the WebView provider returned null, so $lost never reached JS. " +
                "MainActivity's WebView is gone while Settings is still open."
        )
    }
    return wv
}

/**
 * The settings-data delegate, or null with a `DROP:` WARN.
 *
 * Losing this is quieter and worse than losing the WebView: the JS write may still run, so the
 * data changes, and only the native screen's view of it is missing.
 */
internal fun settingsDataDelegateOrDrop(site: String, lost: String): JsBridgeSettingsDataDelegate? {
    val delegate = SettingsActivity.jsBridgeRef?.settingsDataDelegate
    if (delegate == null) {
        Log.w(
            TAG,
            "DROP: $site — no JS bridge, so $lost was never wired. Any answer JS sends back " +
                "lands nowhere and this screen will stay empty with no error. Settings was " +
                "launched by a route that did not hand over the bridge, or the bridge was torn down."
        )
    }
    return delegate
}

/**
 * The Sports delegate, or null with a `DROP:` WARN.
 *
 * Same failure shape as [settingsDataDelegateOrDrop] and shared for the same reason (standing
 * rule 1): without it the games-calendar picker renders an empty list, which reads on screen as
 * "you have no writable calendars" rather than "nothing was ever wired up".
 */
internal fun sportsDelegateOrDrop(site: String, lost: String):
    com.dashieapp.Dashie.webview.delegates.JsBridgeSportsDelegate? {
    val delegate = SettingsActivity.jsBridgeRef?.sportsDelegate
    if (delegate == null) {
        Log.w(
            TAG,
            "DROP: $site — no JS bridge, so $lost was never wired. Any answer JS sends back " +
                "lands nowhere and the games-calendar picker will look empty with no error."
        )
    }
    return delegate
}
