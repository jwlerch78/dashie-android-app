package com.dashieapp.Dashie.halite.settings.pages.display

import android.util.Log
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.preferences.SettingsUploadAck
import com.dashieapp.Dashie.halite.settings.DeviceModeView
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.pages.DeviceModeState
import com.dashieapp.Dashie.halite.settings.pages.applyDeviceModeViaJs
import com.dashieapp.Dashie.halite.settings.pages.setDeviceModeViaJs
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection

/**
 * Display → Layout (a Settings PAGE since 2026-09-28; the file name predates that), with kid mode as the 4th option (John, 2026-09-27: "let's make kid mode a 4th
 * option alongside widgets, single panel, and kiosk in the display section").
 * Kid-tablet build plan `.reference/build-plans/20260927_KID_TABLET_DASHBOARD_SHELL.md` §3, §5, §7a.
 *
 * 🔴 **The 4th option is a PRESENTATION over two stored facts, not a new value.** `display.kidsMode`
 * (web-owned, ONE writer: `setDeviceMode()` in JS, reached through the bridge) says *is this a kid
 * tablet*; `display.layoutMode` (Kotlin pref) says *which layout*. Nothing here stores "kid" as a
 * layout (plan §3 decision S2; U spec §1: no stored deviceMode enum).
 *
 * **Write order, for any choice that changes kid-ness:**
 *  ① `setDeviceMode` through the JS bridge, and READ BACK. ② runs only if ① read back as written.
 *  ② the layout pref (`single_panel` for a kid tablet), marked pending-upload.
 *  ③ wait for the webapp to confirm the `display` upload (`SettingsUploadAck`), or its timeout, and
 *     only THEN apply (a reload). A reload that outruns the upload lets the boot apply replay the
 *     OLD cloud layout over the new pref (the D-017 class). On a timeout the change still applies
 *     (never strand a kid on an exit that does nothing); the pending flag stays set, and
 *     `JsBridgeSystemDelegate.setLayoutMode` refuses cloud replays until the late ack clears it (1.4b).
 *
 * A choice that does NOT change kid-ness goes through the pre-existing path unchanged: write the
 * pref and fire `notifyLayoutModeChanged` (including kiosk's own upload-before-switch).
 *
 * 🔴 This page writes the layout pref DIRECTLY and never calls the JS `setLayoutMode` bridge, so
 * the kid-tablet cloud-replay guard (1.4) can never refuse the way OUT of kid mode.
 *
 * ⚠️ Kid tablet is NOT offered from kiosk. The kiosk shell has no `window.dashieDeviceMode`, so JS
 * never answers the eligibility read and the option is absent. A kiosk device goes to a dashboard
 * layout first. That is correct: ① would have no writer to reach.
 */
private const val TAG = "LayoutModeDialog"
private const val UPLOAD_ACK_TIMEOUT_MS = 2_500L

internal data class LayoutChoice(val label: String, val layoutMode: String, val kidSelection: String?) {
    val isKid: Boolean get() = kidSelection != null
    /** The row's text. Kid rows sit under a "Kid tablet" header, so they drop the prefix `label` keeps for logs. */
    val rowLabel: String get() = if (isKid) label.removePrefix("Kid tablet · ") else label
}

private const val NAV_SET_LAYOUT = "action:set_layout:"

/** The choices, rebuilt on every render so a late JS answer (the kid list) appears on refresh. */
private fun SettingsActivity.layoutChoices(view: DeviceModeView): List<LayoutChoice> {
    val kidsOnly = com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate.layoutKidRowsOnly()
    val choices = buildLayoutChoices(view, HalitePreferences(this).connection.haEnabled,
        com.dashieapp.Dashie.BuildConfig.FLAVOR == "dev", kidsOnly)
    if (kidsOnly && choices.isEmpty()) {
        Log.w(TAG, "DROP: KIDSAPP Layout has no kid rows (eligible=${view.eligible}) - the kid boot's window.dashieDeviceMode " +
            "did not answer (rows 99/228); the page is empty")
    }
    return choices
}

