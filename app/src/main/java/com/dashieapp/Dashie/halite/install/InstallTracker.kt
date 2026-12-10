package com.dashieapp.Dashie.halite.install

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.dashieapp.Dashie.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Registers the device install on first app launch.
 * Fires once, stores the install_token for future check-ins.
 *
 * Call [registerIfNeeded] from MainActivity.onCreate().
 */
class InstallTracker(private val context: Context) {
    companion object {
        private const val TAG = "InstallTracker"
        private const val PREFS_NAME = "dashie_install"
        private const val KEY_REGISTERED = "install_registered"
        internal const val KEY_INSTALL_TOKEN = "install_token"
        /** Dashie Kids STORE build only: this install's random id ([installIds]). In dashie_install, which is KEEP on
         *  sign-out (SignOutScopeManifest) and goes with the app on uninstall - so it never outlives the install. */
        internal const val KEY_KIDS_INSTALL_ID = "kids_install_id"

        /**
         * Returns the installer package name (e.g. "com.android.vending" for
         * Play, "com.amazon.venezia" for Amazon, system installer for sideload
         * via UI, null for ADB or unknown). Shared by registration + check-in.
         */
        fun detectInstallSource(context: Context): String? {
            return try {
                val pm = context.packageManager
                val pkg = context.packageName
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    pm.getInstallSourceInfo(pkg).installingPackageName
                } else {
                    @Suppress("DEPRECATION")
                    pm.getInstallerPackageName(pkg)
                }
            } catch (e: PackageManager.NameNotFoundException) {
                null
            } catch (e: Exception) {
                null
            }
        }

        /**
         * 🔴 D-377 (John 10-20, via O: "We can remove the network fingerprinting"): the Dashie Kids STORE build sends no
         * network id. Play's Families policy bars transmitting a child's SSID/BSSID, and [NetworkFingerprint] is a hash of
         * exactly those (plus the gateway). Every other flavor is unchanged. The ONE caller of [NetworkFingerprint.generate].
         */
        /** What register-install is sent to identify this install. */
        internal data class InstallIds(val androidId: String?, val stableDeviceId: String?)

        /**
         * 🔴 D-377 (John 10-20, via O, verbatim: "Yes - ok to remove those ids as long as we can still see the downloads"):
         * the Dashie Kids STORE build sends no device identifier at install. In place of ANDROID_ID it sends a random id
         * minted once per INSTALL, and no stable (Widevine) id. register-install requires android_id (index.ts:52) and
         * keys its row on it, so the install row - and install_source, the Play/Amazon/sideload split - survives, and
         * the downloads still count. The id names an install, not a device, so it does NOT survive a reinstall: that is
         * the point (a cross-reinstall identifier is what COPPA and Play Families bar), and its cost is that a Kids store
         * REINSTALL counts as a second download. Every other flavor is unchanged.
         * Not changed here: device registration after sign-in (device-settings-service.js) still sends both ids; device
         * commands depend on stable_device_id (D-297), and John's ruling was about the install ids.
         */
        internal fun installIds(
            kidsStore: Boolean = BuildConfig.KIDS_STORE_BUILD,
            androidId: () -> String?,
            anchorId: () -> String?,
            perInstallId: () -> String,
        ): InstallIds = if (kidsStore) InstallIds(perInstallId(), null) else InstallIds(androidId(), anchorId())

        /**
         * 🔴 D-382 (O + IR 10-20): the fields of [d] that carry a key a server writer can LINK to an account. Every writer
         * of device_installs.account_id / user_devices.install_id matches on the real ANDROID_ID, the stable (Widevine) id,
         * or the network fingerprint (check-subscription :178-231, handleRegisterDevice :300-316, handleClaimDevices
         * :1305-1316). The Kids store row must carry none, and that must be ENFORCED, not a coincidence of today's key
         * matching: [registerIfNeeded] refuses to send a store payload this returns anything for.
         */
        internal fun linkableKeys(d: InstallData, realAndroidId: String?): List<String> = buildList {
            if (realAndroidId != null && d.androidId == realAndroidId) add("android_id")
            if (d.stableDeviceId != null) add("stable_device_id")
            if (d.networkId != null) add("network_id")
        }

