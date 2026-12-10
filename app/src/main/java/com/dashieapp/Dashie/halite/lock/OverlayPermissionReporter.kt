package com.dashieapp.Dashie.halite.lock

import android.content.Context
import com.dashieapp.Dashie.halite.diagnostics.BackgroundLaunchExemption
import com.dashieapp.Dashie.halite.diagnostics.DiagnosticBuffer
import org.json.JSONObject

/**
 * Whether this tablet may "Display over other apps", reported to the account so the parent's phone can say so
 * on the kid lock card (KS, 2026-10-11, A4 Part 2; O approved). Lands in
 * `user_devices.device_metadata.reported.overlayPermission = {granted, at}` via the same `report_device_state`
 * op and the same page entry point as [LockEngagedReporter] (staging: database-operations/handlers/
 * device-state-report.ts validates `{granted: boolean}`; contract 195).
 *
 * 🔴 UNCONDITIONAL: checked on EVERY resume (the first resume is the boot), whatever the lock mode. It is never
 * gated on [KidLockOverlayNeed.needsOverlay] - that predicate decides the tablet's own warning, and a report
 * that only happened when needed would leave the phone unable to tell "allowed" from "never reported".
 * Coming back from the system overlay page is a resume, so a grant or revoke reaches the phone at once.
 *
 * Re-reports only on a CHANGE; the page re-sends [latest] after the device has registered
 * (`DashieNative.getOverlayPermission`), which covers a check made before the page loaded.
 */
object OverlayPermissionReporter {
    private const val TAG = "OverlayPermissionReporter"

    /** The report key and its one field. Read by device-state-report.test.ts 'contract 195' - keep them literal. */
    const val KEY = "overlayPermission"
    const val FIELD = "granted"

    /** Delivers the JSON to the webapp, which calls the op. Set by the wiring; null = not yet. */
    @Volatile var sink: ((String) -> Unit)? = null
    @Volatile private var lastJson: String? = null

    /** The payload for the op: `{overlayPermission: {granted}}`. */
    fun payload(granted: Boolean): String = JSONObject().put(KEY, JSONObject().put(FIELD, granted)).toString()

    /** Read the permission now and report it if it changed. */
    fun check(context: Context, why: String) = report(BackgroundLaunchExemption.canDrawOverlays(context), why)

    /** Report [granted]. A repeat of the last report is not re-sent. */
    fun report(granted: Boolean, why: String) {
        val json = payload(granted)
        if (json == lastJson) return
        lastJson = json
        DiagnosticBuffer.info(TAG, "OVERLAYREPORT: $json ($why)")
        sink?.invoke(json) ?: DiagnosticBuffer.warn(TAG, "DROP: OVERLAYREPORT no sink yet; held for getOverlayPermission ($why)")
    }

    /** The latest report, for the webapp to (re)send once it has registered. "" = not checked yet. */
    fun latest(): String = lastJson ?: ""

    /** Tests only. */
    internal fun resetForTest() { sink = null; lastJson = null }
}
