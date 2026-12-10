package com.dashieapp.Dashie.halite.preferences

import android.content.Context
import android.content.SharedPreferences

/**
 * Sports feature preferences.
 *
 * ⚠️ THIS IS A DISPLAY MIRROR, NOT AN OWNER. Everything here is pushed DOWN from JS and is
 * never the source of truth. `sports.targetCalendarId` is an ACCOUNT-level household choice
 * living in `user_settings`; the native picker writes it by asking JS through the WebView —
 * the same way the native calendar page writes a tag (`CalendarItemEditing.kt` `addCalendarTag`)
 * — and the value comes back down through `DashieNative.setSportsTargetCalendar`.
 *
 * That ownership split is why `sports` is in `NON_DEVICE_CATEGORIES` in
 * `check-settings-wiring-harness2.mjs` and has no `PREF_KEY_TO_CATEGORY` row: Kotlin writes
 * here only to render, so there is nothing for the sync notifier to carry back up, and a row
 * would create a write-back loop with no writer behind it. If a future change makes Kotlin the
 * writer, that classification has to be revisited in the same change.
 */
class SportsPreferences(context: Context) {

    companion object {
        private const val PREFS_NAME = "dashie_sports_prefs"

        /**
         * The calendar pro/NCAA games are written to, as a PREFIXED id
         * (`account2-abc@group.v.calendar.google.com`) — the same identifier
         * `writableCalendars()` returns and `parsePrefixedId` understands.
         */
        private const val KEY_TARGET_CALENDAR_ID = "target_calendar_id"

        /** Human-readable name of the above, so the settings row and the Control Center card
         *  can say "Chargers → Family Calendar" without a round trip to JS on every render. */
        private const val KEY_TARGET_CALENDAR_NAME = "target_calendar_name"

        /**
         * The household's followed pro/NCAA teams, as the RAW JSON array JS pushed down —
         * `[{league, teamKey}]`.
         *
         * Stored as a string, not parsed here, for two reasons: the per-key native push carries a
         * string by contract (`setter.call(DashieNative, pushValue)`), and parsing at the render
         * site keeps the fail-safe direction testable without a bridge — the same split the
         * settings-data delegates use.
         */
        private const val KEY_TEAMS = "selected_teams_json"

        /** The occasion-neutral EVENT THEME master switch. DEFAULT OFF — see the properties below.
         *  Renamed from game_day_themes 2026-09-11 with John's "Event Theme"; the pref FILE stays
         *  dashie_sports_prefs for now, which is a storage location rather than a concept and moves
         *  freely later because nothing outside Kotlin reads it. */
        private const val KEY_EVENT_THEME_ENABLED = "event_theme_enabled"

        /**
         * `SETTINGS_KEY_MAP.sports.widgetEnabled` — whether the sports WIDGET is on for this
         * household. A SECOND axis from the sports FUNCTIONALITY (themes, team follow, calendar
         * adds), which it does not affect in either position. John, 2026-11-21.
         *
         * 🔴 A STRING, NOT A BOOLEAN, AND THAT IS THE POINT — the lesson the retired
         * `unfavoriteCalendar` note below was kept on the record for, now in use. The value is
         * TRI-STATE: `""` = the household has NEVER CHOSEN, and the beta cohort decides;
         * `"true"`/`"false"` = an explicit choice, which always wins. `getBoolean(KEY, false)`
         * cannot express the third state — absent and false arrive identically, which turns every
         * un-chosen household into one that chose OFF and pins the widget off for every beta
         * tester, permanently and with nothing in any log.
         */
        private const val KEY_WIDGET_ENABLED = "widget_enabled"

        // 🔴 `KEY_UNFAVORITE_CALENDAR = "unfavorite_calendar"` REMOVED 2026-11-17 with the
        // remembered-answer setting (John moved the favorite model to always-ask). Nothing reads or
        // writes it on either side of the bridge any more.
        // ⚠️ THE STORED VALUE IS NOT MIGRATED AWAY FROM DEVICES THAT HAVE ONE. It is inert: no reader
        // remains, so a leftover "hide" in a tablet's `dashie_sports_prefs` changes nothing, and
        // `dashie_sports_prefs` is declared `wholeFile(CLEAR)` in `SignOutScopeManifest` so a sign-out
        // takes it. Deleting it eagerly would mean a migration whose only effect is to tidy a value
        // nobody can observe.

        /** Has this DEVICE shown the sports-data notice yet? See `SportsDataNotice`. */
        private const val KEY_DATA_NOTICE_SEEN = "data_notice_seen"

    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Empty means NO TARGET CHOSEN — deliberately distinct from "unset, fall back to a default".
     *
     * The sports writer must do nothing when this is blank rather than guess a calendar; putting
     * a household's game schedule on a calendar it did not pick is the one failure that is worse
     * than the feature not working. The JS map therefore does NOT use `skipEmptyNative` for this
     * key, so a CLEARED value genuinely arrives here rather than leaving the last one in place.
     */
    var targetCalendarId: String
        get() = prefs.getString(KEY_TARGET_CALENDAR_ID, "") ?: ""
        set(value) { prefs.edit().putString(KEY_TARGET_CALENDAR_ID, value).commit() }

    var targetCalendarName: String
        get() = prefs.getString(KEY_TARGET_CALENDAR_NAME, "") ?: ""
        set(value) { prefs.edit().putString(KEY_TARGET_CALENDAR_NAME, value).commit() }

    /** True when the household has chosen where its games go. */
    val hasTarget: Boolean
        get() = targetCalendarId.isNotEmpty()

    /** Raw roster JSON from JS — `{version, teams:[…]}` (v2) or a bare `[{league, teamKey}]`
     *  (v1, upgraded in memory by [SportsRoster.parse]). `"[]"` means "following nobody", which is
     *  a real and legitimate state — never treat it as "not loaded yet". */
    var selectedTeamsJson: String
        get() = prefs.getString(KEY_TEAMS, "[]") ?: "[]"
        set(value) { prefs.edit().putString(KEY_TEAMS, value).commit() }

    /**
     * The roster as [SportsRoster] parsed it — `Ok(entries)` or `Refused(reason)`.
     *
     * 🔴 **EVERY CALLER THAT WRITES MUST BRANCH ON THIS, NOT ON A COUNT.** A `Refused` roster and
     * an empty one are the same number of teams and completely different situations: empty means
     * "the household follows nobody", `Refused` means "this build cannot read what is stored".
     * Treating the second as the first is what authorises a write that destroys it — see
     * [selectedTeams] below and `SportsSettings.toggleSportsTeam`.
     */
    fun roster(): SportsRoster.Result = SportsRoster.parse(selectedTeamsJson)

    /** How many teams are followed, so the Control Center card and the settings row can render a
     *  count without every caller parsing JSON. An unreadable payload counts as 0 rather than
     *  throwing on a render pass — acceptable HERE because this value only ever renders. */
    val selectedTeamCount: Int
        get() = when (val r = roster()) {
            is SportsRoster.Result.Ok -> SportsRoster.followedCount(r.entries)
            is SportsRoster.Result.Refused -> {
                android.util.Log.w(
                    "DashieSports",
                    "DROP: selectedTeamCount — roster unreadable (${r.reason}); rendering 0. " +
                        "This is a RENDER path; a WRITE path must refuse instead."
                )
                0
            }
        }

    /**
     * The PRO selection as `(league, teamKey)` pairs, for the native team picker's checkmarks.
     *
     * ⚠️ **READ-ONLY AND LOSSY BY DESIGN.** Youth entries have no `league`/`teamKey` and are
     * absent from this list on purpose. It is safe for rendering ticks and unsafe for anything
     * else: rebuilding a roster from these pairs drops every youth team, its colours, `memberId`
     * and the `youthSlot`. The editor is [SportsRoster.withProToggled], which never re-authors an
     * entry — do not reconstruct a roster here.
     *
     * Empty on an unreadable payload so the picker opens rather than refusing; the WRITE path
     * checks [roster] and refuses.
     */
    fun selectedTeams(): List<Pair<String, String>> = when (val r = roster()) {
        is SportsRoster.Result.Ok -> SportsRoster.proPairs(r.entries)
        is SportsRoster.Result.Refused -> emptyList()
    }

    // ── Event theme + game-day youth (board: OCCASION THEMES) ───────────────────
    //
    // ⚠️ MIRRORS, like everything else in this file — the ownership note at the top applies
    // unchanged. JS owns `eventTheme.enabled` in `user_settings`;
    // this property exists so the shared settings fragment can RENDER the current state
    // without a round trip through the WebView on every draw.
    //
    // 🔴 THE SETTER WRITING HERE IS NOT THE WRITE THAT COUNTS. When the user flips either row,
    // the value provider writes this mirror (so the switch moves immediately) AND asks JS to
    // persist through `window.dashieSports`. If only this were written, the change would sync
    // NOWHERE — `sports` has no `PREF_KEY_TO_CATEGORY` row on purpose, so `SettingsSyncNotifier`
    // would log its unclassified DROP and the household would lose the setting on the next boot.
    // That is the whole reason this class stays a mirror; see the header.
    //
    // DEFAULT FALSE, and the default is the product decision rather than a safe-looking
    // fallback: John, correcting O — "This is default off. Not default on." Nothing takes over a
    // dashboard nobody opted in. A `getBoolean` default of `true` here would opt every household
    // in silently on the first render, before JS has pushed anything down.

    /** Whether today's occasion (a game today; birthdays later) recolours the dashboard. DEFAULT OFF. */
    var eventThemeEnabled: Boolean
        get() = prefs.getBoolean(KEY_EVENT_THEME_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_EVENT_THEME_ENABLED, value).commit() }

