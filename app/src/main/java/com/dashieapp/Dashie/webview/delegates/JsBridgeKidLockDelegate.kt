package com.dashieapp.Dashie.webview.delegates

import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.preferences.KidLockPreferences

/**
 * The kid lock's settings bridge (B2 step 1, KS). SETTINGS_KEY_MAP `display.kidLock*` -> `setKidLock*` (pushed by
 * pushDeviceSettingsToNative). Each setter stores only (KidLockPreferences) and logs one `KIDLOCK: settings …` line
 * when something actually changed; deciding whether the tablet is locked is KidLockController's (step 3), which
 * subscribes through [onChanged].
 *
 * `kidLockDays` and `kidUnlockedUntil` arrive nativeJson: the JSON text of the value, "" for null.
 */
class JsBridgeKidLockDelegate(private val halitePrefs: () -> HalitePreferences?) {

    companion object {
        private const val TAG = "KidLock"
        /** Step 3 (KidLockController) sets this; until then a change is stored and logged only. */
        @Volatile var onChanged: ((String) -> Unit)? = null
    }

    private fun store(what: String, write: (KidLockPreferences) -> Boolean) {
        val k = halitePrefs()?.kidLock ?: run {
            PersistentLog.warn(TAG, "DROP: KIDLOCK $what before prefs exist")
            return
        }
        if (!write(k)) return
        PersistentLog.info(TAG, "KIDLOCK: settings $what -> ${k.describe()}")
        onChanged?.invoke(what)
    }

    fun setMode(mode: String) = store("mode") { k ->
        val v = mode.takeIf { it in KidLockPreferences.MODES } ?: "never".also {
            PersistentLog.warn(TAG, "DROP: KIDLOCK unknown mode '$mode' - stored as never")
        }
        (k.mode != v).also { if (it) k.mode = v }
    }

    fun setLockAt(hhmm: String) = store("lockAt") { k -> (k.lockAt != hhmm).also { if (it) k.lockAt = hhmm } }

    fun setUnlockAt(hhmm: String) = store("unlockAt") { k -> (k.unlockAt != hhmm).also { if (it) k.unlockAt = hhmm } }

    fun setDays(json: String) = store("days") { k ->
        val v = if (KidLockPreferences.decodeJson(json) is org.json.JSONArray) json else ""
        if (json.isNotBlank() && v.isEmpty()) PersistentLog.warn(TAG, "DROP: KIDLOCK days not a JSON array - read as every day")
        (k.daysJson != v).also { if (it) k.daysJson = v }
    }

    fun setTakeBack(on: Boolean) = store("takeBack") { k -> (k.takeBack != on).also { if (it) k.takeBack = on } }

    fun setUnlockedUntil(json: String) = store("unlockedUntil") { k ->
        val v = (KidLockPreferences.decodeJson(json) as? String).orEmpty()
        (k.unlockedUntil != v).also { if (it) k.unlockedUntil = v }
    }
}
