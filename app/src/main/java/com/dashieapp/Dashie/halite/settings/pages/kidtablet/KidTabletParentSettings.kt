package com.dashieapp.Dashie.halite.settings.pages.kidtablet

import android.widget.Toast
import com.dashieapp.Dashie.BuildConfig
import com.dashieapp.Dashie.edition.brandName
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.diagnostics.BackgroundLaunchExemption
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.lock.HouseholdPinStore
import com.dashieapp.Dashie.halite.lock.KidLockController
import com.dashieapp.Dashie.halite.lock.KidLockSheet
import com.dashieapp.Dashie.halite.lock.KidLockSummary
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.pages.DeviceModeState
import com.dashieapp.Dashie.halite.settings.pages.display.createLayoutModeFragment
import com.dashieapp.Dashie.halite.settings.pages.loadDeviceModeFromJs
import com.dashieapp.Dashie.halite.settings.pages.wireDeviceModeBridgeCallback
import com.dashieapp.Dashie.halite.settings.permissions.PermissionsCatalog
import com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate
import com.dashieapp.Dashie.halite.settings.schemas.KidTabletParentSchema
import com.dashieapp.Dashie.halite.settings.schemas.KidsTabletSettingsSchema
import com.dashieapp.Dashie.halite.settings.schemas.KidTabletParentSchema.Action
import com.dashieapp.Dashie.halite.settings.schemas.KidTabletParentSchema.Destination
import java.time.ZonedDateTime

/**
 * The kid tablet's Parents page: what feeds it and where each tap goes (KidTabletParentSchema says what is on it and
 * why every tap reuses an existing surface; [KidTabletParentFragment] draws it). Reached only through
 * `openKidTabletParent()`, which has already asked the household PIN.
 *
 * WHERE EACH TAP RETURNS TO - the page sits behind that PIN, so a way back that skips it would make the PIN decorative:
 *  - Change                 → a page pushed INSIDE this activity: Back lands on the Parents page, still behind the PIN.
 *  - Keep kids in Dashie    → a sheet over this page: closing it lands on the Parents page.
 *  - Household PIN · Change → the PIN pad as dialogs over this page (HouseholdPinChange): closing lands here.
 *  - Fix                    → Android's "Display over other apps" list: Back returns to this activity, on the Parents
 *                             page, which re-draws on resume.
 *  - All settings           → this page closes and the Control Center opens (RESULT_REOPEN_CC, as "Device settings"
 *                             did). Closing the Control Center lands on the KID screen. Coming back here means the
 *                             Parents tile and the PIN again. Its own pages pass SettingsActivity's LockGate as usual.
 *  - Settings (Dashie Kids) → its page pushed INSIDE this activity (KidsTabletSettings.kt): Back lands on the Parents
 *                             page, still behind the PIN. Since John 10-26 it holds Software update and Delete account,
 *                             which call [onKidParentAction] below exactly as their Parents tiles did, so each one's way
 *                             back is the line for it here, whichever page it was tapped on.
 *  - Software update        → this activity closes (the Parents page AND Settings over it) to the dashboard, and the
 *                             update modal (or a check now) runs there; closing it lands on the kid screen.
 *  - Delete account         → this activity closes the same way, then openExternal asks the parent PIN over the
 *                             DASHBOARD activity and opens the browser; Back from the browser lands on the kid screen,
 *                             never on Settings or Parents (getting back in means the Parents tile and the PIN).
 *  - Reload                 → closes to the dashboard, which reloads.  Exit → leaves the app (exitOnce while locked).
 *  - Back, Done             → finishWithReopenCC, which returns RESULT_CLOSE_NO_CC for this dashboard launch
 *                             (SettingsReturnTarget): the KID screen, never the Control Center.
 *
 * Reload, Exit and Update act on the DASHBOARD, which this activity does not own: they go through what MainActivity
 * hands Settings at launch ([SettingsActivity.jsBridgeRef], [SettingsActivity.updateControllerProvider]). Missing =
 * a loud DROP in PersistentLog and the page stays open, never a silent no-op.
 *
 * Markers (PersistentLog): `KIDPARENT: opened`, `KIDPARENT: shown …`, `KIDPARENT: <action> tapped -> <destination>`,
 * `DROP: KIDPARENT …`.
 */
private const val TAG = "KidTabletParent"

