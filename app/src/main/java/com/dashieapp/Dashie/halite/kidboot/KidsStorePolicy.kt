package com.dashieapp.Dashie.halite.kidboot

import android.util.Log
import com.dashieapp.Dashie.BuildConfig

/**
 * What the Dashie Kids STORE build (dashieKidsProd) refuses to run, in one place (KS-STRUCTURE-kids-store-privacy-pass
 * -20261023.md; IR's ruling IR-W7 0a115b525; John 10-23: D-A "In-app only for v1", D-C "Strip the log excerpt").
 *
 * Each answer is a pure function of the build flag, so a JVM test can pin both sides. The callers log the refusal under
 * the grep-able `KIDSTORE:` marker via [refuse], so a store tablet says what it did not start.
 *
 * 🔴 ⓪ BINDING (O 10-23): [keepAliveAllowed] and the manifest's removal of DashieKeepAliveService + the FOREGROUND_SERVICE
 * permissions leave TOGETHER. Without the permission, the service's unguarded startForeground in onCreate
 * (DashieKeepAliveService.kt promoteToForeground) crashes the process 4 s after every cold start (MainHaliteSetup.kt
 * postDelayed). The manifest half is app/src/dashieKidsProd/AndroidManifest.xml.
 *
 * Gated on [BuildConfig.KIDS_STORE_BUILD] (true ONLY in dashieKidsProd), except [maPollerAllowed], which is every Kids
 * build: Music Assistant is not a Kids feature in staging either. Never a raw BuildConfig.FLAVOR check (CREW-ROSTER R1).
 */
object KidsStorePolicy {
    private const val TAG = "KidsStorePolicy"

    /** DashieKeepAliveService: an always-on FGS whose only job is to keep the process alive (D-A: lock is in-app only). */
    fun keepAliveAllowed(storeBuild: Boolean = BuildConfig.KIDS_STORE_BUILD): Boolean = !storeBuild

    /** DashieApiService (:2323, the HA REST API): an unauthenticated LAN server on a child's tablet (IR refinement 2). */
    fun apiServiceAllowed(storeBuild: Boolean = BuildConfig.KIDS_STORE_BUILD): Boolean = !storeBuild

    /** WebView remote debugging: a JWT readable over ADB (BACKLOG 220). IR: "can't be defended, PIN or not". */
    fun webDebuggingAllowed(storeBuild: Boolean = BuildConfig.KIDS_STORE_BUILD): Boolean = !storeBuild

    /** Music Assistant's poller: no Kids surface, and it made LAN/DNS requests to the literal host "192.168.1.x". */
    fun maPollerAllowed(kidsApp: Boolean = BuildConfig.KIDS_APP): Boolean = !kidsApp

    /**
     * The Wi-Fi network name handed to the JS bridge (ConnectivityManager.getWifiStatus). Dashie Kids store: "" - Families
     * bars TRANSMITTING SSID/BSSID/MAC (IR refinement 3; holding ACCESS_WIFI_STATE is fine). /deviceInfo already blanks
     * its own copy (DeviceInfoHandler.forReply).
     */
    fun ssidForSend(ssid: String, storeBuild: Boolean = BuildConfig.KIDS_STORE_BUILD): String = if (storeBuild) "" else ssid

    /**
     * The HA-kiosk first-launch permission setup (SidebarWelcomeDialogs: overlay, exact alarm, device admin, brightness).
     * The store build no longer DECLARES those permissions, so the dialog would send a parent to grant something that
     * cannot be granted. Unreachable in Kids by argument (it follows an HA login), refused here so it stays that way.
     */
    fun kioskPermissionPromptsAllowed(storeBuild: Boolean = BuildConfig.KIDS_STORE_BUILD): Boolean = !storeBuild

    /** The one log line a refusal writes. */
    fun refuse(what: String) {
        Log.w(TAG, "KIDSTORE: $what not started - Dashie Kids store build")
    }
}
