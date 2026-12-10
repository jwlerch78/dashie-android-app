package com.dashieapp.Dashie.halite.settings.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Data model for a calendar account with its calendars, parsed from JS bridge JSON.
 *
 * Loaded via calendarService.getCalendars() + tokenStore.getProviderAccounts()
 * through the WebView bridge.
 */
data class CalendarAccount(
    val accountType: String,     // primary, account2, etc.
    val provider: String,        // google, microsoft
    val email: String,
    val calendars: List<CalendarInfo>,
    // True when the JS edge function has marked this account's refresh
    // token as terminally revoked (invalid_grant). Drives the inline
    // "Sign-in Required" section in CalendarPageSchema.
    val authInvalid: Boolean = false
) {
    companion object {
        fun fromJsonArray(json: String): List<CalendarAccount> {
            return try {
                val arr = JSONArray(json)
                (0 until arr.length()).map { fromJson(arr.getJSONObject(it)) }
            } catch (e: Exception) {
                emptyList()
            }
        }

        fun fromJson(json: JSONObject): CalendarAccount {
            val calendars = mutableListOf<CalendarInfo>()
            val calArr = json.optJSONArray("calendars")
            if (calArr != null) {
                for (i in 0 until calArr.length()) {
                    calendars.add(CalendarInfo.fromJson(calArr.getJSONObject(i)))
                }
            }
            return CalendarAccount(
                accountType = json.optString("accountType", "primary"),
                provider = json.optString("provider", "google"),
                email = json.optString("email", ""),
                calendars = calendars,
                authInvalid = json.optBoolean("authInvalid", false)
            )
        }
    }
}

/**
 * Data model for a single calendar within an account.
 */
data class CalendarInfo(
    val prefixedId: String,      // accountType-calendarId
    val rawId: String,
    val summary: String,         // display name
    val backgroundColor: String, // hex color
    val isActive: Boolean,
    /** "Allow adding events" — user override else provider access-role default
     *  (computed JS-side via calendarService.isCalendarEditable; design 20260713 §2.7). */
    val editable: Boolean = true,
    /** Provider reports read-only (Google reader/freeBusyReader) — render the
     *  editable row disabled; a write would fail at the provider anyway. */
    val providerReadOnly: Boolean = false,
    /** Minutes to arrive early at this calendar's events; NULL = the shared 30-minute default.
     *  Feeds the drive time on the sports event cards (John, 2026-09-19). */
    val arriveEarly: Int? = null,
    /** Minutes to arrive early at this calendar's PRACTICES; NULL = the 15-minute practice default (John, 2026-11-18). */
    val arriveEarlyPractice: Int? = null,
    /** The loaded JS can store a practice value separately (`calendarService.supportsArriveEarlyKinds`). False on an
     *  older web build, where the practice row is not drawn: its setter would store the value as the GAME one. */
    val arriveEarlyKinds: Boolean = false,
    /** A youth sports feed, as `classifyCalendar` JS-side decides — never re-derived here. */
    val isYouthSports: Boolean = false
) {
    companion object {
        fun fromJson(json: JSONObject): CalendarInfo {
            return CalendarInfo(
                prefixedId = json.optString("prefixedId", ""),
                rawId = json.optString("rawId", json.optString("id", "")),
                summary = json.optString("summary", json.optString("name", "Unnamed")),
                backgroundColor = json.optString("backgroundColor", json.optString("color", "#4285F4")),
                isActive = json.optBoolean("isActive", true),
                editable = json.optBoolean("editable", true),
                providerReadOnly = json.optBoolean("providerReadOnly", false),
                // -1 is the wire's "no override": JSON has no null for a primitive here, and 0 is a real
                // answer ("be there at kickoff") that must not be swallowed.
                arriveEarly = json.optInt("arriveEarly", -1).takeIf { it >= 0 },
                arriveEarlyPractice = json.optInt("arriveEarlyPractice", -1).takeIf { it >= 0 },
                arriveEarlyKinds = json.optBoolean("arriveEarlyKinds", false),
                isYouthSports = json.optBoolean("isYouthSports", false)
            )
        }
    }
}
