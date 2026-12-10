package com.dashieapp.Dashie.webview.delegates

import android.util.Log
import android.webkit.JavascriptInterface
import com.dashieapp.Dashie.halite.settings.data.CalendarAccount
import com.dashieapp.Dashie.halite.settings.data.FamilyMember

/**
 * JS bridge delegate for settings data callbacks.
 *
 * Provides @JavascriptInterface methods that JS calls to deliver
 * async data (family members, calendar accounts) to native settings pages.
 *
 * Data flow:
 * 1. Kotlin calls evaluateJavascript() to trigger a JS service method
 * 2. JS service fetches from Supabase, then calls DashieNative.onXxxLoaded(json)
 * 3. This delegate parses the JSON and invokes a callback on the main thread
 *
 * Note: @JavascriptInterface methods run on the WebView background thread,
 * so all UI updates must be posted to the main thread via the callbacks.
 */
class JsBridgeSettingsDataDelegate {

    companion object {
        private const val TAG = "JsBridgeData"
    }

    // ── Persistent count callbacks (for Control Center — not overwritten by SettingsActivity) ──

    /** Fires with member count whenever family data is loaded */
    var onFamilyCountUpdated: ((Int) -> Unit)? = null

    /**
     * Fires with the full member LIST whenever family data is loaded, for consumers that are
     * not the Settings page.
     *
     * 🔴 Why this exists rather than a second subscriber chained onto [onFamilyMembersLoaded]:
     * that property is OWNED by the Family settings page, which re-ASSIGNS it
     * (`FamilySettings.wireFamilyBridgeCallbacks`) every time the page opens. A chain installed
     * by anyone else is silently discarded the first time a user visits Settings → Family, and
     * nothing logs. The music profile manager was chained that way and had exactly that defect.
     *
     * ⚠️ Chaining is not the fix and must not be reintroduced here. Two consumers of one slot
     * cannot both be idempotent: whoever chains must either append (double-invoking on every
     * re-wire, forever — the `addStateListener` trap) or assign (clobbering the other). A
     * dedicated persistent slot is idempotent by construction, which is why
     * [onFamilyCountUpdated] above already works this way for the Control Center.
     *
     * Like every other slot here it lives on the BRIDGE, so it must be re-assigned on a WebView
     * recreation — see `MediaComponentInit.loadFamilyMembersForMusicProfile`, reached from
     * `HaliteComponentWiring.wireAll()`.
     */
    var onFamilyMembersUpdated: ((List<FamilyMember>) -> Unit)? = null

    /** Fires with (accountCount, activeCount, totalCount) whenever calendar data is loaded */
    var onCalendarCountsUpdated: ((Int, Int, Int) -> Unit)? = null

    // ── Family data callbacks ───────────────────────────────────────

    /** Called when family members list is loaded from Supabase */
    var onFamilyMembersLoaded: ((List<FamilyMember>) -> Unit)? = null

    /** Called when a family member is created or updated */
    var onFamilyMemberSaved: ((FamilyMember) -> Unit)? = null

    /** Called when a family member is deleted */
    var onFamilyMemberDeleted: ((String) -> Unit)? = null

    /** Called when a family data operation fails */
    var onFamilyError: ((String) -> Unit)? = null

    /** Called when the family name is loaded from the JS settings store */
    var onFamilyNameLoaded: ((String) -> Unit)? = null

    /** Raw payload from `window.dashieDeviceMode.read()` — the kid-tablet device mode for
     *  the native Account row. JS owns the value; Kotlin only renders it. Contract row 99. */
    var onDeviceModeLoaded: ((String) -> Unit)? = null

    /** The Parents page's "Household PIN · Change" answer (HouseholdPinChange; contracts row "HOUSEHOLD PIN CHANGE FROM
     *  THE TABLET"). Set for one save, cleared when it answers. */
    var onHouseholdPinChanged: ((Boolean, String) -> Unit)? = null

    // ── @JavascriptInterface methods ────────────────────────────────

    /**
     * The device-mode payload. Passed through as a STRING rather than parsed here: the parse
     * and its fail-safe directions live in DeviceModeView, where they are unit-testable
     * without a bridge.
     */
    @JavascriptInterface
    fun onDeviceModeLoaded(json: String) {
        Log.d(TAG, "onDeviceModeLoaded: ${json.take(200)}")
        onDeviceModeLoaded?.invoke(json)
    }

    @JavascriptInterface
    fun onHouseholdPinChanged(ok: Boolean, reason: String) {
        val cb = onHouseholdPinChanged
        if (cb == null) {
            com.dashieapp.Dashie.halite.diagnostics.PersistentLog.warn(TAG, "DROP: KIDPIN change answer ok=$ok arrived with nobody waiting (timed out or the page closed)")
            return
        }
        cb(ok, reason)
    }

    /** D-683, contracts row 284: one kid's calendar eligibility (KidCalendarEligibility owns the parse and the pending map). */
    @JavascriptInterface
    fun onKidCalendarEligibility(requestId: String, json: String) =
        com.dashieapp.Dashie.halite.kidcalendar.KidCalendarEligibilityRequests.deliver(requestId, json)

    @JavascriptInterface
    fun onFamilyMembersLoaded(json: String) {
        Log.d(TAG, "onFamilyMembersLoaded: ${json.take(200)}")
        try {
            val members = FamilyMember.fromJsonArray(json)
            // Settings-owned slot: clobbered on every Family page open, by design.
            onFamilyMembersLoaded?.invoke(members)
            // Persistent slots: survive that clobber because nobody else assigns them.
            onFamilyMembersUpdated?.invoke(members)
            onFamilyCountUpdated?.invoke(members.size)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse family members", e)
            onFamilyError?.invoke("Failed to load family members")
        }
    }