    // ── The sports WIDGET axis (John 2026-11-21) ─────────────────────────────────
    //
    // A MIRROR like everything else in this file; JS owns `sports.widgetEnabled` in `user_settings`.
    //
    // 🔴 NOTHING WRITES `""` ON PURPOSE, AND NOTHING SHOULD. "Never chosen" is the ABSENCE of a
    // write, not a value to store, so there is no setter that can produce it. The JS→native push
    // cannot either: `skipNativePushValue` keeps an `undefined` out of the push entirely, so an
    // un-chosen household pushes nothing and this stays `""`. A real `false` still arrives, because
    // the JS map carries no `skipEmptyNative` for the key.
    //
    // ⚠️ DO NOT "FIX" THIS INTO A BOOLEAN WITH A DEFAULT. The default a reader would reach for is
    // the cohort answer, and writing that down is precisely what must never happen: it would make
    // the fallback STICKY for every household at once, so a later product change to the default
    // could no longer move anybody.

    /** The household's explicit choice, or `null` when it has never chosen. */
    val widgetEnabledChoice: Boolean?
        get() = when (prefs.getString(KEY_WIDGET_ENABLED, "") ?: "") {
            "true" -> true
            "false" -> false
            else -> null
        }

    /** Record an explicit choice. There is deliberately no way to write "never chosen" back. */
    fun setWidgetEnabledChoice(value: Boolean) {
        prefs.edit().putString(KEY_WIDGET_ENABLED, value.toString()).commit()
    }

