package com.dashieapp.Dashie.halite.smarthome

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences

/**
 * Whether the Smart Home scan may listen for Bluetooth sensors, and what stands in the way if not. The permission is
 * asked for ONLY from Smart Home → Sensors, when the family turns "Listen for Bluetooth sensors" on (John, 2026-09-29).
 *
 * Android 12+: BLUETOOTH_SCAN ("Nearby devices") AND fine location. BLUETOOTH_SCAN is deliberately NOT
 * neverForLocation (John, 2026-10-03, D12): that flag makes Android strip iBeacon/Eddystone results, so presence
 * beacons would never arrive; without it, Android withholds ALL scan results from an app lacking location.
 * Android 11 and older (the Fire): fine location.
 * Every version: the tablet's Location setting must be on — otherwise Android suspends the scan and returns nothing,
 * silently, so that case is surfaced as its own status rather than an empty list.
 */
object SmartHomeBle {

    enum class Status(val label: String) {
        OFF("Off"),
        NEEDS_PERMISSION("Needs permission"),
        LOCATION_OFF("Turn on Location in the tablet's settings"),
        BLUETOOTH_OFF("Bluetooth is off"),
        READY("Listening"),
    }

    fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.ACCESS_FINE_LOCATION)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasPermission(context: Context): Boolean = requiredPermissions().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * "Allow all the time" location for Bluetooth for HA (John, 2026-10-06). Offered only on Android 14+, where a
     * scanner started after a reboot or an update is otherwise blind until Dashie is opened, and only by builds that
     * declare the permission (sideload, staging): the store builds don't, so they never show the row.
     */
    fun backgroundLocationOffered(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 34 && runCatching {
            context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions?.contains(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == true
        }.getOrDefault(false)

    fun hasBackgroundLocation(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun status(context: Context, prefs: SmartHomePreferences): Status = when {
        !prefs.bleEnabled -> Status.OFF
        !hasPermission(context) -> Status.NEEDS_PERMISSION
        (context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager)?.let { LocationManagerCompat.isLocationEnabled(it) } != true ->
            Status.LOCATION_OFF
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.isEnabled != true -> Status.BLUETOOTH_OFF
        else -> Status.READY
    }

    fun canScan(context: Context, prefs: SmartHomePreferences): Boolean = status(context, prefs) == Status.READY
}
