package com.dashieapp.Dashie.halite.kidboot

import android.content.Context
import android.content.SharedPreferences

/**
 * The kid tablet fast boot's switches and its one piece of boot-time state
 * (`.reference/build-plans/20260929_KID_TABLET_FAST_BOOT.md` §8, in dashieapp_staging).
 *
 * ⚠️ A FILE OF ITS OWN (`dashie_kid_boot`), deliberately:
 * - it is not one of SettingsSyncNotifier's watched files, so nothing here syncs to the cloud — these are
 *   experiment switches and a boot cache, not settings a person chose (SYNC-EXEMPT by construction);
 * - it is read before any JS exists, and writing it must not contend with `dashie_lite_prefs`, whose
 *   synchronous fsync CL measured on the main thread during boot. Writes here use `apply()`.
 *
 * 🔑 TWO INDEPENDENT FLAGS (O, 2026-09-29): the kid LAYER and the deferred-init POSTPONEMENT are separate so a
 * faster boot can be attributed to one or the other. Both default OFF. They are toggled for measurement by
 * writing this file with the app stopped (debuggable builds: `run-as`), no rebuild — see the plan §9.
 */
class KidBootPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * 🔒 [ALLOWED] is ANDed into every switch below AT THE ACCESSOR, so no caller can miss it: in a build that
     * does not allow the kid fast boot (prod and every non-dev flavor, BuildConfig.KID_FAST_BOOT_ALLOWED), the
     * layer, the postponement and the bundle are off whatever the prefs say. The prefs are still read and kept.
     */
    private val allowed: Boolean get() = ALLOWED

    /** The kid fast layer (a second WebView over the dashboard). Off by default. */
    val layerEnabled: Boolean get() = allowed && prefs.getBoolean(KEY_LAYER_ENABLED, false)

    /**
     * Is this device a kid tablet? JS says so every boot (`setDeviceIsKidTablet`); this is the copy Kotlin can
     * read at the NEXT boot, before JS exists. So the first boot after kid mode is turned on takes the normal
     * path, and a device turned out of kid mode remotely shows the layer at most once (JS then clears it).
     */
    var isKidTabletDevice: Boolean
        // Dashie Kids: a kid tablet BY BUILD, never derived from the page (which is what made D-280 possible there).
        get() = KIDS_APP || prefs.getBoolean(KEY_KID_TABLET_DEVICE, false)
        set(value) { if (value != isKidTabletDevice) prefs.edit().putBoolean(KEY_KID_TABLET_DEVICE, value).apply() }

    /** Which boots postpone the deferred-init block: [SCOPE_OFF], [SCOPE_KID_ONLY] or [SCOPE_ALL]. */
    val postponeScope: String
        get() = if (!allowed) SCOPE_OFF else prefs.getString(KEY_POSTPONE_SCOPE, SCOPE_OFF)?.takeIf { it in SCOPES } ?: SCOPE_OFF

    /**
     * Which kid paint releases a postponed block: [RELEASE_ON_CHORES] (DEFAULT, after the saved chores are drawn)
     * or [RELEASE_ON_FIRST_PAINT]. CL's vc293 run (12 trials, alternated) ranked chores 6954 < postponement OFF
     * 7355 < first paint 7654 ms mean (am start → chores-painted): first-paint release lands the ~850 ms block
     * on the menu→chores step and is WORSE than not postponing. Adjacent arms overlap at n=3-4, so this
     * supports "never default to first paint", not "chores is proven better than off".
     */
    val postponeReleaseOn: String
        get() = prefs.getString(KEY_POSTPONE_RELEASE_ON, RELEASE_ON_CHORES)
            ?.takeIf { it == RELEASE_ON_FIRST_PAINT || it == RELEASE_ON_CHORES } ?: RELEASE_ON_CHORES

    /** The longest the deferred-init block may be held. Product default 1.5 s; CL's arm raises it. */
    val postponeCapMs: Long get() = prefs.getLong(KEY_POSTPONE_CAP_MS, DEFAULT_POSTPONE_CAP_MS).coerceIn(0L, 60_000L)

    /** The kid layer is abandoned if it has painted nothing by then. */
    val layerPaintTimeoutMs: Long get() = prefs.getLong(KEY_LAYER_PAINT_TIMEOUT_MS, DEFAULT_LAYER_PAINT_TIMEOUT_MS)

    /** The kid layer is abandoned if the dashboard has not taken over by then. */
    val handoverTimeoutMs: Long get() = prefs.getLong(KEY_HANDOVER_TIMEOUT_MS, DEFAULT_HANDOVER_TIMEOUT_MS)

    /**
     * Serve the kid page from the downloaded bundle when a verified one is active (bundle plan §1.3). Default
     * ON, but it only matters when [layerEnabled]; CL turns it off for the network arm of a measurement.
     */
    val bundleEnabled: Boolean get() = allowed && prefs.getBoolean(KEY_BUNDLE_ENABLED, true)

    /** The live dashboard's versions from the latest verified manifest (KidBundleUpdater); -1 = never seen. */
    fun liveBundleVersions() = com.dashieapp.Dashie.halite.kidboot.bundle.KidBundleSelector.Live(
        handoverVersion = prefs.getInt(KEY_LIVE_HANDOVER, -1),
        cacheSchema = prefs.getInt(KEY_LIVE_CACHE_SCHEMA, -1),
        minBundleVersion = prefs.getLong(KEY_LIVE_MIN_BUNDLE, 0L),
    )

    val liveVersionsSink = object : com.dashieapp.Dashie.halite.kidboot.bundle.KidBundleUpdater.LiveVersions {
        override fun record(version: Long, handoverVersion: Int, cacheSchema: Int, minBundleVersion: Long) {
            prefs.edit().putInt(KEY_LIVE_HANDOVER, handoverVersion).putInt(KEY_LIVE_CACHE_SCHEMA, cacheSchema)
                .putLong(KEY_LIVE_MIN_BUNDLE, minBundleVersion).putLong(KEY_LIVE_VERSION, version).apply()
        }
    }

    /** Every `DROP: KIDBOOT` counted, so a regression on a tablet nobody watches still shows in diagnostics. */
    val dropCount: Int get() = prefs.getInt(KEY_DROP_COUNT, 0)

    fun countDrop() {
        prefs.edit().putInt(KEY_DROP_COUNT, dropCount + 1).apply()
    }

    companion object {
        /** Does this BUILD allow the kid fast boot at all? Compile-time (app/build.gradle.kts); dev flavors only. */
        val ALLOWED: Boolean = com.dashieapp.Dashie.BuildConfig.KID_FAST_BOOT_ALLOWED

        /** Is this BUILD Dashie Kids? Then the device is a kid tablet by build (app/build.gradle.kts dashieKids*). */
        val KIDS_APP: Boolean = com.dashieapp.Dashie.BuildConfig.KIDS_APP

        const val PREFS_NAME = "dashie_kid_boot"

        const val KEY_LAYER_ENABLED = "layer_enabled"
        const val KEY_KID_TABLET_DEVICE = "kid_tablet_device"
        const val KEY_POSTPONE_SCOPE = "postpone_scope"
        const val KEY_POSTPONE_CAP_MS = "postpone_cap_ms"
        const val KEY_POSTPONE_RELEASE_ON = "postpone_release_on"
        const val RELEASE_ON_FIRST_PAINT = "first_paint"
        const val RELEASE_ON_CHORES = "chores"
        const val KEY_LAYER_PAINT_TIMEOUT_MS = "layer_paint_timeout_ms"
        const val KEY_HANDOVER_TIMEOUT_MS = "handover_timeout_ms"
        const val KEY_DROP_COUNT = "drop_count"
        const val KEY_BUNDLE_ENABLED = "bundle_enabled"
        const val KEY_LIVE_HANDOVER = "bundle_live_handover_version"
        const val KEY_LIVE_CACHE_SCHEMA = "bundle_live_cache_schema"
        const val KEY_LIVE_MIN_BUNDLE = "bundle_live_min_version"
        const val KEY_LIVE_VERSION = "bundle_live_version"

        const val SCOPE_OFF = "off"
        const val SCOPE_KID_ONLY = "kid_only"
        const val SCOPE_ALL = "all"
        private val SCOPES = setOf(SCOPE_OFF, SCOPE_KID_ONLY, SCOPE_ALL)

        const val DEFAULT_POSTPONE_CAP_MS = 1500L
        const val DEFAULT_LAYER_PAINT_TIMEOUT_MS = 5000L
        const val DEFAULT_HANDOVER_TIMEOUT_MS = 45_000L

        /** Does a paint report (`<what>` or `<what>:first`) release the block under [setting]? Pure. */
        fun releasesOnPaint(setting: String, report: String): Boolean = when (setting) {
            RELEASE_ON_FIRST_PAINT -> report.endsWith(":first")
            else -> report.substringBefore(':') == "chores"
        }

        /** Does this boot postpone the block? Pure. */
        fun shouldPostpone(scope: String, isKidTablet: Boolean): Boolean =
            scope == SCOPE_ALL || (scope == SCOPE_KID_ONLY && isKidTablet)
    }
}
