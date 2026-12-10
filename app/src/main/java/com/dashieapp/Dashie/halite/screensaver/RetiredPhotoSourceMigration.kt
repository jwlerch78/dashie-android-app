package com.dashieapp.Dashie.halite.screensaver

import android.content.SharedPreferences
import android.util.Log

/**
 * Moves a device off the DELETED local-folder photo source (John 2026-10-20: "yes - delete it").
 *
 * Why a migration at all, when prod showed 0 synced devices on it (A, 2026-10-21, read-only count, 0 of 517): that count is
 * blind to no-account kiosks, which never sync - and a kiosk is the likeliest local-folder household. Their source stops
 * working when the storage permission leaves the manifest, so they get a working source instead of a blank screensaver.
 *
 * 🔴 Called from the `photoSourceType` GETTER, so the order is structural: no reader (PhotoSourceFactory included) can
 * see "local", whether it was stored years ago or pushed down from the cloud a second ago by an old APK.
 * No toast (a wall tablet nobody is standing at never sees one); the durable [KEY_MIGRATED_AT] marker answers "why are
 * my family photos stock photos now?" in one read instead (O's ruling) - ScreensaverPreferences.retiredLocalSourceMigratedAt.
 *
 * The retired spellings live ONLY here: `PHOTO_SOURCE_LOCAL` is gone from ScreensaverPreferences so nothing derived
 * from those constants can offer it again.
 */
object RetiredPhotoSourceMigration {
    private const val TAG = "RetiredPhotoSource"
    private const val RETIRED_LOCAL = "local"

    /**
     * The key NAMES live in ScreensaverPreferences, the class that opens the prefs file, so lint:signout-scope sees them
     * read and written there. [markerKey] holds the epoch ms of the move off "local", written once and kept across sign-out.
     */
    fun migrateIfNeeded(
        prefs: SharedPreferences, sourceKey: String, replacement: String,
        retiredKeys: List<String>, markerKey: String,
    ) {
        if (prefs.getString(sourceKey, null) != RETIRED_LOCAL) return
        val edit = prefs.edit().putString(sourceKey, replacement)
        retiredKeys.forEach { edit.remove(it) }
        val first = !prefs.contains(markerKey)
        if (first) edit.putLong(markerKey, System.currentTimeMillis())
        edit.commit()
        Log.w(TAG, "MIGRATE: PHOTOSOURCE local -> $replacement (local folder source deleted" +
            (if (first) "" else "; local was written back, e.g. by an old APK's sync") + ")")
    }
}
