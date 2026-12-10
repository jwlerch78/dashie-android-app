package com.dashieapp.Dashie.halite.bluetooth

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.dashieapp.Dashie.BuildConfig
import com.dashieapp.Dashie.halite.preferences.BluetoothHaPreferences
import com.dashieapp.Dashie.halite.smarthome.SmartHomeBle

/**
 * Bluetooth for HA (Smart Home P9): listens passively and hands every advert to [HaBleStream].
 *
 * Shaped by what the spike measured (`tools/ble-spike`, plan P9), not by the docs:
 *  - FOREGROUND SERVICE of type `connectedDevice|location`. With `connectedDevice` alone and Dashie not on screen,
 *    Android withheld EVERY result ("Need ACCESS_FINE_LOCATION permission to get scan results", permission granted;
 *    Fire HD, Android 11). Measured on 14 too (Samsung, W 10-09): connectedDevice-only forwarded nothing with the
 *    screen on — see [foregroundType] for the run and the readings it does and does not settle.
 *  - Screen ON: unfiltered, and every advert one of HA's matchers wants is LEARNED (exact address and name).
 *    Screen OFF: filtered ([BleLearnedFilters]), because Android stops unfiltered scans asleep (Fire: 0 adverts/min
 *    unfiltered, ~2.5k with 10 filters).
 *  - Restart every [RESTART_MS] (4 min): the Samsung demotes an unfiltered scan after 5 min (AOSP main: 10); a stall
 *    watchdog restarts early on other timeouts. Starts stay >= [MIN_START_GAP_MS] apart (Android: 5 per 30 s).
 */