/**
 * Pure. Dashie Kids ([kidsOnly]) lists only the kid rows; the family app lists its layouts, then the kid rows when JS
 * says this device is [DeviceModeView.eligible].
 */
internal fun buildLayoutChoices(view: DeviceModeView, haEnabled: Boolean, devFlavor: Boolean, kidsOnly: Boolean): List<LayoutChoice> =
    buildList {
        if (!kidsOnly) {
            // Labels are the pre-existing picker's (DisplayPageSchema's old layoutModeSubScreen; row 172).
            add(LayoutChoice("Calendar, Photos, & Widgets", "widgets", null))
            add(LayoutChoice("Single Panel", "single_panel", null))
            if (haEnabled) add(LayoutChoice("Kiosk mode (HA-only)", "kiosk", null))
            if (devFlavor) add(LayoutChoice("Canvas (Dev)", "canvas", null))
        }
        // Kid tablet: tablets only, as JS decides (canBeKidTablet + tier; in Dashie Kids, the build). Absent until JS answers.
        if (view.eligible) {
            add(LayoutChoice("Kid tablet · all kids", "single_panel", DeviceModeView.SELECTION_ALL))
            view.kids.forEach { kid ->
                add(LayoutChoice("Kid tablet · ${kid.name.ifBlank { "this child" }}", "single_panel", kid.id))
            }
        }
    }

/** Pure. A kid tablet checks the kid row whose selection matches; otherwise the family layout that is current. */
internal fun isLayoutChoiceChecked(c: LayoutChoice, view: DeviceModeView, currentLayout: String): Boolean =
    if (view.isKidTablet) c.isKid && c.kidSelection == view.selection else !c.isKid && c.layoutMode == currentLayout

private fun SettingsActivity.layoutPageSchema(): SettingsPageSchema {
    val view = DeviceModeState.current
    val choices = layoutChoices(view)
    val current = HalitePreferences(this).display.layoutMode
    fun row(i: Int, c: LayoutChoice) = SchemaItem.Navigation(
        id = "layout_choice_$i",
        label = c.rowLabel,
        navigateTo = "$NAV_SET_LAYOUT$i",
        checked = isLayoutChoiceChecked(c, view, current)
    )
    val indexed = choices.withIndex()
    return SettingsPageSchema(
        id = "layout_mode",
        title = "Layout",
        sections = listOfNotNull(
            // Dashie Kids has no family rows: no empty section above the kid header.
            indexed.filter { !it.value.isKid }.takeIf { it.isNotEmpty() }?.let { fam ->
                SettingsSection(items = fam.map { row(it.index, it.value) })
            },
            indexed.filter { it.value.isKid }.takeIf { it.isNotEmpty() }?.let { kids ->
                SettingsSection(header = "Kid tablet", items = kids.map { row(it.index, it.value) })
            }
        )
    )
}

/**
 * Display → Layout as a Settings page of checked rows, the same shape as every other picker (John,
 * 2026-09-28: the stock radio-button dialog "isn't consistent with how those settings menus operate").
 * A schema Picker would write `display.layoutMode` itself, which a kid choice must not (the ①②③ order
 * below), so this follows WakeModeSettings: Navigation rows with `checked`, taps handled here.
 */
