package com.dashieapp.Dashie.halite.diagnostics

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import android.webkit.WebView

/**
 * Whether WebView remote debugging (DevTools over ADB) is on. BACKLOG 220.
 *
 * It used to be `WebView.setWebContentsDebuggingEnabled(true)`, unconditionally, in every flavor ("for
 * console.log visibility"). Android's default is OFF. DEVICE-CONFIRMED exposed 2026-10-10 on a
 * release-style, NON-debuggable build: Fire HD, vc359 / 1.1.8zx-dbgkey-measure / dex a3ee7e88b,
 * `webview_devtools_remote_22481` listed in /proc/net/unix, attached and evaluated over `adb forward`.
 * Anyone with ADB access to a tablet could read the dashboard page and run script in it, including the
 * account JWT in localStorage. Kiosk installs often have developer options and wireless debugging on, so that
 * precondition is common in practice.
 *
 * Now ON only when the build is debuggable (every dev workflow unchanged) OR the user turned on
 * Settings → Advanced → Performance & Diagnostics → Remote WebView Debugging.
 */
object WebDebuggingPolicy {
    private const val TAG = "WebDebuggingPolicy"

    /** The decision itself — pure, so it is pinned by a JVM test. */
    fun shouldEnable(userEnabled: Boolean, buildIsDebuggable: Boolean,
                     allowed: Boolean = com.dashieapp.Dashie.halite.kidboot.KidsStorePolicy.webDebuggingAllowed()): Boolean =
        allowed && (userEnabled || buildIsDebuggable)   // Dashie Kids store: never (IR, 10-23)

    fun isDebuggableBuild(context: Context): Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /** Apply to the process. The flag is process-wide and static, so it is safe to call again at runtime. */
    fun apply(context: Context, userEnabled: Boolean) {
        val debuggable = isDebuggableBuild(context)
        val on = shouldEnable(userEnabled, debuggable)
        WebView.setWebContentsDebuggingEnabled(on)
        Log.i(TAG, "WebView remote debugging ${if (on) "ON" else "OFF"} (user=$userEnabled, debuggableBuild=$debuggable)")
    }
}
