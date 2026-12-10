package com.dashieapp.Dashie.halite.settings.pages.calendar

import com.dashieapp.Dashie.halite.settings.settingsWebViewOrDrop

import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.settings.SettingsActivity

internal fun SettingsActivity.showCalendarTypeSelector(calendarId: String) {
    val currentType = calendarAssignmentTypes[calendarId] ?: "family"
    val fragment = com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment.create(
        schemaProvider = {
            com.dashieapp.Dashie.halite.settings.schemas.CalendarPageSchema.createTypeSelector(calendarId, currentType)
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            if (target.startsWith("ext:set_calendar_type:")) {
                val parts = target.removePrefix("ext:set_calendar_type:").split(":")
                val calId = parts.getOrElse(0) { "" }
                val newType = parts.getOrElse(1) { "family" }
                setCalendarAssignmentType(calId, newType)
                true
            } else false
        }
    )
    showFragment(fragment, "calendar_type_selector")
}

internal fun SettingsActivity.showCalendarColorPicker(calendarId: String) {
    // Source color is the calendar's color from the provider (before any override).
    val sourceColor = calendarAccounts.flatMap { it.calendars }.find { it.prefixedId == calendarId }?.backgroundColor
        ?: "#607D8B"
    val hasOverride = calendarColorOverrides.containsKey(calendarId)
    val currentColor = calendarColorOverrides[calendarId] ?: sourceColor

    val fragment = com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment.create(
        schemaProvider = {
            com.dashieapp.Dashie.halite.settings.schemas.CalendarPageSchema.createColorPickerScreen(
                calendarId = calendarId,
                currentColor = currentColor,
                sourceColor = sourceColor,
                hasOverride = hasOverride
            )
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            if (target.startsWith("ext:set_calendar_color:")) {
                val parts = target.removePrefix("ext:set_calendar_color:").split(":")
                val calId = parts.getOrElse(0) { "" }
                val color = parts.getOrElse(1) { "" }
                if (color == "default") {
                    calendarColorOverrides.remove(calId)
                    saveCalendarColorOverride(calId, "")
                } else {
                    calendarColorOverrides[calId] = color
                    saveCalendarColorOverride(calId, color)
                }
                // Pop back to detail screen which will re-render with new color
                supportFragmentManager.popBackStack()
                true
            } else false
        }
    )
    showFragment(fragment, "calendar_color_picker")
}

internal fun SettingsActivity.saveCalendarDisplayName(calendarId: String, displayName: String?) {
    val wv = settingsWebViewOrDrop(
        "CalendarItemEditing.saveCalendarDisplayName",
        "a calendar display-name write"
    ) ?: return
    val nameArg = if (displayName != null) "'$displayName'" else "null"
    wv.post {
        wv.evaluateJavascript("""
            (async () => {
                try {
                    const cs = window.calendarService;
                    if (cs) await cs.setCalendarDisplayName('$calendarId', $nameArg);
                } catch (e) { console.warn('Failed to save display name', e); }
            })()
        """.trimIndent(), null)
    }
}

internal fun SettingsActivity.saveCalendarColorOverride(calendarId: String, color: String) {
    val wv = settingsWebViewOrDrop(
        "CalendarItemEditing.saveCalendarColorOverride",
        "a calendar color-override write"
    ) ?: return
    wv.post {
        wv.evaluateJavascript("""
            (async () => {
                try {
                    const cs = window.calendarService;
                    if (cs) await cs.setCalendarColorOverride('$calendarId', '$color');
                } catch (e) { console.warn('Failed to save color override', e); }
            })()
        """.trimIndent(), null)
    }
}