internal fun SettingsActivity.createKidTabletParentFragment(): KidTabletParentFragment {
    PersistentLog.info(TAG, "KIDPARENT: opened")
    // Who uses this tablet: the web owns the value; ask it, re-draw when it answers (Display does the same).
    DeviceModeState.reset()
    wireDeviceModeBridgeCallback { refreshKidTabletParent() }
    loadDeviceModeFromJs()
    return KidTabletParentFragment()
}

/** Everything the page model reads, from the surfaces that own each value. */
internal fun SettingsActivity.kidParentInputs(): KidTabletParentSchema.Inputs {
    val view = DeviceModeState.current
    val who = if (view.eligible) {
        KidTabletParentSchema.whoLabel(view.isKidTablet, view.selection, view.kids.map { it.id to it.name }) ?: "Family dashboard"
    } else null
    val prefs = HalitePreferences(this)
    val update = SettingsActivity.updateControllerProvider?.invoke()
    return KidTabletParentSchema.Inputs(
        who = who,
        kidName = who?.takeIf { view.isKidTablet && view.selection != "all" && it != "One kid" },
        deviceName = prefs.connection.deviceFriendlyName.ifBlank { prefs.connection.deviceName },
        appName = brandName(),
        versionName = BuildConfig.VERSION_NAME,
        lock = kidLock(prefs),
        canDrawOverlays = BackgroundLaunchExemption.canDrawOverlays(this),
        update = when {
            update == null -> KidTabletParentSchema.Update.NONE
            update.isUpdateInstalling() -> KidTabletParentSchema.Update.INSTALLING
            update.isUpdateDownloading() -> KidTabletParentSchema.Update.DOWNLOADING
            update.lastDownloadFailed() -> KidTabletParentSchema.Update.FAILED
            update.isUpdateAvailable() -> KidTabletParentSchema.Update.READY
            else -> KidTabletParentSchema.Update.NONE
        },
        updateVersion = update?.availableVersionName,
        hasHouseholdPin = HouseholdPinStore(this).hasPin,
        kidsApp = KidsSurfaceGate.tabletSettingsInsteadOfControlCenter(),
    )
}

/** The kid lock as the page shows it; null when the lock has nothing to say here. A no-access verdict is passed on, and
 *  the schema drops the tile for it (KidTabletParentSchema.lockOffered). */
private fun kidLock(prefs: HalitePreferences): KidTabletParentSchema.Lock? {
    if (!KidLockController.isBound()) return null
    val v = KidLockController.verdict() ?: return null
    if (v.reason == "not-kid-tablet") return null
    val chip = KidLockSummary.chip(v, ZonedDateTime.now(), prefs.display.use24HourClock)
    return KidTabletParentSchema.Lock(v.reason, KidLockController.isLocked(), KidLockController.summary(), chip)
}

