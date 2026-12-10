package com.dashieapp.Dashie.halite.preferences

import android.os.Handler
import android.os.Looper
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * **"Has the webapp finished uploading this settings category?" — board D-017 (C).**
 *
 * Kotlin writes a synced pref; `SettingsSyncNotifier` dispatches the category into the WebView; the
 * **webapp's JS** performs the actual upload. Normally nobody needs to know when that finishes.
 *
 * One caller does. Picking kiosk mode navigates the WebView to the kiosk shell, which destroys the
 * document that was going to do the upload. Measured on John's Fire TV, 2026-09-17: his kiosk
 * choice never reached the cloud, and the stale cloud value then evicted him from kiosk on every
 * launch. John's ruling, verbatim: *"we should do the real fix and upload the choice change to the
 * cloud before switching to kiosk mode."*
 *
 * ## The rules this is built to, because a wait before a navigation is where such a fix goes wrong
 * 1. **Nothing blocks.** No `wait()`, no latch, no join. The caller hands over a continuation and
 *    returns; the switch happens from a Handler callback. A UI thread is never parked.
 * 2. **It always settles, exactly once.** Ack or timeout, whichever comes first. A change that is
 *    never acked — an old webapp that does not call back, a dead network, a document that died
 *    first — still settles, on the timeout, and the caller still switches.
 * 3. **Main-thread confined.** [notifyUploaded] arrives on the JavaBridge thread, so it posts. All
 *    mutation of [waiters] happens on the main looper, where the timeouts also run, so no lock is
 *    needed and none is implied.
 * 4. **Losing the ack is safe, and NOT silent.** The caller is told *how* it settled, so
 *    [DisplayPreferences.layoutModePendingUpload] survives a timeout — it is cleared only on the
 *    acked branch. The timeout path logs (standing rule 2), so a diagnostic says the upload was
 *    unconfirmed rather than looking like a clean run.
 *
 *    ⚠️ **What the surviving flag does NOT do, corrected 2026-09-27 (X).** This said the flag's
 *    survival meant `KioskModeWriter.shouldRefuseCloudKioskClear` "keeps protecting the local
 *    choice". **It does not: that function does not take the flag.** (This said "and nothing reads
 *    it", which expired the same evening — KS added kid-tablet readers; see
 *    [DisplayPreferences.layoutModePendingUpload]. The kiosk refusal still does not read it.) The
 *    protection that actually ships comes from `applyInFlight` (`SettingsSyncNotifier.isApplying`),
 *    which is BROADER — it refuses a cloud kiosk-clear during any settings apply. So the local
 *    choice is protected, but not by this flag and not only while it is set. See
 *    [DisplayPreferences.layoutModePendingUpload] for why the reader is unbuilt (it would narrow a
 *    rule John called "broad"); board row D-017, residue ①.
 */
object SettingsUploadAck {

    private const val TAG = "SETTINGS"

    private val mainHandler = Handler(Looper.getMainLooper())

    private class Waiter(val onSettled: (Boolean) -> Unit) {
        var settled = false
    }

    /** category → continuations waiting on it. Main-thread only. */
    private val waiters = mutableMapOf<String, MutableList<Waiter>>()

    /**
     * Call [onSettled] exactly once: `true` if the webapp confirmed the upload of [category] within
     * [timeoutMs], `false` if it did not. Safe to call from any thread; [onSettled] runs on main.
     */
    fun await(category: String, timeoutMs: Long, onSettled: (acked: Boolean) -> Unit) {
        mainHandler.post {
            val waiter = Waiter(onSettled)
            waiters.getOrPut(category) { mutableListOf() }.add(waiter)

            mainHandler.postDelayed({
                if (!waiter.settled) {
                    waiter.settled = true
                    waiters[category]?.remove(waiter)
                    PersistentLog.warn(
                        TAG,
                        "SETTINGS_UPLOAD_UNCONFIRMED: '$category' not acked within ${timeoutMs}ms — " +
                            "proceeding; the local choice is kept and stays pending (D-017)"
                    )
                    waiter.onSettled(false)
                }
            }, timeoutMs)
        }
    }

    /** The webapp finished uploading [category]. Safe to call from the JavaBridge thread. */
    fun notifyUploaded(category: String) {
        mainHandler.post {
            val list = waiters.remove(category) ?: return@post
            for (waiter in list) {
                if (!waiter.settled) {
                    waiter.settled = true
                    waiter.onSettled(true)
                }
            }
        }
    }
}