internal fun SettingsActivity.setCalendarAssignmentType(calendarId: String, newType: String) {
    // 🔴 LYING-UI shape: this used to mutate local state and THEN silently return. Resolving
    // first means the on-screen state can never claim a write that was never dispatched.
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        android.util.Log.w("CalendarSettings", "DROP: setCalendarAssignmentType($calendarId, $newType) — no dashboard WebView; " +
            "nothing written and local state deliberately left unchanged")
        android.widget.Toast.makeText(this, "Couldn't reach the dashboard — no change saved",
            android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    calendarAssignmentTypes[calendarId] = newType
    wv.post {
        wv.evaluateJavascript("""
            (async () => {
                try {
                    const cs = window.calendarService;
                    await cs.setCalendarAssignmentType('$calendarId', '$newType');
                } catch (e) {
                    window.DashieNative.onCalendarError(e.message || 'Failed to set type');
                }
            })()
        """.trimIndent(), null)
    }
    // Pop back to detail screen and refresh
    if (supportFragmentManager.backStackEntryCount > 0) {
        supportFragmentManager.popBackStack()
    }
    runOnUiThread {
        supportFragmentManager.fragments.filterIsInstance<
            com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment>().forEach { frag -> frag.refresh() }
    }
}

internal fun SettingsActivity.toggleMemberCalendarAssignment(calendarId: String, memberId: String, assign: Boolean) {
    android.util.Log.i("CalAssign", "toggleMemberCalendar: calId=$calendarId, memberId=$memberId, assign=$assign")
    val memberBefore = familyMembers.find { it.id == memberId }
    android.util.Log.i("CalAssign", "  member before: ${memberBefore?.shortName}, calendars=${memberBefore?.assignedCalendars}")
    // Optimistically update local state so the checkmark toggles immediately
    familyMembers = familyMembers.map { member ->
        if (member.id == memberId) {
            val updatedCalendars = if (assign) {
                member.assignedCalendars + calendarId
            } else {
                member.assignedCalendars - calendarId
            }
            member.copy(assignedCalendars = updatedCalendars)
        } else member
    }
    val memberAfter = familyMembers.find { it.id == memberId }
    android.util.Log.i("CalAssign", "  member after: ${memberAfter?.shortName}, calendars=${memberAfter?.assignedCalendars}")
    // Post refresh to next frame so the click handler completes first — only refresh top fragment
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        val frags = supportFragmentManager.fragments.filterIsInstance<
            com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment>()
        android.util.Log.i("CalAssign", "  refreshing top fragment after toggle (${frags.size} total)")
        frags.lastOrNull()?.refresh()
    }

    // Persist via JS bridge in background using window.familyService (already initialized)
    val wv = SettingsActivity.webViewRef?.get()
    if (wv == null) {
        android.util.Log.e("CalAssign", "  WebView ref is NULL — cannot persist toggle!")
        return
    }
    val method = if (assign) "addCalendarToMember" else "removeCalendarFromMember"
    android.util.Log.i("CalAssign", "  JS bridge call: svc.$method('$memberId', '$calendarId'), webView=$wv")
    wv.post {
        wv.evaluateJavascript("""
            (async () => {
                try {
                    console.log('[CalAssign] JS: starting $method for $memberId on $calendarId');
                    const svc = window.familyService;
                    console.log('[CalAssign] JS: familyService exists:', !!svc);
                    if (!svc) throw new Error('Family service not initialized');
                    console.log('[CalAssign] JS: calling svc.$method...');
                    const result = await svc.$method('$memberId', '$calendarId');
                    console.log('[CalAssign] JS: $method completed, assigned_calendars:', JSON.stringify(result.assigned_calendars));
                } catch (e) {
                    console.error('[CalAssign] JS: $method FAILED:', e.message, e.stack);
                    window.DashieNative.onCalendarError(e.message || 'Failed to update assignment');
                }
            })()
        """.trimIndent(), null)
    }
}

internal fun SettingsActivity.showAddTagDialog(calendarId: String) {
    val input = android.widget.EditText(this)
    input.hint = "e.g. soccer, music, dance"
    input.setPadding(48, 32, 48, 32)
    input.filters = arrayOf(android.text.InputFilter.LengthFilter(30))

    val dialogView = layoutInflater.inflate(R.layout.dialog_confirm, null)
    dialogView.findViewById<android.widget.TextView>(R.id.dialogTitle).text = "Add Tag"
    val scrollView = dialogView.findViewById<android.widget.TextView>(R.id.dialogMessage)?.parent as? android.view.ViewGroup
    val messageView = dialogView.findViewById<android.widget.TextView>(R.id.dialogMessage)
    if (scrollView != null && messageView != null) {
        val idx = scrollView.indexOfChild(messageView)
        scrollView.removeView(messageView)
        scrollView.addView(input, idx)
    }
    val dialog = android.app.AlertDialog.Builder(this)
        .setView(dialogView).setCancelable(true).create()
    dialog.window?.apply {
        setBackgroundDrawableResource(android.R.color.transparent)
        addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        attributes = attributes?.apply { dimAmount = 0.5f }
    }
    dialogView.findViewById<android.widget.Button>(R.id.buttonNegative).apply {
        text = "Cancel"; setOnClickListener { dialog.dismiss() }
    }
    dialogView.findViewById<android.widget.Button>(R.id.buttonPositive).apply {
        text = "Add"; setOnClickListener {
            dialog.dismiss()
            val tag = input.text.toString().trim().lowercase()
            if (tag.isNotEmpty()) {
                addCalendarTag(calendarId, tag)
            }
        }
    }
    dialog.show()
    com.dashieapp.Dashie.halite.sidebar.dialogs.DialogHelper.applyImmersiveModeToDialog(dialog)
}