internal fun SettingsActivity.createLayoutModeFragment(onChanged: () -> Unit): SchemaSettingsFragment =
    SchemaSettingsFragment.create(
        schemaProvider = { layoutPageSchema() },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            if (!target.startsWith(NAV_SET_LAYOUT)) return@create false
            val view = DeviceModeState.current
            val choice = target.removePrefix(NAV_SET_LAYOUT).toIntOrNull()?.let { layoutChoices(view).getOrNull(it) }
            if (choice == null) {
                // The list changed between render and tap (a late kid list). Re-render rather than guess.
                Log.w(TAG, "DROP: KIDTABLET layout tap '$target' matches no current choice — re-rendered, nothing written")
                refreshLayoutPage()
                return@create true
            }
            val deviceBit = SettingsActivity.kidTabletDeviceProvider?.invoke() == true
            applyLayoutChoice(choice, wasKidTablet = isKidTabletNow(view.isKidTablet, deviceBit)) {
                refreshLayoutPage()
                onChanged()
            }
            true
        }
    )

private fun SettingsActivity.refreshLayoutPage() {
    supportFragmentManager.fragments.filterIsInstance<SchemaSettingsFragment>().forEach { it.refresh() }
}

/**
 * Is this device a kid tablet right now, for the purpose of LEAVING kid mode? By EITHER source. 🔴 Not JS's answer alone (John, Fire, 2026-09-28: "switching back
 * to widget mode did not remove the kid tablet set up"): opening Display resets the JS state and JS replies
 * only after a family fetch, so a quick Layout → Widgets read "not a kid tablet" and took the plain path,
 * which writes only the layout and leaves kidsMode set. The native device bit is known synchronously on a
 * kid-tablet dashboard.
 */
internal fun isKidTabletNow(jsSaysKid: Boolean, deviceBitSaysKid: Boolean): Boolean = jsSaysKid || deviceBitSaysKid

private fun SettingsActivity.applyLayoutChoice(choice: LayoutChoice, wasKidTablet: Boolean, onChanged: () -> Unit) {
    val kidnessChanges = choice.isKid || wasKidTablet
    if (!kidnessChanges) {
        // Unchanged pre-existing path: the picker used to do exactly this via its settingKey + onChanged.
        HalitePreferences(this).display.layoutMode = choice.layoutMode
        schemaContext.callbackRegistry.invoke("notifyLayoutModeChanged")
        onChanged()
        return
    }

    val mode = if (choice.isKid) DeviceModeView.MODE_KID_TABLET else DeviceModeView.MODE_FAMILY_DASHBOARD
    Log.i(TAG, "KIDTABLET: layout choice '${choice.label}' — ① setDeviceMode($mode)")
    // ① through the single writer, then continue only on a matching read-back.
    setDeviceModeViaJs(mode, choice.kidSelection) { readBack ->
        runOnUiThread {
            if (readBack.mode != mode) {
                Log.w(TAG, "DROP: KIDTABLET device mode did not read back as $mode (got ${readBack.mode}) — layout NOT written")
                onChanged()
                return@runOnUiThread
            }
            writeLayoutThenApply(choice.layoutMode, onChanged)
        }
    }
}

/** ② + ③: write the layout pref, then apply only after the upload ack (or its timeout). */
private fun SettingsActivity.writeLayoutThenApply(layoutMode: String, onChanged: () -> Unit) {
    val display = HalitePreferences(this).display
    val leavingToKiosk = layoutMode == "kiosk"
    display.layoutMode = layoutMode
    if (leavingToKiosk) {
        // Kiosk owns its own upload-before-switch and navigates to the kiosk shell (a reload).
        schemaContext.callbackRegistry.invoke("notifyLayoutModeChanged")
        onChanged()
        return
    }
    display.layoutModePendingUpload = true
    Log.i(TAG, "KIDTABLET: ② layoutMode=$layoutMode written, pending upload — ③ awaiting display ack")
    SettingsUploadAck.await("display", UPLOAD_ACK_TIMEOUT_MS) { acked ->
        // A timeout still applies (the flag stays set; 1.4b's reader protects it until the late ack).
        if (acked) display.layoutModePendingUpload = false
        Log.i(TAG, "KIDTABLET: ③ display upload ${if (acked) "confirmed" else "UNCONFIRMED (timeout)"} — applying")
        applyDeviceModeViaJs()
        onChanged()
    }
}
