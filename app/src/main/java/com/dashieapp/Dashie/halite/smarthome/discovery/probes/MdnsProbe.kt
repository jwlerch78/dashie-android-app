package com.dashieapp.Dashie.halite.smarthome.discovery.probes

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * mDNS / DNS-SD via NsdManager for a curated list of smart-home service types.
 *
 * Two NsdManager limits shape this (both measured on the Fire, Android 11, 2026-09-29 — the first scan lost 3 browse
 * types and 6 resolves to them):
 *  - BROWSING is capped per app (the 11th+ concurrent discovery fails with FAILURE_MAX_LIMIT, code 4), so types are
 *    browsed in waves of [MAX_CONCURRENT_BROWSES], splitting the time budget between waves.
 *  - RESOLVING is one at a time before API 34, and a resolve that outlives our wait stays active in the system: every
 *    resolve after it fails at once with FAILURE_ALREADY_ACTIVE (code 3). So a busy failure is retried after a pause
 *    instead of being dropped.
 *
 * The list is what John's network advertised on 2026-09-28 (HC §17) plus the common local-control brands.
 */
class MdnsProbe(context: Context) : Probe {
    override val name = "mdns"
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager

    override fun run(timeoutMs: Long, emit: (Finding) -> Unit) {
        val found = LinkedBlockingQueue<NsdServiceInfo>()
        val waves = SERVICE_TYPES.chunked(MAX_CONCURRENT_BROWSES)
        val end = System.currentTimeMillis() + timeoutMs
        val resolved = HashSet<String>()
        val busyRetries = HashMap<String, Int>()
        waves.forEachIndexed { i, types ->
            val listeners = types.map { type -> browseListener(type, found) }
            listeners.forEach { (type, l) ->
                runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l) }
                    .onFailure { Log.w(TAG, "DROP: mDNS browse $type failed: $it") }
            }
            // Each wave browses for its share of what's left; the resolve loop keeps draining the shared queue.
            val waveEnd = if (i == waves.lastIndex) end else System.currentTimeMillis() + (end - System.currentTimeMillis()) / (waves.size - i)
            try {
                while (System.currentTimeMillis() < waveEnd) {
                    val info = found.poll(250, TimeUnit.MILLISECONDS) ?: continue
                    val key = "${info.serviceType}|${info.serviceName}"
                    if (key in resolved) continue
                    when (val r = resolve(info, minOf(RESOLVE_WAIT_MS, end - System.currentTimeMillis()))) {
                        is Resolve.Ok -> { resolved += key; emit(r.finding) }
                        Resolve.Busy -> {
                            val n = (busyRetries[key] ?: 0) + 1
                            busyRetries[key] = n
                            if (n <= MAX_BUSY_RETRIES) { Thread.sleep(BUSY_PAUSE_MS); found.offer(info) }
                            else { resolved += key; Log.w(TAG, "DROP: mDNS resolve ${info.serviceName} (${info.serviceType}) still busy after $n tries") }
                        }
                        Resolve.Failed -> resolved += key
                    }
                }
            } finally {
                listeners.forEach { (_, l) -> runCatching { nsd.stopServiceDiscovery(l) } }
            }
        }
    }

    private fun browseListener(type: String, out: LinkedBlockingQueue<NsdServiceInfo>) = type to object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) { out.offer(info) }
        override fun onStartDiscoveryFailed(t: String, code: Int) { Log.w(TAG, "DROP: mDNS browse $t failed code=$code") }
        override fun onStopDiscoveryFailed(t: String, code: Int) {}
        override fun onDiscoveryStarted(t: String) {}
        override fun onDiscoveryStopped(t: String) {}
        override fun onServiceLost(info: NsdServiceInfo) {}
    }

    private sealed interface Resolve {
        data class Ok(val finding: Finding) : Resolve
        /** Another resolve is still active in the system (FAILURE_ALREADY_ACTIVE) — worth retrying. */
        object Busy : Resolve
        object Failed : Resolve
    }

    @Suppress("DEPRECATION") // resolveService: replaced by registerServiceInfoCallback only on API 34+.
    private fun resolve(info: NsdServiceInfo, budgetMs: Long): Resolve {
        if (budgetMs <= 0) return Resolve.Failed
        val latch = CountDownLatch(1)
        var result: Resolve = Resolve.Failed
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(s: NsdServiceInfo, code: Int) {
                result = if (code == NsdManager.FAILURE_ALREADY_ACTIVE) Resolve.Busy else {
                    Log.w(TAG, "DROP: mDNS resolve ${s.serviceName} (${s.serviceType}) failed code=$code"); Resolve.Failed
                }
                latch.countDown()
            }
            override fun onServiceResolved(s: NsdServiceInfo) {
                result = toFinding(s)?.let { Resolve.Ok(it) } ?: Resolve.Failed; latch.countDown()
            }
        })
        if (!latch.await(budgetMs, TimeUnit.MILLISECONDS)) {
            // Still pending in the system: retry it like a busy one rather than losing the device.
            Log.w(TAG, "mDNS resolve ${info.serviceName} (${info.serviceType}) timed out after ${budgetMs}ms")
            return Resolve.Busy
        }
        return result
    }

    companion object {
        private const val TAG = "SmartHomeScan"
        /** Android 11 refused the 11th concurrent browse (code 4); 8 leaves room for anything else in the app. */
        const val MAX_CONCURRENT_BROWSES = 8
        private const val RESOLVE_WAIT_MS = 2_500L
        private const val BUSY_PAUSE_MS = 300L
        private const val MAX_BUSY_RETRIES = 8

        val SERVICE_TYPES = listOf(
            "_matter._tcp",          // Matter devices already commissioned (by any ecosystem)
            "_matterc._udp",         // Matter devices waiting to be set up
            "_meshcop._udp",         // Thread border routers
            "_hap._tcp",             // HomeKit accessories
            "_hue._tcp",             // Philips Hue bridge
            "_shelly._tcp",          // Shelly
            "_esphomelib._tcp",      // ESPHome devices
            "_lutron._tcp",          // Lutron bridges
            "_googlecast._tcp",      // Chromecast / Google speakers & TVs
            "_airplay._tcp",         // Apple TV / AirPlay speakers
            "_sonos._tcp",           // Sonos
            "_home-assistant._tcp",  // Home Assistant itself (graduation detection)
            "_wled._tcp",            // WLED light controllers
            "_xboxda._tcp",          // Xbox (seen on John's network 09-29; the scan missed it)
        )

        private fun toFinding(s: NsdServiceInfo): Finding? {
            @Suppress("DEPRECATION") val ip = s.host?.hostAddress ?: return null
            val txt = s.attributes.orEmpty().mapValues { (_, v) -> v?.let { String(it) } ?: "" }
            return Finding(ip, "mdns", buildMap {
                put("type", s.serviceType.trim('.').removeSuffix(".local"))
                put("instance", s.serviceName)
                put("port", s.port.toString())
                txt.forEach { (k, v) -> put("txt.$k", v) }
            })
        }
    }
}