    // 🔴 `var unfavoriteCalendar: String` REMOVED 2026-11-17 — the Settings Picker it fed is deleted
    // (John: always ask, and no remembered answer to change).
    //
    // 📌 ITS ONE DURABLE LESSON, KEPT BECAUSE THE NEXT TRI-STATE WILL NEED IT AND THE EXAMPLE IS GONE:
    // the value was a String rather than a Boolean so that a mirror could be READ BACK without
    // collapsing the tri-state. `getBoolean(KEY, false)` cannot express "absent" — absent and false
    // arrive identically, which turns every un-asked household into one that chose. `getString(KEY, "")`
    // can: empty comes back as empty, a real third value. That is why `eventThemeEnabled` above is
    // forbidden a `nativeGet` and registered in `check-settings-wiring.mjs`'s `TRISTATE_NO_NATIVEGET`,
    // and why device `targetCalendarId` says "Empty means NO TARGET CHOSEN — deliberately distinct from
    // unset". ⇒ **`eventThemeEnabled` is now the live example to copy; this one no longer exists.**

    /**
     * TRUE once this device has shown the sports-data notice (`SportsDataNotice`).
     *
     * ⚠️ DEVICE-LOCAL ON PURPOSE, and it follows `eventThemeEnabled` rather than `targetCalendarId`. This
     * file's header explains why `sports` carries no `PREF_KEY_TO_CATEGORY` row — Kotlin writes here only to
     * render, and account-level sports values are owned by JS in `user_settings`. Making one bit of
     * acknowledgement state account-level would make Kotlin a writer of a synced sports value, which the
     * header says must be revisited in the same change. Not worth it for this; and a notice shown once per
     * surface is defensible, since a phone user has not read the tablet's dialog.
     */
    var sportsDataNoticeSeen: Boolean
        get() = prefs.getBoolean(KEY_DATA_NOTICE_SEEN, false)
        set(value) { prefs.edit().putBoolean(KEY_DATA_NOTICE_SEEN, value).commit() }

    // `gameDayYouth` was here and is RETIRED (John, 2026-09-11) — the slot's position in the one
    // ordered team list is the control now, so there is no toggle to mirror.

    /**
     * Wipe every mirror in this file. Called on SIGN-OUT (`MainBroadcastManager`), beside the
     * subscription, credit and control-center resets that are there for the same reason.
     *
     * 🔴 WHY THIS IS NOT OPTIONAL TIDYING: everything here belongs to the account that was signed
     * in, and the next account does NOT overwrite it. `pushDeviceSettingsToNative` iterates the
     * keys the new account HAS (`device-settings-writer.js`, the per-key loop) — a household with
     * no `sports` key never reaches this file's setters at all, so without this call the previous
     * household's roster simply stays. Observed on John's Fire TV, 2026-09-16: signed in as one
     * account, the native Sports page listed ANOTHER household's four pro teams and both of its
     * KIDS' team names, with `logoPath` still pointing into that household's storage folder.
     *
     * ⚠️ The absent-key rule it defeats is correct everywhere else and must not be "fixed" there:
     * a value missing from one sync is not permission to wipe a good device-local mirror. Absent
     * means "leave it alone" DURING a session and "it is not yours" ACROSS a sign-out, and only
     * the sign-out path knows which of the two it is looking at. That is why the clear lives here
     * rather than in the push loop.
     *
     * `commit()` rather than `apply()`, like [SubscriptionPreferences.clear]: sign-out navigates
     * immediately afterwards and may kill the process, and an `apply()` still in flight would
     * leave the mirror on disk — which is the whole defect, surviving its own fix.
     */
    fun clear() {
        prefs.edit().clear().commit()
    }
}