        internal fun networkId(
            context: Context,
            kidsStore: Boolean = BuildConfig.KIDS_STORE_BUILD,
            generate: (Context) -> String? = NetworkFingerprint::generate,
        ): String? = if (kidsStore) null else generate(context)
    }

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /** This install's random id, minted once and kept in dashie_install (Kids store build only, [installIds]). */
    internal fun kidsInstallId(): String = prefs.getString(KEY_KIDS_INSTALL_ID, null)
        ?: java.util.UUID.randomUUID().toString().also { prefs.edit().putString(KEY_KIDS_INSTALL_ID, it).apply() }

    /** The install token, available after successful registration. */
    val installToken: String?
        get() = prefs.getString(KEY_INSTALL_TOKEN, null)

    /**
     * Register this device if not already registered.
     * Safe to call on every app launch — returns immediately if already registered.
     */
    fun registerIfNeeded() {
        if (prefs.getBoolean(KEY_REGISTERED, false)) return

        Log.i(TAG, "📱 First launch detected — registering install")

        val data = buildInstallData() ?: return
        if (BuildConfig.KIDS_STORE_BUILD) {
            val linkable = linkableKeys(data, readAndroidId())
            if (linkable.isNotEmpty()) {
                Log.w(TAG, "DROP: INSTALL not registered - the Kids store payload carries linkable key(s) $linkable (D-382)")
                return
            }
        }

        // Intentionally unscoped: one-shot install registration that should complete
        // regardless of UI lifecycle; holds no UI references.
        CoroutineScope(Dispatchers.IO).launch {
            val result = InstallRegistrationClient.register(data)
            if (result.success && result.installToken != null) {
                prefs.edit()
                    .putBoolean(KEY_REGISTERED, true)
                    .putString(KEY_INSTALL_TOKEN, result.installToken)
                    .apply()
                Log.i(TAG, "✅ Install registered, token stored")
            } else {
                Log.w(TAG, "⚠️ Registration failed — will retry on next launch")
            }
        }
    }

    private fun readAndroidId(): String? = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)

    /** The register-install payload, or null without an android_id. Every id passes through [installIds]/[networkId]. */
    internal fun buildInstallData(
        kidsStore: Boolean = BuildConfig.KIDS_STORE_BUILD,
        readAnchorId: () -> String? = { com.dashieapp.Dashie.util.DeviceIdentity.anchorId(context) },
        readNetworkId: ((Context) -> String?)? = null,
    ): InstallData? {
        val ids = installIds(kidsStore, androidId = ::readAndroidId, anchorId = readAnchorId, perInstallId = ::kidsInstallId)
        val androidId = ids.androidId ?: return null

        // Hardware-tied identifier (Widevine) — survives reinstall + package change. Sent
        // alongside android_id so register-install can recognize the same physical device.
        //
        // 🔴 D-202: this was `StableDeviceId.read(context).takeIf { it != androidId }`, and the
        // two halves cancelled out. `read()` peeks, so on a cold cache it returned raw ANDROID_ID
        // — which then EQUALLED `androidId`, so the takeIf nulled it. The field was always null on
        // exactly the devices it exists to rescue, and register-install's stable_device_id
        // fallback (index.ts:73-81) could therefore never fire. Complete plumbing, wrong accessor.
        //
        // anchorId() mints, and returns null only when the derived id is SYNTHETIC (per-model, so
        // unsafe to adopt on) — which is a real "no anchor", unlike the old accidental one.
        val stableDeviceId = ids.stableDeviceId

        val networkId = if (readNetworkId == null) networkId(context, kidsStore) else networkId(context, kidsStore, readNetworkId)

        return InstallData(
            androidId = androidId,
            stableDeviceId = stableDeviceId,
            deviceModel = Build.MODEL,
            deviceBrand = Build.MANUFACTURER,
            deviceProduct = Build.PRODUCT,
            screenWidthDp = context.resources.configuration.screenWidthDp,
            screenHeightDp = context.resources.configuration.screenHeightDp,
            androidVersion = Build.VERSION.SDK_INT,
            appVersion = BuildConfig.VERSION_NAME,
            buildFlavor = BuildConfig.FLAVOR,
            networkId = networkId,
            countryCode = java.util.Locale.getDefault().country,
            timezone = java.util.TimeZone.getDefault().id,
            installSource = detectInstallSource(context)
        )
    }
}