internal fun SettingsActivity.onKidParentAction(action: Action) {
    val destination = KidTabletParentSchema.destinationOf(action, KidsSurfaceGate.tabletSettingsInsteadOfControlCenter())
    PersistentLog.info(TAG, "KIDPARENT: ${action.name.lowercase()} tapped -> ${destination.name.lowercase()}")
    // Exhaustive on Destination: a new one fails to compile here rather than falling through to nothing.
    when (destination) {
        Destination.LAYOUT_PAGE -> showFragment(createLayoutModeFragment { refreshKidTabletParent() }, "layout_mode")
        Destination.KID_LOCK_SHEET -> KidLockSheet.show(this, HalitePreferences(this)) { refreshKidTabletParent() }
        Destination.PIN_CHANGE -> HouseholdPinChange.start(this, HalitePreferences(this), onDone = { refreshKidTabletParent() })
        Destination.OVERLAY_FIX -> PermissionsCatalog.fix(this, "overlay")
        Destination.TABLET_SETTINGS -> showFragment(createKidsTabletSettingsFragment(), KidsTabletSettingsSchema.PAGE_ID)
        Destination.KID_CALENDARS -> showKidsCalendarPicker()
        Destination.CONTROL_CENTER -> {
            setResult(SettingsActivity.RESULT_REOPEN_CC)
            finish()
        }
        Destination.UPDATE -> {
            val update = SettingsActivity.updateControllerProvider?.invoke()
                ?: return dropUnreached("update", "no update controller (updateControllerProvider null)")
            val pending = kidParentInputs().update != KidTabletParentSchema.Update.NONE
            setResult(SettingsActivity.RESULT_CLOSE_NO_CC)
            finish()
            // The Control Center card's own action; with nothing pending, a check now (its banner shows if one is found).
            if (pending) update.showUpdateModal() else {
                update.checkForUpdate()
                Toast.makeText(this, "Checking for an update…", Toast.LENGTH_SHORT).show()
            }
        }
        Destination.RELOAD_DASHBOARD -> {
            val bridge = SettingsActivity.jsBridgeRef ?: return dropUnreached("reload", "no dashboard bridge (jsBridgeRef null)")
            setResult(SettingsActivity.RESULT_CLOSE_NO_CC)
            finish()
            bridge.reloadDashboard()
        }
        Destination.TASKS_REWARDS_PHONE_QR -> {
            val bridge = SettingsActivity.jsBridgeRef ?: return dropUnreached("tasks-rewards", "no dashboard bridge (jsBridgeRef null)")
            setResult(SettingsActivity.RESULT_CLOSE_NO_CC)
            finish()
            // The Kids page shows its existing phone QR sheet (no QR is drawn in Kotlin; D-356).
            bridge.showKidParentPhoneQr("tasks-rewards")
        }
        Destination.DELETE_ACCOUNT_WEB -> {
            val bridge = SettingsActivity.jsBridgeRef ?: return dropUnreached("delete-account", "no dashboard bridge (jsBridgeRef null)")
            // Close Settings first: openExternal's PIN pad shows over the dashboard activity, not over this page.
            setResult(SettingsActivity.RESULT_CLOSE_NO_CC)
            finish()
            // C (John 11-20: "we don't need a second PIN"): a session entered with a verified PIN spends a one-shot
            // pass instead of asking again; otherwise the ask is as before (KidsParentsLinkPass).
            val pass = com.dashieapp.Dashie.halite.lock.KidsParentsLinkPass.issue(com.dashieapp.Dashie.halite.lock.KidsParentsCloseOnLeave.verified)
            bridge.openExternal(pass ?: "parents-delete-account",
                com.dashieapp.Dashie.halite.kidboot.KidsOutboundPolicy.deleteAccountUrl(com.dashieapp.Dashie.BuildConfig.DASHIE_URL))
        }
        Destination.PRIVACY_WEB -> openLegal("privacy")
        Destination.TERMS_WEB -> openLegal("terms")
        Destination.EXIT_APP -> {
            val bridge = SettingsActivity.jsBridgeRef ?: return dropUnreached("exit", "no dashboard bridge (jsBridgeRef null)")
            // The PIN was asked on the way in, so this is "Exit Dashie once": drop a kid lock long enough to leave.
            KidLockController.exitOnce()
            bridge.exitApp()
        }
    }
}

/**
 * D-492: a legal page. As Delete account, close Settings first so openExternal's PIN pad (when it asks) shows over the
 * dashboard activity; then the Kids page opens config.js LEGAL_URLS[doc] through openExternal. Kotlin sends only the name
 * (contract row "KIDS OUTBOUND ACCOUNT + LEGAL LINKS") and, when this Parents session was entered with a verified PIN, a
 * one-shot pass the page passes back as the request id, so there is no second ask (C, John 11-20; KidsParentsLinkPass).
 */
private fun SettingsActivity.openLegal(doc: String) {
    val bridge = SettingsActivity.jsBridgeRef ?: return dropUnreached("legal-$doc", "no dashboard bridge (jsBridgeRef null)")
    val pass = com.dashieapp.Dashie.halite.lock.KidsParentsLinkPass.issue(com.dashieapp.Dashie.halite.lock.KidsParentsCloseOnLeave.verified)
    setResult(SettingsActivity.RESULT_CLOSE_NO_CC)
    finish()
    bridge.showKidParentLegal(doc, pass)
}

private fun SettingsActivity.dropUnreached(what: String, why: String) {
    PersistentLog.warn(TAG, "DROP: KIDPARENT $what - $why; the page stays open, nothing done")
    Toast.makeText(this, "Couldn't reach the dashboard. Close Settings and try again.", Toast.LENGTH_LONG).show()
}

private fun SettingsActivity.refreshKidTabletParent() = runOnUiThread {
    supportFragmentManager.fragments.filterIsInstance<KidTabletParentFragment>().filter { it.isAdded }.forEach { it.render() }
}
