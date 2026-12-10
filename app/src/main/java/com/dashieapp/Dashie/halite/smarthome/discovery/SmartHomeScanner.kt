package com.dashieapp.Dashie.halite.smarthome.discovery

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.smarthome.SmartHomeBle
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.BleProbe
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.MdnsProbe
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.OnvifProbe
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.Probe
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.SsdpProbe
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.TplinkProbe
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Runs every probe in parallel for [SCAN_MS], merges findings by IP, and streams the growing list to [onUpdate].
 * Read-only by design (HC §17 v1): it sends discovery broadcasts and never logs in to, pairs with or controls anything.
 *
 * Holds a Wi-Fi MulticastLock for the scan: without it many Wi-Fi drivers drop the multicast replies that ONVIF,
 * SSDP and mDNS all depend on, and the scan would come back quietly short.
 *
 * Observable proof (HC §17 "done"): one `SMARTHOME_FOUND` line per device and `SMARTHOME_SCAN_DONE found=N` at the end.
 */
class SmartHomeScanner(private val context: Context) {

    fun interface Listener {
        fun onUpdate(devices: List<DiscoveredDevice>, finished: Boolean)
    }

    @Volatile private var cancelled = false

    fun cancel() { cancelled = true }

    /** Blocking; call from a background thread. [listener] is invoked on the calling probe's thread. */
    fun scan(listener: Listener) {
        cancelled = false
        val started = System.currentTimeMillis()
        val devices = ConcurrentHashMap<String, DiscoveredDevice>()
        val counts = ConcurrentHashMap<String, AtomicInteger>()
        val ble = if (SmartHomeBle.canScan(context, SmartHomePreferences(context))) BleProbe(context) else null
        if (ble == null) Log.i(TAG, "SMARTHOME_BLE status=${SmartHomeBle.status(context, SmartHomePreferences(context))}")
        val probes: List<Probe> = listOfNotNull(OnvifProbe(), TplinkProbe(broadcasts()), SsdpProbe(), MdnsProbe(context), ble)
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        // D-377: the Kids STORE build has no CHANGE_WIFI_MULTICAST_STATE; the scan runs without the lock, loudly.
        val lock = wifi.createMulticastLock("DashieSmartHomeScan").apply { setReferenceCounted(false) }
        try { lock.acquire() } catch (e: SecurityException) {
            Log.w(TAG, "DROP: SMARTHOME multicast lock refused - no CHANGE_WIFI_MULTICAST_STATE in this build: ${e.message}")
        }
        val pool = Executors.newFixedThreadPool(probes.size)
        val done = CountDownLatch(probes.size)
        try {
            for (p in probes) pool.execute {
                try {
                    p.run(SCAN_MS) { finding ->
                        if (cancelled) return@run
                        counts.getOrPut(p.name) { AtomicInteger() }.incrementAndGet()
                        val d = DeviceClassifier.classify(finding)
                        val merged = devices.merge(d.ip, d) { a, b -> a.merge(b) }!!
                        Log.i(TAG, "SMARTHOME_FOUND ip=${merged.ip} kind=${merged.kind} brand=\"${merged.brand}\" " +
                            "model=${merged.model} via=${finding.source}" +
                            (merged.details["Reading"]?.let { " reading=\"$it\"" } ?: ""))
                        listener.onUpdate(sorted(devices.values), finished = false)
                    }
                } catch (t: Throwable) {
                    // Standing rule 2: a probe that dies must say so, or the scan silently misses a whole protocol.
                    Log.w(TAG, "DROP: probe ${p.name} failed: $t")
                } finally { done.countDown() }
            }
            done.await(SCAN_MS + 3_000, TimeUnit.MILLISECONDS)
        } finally {
            pool.shutdownNow()
            runCatching { lock.release() }
        }
        val list = sorted(devices.values)
        Log.i(TAG, "SMARTHOME_SCAN_DONE found=${list.size} ms=${System.currentTimeMillis() - started} " +
            "perProbe=${probes.joinToString(",") { "${it.name}:${counts[it.name]?.get() ?: 0}" }} " +
            "byKind=${list.groupingBy { it.kind }.eachCount()}" + (ble?.let { " bleUnrecognised=${it.unrecognised}" } ?: ""))
        listener.onUpdate(list, finished = true)
    }

    @Suppress("DEPRECATION") // dhcpInfo: the simplest source of the subnet broadcast on API 24+.
    private fun broadcasts(): List<String> {
        val out = mutableListOf("255.255.255.255")
        runCatching {
            val d = (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).dhcpInfo
            if (d.ipAddress != 0 && d.netmask != 0) {
                val b = (d.ipAddress and d.netmask) or d.netmask.inv()
                out += (0..3).joinToString(".") { i -> ((b shr (8 * i)) and 0xFF).toString() }
            }
        }
        return out
    }

    companion object {
        private const val TAG = "SmartHomeScan"
        const val SCAN_MS = 8_000L

        fun sorted(devices: Collection<DiscoveredDevice>): List<DiscoveredDevice> =
            devices.sortedWith(compareBy<DiscoveredDevice>({ it.kind.ordinal }, { it.name.lowercase() }))
    }
}
