package com.dashieapp.Dashie.halite.settings.schema.wiring

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.bluetooth.BleLearnedFilters
import com.dashieapp.Dashie.halite.bluetooth.BluetoothHaDevices
import com.dashieapp.Dashie.halite.bluetooth.BluetoothHaStatus
import com.dashieapp.Dashie.halite.bluetooth.HaBleChannel
import com.dashieapp.Dashie.halite.bluetooth.HaBleScannerService
import com.dashieapp.Dashie.halite.preferences.BluetoothHaPreferences
import com.dashieapp.Dashie.halite.settings.schema.HaliteSettingsValueProvider
import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsCallbackRegistry
import com.dashieapp.Dashie.halite.settings.permissions.LocationDisclosure
import com.dashieapp.Dashie.halite.settings.schemas.ConnectionsPageSchema
import com.dashieapp.Dashie.halite.smarthome.SmartHomeBle

/**
 * Keys and callback for Connections & Battery and its Bluetooth for Home Assistant page (Smart Home P9).
 * Schemas: ConnectionsPageSchema, BluetoothHaPageSchema. Status text: BluetoothHaStatus (shared with the CC card).
 */
object BluetoothHaSettingsWiring {

    private const val TAG = "BluetoothHaWiring"
    /** An ActivityResultRegistry key, NOT a settings callback (lint:settings E2 matches literal `register("…")`). */
    private const val PERMISSION_REQUEST_KEY = "ble_ha_permission"
    private val asking = java.util.concurrent.atomic.AtomicBoolean(false)
    /** The last request was refused without a prompt; reset when the app restarts (Android settings may change it). */
    @Volatile private var blockedBySystem = false
    /** "Allow all the time" was refused with no prompt left: the next tap opens Android's settings instead. */
    @Volatile private var backgroundBlocked = false
    /** "Not now" on the location disclosure: stops the page-open AUTO-ask only; the switch still discloses and asks. */
    @Volatile private var declinedDisclosure = false
    /** "Other devices nearby" as last taken, and when ("2:31 PM"): held still until Refresh (John, 10-06). */
    @Volatile private var othersSnapshot: Pair<List<BluetoothHaDevices.Other>, String>? = null

    fun registerPreferences(vp: HaliteSettingsValueProvider, context: Context) {
        val prefs = BluetoothHaPreferences(context)

        vp.registerBoolean("device.hasBattery",
            getter = { hasBattery(context) },
            setter = { } // read-only
        )
        vp.registerBoolean("bleHa.enabled",
            getter = { prefs.enabled },
            setter = { prefs.enabled = it }
        )
        vp.registerString("bleHa.statusDisplay",
            getter = {
                val s = BluetoothHaStatus.read(context)
                // Connections: a connections problem takes the status line; "ready" is what the switch already
                // says, so it adds nothing (appending it cut the line off on the Fire, John 10-06 redesign).
                (if (prefs.connectEnabled && s.level == BluetoothHaStatus.Level.OK) connectProblem(context) else null) ?: s.text
            },
            setter = { } // read-only
        )
        vp.registerInt("bleHa.statusColor",
            getter = {
                when (BluetoothHaStatus.read(context).level) {
                    BluetoothHaStatus.Level.OK -> Color.parseColor("#4CAF50")
                    BluetoothHaStatus.Level.WAIT -> Color.parseColor("#FF9800")
                    BluetoothHaStatus.Level.ERROR -> Color.parseColor("#F44336")
                    BluetoothHaStatus.Level.OFF -> Color.GRAY
                }
            },
            setter = { } // read-only
        )
        // Android stopped showing the prompt ("Don't ask again", or denied twice): only its own settings can allow it.
        vp.registerBoolean("bleHa.needsSystemSettings",
            getter = { blockedBySystem && prefs.enabled && !SmartHomeBle.hasPermission(context) },
            setter = { } // read-only
        )
        vp.registerString("bleHa.restartState",
            getter = {
                when {
                    !SmartHomeBle.backgroundLocationOffered(context) -> "na"
                    SmartHomeBle.hasBackgroundLocation(context) -> "on"
                    else -> "offer"
                }
            },
            setter = { } // read-only
        )
        vp.registerBoolean("bleHa.connectEnabled",
            getter = { prefs.connectEnabled },
            setter = { prefs.connectEnabled = it }
        )
        // Hub row: how many of HA's devices it hears when it is working, else what is wrong (John, 10-06: just "2 devices").
        vp.registerString("bleHa.hubDisplay",
            getter = {
                val s = BluetoothHaStatus.read(context)
                if (s.level != BluetoothHaStatus.Level.OK) s.text else {
                    val n = BluetoothHaDevices.helping(BleLearnedFilters(prefs.scanConfigJson).names).size
                    if (n == 1) "1 device" else "$n devices"
                }
            },
            setter = { }
        )
    }

