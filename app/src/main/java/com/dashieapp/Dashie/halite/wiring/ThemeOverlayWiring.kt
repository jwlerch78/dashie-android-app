package com.dashieapp.Dashie.halite.wiring

import android.content.res.Configuration
import android.util.Log
import androidx.activity.ComponentActivity
import com.dashieapp.Dashie.halite.HaliteComponentRegistry
import com.dashieapp.Dashie.halite.theming.overlay.NativeThemeOverlayManager

/**
 * Connects `DashieNative.setThemeOverlay` (per bridge) to the one [NativeThemeOverlayManager] (per
 * activity). Re-runs on every new bridge, so a WebView recreation re-points the new delegate at the
 * same manager. Plan: `.reference/build-plans/20261006_NATIVE_THEME_OVERLAY.md`.
 */
object ThemeOverlayWiring {
    private const val TAG = "ThemeOverlayWiring"

    fun wire(registry: HaliteComponentRegistry, activity: ComponentActivity) {
        val bridge = registry.jsBridge ?: run {
            Log.w(TAG, "DROP: native-overlay not wired — JS bridge not ready; JS keeps drawing in the WebView")
            return
        }
        val manager = registry.themeOverlayManager ?: NativeThemeOverlayManager(
            activity = activity,
            gate = registry.nativeWidgetVisibilityGate,
            isDark = {
                registry.screenController?.refreshScheduler?.let { it.isScreensaverActive || it.isScreenOffDirect } ?: false
            },
            // The same getter native-sidebar-layout.js reads for --native-sidebar-offset, which also
            // zeroes it in portrait (the bottom bar replaces the sidebar there).
            sidebarOffsetPx = {
                if (activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT) 0
                else registry.jsBridge?.getDashBarWidthPx() ?: 0
            }
        ).also { registry.themeOverlayManager = it }
        bridge.themeOverlayDelegate.onSetThemeOverlay = manager::submit
    }
}
