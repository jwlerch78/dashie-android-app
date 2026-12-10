package com.dashieapp.Dashie.halite.smarthome

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.discovery.SmartHomeScanner
import com.dashieapp.Dashie.halite.smarthome.household.HomeDeviceRecord
import com.dashieapp.Dashie.halite.smarthome.household.HouseholdSync
import java.util.concurrent.CopyOnWriteArrayList

/**
 * One scan at a time for the whole app, observable from any Smart Home page (overview, a device-type page).
 * Listeners are called on the main thread; the finished list is saved to [SmartHomePreferences.lastScan].
 */
object SmartHomeScanSession {

    fun interface Listener { fun onScanUpdate(devices: List<DiscoveredDevice>, scanning: Boolean) }

    @Volatile var scanning = false
        private set
    @Volatile var live: List<DiscoveredDevice> = emptyList()
        private set

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val main = Handler(Looper.getMainLooper())

    fun addListener(l: Listener) { listeners += l }
    fun removeListener(l: Listener) { listeners -= l }

    /** Rescan only when the last one is older than [maxAgeMs] (every-open scans without rescanning on each Back). */
    fun startIfStale(context: Context, maxAgeMs: Long = STALE_MS) {
        val age = System.currentTimeMillis() - SmartHomePreferences(context).lastScanAt
        if (age > maxAgeMs) start(context)
    }

    fun start(context: Context) {
        if (scanning) return
        scanning = true
        live = emptyList()
        notifyListeners()
        val app = context.applicationContext
        Thread({
            SmartHomeScanner(app).scan { list, finished ->
                main.post {
                    live = list
                    if (finished) { scanning = false; SmartHomePreferences(app).lastScan = list; HouseholdSync.upload(app, list) }
                    notifyListeners()
                }
            }
        }, "SmartHomeScan").start()
    }

    /**
     * What a page should show: this tablet's scan (in progress, else the saved one) plus the devices only other
     * tablets on the account have seen (build plan P1, [HomeDeviceRecord.merge]).
     */
    fun current(context: Context): List<DiscoveredDevice> =
        HomeDeviceRecord.merge(if (scanning) live else SmartHomePreferences(context).lastScan, HouseholdSync.cached(context))

    /** Refresh the household list if stale; open pages redraw through their listener when it lands. */
    fun pullHousehold(context: Context) {
        HouseholdSync.pullIfStale(context) { main.post { notifyListeners() } }
        com.dashieapp.Dashie.halite.smarthome.keys.DeviceKeyRegistrar.ensureRegisteredAsync(context)   // P2: once per sign-in
        com.dashieapp.Dashie.halite.smarthome.share.HolderBrowser.pullAsync(context, "settings", force = true)   // P3: logins from a holder; the user asked, so no floor
        com.dashieapp.Dashie.halite.smarthome.share.LoginShareListener.syncAsync(context, "settings")   // P3: answer others while holding logins
    }

    private fun notifyListeners() = listeners.forEach { it.onScanUpdate(live, scanning) }

    const val STALE_MS = 5 * 60_000L
}
