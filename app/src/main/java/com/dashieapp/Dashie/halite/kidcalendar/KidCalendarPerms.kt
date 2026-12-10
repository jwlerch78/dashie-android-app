package com.dashieapp.Dashie.halite.kidcalendar

import org.json.JSONObject

/**
 * One kid's calendar picks, as `get_kid_permissions` returns them. N9 (KS 2026-10-12) made them show / hide; KIDCAL3
 * (KS 2026-11-18, structure dashieapp_staging .reference/threads/KS-STRUCTURE-KIDCAL3.md, O approved) adds 'tagged'.
 * John 11-17: "each calendar should either be on or off or only events that the kid is tagged on" and "just shown /
 * hidden for the kid's own calendar".
 *
 * - [visibility]: the EXPLICIT entries the server holds (prefixed calendar id -> show | tagged | hide). Anything else
 *   the server sends (the retired mine / everyone / hidden) is dropped on read, so a save never writes it back.
 * - An ABSENT calendar resolves by assignment, the same rule as the tablet's reader (js/shared/kid-tablet/
 *   kid-calendar-scope.js applyKidHide): assigned to the kid -> show, any other -> tagged. [modeOf] is that rule.
 * - [page]: a Calendar tile on this kid's tablet. [tagged]: the RETIRED cal_tagged ("Also in Mine"), carried unchanged
 *   so a save neither flips nor drops it. Nothing reads it (KS-STRUCTURE-KIDCAL3.md, the writer list).
 * - [defaulted]: the server has no row (nobody configured anything). A successful read, not a failure.
 *
 * [MODES] is contracts row 206 and must equal the JS list (KidCalendarPermsTest reads kid-calendar-modes.js). It stays
 * show / hide: NO WRITER EVER SENDS 'tagged'. On a non-own calendar it is the default, so [withMode] deletes the entry;
 * an own calendar has no such choice. So the server needs no change. [modeOf] is gated against the JS rule by
 * kid-calendar-mode.cases.json (KidCalendarPermsTest reads it too).
 */
data class KidCalendarPerms(
    val visibility: Map<String, String> = emptyMap(),
    val page: Boolean = true,
    val tagged: Boolean = true,
    val defaulted: Boolean = true,
) {
    /** The calendars set to Hide (for the log line and the phone's reader, which still lists only hides). */
    val hidden: Set<String> get() = visibility.filterValues { it == HIDE }.keys

    /**
     * What this kid sees of [prefixedId]. A kid's own ([assigned]) calendar is show or hide only, and so is one whose
     * events cannot carry a kid tag ([taggable] false: a read-only feed such as a pro sports team; D-683, contracts
     * rows 206 + 284). The same rule as JS calendarModeFor (js/shared/kid-tablet/kid-calendar-mode.js), gated by the
     * shared case table. [taggable] absent => true, so a caller with no eligibility answer keeps today's behaviour.
     */
    fun modeOf(prefixedId: String, assigned: Boolean, taggable: Boolean = true): String = when {
        visibility[prefixedId] == HIDE -> HIDE
        assigned || visibility[prefixedId] == SHOW || !taggable -> SHOW
        else -> TAGGED
    }

    /**
     * With one calendar set to [mode]. The entry is dropped when [mode] is what an absent entry already means, so the row
     * never freezes today's calendar list in (a calendar added later starts at its default, the handler's own rule).
     */
    fun withMode(prefixedId: String, mode: String, assigned: Boolean, taggable: Boolean = true): KidCalendarPerms {
        // An own or untaggable calendar has no "Only <kid>'s" (the reader reads it as show), so a forged one is stored
        // as show.
        // 🔴 [defaultFor] stays keyed on [assigned] ONLY (O, 11-23). If it answered SHOW for an untaggable feed, an
        // explicit "Shown" would equal the default and be DROPPED - and when the feed later became taggable (re-shared
        // as writable), the absent entry would read TAGGED: the parent's choice silently flipped to "Only <kid>'s".
        // Kept on [assigned], an explicit show on a non-own calendar is always STORED.
        val m = if ((assigned || !taggable) && mode == TAGGED) SHOW else mode
        val next = if (m == defaultFor(assigned)) visibility - prefixedId else visibility + (prefixedId to m)
        return copy(visibility = next)
    }

    /** The `cal_visibility` map to send: the explicit entries only, sorted (a stable body). */
    fun visibilityJson(): JSONObject = JSONObject().apply { visibility.toSortedMap().forEach { (k, v) -> put(k, v) } }

    companion object {
        const val SHOW = "show"
        const val TAGGED = "tagged"
        const val HIDE = "hide"
        /** Contracts row 206: equals the JS CAL_VISIBILITY_MODES - the values a save may SEND (see the class doc). */
        val MODES = listOf(SHOW, HIDE)
        /** Every value this reader understands, whatever the server accepts today. */
        internal val READ_MODES = setOf(SHOW, TAGGED, HIDE)

        fun defaultFor(assigned: Boolean): String = if (assigned) SHOW else TAGGED

        /** Parse a `get_kid_permissions` / `set_kid_permissions` reply. Null when it carries no permissions object. */
        fun fromReply(reply: JSONObject): KidCalendarPerms? {
            val p = reply.optJSONObject("permissions") ?: return null
            val map = p.optJSONObject("cal_visibility")
            val visibility = mutableMapOf<String, String>()
            map?.keys()?.forEach { k -> map.optString(k).takeIf { it in READ_MODES }?.let { visibility[k] = it } }
            return KidCalendarPerms(
                visibility = visibility,
                page = p.optBoolean("cal_page", true),
                tagged = p.optBoolean("cal_tagged", true),
                defaulted = reply.optBoolean("defaulted", false),
            )
        }
    }
}
