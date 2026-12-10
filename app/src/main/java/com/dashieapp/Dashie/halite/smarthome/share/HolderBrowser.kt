package com.dashieapp.Dashie.halite.smarthome.share

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.smarthome.keys.DeviceKeyRegistrar
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Finds a login holder of THIS household on the LAN (`_dashie-home._tcp`, TXT `h` = [LoginShareListener.householdTag])
 * and pulls from it ([LoginShareClient]). The tag only skips other households; it authorizes nothing, since the
 * holder decides from the signature and the server list.
 *
 * Resolves one service at a time (NsdManager below API 34 refuses concurrent resolves).
 */
object HolderBrowser {
    private const val TAG = "SmartHomeShare"
    private const val BROWSE_MS = 4_000L
    const val MIN_INTERVAL_MS = 5 * 60_000L
    /** The floor for a pull the user caused by opening a camera or the Video Feeds page (John 10-24). */
    const val USER_OPEN_FLOOR_MS = 30_000L
    @Volatile private var lastPullAt = 0L

    /**
     * Off-thread, at most every 5 minutes: when Smart Home is on and signed in, find a holder and pull from it. [trigger]
     * names the consumer in the log, because the 5-minute window is SHARED: an automatic pull that found no holder spends
     * it. [force] (the user opening Smart Home settings) skips the floor, so the one manual escape hatch is never silently
     * closed by an automatic pull a minute earlier (O 10-24). Automatic triggers stay on the floor: `browse` is a 4 s NSD
     * discovery, and every rule write calls sync.
     */
    fun pullAsync(context: Context, trigger: String, force: Boolean = false, floorMs: Long = MIN_INTERVAL_MS) {
        val app = context.applicationContext
        if (!SmartHomePreferences(app).enabled) return
        if (!admit(System.currentTimeMillis(), force, floorMs)) { Log.i(TAG, "SMARTHOME_CRED_PULL skipped trigger=$trigger (pulled < ${floorMs / 1000} s ago)"); return }
        Log.i(TAG, "SMARTHOME_CRED_PULL start trigger=$trigger force=$force")
        Thread {
            val conn = ConnectionPreferences(app)
            if (!conn.hasSupabaseJwt || conn.supabaseUserId.isBlank()) return@Thread
            if (!DeviceKeyRegistrar.ensureRegistered(app)) return@Thread   // an unregistered key is refused anyway
            val holders = browse(app, LoginShareListener.householdTag(conn.supabaseUserId))
            if (holders.isEmpty()) { Log.i(TAG, "SMARTHOME_CRED_PULL no holder on this network"); return@Thread }
            val answered = holders.any { (host, port) -> LoginShareClient.pullFrom(app, host, port) >= 0 }
            // Accepted limitation (O, 10-14): the requester does not authenticate the holder, so anything on the LAN
            // advertising _dashie-home._tcp can stall sharing (DoS, never disclosure: logins are sealed to OUR key).
            // Make that symptom diagnosable rather than mysterious.
            if (!answered) Log.w(TAG, "DROP: SMARTHOME_CRED_PULL no usable answer from ${holders.size} holder(s): " +
                "sharing is stalled (a broken holder, or something else on this network advertising as one)")
            LoginShareListener.syncAsync(app, "after_pull")   // holding logins now may make this tablet a holder too
        }.apply { name = "smarthome-share-pull" }.start()
    }

    /** Blocking: the (host, port) of every holder advertising [tag], excluding this device's own listener. */
    /**
     * The floor. 🔴 It is TESTED before it is SET, in one call: that order is what bounds sync → pullAsync → (tail) syncAsync
     * → sync → pullAsync at depth 2 (the second call finds the window just spent). Swapped, that cycle never ends on a LAN
     * with no holder. Stamped on ENTRY, not on success, deliberately: stamping only answered pulls would re-browse (4 s)
     * on every rule write.
     * 📌 ONE timestamp for every trigger, only the threshold varies (O 10-24). The invariant is "a pull happened recently";
     * [floorMs] is each caller's opinion of how recent is too recent. Do not give triggers their own timestamps: five
     * triggers would then each run their own 4 s browse inside a minute.
     */
    @Synchronized
    internal fun admit(now: Long, force: Boolean, floorMs: Long = MIN_INTERVAL_MS): Boolean {
        if (!force && now - lastPullAt < floorMs) return false
        lastPullAt = now
        return true
    }

    fun browse(context: Context, tag: String): List<Pair<String, Int>> {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return emptyList()
        val found = mutableListOf<NsdServiceInfo>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) { synchronized(found) { found += s } }
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, code: Int) { Log.w(TAG, "DROP: SMARTHOME_CRED_PULL browse failed code=$code") }
            override fun onStopDiscoveryFailed(t: String, code: Int) {}
        }
        runCatching { nsd.discoverServices(LoginShareListener.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }.onFailure { return emptyList() }
        Thread.sleep(BROWSE_MS)
        runCatching { nsd.stopServiceDiscovery(listener) }
        val own = LoginShareListener.ownServiceName()
        return synchronized(found) { found.toList() }.filter { it.serviceName != own }.mapNotNull { resolve(nsd, it) }
            .filter { it.attributes["h"]?.let { h -> String(h) } == tag }
            .mapNotNull { info -> info.host?.hostAddress?.let { it to info.port } }
    }

    @Suppress("DEPRECATION")
    private fun resolve(nsd: NsdManager, s: NsdServiceInfo): NsdServiceInfo? {
        var out: NsdServiceInfo? = null
        val latch = CountDownLatch(1)
        runCatching {
            nsd.resolveService(s, object : NsdManager.ResolveListener {
                override fun onServiceResolved(i: NsdServiceInfo) { out = i; latch.countDown() }
                override fun onResolveFailed(i: NsdServiceInfo, code: Int) { latch.countDown() }
            })
        }.onFailure { return null }
        latch.await(3, TimeUnit.SECONDS)
        return out
    }
}
