package com.dashieapp.Dashie.halite.settings.permissions

import android.Manifest
import android.app.Activity
import android.util.Log
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.showStyledConfirmDialog

/**
 * The in-app explanation shown IMMEDIATELY BEFORE every location permission prompt (Play's prominent-disclosure rule;
 * the Bluetooth-for-HA foreground-service declaration, `.reference/build-plans/20261018_PLAY_FGS_DECLARATION_DRAFT.md`
 * §4.3). Structure: KS 10-19, O approved.
 *
 * - **Before EVERY location prompt, not once ever.** Google ties the disclosure to the REQUEST, not the install, and a
 *   prompt only fires while the permission is missing, so for anyone who allows it this is one-time anyway. A once-ever
 *   flag (O's first proposal, corrected) left the hole it was meant to close: decline once, reopen the page, get a bare
 *   system prompt. [thenAsk] therefore has no memory of its own.
 * - **A dialog, never a page footer:** the Bluetooth page is "two cards, no sublabels or footers" (John, 10-06,
 *   BluetoothHaPageSchema), and a footer is not "immediately before" the prompt anyway.
 * - **Fails CLOSED:** no surface to show it on ⇒ no prompt (`DROP: BLELOC no disclosure surface - not asking`).
 *
 * 🔴 The words are what goes to Google, so they are built from what the code DOES (android `3f6c9266d`,
 * HaBleScannerService.kt:33-36): Android delivers Bluetooth scan results only to apps holding location access, and
 * withholds them off-screen without it; the location itself is never read or sent. The HA text must never say the
 * permission is for restarts/reboots - for the foreground service that is the one path where location is DROPPED.
 * The after-restart text ([Purpose.HA_AFTER_RESTART], sideload/staging only) legitimately says "restarts", because
 * that ask IS "Allow it to work after a restart". LocationDisclosureTest pins both.
 */
object LocationDisclosure {
    private const val TAG = "LocationDisclosure"

    enum class Purpose(val title: String, val body: String) {
        HA_SENSORS(
            "Bluetooth sensors need location access",
            "Android only shares Bluetooth sensor broadcasts with apps that have location access. Dashie uses it only " +
                "to hear your Bluetooth sensors for Home Assistant, including while the screen is off. Dashie never " +
                "reads, records or shares your location.\n\nNext, Android will ask you to allow Nearby devices and Location."
        ),
        HA_AFTER_RESTART(
            "Keep hearing your sensors after a restart",
            "Android only lets Dashie hear Bluetooth sensors after the tablet restarts, before anyone opens Dashie, if " +
                "location is allowed all the time. Dashie uses it only to hear your Bluetooth sensors for Home " +
                "Assistant. Dashie never reads, records or shares your location.\n\nNext, Android will show its " +
                "location settings for Dashie, where you can choose \"Allow all the time\"."
        ),
        SMART_HOME(
            "Finding Bluetooth devices needs location access",
            "Android only shares nearby Bluetooth devices with apps that have location access. Dashie uses it only " +
                "to find the Bluetooth devices in your home for this list. Dashie never reads, records or shares your " +
                "location.\n\nNext, Android will ask you to allow Nearby devices and Location."
        ),
    }

    private val LOCATION = setOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.ACCESS_BACKGROUND_LOCATION,
    )

    /** Does this request include a location permission (and so need the disclosure first)? */
    fun needed(permissions: Array<String>): Boolean = permissions.any { it in LOCATION }

    /**
     * The gate. A request with a location permission shows [disclose] first and calls [ask] only on Continue; "Not
     * now" (or back) calls [declined] and never prompts. Anything else asks straight away. No state is kept here.
     */
    fun thenAsk(
        permissions: Array<String>,
        purpose: Purpose,
        disclose: (Purpose, (Boolean) -> Unit) -> Unit,
        ask: () -> Unit,
        declined: () -> Unit = {},
    ) {
        if (!needed(permissions)) return ask()
        disclose(purpose) { ok ->
            Log.i(TAG, "BLELOC: disclosure shown purpose=$purpose -> ${if (ok) "continue" else "declined"}")
            if (ok) ask() else declined()
        }
    }

    /** The real surface: the settings' styled confirm dialog. Not a SettingsActivity ⇒ no disclosure, no prompt. */
    fun dialog(activity: Activity): (Purpose, (Boolean) -> Unit) -> Unit = { purpose, done ->
        val settings = activity as? SettingsActivity
        if (settings == null) {
            Log.w(TAG, "DROP: BLELOC no disclosure surface - not asking (purpose=$purpose, ${activity.javaClass.simpleName})")
            done(false)
        } else {
            settings.showStyledConfirmDialog(
                title = purpose.title, message = purpose.body, confirmLabel = "Continue", cancelLabel = "Not now",
                onCancel = { done(false) }, onConfirm = { done(true) },
            )
        }
    }
}