    @JavascriptInterface
    fun onFamilyMemberSaved(json: String) {
        Log.d(TAG, "onFamilyMemberSaved: ${json.take(200)}")
        try {
            val member = FamilyMember.fromJson(org.json.JSONObject(json))
            onFamilyMemberSaved?.invoke(member)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse saved family member", e)
            onFamilyError?.invoke("Failed to save family member")
        }
    }

    @JavascriptInterface
    fun onFamilyMemberDeleted(memberId: String) {
        Log.d(TAG, "onFamilyMemberDeleted: $memberId")
        onFamilyMemberDeleted?.invoke(memberId)
    }

    @JavascriptInterface
    fun onFamilyError(message: String) {
        Log.w(TAG, "Family error from JS: $message")
        onFamilyError?.invoke(message)
    }

    @JavascriptInterface
    fun onFamilyNameLoaded(name: String) {
        Log.d(TAG, "onFamilyNameLoaded: $name")
        onFamilyNameLoaded?.invoke(name)
    }

    // ── Chores participants callback ───────────────────────────────

    /** One-shot callback for loading family members for chores participant picker */
    var onChoresParticipantsLoaded: ((List<FamilyMember>) -> Unit)? = null

    @JavascriptInterface
    fun onChoresParticipantsLoaded(json: String) {
        Log.d(TAG, "onChoresParticipantsLoaded: ${json.take(200)}")
        try {
            val members = FamilyMember.fromJsonArray(json)
            onChoresParticipantsLoaded?.invoke(members)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse chores participants", e)
        }
    }

    // ── Calendar data callbacks ─────────────────────────────────────

    /** Called when calendar accounts + calendars are loaded */
    var onCalendarDataLoaded: ((List<CalendarAccount>) -> Unit)? = null

    /**
     * Called with phase-1 metadata only (account list + auth_invalid flag,
     * empty calendars). Lets the schema render the "Sign-in Required"
     * section immediately while phase 2 fetches calendar lists in the
     * background. Phase 2 finishes by calling [onCalendarDataLoaded] with
     * the full result.
     */
    var onCalendarMetadataLoaded: ((List<CalendarAccount>) -> Unit)? = null

    /** Called when a calendar is toggled on/off */
    var onCalendarToggled: (() -> Unit)? = null

    /** Called when calendar assignment/tag data is loaded */
    var onCalendarAssignmentDataLoaded: ((String) -> Unit)? = null

    /** Called when a calendar data operation fails */
    var onCalendarError: ((String) -> Unit)? = null

    @JavascriptInterface
    fun onCalendarDataLoaded(json: String) {
        Log.d(TAG, "onCalendarDataLoaded: ${json.take(200)}")
        try {
            val accounts = CalendarAccount.fromJsonArray(json)
            onCalendarDataLoaded?.invoke(accounts)
            val totalCount = accounts.sumOf { it.calendars.size }
            val activeCount = accounts.sumOf { a -> a.calendars.count { it.isActive } }
            onCalendarCountsUpdated?.invoke(accounts.size, activeCount, totalCount)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse calendar data", e)
            onCalendarError?.invoke("Failed to load calendars")
        }
    }

    @JavascriptInterface
    fun onCalendarMetadataLoaded(json: String) {
        Log.d(TAG, "onCalendarMetadataLoaded: ${json.take(200)}")
        try {
            val accounts = CalendarAccount.fromJsonArray(json)
            onCalendarMetadataLoaded?.invoke(accounts)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse calendar metadata", e)
        }
    }

    @JavascriptInterface
    fun onCalendarAssignmentDataLoaded(json: String) {
        Log.d(TAG, "onCalendarAssignmentDataLoaded: len=${json.length}")
        // Log just the members' assigned_calendars for debugging persistence
        try {
            val obj = org.json.JSONObject(json)
            val members = obj.optJSONArray("members")
            if (members != null) {
                for (i in 0 until members.length()) {
                    val m = members.getJSONObject(i)
                    Log.i(TAG, "  member: ${m.optString("full_name")} assigned_calendars=${m.opt("assigned_calendars")}")
                }
            }
        } catch (_: Exception) { }
        onCalendarAssignmentDataLoaded?.invoke(json)
    }

    @JavascriptInterface
    fun onCalendarToggled() {
        Log.d(TAG, "onCalendarToggled")
        onCalendarToggled?.invoke()
    }

    @JavascriptInterface
    fun onCalendarError(message: String) {
        Log.w(TAG, "Calendar error from JS: $message")
        onCalendarError?.invoke(message)
    }

    var onCalendarImportSuccess: ((String) -> Unit)? = null

    @JavascriptInterface
    fun onCalendarImportSuccess(message: String) {
        Log.i(TAG, "Calendar import success: $message")
        onCalendarImportSuccess?.invoke(message)
    }

    // ── Personality data callbacks ──────────────────────────────────

    /** Called when personality templates list is loaded from JS */
    var onPersonalitiesLoaded: ((String) -> Unit)? = null

    /** Called when personality data loading fails */
    var onPersonalitiesError: ((String) -> Unit)? = null

    @JavascriptInterface
    fun onPersonalitiesLoaded(json: String) {
        Log.d(TAG, "onPersonalitiesLoaded: ${json.take(200)}")
        onPersonalitiesLoaded?.invoke(json)
    }

    @JavascriptInterface
    fun onPersonalitiesError(message: String) {
        Log.w(TAG, "Personalities error from JS: $message")
        onPersonalitiesError?.invoke(message)
    }
}
