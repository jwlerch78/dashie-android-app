package com.dashieapp.Dashie.halite.kidboot.bundle

/**
 * At the start of a kid-layer boot: serve the stored bundle, or take the network path — and why (plan §1.3,
 * §3.3). Exactly one DashieBoot mark comes of it (`kid-bundle:served …` or `kid-bundle:network reason=…`).
 *
 * The bundle is compared to the LIVE dashboard as last seen by [KidBundleUpdater]: a bundle that would hand
 * over a state the dashboard reads differently, or read saved data in another shape, is not used.
 */
object KidBundleSelector {

    /** The live dashboard's versions, from the latest verified manifest; -1 = never seen. */
    data class Live(val handoverVersion: Int, val cacheSchema: Int, val minBundleVersion: Long)

    sealed class Choice {
        data class Serve(val loaded: KidBundleStore.Loaded) : Choice()
        /** [loud]: a DROP (something is wrong) rather than an expected state (no key, no bundle yet). */
        data class Network(val reason: String, val loud: Boolean, val dropActive: Boolean = false) : Choice()
    }

    fun choose(store: KidBundleStore, signature: KidBundleSignature, origin: String, live: Live): Choice {
        if (!signature.hasKeyFor(origin)) return Choice.Network("no-key", loud = false)
        if (store.isOff) return Choice.Network("off-file", loud = false)
        return when (val r = store.readActive(signature, origin)) {
            is KidBundleStore.Read.None ->
                if (r.reason == "no bundle") Choice.Network("no-bundle", loud = false)
                else Choice.Network(r.reason, loud = true, dropActive = true)
            is KidBundleStore.Read.Ok -> skew(r.loaded.manifest, live) ?: Choice.Serve(r.loaded)
        }
    }

    /** Pure: why this bundle must not run against this live dashboard, or null. */
    fun skew(m: KidBundleManifest, live: Live): Choice.Network? = when {
        m.nativeApi > KidBundle.NATIVE_API ->
            Choice.Network("nativeApi ${m.nativeApi} > ${KidBundle.NATIVE_API}", loud = true, dropActive = true)
        live.minBundleVersion > 0 && m.version < live.minBundleVersion ->
            Choice.Network("killed: v=${m.version} < min ${live.minBundleVersion}", loud = true, dropActive = true)
        live.handoverVersion >= 0 && m.handoverVersion != live.handoverVersion ->
            Choice.Network("handoverVersion ${m.handoverVersion} != live ${live.handoverVersion}", loud = true)
        live.cacheSchema >= 0 && m.cacheSchema != live.cacheSchema ->
            Choice.Network("cacheSchema ${m.cacheSchema} != live ${live.cacheSchema}", loud = true)
        else -> null
    }
}
