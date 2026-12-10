package com.dashieapp.Dashie.halite.lock

import android.app.Activity
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import java.lang.ref.WeakReference

/**
 * C, Android half (KS 11-20, O approved items 1-4): in Dashie Kids the Parents area CLOSES when the app leaves the
 * screen, so coming back always meets the PIN again. That is what makes one PIN at the door enough ([KidsParentsLinkPass]).
 *
 * The gap it closes is the WARM case only. Entry and a restore after process death already ask ([KidsParentsEntry],
 * D-530, c5747eb19). A warm resume did not: SettingsActivity.onResume has no re-ask, so backgrounding with Parents open
 * and returning left it open (read from source 11-20; the same gap measured on the iPad 11-20 19:41Z before U's B).
 *
 * Mechanism: one ProcessLifecycleOwner ON_STOP observer (the whole APP left the foreground - not an activity switch
 * inside it, and not a PIN dialog), installed on first use. It finishes every live Kids SettingsActivity, forgets that
 * the session was verified, and drops any unspent link pass. Family app: never registers, nothing changes.
 *
 * Marker: `KIDSPARENTS: closed on leave (app-background) n=<pages>`.
 */
object KidsParentsCloseOnLeave {
    private const val TAG = "KidsParentsCloseOnLeave"

    /** Overridable for tests; the dashieKids* flavors. */
    @Volatile internal var kidsApp: () -> Boolean = { com.dashieapp.Dashie.BuildConfig.KIDS_APP }

    private val live = mutableListOf<WeakReference<Activity>>()
    private var installed = false

    /** True once THIS Parents session was entered with a VERIFIED household PIN (never NO_PIN, which verified nothing). */
    @Volatile var verified: Boolean = false
        private set

    /** SettingsActivity.onCreate, Kids only. */
    @Synchronized
    fun entered(activity: Activity) {
        if (!kidsApp()) return
        live.removeAll { it.get() == null }
        live.add(WeakReference(activity))
        install()
    }

    /** The entry was paid for, or asked, with a VERIFIED PIN (KidsParentsEntry). */
    fun markVerified() { if (kidsApp()) verified = true }

    /** SettingsActivity.onDestroy. The last page gone ends the session. */
    @Synchronized
    fun left(activity: Activity) {
        live.removeAll { it.get() == null || it.get() === activity }
        if (live.isEmpty()) verified = false
    }

    /** The app left the foreground: close every Parents page, end the session, drop any pass. */
    @Synchronized
    fun onAppBackground() {
        val pages = live.mapNotNull { it.get() }
        verified = false
        KidsParentsLinkPass.clear()
        if (pages.isEmpty()) return
        PersistentLog.info(TAG, "KIDSPARENTS: closed on leave (app-background) n=${pages.size}")
        pages.forEach { if (!it.isFinishing) it.finish() }
        live.clear()
    }

    private fun install() {
        if (installed) return
        installed = true
        val add = {
            ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) = onAppBackground()
            })
        }
        if (Looper.myLooper() == Looper.getMainLooper()) add() else Handler(Looper.getMainLooper()).post { add() }
    }

    /** Tests only. */
    @Synchronized
    internal fun resetForTest() { live.clear(); verified = false }
}
