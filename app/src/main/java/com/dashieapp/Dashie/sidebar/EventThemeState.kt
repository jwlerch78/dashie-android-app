package com.dashieapp.Dashie.sidebar

import android.util.Log
import org.json.JSONObject

/**
 * What the Event Theme chooser shows (opened from the header's game-day banner; the hamburger row that also
 * read this was removed in a75e5043), parsed off the theme payload the webapp ALREADY pushes: `theme-applier.js syncAndroidSidebarThemeColors` → `DashieNative.setSidebarThemeColors`
 * → [NativeSidebarController.setThemeColors]. Thread A s196; structure approved by O on
 * `staging 1e3a8b4c6`, drawn in the Sports Settings mock-up `76e84b79`.
 *
 * ── 🔴 NATIVE NEVER DECIDES WHOSE GAME DAY IT IS ──
 * The web resolver owns that (`game-day-theme.js`). This class only READS the answer the payload
 * carries. Re-deriving the applied team here would be a second source of truth for a question the
 * web already answers, and the two would disagree the first time a roster changed mid-day.
 *
 * ── THE PAYLOAD (contract row 14; gated by `lint:theme-payload`) ──
 * `gameDay: { teamKey, label, color, choices: [{ teamKey, label, color, kickoffLabel, alternateColor }] }` or `null`.
 *  - `alternateColor` (Y `fddfccfaa`): the team's second colour for the chip's left stripe; null or absent ⇒ no stripe.
 *  - `null`   ⇒ no followed team plays in the next 7 days (A4, staging `bd4e5c8b3`) ⇒ no chooser.
 *  - absent   ⇒ a web bundle older than this control ⇒ no chooser, which is the pre-feature behaviour.
 *  - `teamKey: null` WITH rows ⇒ "No theme today" was chosen and teams still play ⇒ the chooser still
 *    opens, "No theme today" checked, so the household can switch back (John, 2026-09-13: "switch back and
 *    forth between eligible themes for the day"). ⚠️ Builds before that change (1d0ddb83..) read this as
 *    hidden plus one `DROP:` line — traced in A s196; no throw, no "null" label.
 *  - `choices` absent (an intermediate bundle) ⇒ the current team alone.
 */
data class EventThemeState(
    /** The PAINTED team, or null when the household turned today off and teams still play. */
    val current: Choice?,
    val choices: List<Choice>,
) {
    data class Choice(
        val teamKey: String,
        val label: String,
        /** `#rrggbb`, or null — the chip then takes the popout's accent. */
        val color: String?,
        /** Pre-formatted by the web ("3:30 PM"); native does no time parsing. */
        val kickoffLabel: String?,
        /** The team's second colour `#rrggbb` (Y `fddfccfaa`), or null: the chip then has no stripe. */
        val alternateColor: String? = null,
    )

    /** Off today, with at least one team the household can switch back to. */
    val isOff: Boolean get() = current == null

    /** Two or more teams offered. */
    val isChooser: Boolean get() = choices.size > 1

    companion object {
        private const val TAG = "EventThemeState"
        const val PAYLOAD_KEY = "gameDay"

        /**
         * Shown only if the web sent a team with no display name — a label must never be blank. Not "Today's
         * team": since A4 a chooser row can be a game later in the week. "Your team" is A's recommendation,
         * approved by O -33, pending John.
         */
        const val FALLBACK_LABEL = "Your team"

        /**
         * @return the state, or null when there is nothing to show. Every null that is NOT the ordinary
         *   "no followed team plays in the next 7 days" is a named `DROP:`, because a missing escape hatch
         *   is the failure this control exists to prevent.
         */
        fun fromThemePayload(json: JSONObject): EventThemeState? {
            if (!json.has(PAYLOAD_KEY) || json.isNull(PAYLOAD_KEY)) return null
            val gd = json.optJSONObject(PAYLOAD_KEY)
            if (gd == null) {
                Log.w(TAG, "DROP: EVENTTHEME payload '$PAYLOAD_KEY' is not an object - row hidden")
                return null
            }
            val choices = mutableListOf<Choice>()
            gd.optJSONArray("choices")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i)?.let(::parseChoice)
                    if (c == null) Log.w(TAG, "DROP: EVENTTHEME choice[$i] unreadable - skipped")
                    else if (choices.none { it.teamKey == c.teamKey }) choices += c
                }
            }
            val current = parseChoice(gd)
            if (current == null) {
                // No painted team WITH rows is "off today", a legitimate state — not a DROP (O, s196:
                // an old build's DROP line would otherwise fire on every ordinary off day).
                if (choices.isEmpty()) {
                    Log.w(TAG, "DROP: EVENTTHEME payload has a game day with no teamKey and no choices - row hidden")
                    return null
                }
                return EventThemeState(null, choices)
            }
            // The PAINTED team is always offered. A list that left it out would offer every team
            // except the one on screen — and an older bundle sends no list at all.
            if (choices.none { it.teamKey == current.teamKey }) choices.add(0, current)
            return EventThemeState(current, choices)
        }

        /**
         * ⚠️ `isNull` before `optString`, every time: Android's org.json returns the STRING "null"
         * for a JSON null, which would put a team called "null" on the dashboard.
         */
        private fun parseChoice(o: JSONObject): Choice? {
            fun str(name: String): String? =
                if (!o.has(name) || o.isNull(name)) null else o.optString(name).takeIf { it.isNotBlank() }
            val key = str("teamKey") ?: return null
            return Choice(
                teamKey = key,
                label = str("label") ?: FALLBACK_LABEL,
                color = str("color"),
                alternateColor = str("alternateColor"),
                kickoffLabel = str("kickoffLabel"),
            )
        }
    }
}
