package com.dashieapp.Dashie.webview.delegates

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.dashieapp.Dashie.halite.darkschedule.DarkModeScheduleController
import com.dashieapp.Dashie.halite.darkschedule.DarkModeScheduleState
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.preferences.DarkModeSchedulePreferences

/**
 * Light/Dark Mode's settings bridge (A, John 2026-11-18: "device scoped with a sync capability"). SETTINGS_KEY_MAP
 * `display.darkSchedule*` -> `setDarkSchedule*` (pushed by pushDeviceSettingsToNative), and the `getDarkSchedule*`
 * readbacks: per-key `nativeGet` (a boot push equal to the stored value is skipped, so it never re-arms the alarm for
 * nothing) and the display readback (native-settings-readback.js DISPLAY_READBACK_GETTERS), which is how a change made
 * ON the tablet reaches the cloud's display row. Same shape as JsBridgeKidLockDelegate.
 *
 * 🔑 `getDarkScheduleEnabled` is ALSO the JS dark-schedule controller's owner election: present ⇒ this native scheduler
 * owns the flips on this device and the page arms no timer of its own. Do not remove or rename it.
 *
 * A setter writes only on a real change, logs one `DARKSCHED: settings <what> -> …` line, then recomputes ON THE MAIN
 * THREAD (a @JavascriptInterface call arrives on the bridge thread; a flip goes through MainDarkModeHandler) with
 * `via=settings:bridge` - a forced recompute, exactly as an edit on the native page (DarkModeSchedulePage) is: someone
 * just chose these times. An unreadable time is refused by name and NOT stored (`DROP: DARKSCHED …`), so a bad cloud
 * value can never replace a working schedule.
 */
class JsBridgeDarkScheduleDelegate(
    context: Context,
    private val prefs: DarkModeSchedulePreferences = DarkModeSchedulePreferences(context.applicationContext),
    private val recompute: (String) -> Unit = { via ->
        Handler(Looper.getMainLooper()).post {
            if (DarkModeScheduleController.isBound()) DarkModeScheduleController.recompute(via)
            else PersistentLog.info(TAG, "DARKSCHED: settings stored before the dashboard bound - its boot recompute applies them")
        }
    },
) {
    companion object { private const val TAG = "DarkSchedule" }

    fun getEnabled(): Boolean = prefs.enabled
    fun getDarkAt(): String = prefs.darkAt
    fun getLightAt(): String = prefs.lightAt

    fun setEnabled(on: Boolean) = store("enabled") { (prefs.enabled != on).also { if (it) prefs.enabled = on } }

    fun setDarkAt(hhmm: String) = storeTime("darkAt", hhmm, prefs.darkAt) { prefs.darkAt = it }

    fun setLightAt(hhmm: String) = storeTime("lightAt", hhmm, prefs.lightAt) { prefs.lightAt = it }

    private fun storeTime(what: String, hhmm: String, current: String, write: (String) -> Unit) {
        val t = DarkModeScheduleState.parse(hhmm) ?: run {
            PersistentLog.warn(TAG, "DROP: DARKSCHED settings $what '$hhmm' is not HH:mm - not stored, the schedule is unchanged")
            return
        }
        val v = "%02d:%02d".format(t.hour, t.minute)
        store(what) { (current != v).also { if (it) write(v) } }
    }

    private fun store(what: String, write: () -> Boolean) {
        if (!write()) return
        PersistentLog.info(TAG, "DARKSCHED: settings $what -> enabled=${prefs.enabled} dark=${prefs.darkAt} light=${prefs.lightAt} via=bridge")
        recompute("settings:bridge")
    }
}