internal fun SettingsActivity.addCalendarTag(calendarId: String, tag: String) {
    // 🔴 LYING-UI shape: this used to mutate local state and THEN silently return. Resolving
    // first means the on-screen state can never claim a write that was never dispatched.
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        android.util.Log.w("CalendarSettings", "DROP: addCalendarTag($calendarId, $tag) — no dashboard WebView; " +
            "nothing written and local state deliberately left unchanged")
        android.widget.Toast.makeText(this, "Couldn't reach the dashboard — no change saved",
            android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    val current = calendarTags[calendarId]?.toMutableList() ?: mutableListOf()
    if (!current.contains(tag)) {
        current.add(tag)
        calendarTags[calendarId] = current
    }
    val tagsJson = org.json.JSONArray(current).toString().replace("'", "\\'")
    wv.post {
        wv.evaluateJavascript("""
            (async () => {
                try {
                    const cs = window.calendarService;
                    await cs.setCalendarTags('$calendarId', JSON.parse('$tagsJson'));
                } catch (e) {
                    window.DashieNative.onCalendarError(e.message || 'Failed to add tag');
                }
            })()
        """.trimIndent(), null)
    }
    // Register the new remove callback and refresh
    schemaContext.callbackRegistry.register("removeCalendarTag:$calendarId:$tag") {
        removeCalendarTag(calendarId, tag)
    }
    runOnUiThread {
        supportFragmentManager.fragments.filterIsInstance<
            com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment>().forEach { frag -> frag.refresh() }
    }
}

internal fun SettingsActivity.removeCalendarTag(calendarId: String, tag: String) {
    // Legitimate guard, NOT a swallow: this calendar has no tags, so there is nothing to remove.
    val current = calendarTags[calendarId]?.toMutableList() ?: return
    // 🔴 LYING-UI shape: this used to mutate local state and THEN silently return. Resolving
    // first means the on-screen state can never claim a write that was never dispatched.
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        android.util.Log.w("CalendarSettings", "DROP: removeCalendarTag($calendarId, $tag) — no dashboard WebView; " +
            "nothing written and local state deliberately left unchanged")
        android.widget.Toast.makeText(this, "Couldn't reach the dashboard — no change saved",
            android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    current.remove(tag)
    calendarTags[calendarId] = current
    val tagsJson = org.json.JSONArray(current).toString().replace("'", "\\'")
    wv.post {
        wv.evaluateJavascript("""
            (async () => {
                try {
                    const cs = window.calendarService;
                    await cs.setCalendarTags('$calendarId', JSON.parse('$tagsJson'));
                } catch (e) {
                    window.DashieNative.onCalendarError(e.message || 'Failed to remove tag');
                }
            })()
        """.trimIndent(), null)
    }
    runOnUiThread {
        supportFragmentManager.fragments.filterIsInstance<
            com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment>().forEach { frag -> frag.refresh() }
    }
}

/** "Allow adding events" (design 20260713 §2.7): store the explicit per-calendar
 *  override via the JS service (edge op set_calendar_editable + broadcast). The
 *  fragment refresh re-reads `editable` from the reloaded calendar list. */
internal fun SettingsActivity.setCalendarEditable(prefixedId: String, editable: Boolean) {
    val wv = settingsWebViewOrDrop(
        "CalendarItemEditing.setCalendarEditable",
        "a calendar editable TOGGLE write — THE Debbie defect's exact operation"
    ) ?: return
    wv.post {
        wv.evaluateJavascript("""
            (async () => {
                try {
                    const cs = window.calendarService;
                    if (!cs?.setCalendarEditable) throw new Error('Calendar service not initialized');
                    await cs.setCalendarEditable('$prefixedId', $editable);
                    window.DashieNative.onCalendarToggled();
                } catch (e) {
                    window.DashieNative.onCalendarError(e.message || 'Failed to set editable flag');
                }
            })()
        """.trimIndent(), null)
    }
}

/**
 * Toggle a calendar on/off in the dashboard's calendar service.
 *
 * @return **true when the JS call was actually dispatched.** The caller MUST NOT update its local
 *   switch state on false — that is the Debbie Elmer defect (Fire TV, 2026-08-29): this function
 *   opened with a bare `?: return`, the caller mutated and re-rendered unconditionally, and the
 *   user got a switch that flipped while nothing was sent, nothing was written, and nothing was
 *   said. Her `active_calendar_ids` sat frozen for 35 minutes while she kept toggling.
 *
 * ⚠️ True means DISPATCHED, not SUCCEEDED — the JS is async and reports back through
 * `onCalendarToggled` / `onCalendarError`. It is the weaker claim on purpose; the strong one
 * cannot be made here.
 */
internal fun SettingsActivity.toggleCalendar(prefixedId: String, enabled: Boolean): Boolean {
    // Sitting instrument (08-29): says, next to this exact action, whether a PRE-FIX build would
    // have dropped it. A working toggle on a FIXED build is ambiguous without this line.
    com.dashieapp.Dashie.halite.settings.SettingsWebViewCanary
        .checkAndLog("toggleCalendar($prefixedId)", System.currentTimeMillis())
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        // Loud, per standing rule 2 — this exact drop was silent for as long as it existed, and
        // silence is why it reached a user instead of a log.
        android.util.Log.w("CalendarSettings", "DROP: toggleCalendar($prefixedId, $enabled) — " +
            "no dashboard WebView to run it on; nothing was sent and nothing was written")
        return false
    }
    // Parse accountType from prefixedId (format: "accountType-calendarId")
    val parts = prefixedId.split("-", limit = 2)
    val accountType = parts.getOrElse(0) { "primary" }
    val calendarId = parts.getOrElse(1) { prefixedId }
    val method = if (enabled) "enableCalendar" else "disableCalendar"

    wv.post {
        wv.evaluateJavascript("""
            (async () => {
                try {
                    const cs = window.calendarService;
                    if (!cs) throw new Error('Calendar service not initialized');
                    await cs.$method('$accountType', '$calendarId');
                    window.DashieNative.onCalendarToggled();
                } catch (e) {
                    window.DashieNative.onCalendarError(e.message || 'Failed to toggle calendar');
                }
            })()
        """.trimIndent(), null)
    }
    return true
}

/**
 * "Arrive early" for this calendar's games, or its practices when [practice] (John, 2026-09-19; split 2026-11-18). `minutes` = null CLEARS the override, so the
 * card falls back to the one shared 30-minute default rather than this screen storing its own copy of 30 —
 * if the default ever moves, a household that pressed "Default" moves with it and one that chose 30 does not.
 * That distinction is why the option list has both.
 */
internal fun SettingsActivity.setCalendarArriveEarly(prefixedId: String, minutes: Int?, practice: Boolean = false) {
    val wv = settingsWebViewOrDrop(
        "CalendarItemEditing.setCalendarArriveEarly",
        "a calendar arrive-early write"
    ) ?: return
    val arg = minutes?.toString() ?: "null"
    // A practice value goes only to JS that stores it separately (John 11-18); older JS would save it as the GAME value,
    // so that write is REFUSED loudly rather than sent. The practice row is not drawn there anyway (CalendarArriveEarlyRows).
    val kindArg = if (practice) ", { kind: 'practice' }" else ""
    val guard = if (practice) "if (cs.supportsArriveEarlyKinds !== true) throw new Error('DROP: practice arrive-early needs a newer Dashie web build');" else ""
    wv.post {
        wv.evaluateJavascript("""
            (async () => {
                try {
                    const cs = window.calendarService;
                    if (!cs?.setCalendarArriveEarly) throw new Error('Calendar service not initialized');
                    $guard
                    await cs.setCalendarArriveEarly('$prefixedId', $arg$kindArg);
                    window.DashieNative.onCalendarToggled();
                } catch (e) {
                    window.DashieNative.onCalendarError(e.message || 'Failed to set arrive early');
                }
            })()
        """.trimIndent(), null)
    }
}