    /** Why HA can't connect through this tablet right now; null when it can. */
    private fun connectProblem(context: Context): String? {
        val stats = HaBleScannerService.Stats
        return when {
            !HaBleChannel.permitted(context) -> "Connections need permission"
            stats.connectSupported == false -> "HA too old to connect"
            stats.channelOpen == true -> null
            stats.channelOpen == false -> "Connecting to HA"
            else -> "Connections not running"
        }
    }

    /** Connections & Battery with the Bluetooth page's live lists; re-evaluated on every refresh of the page. */
    fun connectionsSchema(context: Context): SettingsPageSchema {
        val names = BleLearnedFilters(BluetoothHaPreferences(context).scanConfigJson).names
        return ConnectionsPageSchema.create(
            bleDevices = names.keys.mapNotNull { BluetoothHaDevices.device(it, names) },
            bleOthers = BluetoothHaDevices.others(names),
            bleOthersSnapshot = othersSnapshot,
        )
    }

    fun registerCallbacks(registry: SettingsCallbackRegistry, context: Context) {
        // Opening the page with the switch on but the permission missing asks straight away (John, 10-04: having to
        // turn the switch off and on to get the prompt was not discoverable).
        registry.register("bleHaPageShown") {
            if (autoAskOnOpen(BluetoothHaPreferences(context).enabled, SmartHomeBle.hasPermission(context), blockedBySystem, declinedDisclosure)) {
                requestPermission(context)
            }
        }
        // "Other devices nearby": a new snapshot when the screen opens and on Refresh, then redraw from it.
        registry.register("bleHaOthersShown") { takeOthersSnapshot(context) }
        registry.register("bleHaOthersRefresh") { takeOthersSnapshot(context) }
        registry.register("bleHaOpenAppSettings") { openAppSettings(context) }
        // Android only grants "Allow all the time" on its own location page for the app (11+), reached through this
        // request; refused for good, the next tap opens the app's settings. Granted: restart so the scanner takes the
        // location type now rather than at the next restart.
        registry.register("bleHaAllowAfterRestart") {
            if (backgroundBlocked) openAppSettings(context)
            else requestPermission(context, arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), "BACKGROUND_LOCATION",
                LocationDisclosure.Purpose.HA_AFTER_RESTART) {
                if (SmartHomeBle.hasBackgroundLocation(it)) restartScanner(it) else backgroundBlocked = blockedBySystem
            }
        }
        // Connections: "Let Home Assistant connect". The channel opens when the scanner service starts, so a
        // change restarts it (from this page, i.e. the foreground: the Android 14 start rule holds).
        registry.register("bleHaConnectChanged") {
            if (BluetoothHaPreferences(context).connectEnabled && !HaBleChannel.permitted(context)) {
                requestPermission(context, HaBleChannel.connectPermissions(), "CONNECT") { restartScanner(it) }
            } else {
                restartScanner(context)
            }
        }
        registry.register("bleHaEnabledChanged") {
            val prefs = BluetoothHaPreferences(context)
            if (prefs.enabled && !SmartHomeBle.hasPermission(context)) {
                declinedDisclosure = false   // the switch is a deliberate ask: disclose and ask again
                requestPermission(context)
            } else {
                HaBleScannerService.sync(context)
            }
        }
    }

    private fun takeOthersSnapshot(context: Context) {
        val names = BleLearnedFilters(BluetoothHaPreferences(context).scanConfigJson).names
        othersSnapshot = BluetoothHaDevices.others(names) to
            java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())
        ((context as? ComponentActivity)?.supportFragmentManagerOrNull()
            ?.findFragmentById(R.id.settingsFragmentContainer) as? SchemaSettingsFragment)?.refresh()
    }

    private fun openAppSettings(context: Context) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)))
        }.onFailure { Log.w(TAG, "DROP: could not open the app's Android settings: $it") }
    }

    private fun restartScanner(context: Context) {
        context.stopService(Intent(context, HaBleScannerService::class.java))
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ HaBleScannerService.sync(context) }, 500)
    }

    /**
     * Opening the page asks by itself (John, 10-04) only while the switch is on, permission is missing, Android will
     * still prompt, and the person has not just said "Not now" to the location disclosure (KS 10-19, O approved).
     */
    internal fun autoAskOnOpen(enabled: Boolean, hasPermission: Boolean, blocked: Boolean, declined: Boolean) =
        enabled && !hasPermission && !blocked && !declined

    /**
     * One-shot permission request owned by this callback (no Activity override), then [after] (start the scanner).
     * EVERY location request goes through [LocationDisclosure] first - page-open, the switch and the after-restart ask
     * all reach Android only from here (Play prominent disclosure, KS 10-19). Do not add a second launch site.
     */
    private fun requestPermission(
        context: Context,
        permissions: Array<String> = SmartHomeBle.requiredPermissions(),
        label: String = "SCAN",
        purpose: LocationDisclosure.Purpose = LocationDisclosure.Purpose.HA_SENSORS,
        after: (Context) -> Unit = { HaBleScannerService.sync(it) },
    ) {
        val activity = context as? ComponentActivity ?: run {
            Log.w(TAG, "DROP: cannot ask for Bluetooth permission outside an activity")
            return
        }
        if (!asking.compareAndSet(false, true)) return
        var launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
        launcher = activity.activityResultRegistry.register(
            PERMISSION_REQUEST_KEY, ActivityResultContracts.RequestMultiplePermissions()
        ) { result ->
            asking.set(false)
            val granted = result.isNotEmpty() && result.values.all { it }
            // Denied with no rationale to show = Android will not prompt again; the page offers its settings instead.
            blockedBySystem = !granted && result.filterValues { !it }.keys.none { activity.shouldShowRequestPermissionRationale(it) }
            Log.i(TAG, "SMARTHOME_BLE_PERMISSION $label granted=$granted blockedBySystem=$blockedBySystem")
            after(activity)
            (activity.supportFragmentManagerOrNull()?.findFragmentById(R.id.settingsFragmentContainer) as? SchemaSettingsFragment)
                ?.refresh()
            launcher?.unregister()
        }
        LocationDisclosure.thenAsk(permissions, purpose, LocationDisclosure.dialog(activity),
            ask = { launcher?.launch(permissions) },
            declined = {
                asking.set(false)
                launcher?.unregister()
                declinedDisclosure = true
                Log.i(TAG, "SMARTHOME_BLE_PERMISSION $label not asked - location disclosure declined")
                (activity.supportFragmentManagerOrNull()?.findFragmentById(R.id.settingsFragmentContainer) as? SchemaSettingsFragment)
                    ?.refresh()
            })
    }

    private fun ComponentActivity.supportFragmentManagerOrNull() =
        (this as? androidx.fragment.app.FragmentActivity)?.supportFragmentManager

    // D-281 / K4: delegates to the ONE predicate. This used to ask EXTRA_PRESENT && !LEANBACK
    // directly, which some ROMs forge — on a KF2150 it answered true for a device John confirmed
    // has no battery at all ("there is no battery. it's plugged into the wall", 2026-10-16).
    // The Control Center asked a different question and also got it wrong; both now share this.
    private fun hasBattery(context: Context): Boolean =
        com.dashieapp.Dashie.halite.devicefacts.BatteryPresence.hasRealBattery(context)
}