class HaBleScannerService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var prefs: BluetoothHaPreferences
    private lateinit var stream: HaBleStream
    private var channel: HaBleChannel? = null
    private var filters = BleLearnedFilters("")
    private var callback: ScanCallback? = null
    private var scanningFiltered = false
    private var lastStart = 0L
    private var learnedDirty = false
    private var started = false
    private var learnedNames = LearnedNames(MAX_LEARNED)

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { main.post { restartScan("screen ${intent.action?.substringAfterLast('.')}") } }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = BluetoothHaPreferences(this)
        learnedNames = LearnedNames(MAX_LEARNED, prefs.learnedNames)
        filters = BleLearnedFilters(prefs.scanConfigJson)
        stream = HaBleStream(prefs, ::screenOn, { main.post { filters = BleLearnedFilters(prefs.scanConfigJson); if (!screenOn()) restartScan("config") } },
            connectOpen = { channel?.isOpen == true })
        Stats.startedInFront = HaBleForegroundRestarter.appInFront()
        if (!goForeground(Stats.startedInFront)) { stopSelf(); return }
        started = true
        if (!Stats.startedInFront) HaBleForegroundRestarter.restartWhenInFront(this)
        ContextCompat.registerReceiver(this, screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        stream.start()
        if (prefs.connectEnabled && HaBleChannel.permitted(this)) channel = HaBleChannel(this, prefs).also { it.start() }
        restartScan("start")
        main.postDelayed(::tick, RESTART_MS)
        main.postDelayed(stallCheck, STALL_CHECK_MS)
        Log.i(TAG, "SMARTHOME_BLE_SERVICE started inFront=${Stats.startedInFront} matchers=${filters.matchers.size} learnedNames=${learnedNames.size} configAddresses=${filters.addresses.size}")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        Stats.running = false; Stats.blind = false
        if (!started) { super.onDestroy(); return }
        runCatching { unregisterReceiver(screenReceiver) }
        stopScan()
        saveLearned()
        channel?.stop(); channel = null
        stream.stop()
        Log.i(TAG, "SMARTHOME_BLE_SERVICE stopped")
        super.onDestroy()
    }

    private fun tick() {
        restartScan("restart")
        saveLearned()
        main.postDelayed(::tick, RESTART_MS)
    }

    private fun screenOn() = (getSystemService(POWER_SERVICE) as PowerManager).isInteractive

    @SuppressLint("MissingPermission") // SmartHomeBle.hasPermission is checked first
    private fun restartScan(reason: String) {
        val wait = lastStart + MIN_START_GAP_MS - SystemClock.elapsedRealtime()
        if (wait > 0) { main.removeCallbacks(retry); main.postDelayed(retry, wait); return }
        stopScan()
        val scanner = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
        if (scanner == null) {
            Stats.bluetoothOff = true
            Log.w(TAG, "DROP: Bluetooth is off; not scanning ($reason)")
            main.removeCallbacks(retry); main.postDelayed(retry, 30_000); return
        }
        Stats.bluetoothOff = false
        if (!SmartHomeBle.hasPermission(this)) {
            Log.w(TAG, "DROP: Bluetooth permission missing; not scanning ($reason)")
            main.removeCallbacks(retry); main.postDelayed(retry, 30_000); return
        }
        val filtered = !screenOn()
        val list: List<ScanFilter>? = if (filtered) filters.build(learnedNames.keys) else null
        if (filtered && list.isNullOrEmpty()) {
            Log.w(TAG, "DROP: screen off and nothing learned or configured to listen for ($reason)"); return
        }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = onResult(result)
            override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::onResult)
            override fun onScanFailed(errorCode: Int) { Log.w(TAG, "DROP: scan failed code=$errorCode ($reason)") }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner.startScan(list, settings, cb)
            callback = cb; scanningFiltered = filtered; lastStart = SystemClock.elapsedRealtime()
            Stats.running = true; Stats.filtered = filtered
            if (!filtered) { main.removeCallbacks(blindCheck); main.postDelayed(blindCheck, BLIND_AFTER_MS) }
            Log.i(TAG, "SMARTHOME_BLE_SCAN start reason=$reason filtered=$filtered filters=${list?.size ?: 0}")
        } catch (e: SecurityException) { Log.w(TAG, "DROP: scan refused: ${e.message}") }
    }

    private val retry = Runnable { restartScan("debounced") }

    /**
     * A scanner started from the BACKGROUND on Android 14 runs but gets NO results for its whole life ("Foreground service
     * started from background can not have location … access", measured 10-04). Nothing fails, so say so: 90 s of
     * unfiltered scanning with Bluetooth on and zero results is BLIND. Only a foreground start clears it.
     */
    private var lastResultAt = 0L
    /**
     * Timeouts differ by OEM (Samsung 5 min, the Fire went 13 min untouched), so do not rely on RESTART_MS alone: an
     * unfiltered scan that HAD results and has had none for STALL_AFTER_MS is restarted early.
     */
    private val stallCheck: Runnable = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if (callback != null && !scanningFiltered && lastResultAt > lastStart && now - lastResultAt > STALL_AFTER_MS) {
                Log.w(TAG, "SMARTHOME_BLE_STALL no results for ${(now - lastResultAt) / 1000} s; restarting the scan")
                restartScan("stalled")
            }
            main.postDelayed(this, STALL_CHECK_MS)
        }
    }

    private val blindCheck = Runnable {
        if (callback != null && !scanningFiltered && lastResultAt < lastStart && !Stats.blind) {
            Stats.blind = true
            Log.w(TAG, "DROP: SMARTHOME_BLE_BLIND scanning ${BLIND_AFTER_MS / 1000} s with Bluetooth on and no results; " +
                "Android withholds them from a scanner started in the background. Opening Dashie restarts it.")
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        val cb = callback ?: return
        runCatching { (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter?.bluetoothLeScanner?.stopScan(cb) }
        callback = null
    }

    @SuppressLint("MissingPermission")
    private fun onResult(r: ScanResult) {
        val rec = r.scanRecord
        val mfr = rec?.manufacturerSpecificData?.let { m -> (0 until m.size()).associate { m.keyAt(it) to m.valueAt(it) } }.orEmpty()
        val advert = Advert(
            address = r.device.address.uppercase(), rssi = r.rssi, name = rec?.deviceName,
            serviceUuids = rec?.serviceUuids?.map { it.uuid.toString().lowercase() }.orEmpty(),
            serviceData = rec?.serviceData?.mapKeys { it.key.uuid.toString().lowercase() }.orEmpty(),
            manufacturerData = mfr,
            txPower = rec?.txPowerLevel?.takeIf { it != Int.MIN_VALUE },
            elapsedRealtimeMs = r.timestampNanos / 1_000_000,
        )
        lastResultAt = SystemClock.elapsedRealtime()
        if (Stats.blind) { Stats.blind = false; Log.i(TAG, "SMARTHOME_BLE_RESULTS flowing again") }
        stream.offer(advert)
        BluetoothHaDevices.heard(advert.address, advert.rssi, advert.name, advert.manufacturerData.keys.firstOrNull())
        if (!scanningFiltered) learn(advert)
    }

    /** Screen on: remember what HA wants, so it can still be heard with the screen off. */
    private fun learn(a: Advert) {
        val m = filters.wanted(a) ?: return
        // Only a WILDCARD name matcher needs learning: every other matcher kind has its own filter (build()). No
        // addresses are learned: most sensors rotate them (Samsung spike, 10-04).
        if (!m.nameIsWildcard || a.name == null) return
        val name = a.name
        val isNew = learnedNames.isNew(name)
        // The learned NAME is this device's only screen-off route: an eviction at the cap is as loud as a refusal.
        learnedNames.hear(name, m.domain)?.let { (old, oldDomain) ->
            Log.w(TAG, "DROP: learned-name list full; evicted $old ($oldDomain), no longer heard with the screen off")
        }
        learnedDirty = true
        if (isNew) Log.i(TAG, "SMARTHOME_BLE_LEARNED name=$name for=${m.domain}")
    }

    private fun saveLearned() {
        if (!learnedDirty) return
        prefs.learnedNames = learnedNames.snapshot()
        learnedDirty = false
    }

    private fun goForeground(inFront: Boolean): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Bluetooth for Home Assistant", NotificationManager.IMPORTANCE_MIN))
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this))
            .setContentTitle("Listening for Bluetooth sensors for Home Assistant")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth).setOngoing(true).build()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val type = foregroundType(inFront = inFront, backgroundLocation = SmartHomeBle.hasBackgroundLocation(this))
                try {
                    startForeground(NOTIFICATION_ID, n, type)
                } catch (e: Exception) {
                    // "In front" can be stale by the time Android checks eligibility: fall back to the type that
                    // always starts, rather than not running at all (HaBleForegroundRestarter retries from the front).
                    if (type and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION == 0) throw e
                    Log.w(TAG, "SMARTHOME_BLE_FGS location type refused (${e.javaClass.simpleName}); connectedDevice only")
                    startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
                }
                Log.i(TAG, "SMARTHOME_BLE_FGS type=$type inFront=$inFront")
            } else startForeground(NOTIFICATION_ID, n)
            return true
        } catch (e: Exception) {
            // Android 14+ refuses a location-type FGS without location granted, or from the background.
            Log.w(TAG, "DROP: could not go foreground: ${e.javaClass.simpleName} ${e.message}")
            return false
        }
    }

    /** Live state for the settings page and the Control Center card (same process; nothing persisted). */
    object Stats {
        @Volatile var running = false
        @Volatile var filtered = false
        @Volatile var bluetoothOff = false
        @Volatile var lastForwardAt = 0L
        @Volatile var lastForwardOk = false
        /** No origin reaches HA's webhook from this tablet (HaBleStream): an unsupported setup, shown as such. */
        @Volatile var unreachable = false
        /** Running, but Android withholds every scan result (background start on Android 14). */
        @Volatile var blind = false
        /** Was the app in front when this instance started? If not, HaBleForegroundRestarter restarts it from there. */
        @Volatile var startedInFront = false
        /** Does this tablet's HA support connections through it? (null until HA has answered a batch) */
        @Volatile var connectSupported: Boolean? = null
        /** The connections channel: null = not running ("Let Home Assistant connect" off), else open or not. */
        @Volatile var channelOpen: Boolean? = null
        // What was heard, per device: BluetoothHaDevices.
    }

    companion object {
        private const val TAG = "HaBleScanner"

        /**
         * `connectedDevice|location`, except an Android 14+ start from the BACKGROUND, which gets `connectedDevice` only.
         * Measured: Android 11 (Fire) withholds EVERY result from a connectedDevice-only service off-screen. On 14 the
         * location type BREAKS a background start (BOOT_COMPLETED: startForeground threw "…the app must be in the
         * eligible state … foreground only permission", 10-04), so after a reboot the scanner runs connectedDevice-only
         * until HaBleForegroundRestarter restarts it from the front. 🔴 On API 34 a connectedDevice-only service forwarded
         * NOTHING, with the screen ON and before any restart, so the 4-minute restart is not in the causal path there.
         * Measured (W 10-09, Samsung SM-X200, API 34): a background start without background location took type=16
         * (verified, not 24) and forwarded zero adverts for 7m39s with the screen ON — 3m50s of it before the first
         * restart existed. Control: bringing Dashie to the front restarted it at type=24 and forwards resumed at once
         * (n=19, 11, 12, 13), so radio, filters, HA path and devices were healthy. This supersedes the reading of the
         * 10-06 Samsung run ("results until the first restart after screen-off"), whose permission state was unreliable
         * (a `pm revoke` there did not survive a reboot). An earlier 10-04 S5b reading found connectedDevice-only enough;
         * its API level is not recorded here, so it is not overturned — this finding is scoped to API 34.
         * So a start from the front takes `location`, as below 14,
         * and so does a background start once "Allow all the time" is granted (sideload/staging builds only, 10-06):
         * Android lets a location FGS start from the background with ACCESS_BACKGROUND_LOCATION.
         */
        fun foregroundType(sdk: Int = Build.VERSION.SDK_INT, inFront: Boolean = true, backgroundLocation: Boolean = false): Int =
            if (sdk >= 34 && !inFront && !backgroundLocation) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        private const val CHANNEL = "ha_bluetooth"
        private const val NOTIFICATION_ID = 4711
        // 4 min, not 9: the Samsung (Android 14) demotes an unfiltered scan to opportunistic after 5 MINUTES ("Moving
        // unfiltered scan client to opportunistic scan"), measured 10-04 hour run: every 9-min cycle had ~4 min deaf.
        private const val RESTART_MS = 4 * 60_000L
        private const val STALL_CHECK_MS = 30_000L
        private const val STALL_AFTER_MS = 60_000L
        private const val MIN_START_GAP_MS = 7_000L // 5 starts / 30 s → never more than one per 6 s
        private const val MAX_LEARNED = 200
        private const val BLIND_AFTER_MS = 90_000L

        /** Run the service exactly when the family turned it on AND the integration has handed over a webhook. */
        /** The scanner's own Intent. Extracted so the disabled-flavor early return in [sync] can
         *  stop a service that an EARLIER, non-prod install of the same package had started —
         *  stopping is safe and declaration-free, unlike starting. */
        private fun intentFor(context: Context) = Intent(context, HaBleScannerService::class.java)

        fun sync(context: Context) {
            // 🔴 PLAY-ONLY KILL SWITCH. false in the `prod` flavor (John, 2026-10-12: keep the
            // Bluetooth permissions out of the Play build until he has made the Foreground Service
            // declaration video). src/prod/AndroidManifest.xml REMOVES this service and its two FGS
            // type permissions, so on Play there is nothing to start — and startForeground() below
            // would raise SecurityException rather than degrade. This returns BEFORE install() so no
            // restarter is armed either, and it is a compile-time constant so no pref, no settings
            // row and no `run-as` can turn it on in a shipped Play build.
            // Paired with: buildConfigField("Boolean", "BLUETOOTH_HA_ENABLED", ...) in build.gradle.kts.
            // Gate: scripts/check-play-fgs-surface.py (reads the built artifact).
            if (!BuildConfig.BLUETOOTH_HA_ENABLED) {
                Log.i(TAG, "DROP: SMARTHOME_BLE_SYNC skipped - BLUETOOTH_HA_ENABLED=false for this flavor")
                context.stopService(intentFor(context))
                return
            }
            HaBleForegroundRestarter.install(context)
            val prefs = BluetoothHaPreferences(context)
            val intent = intentFor(context)
            val permitted = SmartHomeBle.hasPermission(context)
            val want = prefs.enabled && prefs.webhookUrl.isNotEmpty() && permitted
            Log.i(TAG, "SMARTHOME_BLE_SYNC want=$want enabled=${prefs.enabled} webhook=${prefs.webhookUrl.isNotEmpty()} permitted=$permitted")
            if (want) runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { Log.w(TAG, "DROP: could not start the Bluetooth scanner: $it") }
            else context.stopService(intent)
        }
    }
}
