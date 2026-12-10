package com.dashieapp.Dashie.halite.bluetooth

import android.bluetooth.BluetoothManager
import android.content.Context
import android.location.LocationManager
import androidx.core.location.LocationManagerCompat
import com.dashieapp.Dashie.halite.preferences.BluetoothHaPreferences
import com.dashieapp.Dashie.halite.smarthome.SmartHomeBle

/**
 * ONE answer to "is Bluetooth for HA working?", read by both the settings page and the Control Center card so they can
 * never disagree. Kept SHORT: the card shows it as "Bluetooth: <text>" on one line and cut the long forms off
 * (John, 10-04: "That error message on console is very long"); the page itself asks for what is missing. Bluetooth being off is surfaced loudly (spike finding 2, O 10-03): `bluetooth_on` can read 1 while
 * the adapter is off, so this asks the adapter itself.
 */
object BluetoothHaStatus {

    enum class Level { OFF, OK, WAIT, ERROR }

    data class State(val level: Level, val text: String)

    fun read(context: Context): State {
        val prefs = BluetoothHaPreferences(context)
        val stats = HaBleScannerService.Stats
        val adapterOn = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.isEnabled == true
        val locationOn = (context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager)
            ?.let { LocationManagerCompat.isLocationEnabled(it) } == true
        return when {
            !prefs.enabled -> State(Level.OFF, "Off")
            !SmartHomeBle.hasPermission(context) -> State(Level.ERROR, "Needs permission")
            !adapterOn -> State(Level.ERROR, "Turned off in Android")
            !locationOn -> State(Level.ERROR, "Location is off")
            prefs.webhookUrl.isEmpty() -> State(Level.WAIT, "Waiting for HA")
            !stats.running -> State(Level.ERROR, "Not running")
            stats.blind -> State(Level.ERROR, "Open Dashie once")
            stats.lastForwardAt == 0L -> State(Level.WAIT, "Listening")
            stats.unreachable -> State(Level.ERROR, "No local HA address")
            !stats.lastForwardOk -> State(Level.ERROR, "Can't reach HA")
            else -> State(Level.OK, "Connected to HA")
        }
    }
}
