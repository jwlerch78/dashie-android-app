package com.dashieapp.Dashie.halite.kidboot.bundle

import android.content.Context
import android.util.Log
import android.webkit.WebViewClient
import com.dashieapp.Dashie.halite.diagnostics.BootPerf
import com.dashieapp.Dashie.halite.kidboot.KidBootPreferences
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The kid bundle's two moments in a boot, for KidBootCoordinator (plan §1.2-§1.5):
 *   [clientFor]          before the layer loads: activate a staged set, choose stored or network, and write
 *                        EXACTLY ONE of `kid-bundle:served …` / `kid-bundle:network reason=…`;
 *   [updateInBackground] after `dashboard-visible`: stage the next set, off the main thread.
 */
class KidBundleBoot(
    context: Context,
    private val prefs: KidBootPreferences,
    private val signature: KidBundleSignature = KidBundleSignature(),
) {
    private val store = KidBundleStore(File(context.filesDir, KidBundleStore.DIR))

    /** The layer's WebViewClient for this boot. Main thread; the file re-hash runs on [io]. */
    fun clientFor(origin: String): WebViewClient {
        if (!prefs.bundleEnabled) return network("flag-off", loud = false)
        store.activatePending()?.let { BootPerf.mark("kid-bundle:pending $it") }
        return when (val c = KidBundleSelector.choose(store, signature, origin, prefs.liveBundleVersions())) {
            is KidBundleSelector.Choice.Network -> {
                if (c.dropActive) store.dropActive()
                network(c.reason, c.loud)
            }
            is KidBundleSelector.Choice.Serve -> {
                val m = c.loaded.manifest
                val verified = io.submit(Callable { store.verifyFiles(c.loaded) })
                BootPerf.mark("kid-bundle:served v=${m.version} sha=${m.gitSha} files=${m.files.size}")
                KidBundleServer(c.loaded, verified) { problem ->
                    drop("stored files failed their check ($problem) - network for this boot, set removed")
                    BootPerf.mark("kid-bundle:network reason=verify-failed")
                    store.dropActive()
                }
            }
        }
    }

    /** Stage the next bundle. Any thread; the work runs on [io]. */
    fun updateInBackground(origin: String) {
        if (!prefs.bundleEnabled) return
        io.execute {
            val out = try {
                KidBundleUpdater(store, signature, prefs.liveVersionsSink, drop = ::drop).run(origin)
            } catch (e: Exception) {
                "failed: ${e.javaClass.simpleName} ${e.message}".also { drop("update threw: $it") }
            }
            BootPerf.mark("kid-bundle:update $out")
        }
    }

    private fun network(reason: String, loud: Boolean): WebViewClient {
        if (loud) drop(reason)
        BootPerf.mark("kid-bundle:network reason=$reason")
        return KidLayerNetworkClient()
    }

    private fun drop(what: String) {
        Log.w(TAG, "DROP: KIDBUNDLE $what")
        prefs.countDrop()
    }

    companion object {
        private const val TAG = "KidBundle"
        /** One thread: a re-hash and an update never run at once, and neither on the main thread. */
        private val io: ExecutorService by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "kid-bundle") } }
    }
}
