package com.dashieapp.Dashie.halite.settings.pages.sports

import com.dashieapp.Dashie.halite.settings.SettingsActivity

/**
 * One calendar the household may write games to, as pushed up from JS.
 *
 * Mirrors the shape `writableCalendars()` returns (`{prefixedId, name, color}`) — contract row 107.
 * A local data class rather than a reuse of `settings.data.CalendarAccount`, because that models an
 * ACCOUNT with nested calendars and auth state, none of which the target picker needs.
 */
// Public, not internal: SportsPageSchema.createTargetPickerScreen is public and takes a
// List<WritableCalendar>, and Kotlin refuses to let a public signature expose an internal type.
data class WritableCalendar(
    val prefixedId: String,
    val name: String,
    val color: String
)

/**
 * One team in the picker, as pushed up from the JS catalogue (contract row 107).
 *
 * `alreadySubscribed` is derived in JS by the detector, not recomputed here — a second classifier
 * would be the hand-mirror the seam rule forbids, and this one is the difference between warning a
 * household about duplicate games and not.
 */
data class CatalogueTeam(
    val teamKey: String,
    val name: String,
    val group: String,
    val league: String,
    val alreadySubscribed: Boolean
)

/**
 * One team whose Google `#sports@` calendar the household ALREADY has, but does not follow.
 *
 * ⚖️ John, 2026-09-16: *"if the user added a pro sports team calendar directly in google, would we
 * recognize it and label it accordingly as a favorite automatically?"* — we recognised it and did
 * nothing. This is what the Sports page offers instead.
 *
 * 🔴 Which teams are worth offering is decided ONCE, in JS (`detected-pro-teams.js`), and only
 * rendered here. Kotlin has the pieces to re-derive it — `CatalogueTeam.alreadySubscribed` plus the
 * stored roster — and doing so would be a second copy of the rule, drifting the first time either
 * side changed what "worth offering" means (a team outside the catalogue, a calendar on two
 * accounts). Seam rule 1.
 */
data class DetectedTeam(
    val league: String,
    val teamKey: String,
    val name: String,
    val calendarName: String
)

/**
 * Ask JS which unfollowed team calendars the household already has.
 *
 * Answers EMPTY on every failure, including old dashboard JS that predates `listDetectedTeams`
 * (2026-09-16): "no discoveries" is the right render for a dashboard that cannot compute them, and
 * an error toast would report a failure the household can do nothing about.
 */
internal fun SettingsActivity.loadDetectedTeamsFromJs() {
    com.dashieapp.Dashie.halite.settings.sportsDelegateOrDrop(
        site = "loadDetectedTeamsFromJs",
        lost = "the discovered-team-calendars answer listener"
    )?.let { delegate ->
        delegate.onSportsDetectedLoaded = { json -> applyDetectedTeams(json) }
    }

    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        android.util.Log.w(TAG_SPORTS, "DROP: loadDetectedTeamsFromJs — no dashboard WebView; the " +
            "Sports page shows no discovered team calendars (identical on screen to 'there are none')")
        return
    }
    wv.post {
        wv.evaluateJavascript(
            """
            (async () => {
                try {
                    // FULL name, never an alias — lint:bridge-members greps for `dashieSports.<method>(`.
                    if (!window.dashieSports || typeof window.dashieSports.listDetectedTeams !== 'function') {
                        window.DashieNative.onSportsDetectedTeamsLoaded('[]');
                        return;
                    }
                    const found = await window.dashieSports.listDetectedTeams();
                    window.DashieNative.onSportsDetectedTeamsLoaded(JSON.stringify(found || []));
                } catch (e) {
                    window.DashieNative.onSportsDetectedTeamsLoaded('[]');
                }
            })()
            """.trimIndent(), null
        )
    }
}

/** Parse `[{league, teamKey, name, calendarName, …}]` and re-render. */
internal fun SettingsActivity.applyDetectedTeams(json: String) {
    val list = mutableListOf<DetectedTeam>()
    try {
        val arr = org.json.JSONArray(json)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val league = o.optString("league", "")
            val key = o.optString("teamKey", "")
            // A row that cannot name BOTH halves cannot build a toggle target, and a row whose tap
            // does nothing is the defect this page's header warns about. Skip it.
            if (league.isEmpty() || key.isEmpty()) continue
            list.add(
                DetectedTeam(
                    league = league,
                    teamKey = key,
                    name = o.optString("name", key),
                    calendarName = o.optString("calendarName", "")
                )
            )
        }
    } catch (e: Exception) {
        android.util.Log.w(TAG_SPORTS, "DROP: onSportsDetectedTeamsLoaded — unparseable payload; no " +
            "discovered team calendars are shown: ${e.message}")
    }
    runOnUiThread {
        sportsDetected = list
        refreshSportsScreens()
    }
}

/**
 * Ask JS for the team catalogue (leagues, teams, conference groups, and which teams the household
 * already receives via Google's own sports calendars).
 */
internal fun SettingsActivity.loadSportsTeamsFromJs() {
    sportsTeamsLoading = true

    com.dashieapp.Dashie.halite.settings.sportsDelegateOrDrop(
        site = "loadSportsTeamsFromJs",
        lost = "the team-catalogue answer listener"
    )?.let { delegate ->
        delegate.onSportsTeamsLoaded = { json -> applySportsCatalogue(json) }
    }

    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        android.util.Log.w(TAG_SPORTS, "DROP: loadSportsTeamsFromJs — no dashboard WebView; the " +
            "team picker will render EMPTY (not a 'no teams exist' result)")
        sportsTeamsLoading = false
        return
    }
    wv.post {
        wv.evaluateJavascript(
            """
            (async () => {
                try {
                    // FULL name, never an alias — lint:bridge-members greps these literals for
                    // `dashieSports.<method>(` and cannot follow `const s = window.dashieSports`.
                    if (!window.dashieSports) {
                        window.DashieNative.onSportsError('Sports bridge not initialized');
                        return;
                    }
                    const cat = await window.dashieSports.listTeamCatalogue();
                    window.DashieNative.onSportsTeamsLoaded(JSON.stringify(cat));
                } catch (e) {
                    window.DashieNative.onSportsError(e.message || 'Failed to load teams');
                }
            })()
            """.trimIndent(), null
        )
    }
}

/** Parse `{leagues, teams, groups, alreadySubscribed}` and re-render. */
internal fun SettingsActivity.applySportsCatalogue(json: String) {
    val leagues = mutableListOf<Pair<String, String>>()
    val byLeague = mutableMapOf<String, List<CatalogueTeam>>()
    val groups = mutableMapOf<String, List<String>>()
    try {
        val root = org.json.JSONObject(json)
        val subscribed = mutableSetOf<String>()
        root.optJSONArray("alreadySubscribed")?.let { arr ->
            for (i in 0 until arr.length()) subscribed.add(arr.optString(i, ""))
        }
        val teamsObj = root.optJSONObject("teams")
        val groupsObj = root.optJSONObject("groups")
        val leaguesArr = root.optJSONArray("leagues")
        for (i in 0 until (leaguesArr?.length() ?: 0)) {
            val l = leaguesArr!!.optJSONObject(i) ?: continue
            val id = l.optString("id", "")
            if (id.isEmpty()) continue
            leagues.add(id to l.optString("name", id))

            val arr = teamsObj?.optJSONArray(id)
            val list = mutableListOf<CatalogueTeam>()
            for (j in 0 until (arr?.length() ?: 0)) {
                val t = arr!!.optJSONObject(j) ?: continue
                val key = t.optString("teamKey", "")
                if (key.isEmpty()) continue
                list.add(CatalogueTeam(
                    teamKey = key,
                    name = t.optString("name", key),
                    group = t.optString("group", ""),
                    league = id,
                    alreadySubscribed = subscribed.contains(key)
                ))
            }
            byLeague[id] = list

            val g = groupsObj?.optJSONArray(id)
            if (g != null) groups[id] = (0 until g.length()).map { g.optString(it, "") }.filter { it.isNotEmpty() }
        }
    } catch (e: Exception) {
        android.util.Log.w(TAG_SPORTS, "DROP: onSportsTeamsLoaded — unparseable catalogue; the " +
            "picker will render empty as if no teams existed: ${e.message}")
    }
    runOnUiThread {
        sportsLeagues = leagues
        sportsTeams = byLeague
        sportsGroups = groups
        sportsTeamsLoading = false
        refreshSportsScreens()
    }
}

/**
 * Persist the household's team selection by asking JS.
 *
 * @return true when the call actually went out. 🔴 The caller must NOT move a checkmark on false —
 *   Debbie's rule (`CalendarSettings.kt:88`): optimistic UI that cannot observe failure is a lie.
 */
internal fun SettingsActivity.setSelectedTeams(entries: org.json.JSONArray): Boolean {
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        android.util.Log.w(TAG_SPORTS, "DROP: setSelectedTeams — no dashboard WebView; nothing " +
            "written and the selection deliberately left unchanged")
        android.widget.Toast.makeText(
            this, "Couldn't reach the dashboard — no change saved",
            android.widget.Toast.LENGTH_SHORT
        ).show()
        return false
    }
    // 🔴 THE ROSTER GOES OVER THE WIRE AS AUTHORED. This function used to take
    // `List<Pair<league, teamKey>>` and rebuild the payload from it, which made it structurally
    // incapable of carrying a youth team — and `dashieSports.setSelectedTeams` REPLACES the stored
    // value, so the rebuild was the household's data loss, not a display bug. The name is kept
    // (contract row 107); the argument shape is what changed.
    //
    // Serialized through SportsRoster so the `{version, teams}` container has exactly one author.
    // Built with JSON, never string concatenation: a teamKey carrying a quote would otherwise break
    // the injected script silently.
    val escaped = com.dashieapp.Dashie.halite.preferences.SportsRoster.serialize(entries)
        .replace("\\", "\\\\").replace("'", "\\'")
    // 🔴 REGISTERED IMMEDIATELY BEFORE THE DISPATCH THAT CAN RAISE IT, not on a page load — the shape
    // `dispatchYouth` already uses for `wireYouthResults()`. This is a DEVICE FINDING, 2026-09-28: the
    // first version registered inside `loadSportsDataForTargetPicker()`, which reads as "the Sports page's listeners"
    // and is nothing of the kind — §4 removed its call from `createSportsFragment` on 2026-09-16, leaving
    // `showSportsTargetPickerScreen` (the games-calendar picker) its ONLY caller. So a household that opened
    // Settings › Sports and followed a team — the exact flow this prompt exists for — never registered the
    // listener, the callback arrived with nobody home, and the prompt could never appear.
    //
    // ⚠️ IT IS THE SECOND TIME THIS FILE'S `loadSportsDataForTargetPicker` HAS DONE THIS, and the first is documented
    // 20 lines into `createSportsFragment`: its removal also silently took the only reachable call to
    // `probeSportsRosterVersion()`, which made every roster write fail the old-JS pre-flight. A function whose
    // name suggests page setup, that is reachable only from one sub-screen, is a trap this file has now sprung
    // twice. Co-locating registration with dispatch is what makes it structurally impossible rather than
    // remembered.
    wireEventThemePrompt()
    wireUnfavoritePrompt()
    wv.post {
        wv.evaluateJavascript(
            """
            (async () => {
                try {
                    if (!window.dashieSports) {
                        window.DashieNative.onSportsError('Sports bridge not initialized');
                        return;
                    }
                    const r = await window.dashieSports.setSelectedTeams('$escaped');
                    if (!r || r.ok !== true) {
                        window.DashieNative.onSportsError((r && r.error) || 'Save failed');
                        return;
                    }
                    // 🔴 STRICT === true (row 159). This script is authored by Kotlin, so a new-JS/old-APK
                    // skew cannot happen in that direction; the skew that CAN is OLD JS with a NEW APK,
                    // where `offerThemePrompt` is simply absent. `undefined === true` is false, which is
                    // right: a dashboard that cannot compute the signal must never have one guessed for it,
                    // or every team a household adds on an old build interrupts them.
                    if (r.offerThemePrompt === true) {
                        window.DashieNative.onEventThemePromptDue(JSON.stringify({
                            offer: true, teamName: (r.promptTeamName || '')
                        }));
                    }
                    // 🔴 THE UNFAVORITE HALF (D-620). Same strict `=== true` and the same reason: OLD JS
                    // with a NEW APK simply has no `offerUnfavoritePrompt`, and `undefined === true` is
                    // false — a dashboard that cannot compute the signal must never have one guessed for
                    // it, or every team a household REMOVES on an old build interrupts them.
                    // ⚠️ BOTH BRANCHES, NOT `else if`: one write can add a team AND remove one, and the
                    // two questions are about different teams. Chaining them would silently drop one.
                    if (r.offerUnfavoritePrompt === true) {
                        window.DashieNative.onUnfavoritePromptDue(JSON.stringify({
                            offer: true,
                            teamName: (r.unfavoritedTeamName || ''),
                            teams: (r.unfavorited || [])
                        }));
                    }
                } catch (e) {
                    window.DashieNative.onSportsError(e.message || 'Save failed');
                }
            })()
            """.trimIndent(), null
        )
    }
    return true
}

/**
 * Ask JS for the calendars the household may write to, so the target picker has something to show.
 *
 * The filter itself lives in JS (`writableCalendars()`, contract row 90, gated by
 * `lint:write-target-filter`) and is deliberately NOT reimplemented here.
 */
/**
 * Does the dashboard JS understand roster v2?
 *
 * Synchronous by necessity — the toggle has to decide BEFORE it writes, and `evaluateJavascript`
 * is async — so this reads the version cached by [probeSportsRosterVersion], which runs when the
 * Sports page loads. Unanswered reads as "no" (see `sportsJsRosterVersion`).
 */
internal fun SettingsActivity.sportsJsUnderstandsRosterV2(): Boolean =
    sportsJsRosterVersion >= com.dashieapp.Dashie.halite.preferences.SportsRoster.VERSION

/**
 * Ask the dashboard which roster version it speaks, and cache it.
 *
 * ⚠️ `rosterVersion` is called as a FUNCTION, not read as a property, and that is load-bearing:
 * `lint:bridge-members` greps these Kotlin literals for `dashieSports.<name>(` to prove the member
 * exists in JS. A property read has no parens, so the gate cannot see it — and this would be the
 * one member of `window.dashieSports` that nothing verifies, which is precisely the member whose
 * ABSENCE is load-bearing. Keep the parens. (Thread I, 2026-09-11.)
 *
 * An older dashboard has no such member; `?.` yields `undefined`, which parses to 0 and correctly
 * reads as "does not understand v2".
 */
internal fun SettingsActivity.probeSportsRosterVersion() {
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        android.util.Log.w(TAG_SPORTS, "DROP: probeSportsRosterVersion — no dashboard WebView; " +
            "roster version stays ${sportsJsRosterVersion} and v2-only writes stay refused")
        return
    }
    wv.post {
        wv.evaluateJavascript(
            """
            (() => {
                try {
                    if (!window.dashieSports) return '0';
                    return String(window.dashieSports.rosterVersion() || 0);
                } catch (e) { return '0'; }
            })()
            """.trimIndent()
        ) { raw ->
            val v = raw?.trim()?.trim('"')?.toIntOrNull() ?: 0
            sportsJsRosterVersion = v
            android.util.Log.i(TAG_SPORTS, "Dashboard roster version = $v " +
                "(need ${com.dashieapp.Dashie.halite.preferences.SportsRoster.VERSION})")
        }
    }
}

/**
 * Fetch the writable-calendar list for the **games-calendar target picker**, and register that screen's
 * answer listeners.
 *
 * 🔴 THE NAME SAYS `ForTargetPicker` BECAUSE THE OLD ONE — `loadSportsDataFromJs` — ASSERTED A SCOPE IT DOES
 * NOT HAVE, AND THAT COST TWO DEFECTS. It reads as "load the Sports page's data", and `createSportsFragment`
 * stopped calling it on 2026-09-16 (§4), leaving [showSportsTargetPickerScreen] its ONLY caller. So anything
 * hung on it is dead from the Sports page itself:
 *
 *   1. **2026-09-17** — its removal silently took the only reachable call to `probeSportsRosterVersion()`, so
 *      `sportsJsUnderstandsRosterV2()` was permanently false and EVERY roster write fell into the old-JS
 *      pre-flight and was refused. Measured on John's Samsung at vc245.
 *   2. **2026-09-28** — the game-day theme prompt's listener was registered here, so the callback arrived with
 *      nobody home and the prompt could never appear for any household. Found by driving the bridge method on
 *      a real device; the `DROP:` marker was the whole diagnosis.
 *
 * ⚠️ THE WARNING FOR (2) WAS ALREADY WRITTEN, 20 LINES INTO `createSportsFragment`, DESCRIBING (1) — and it
 * was read by the author of (2) while choosing where to register. **A comment has now failed twice here**, so
 * the scope moved into the name, which is the only thing that reaches the call site. (Tier 0 in
 * `JS_KOTLIN_CONTRACTS.md`: put the constraint in the name.)
 *
 * ⇒ **Do not hang anything on this that the Sports page needs.** Page-entry work belongs in
 * `createSportsFragment`; work that must precede a specific dispatch belongs at that dispatch, as
 * `wireEventThemePrompt()` and `wireYouthResults()` both now do.
 */
internal fun SettingsActivity.loadSportsDataForTargetPicker() {
    sportsLoading = true
    // Ask on every page load, not once per process: the dashboard WebView can be reloaded with
    // newer JS underneath a long-lived Settings activity.
    probeSportsRosterVersion()

    // Register the answer-listeners BEFORE dispatching the question, or a fast reply lands with
    // nobody home. Re-registering is idempotent — these are single-slot properties, not a list.
    com.dashieapp.Dashie.halite.settings.sportsDelegateOrDrop(
        site = "loadSportsDataForTargetPicker",
        lost = "the writable-calendar answer listener"
    )?.let { delegate ->
        delegate.onSportsCalendarsLoaded = { json -> applySportsCalendars(json) }
        delegate.onSportsError = { message ->
            runOnUiThread {
                android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
                sportsLoading = false
                // Debbie's rule (CalendarSettings.kt:88): re-render from prefs so a failed save
                // cannot leave a calendar name on screen that was never persisted.
                refreshSportsScreens()
            }
        }
    }
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        // Positive log on the failure path, not silence: this return renders an EMPTY picker,
        // which on screen is indistinguishable from "you have no writable calendars" — a very
        // different fact. Say which one it is (standing rule 2).
        android.util.Log.w(TAG_SPORTS, "DROP: loadSportsDataForTargetPicker — no dashboard WebView; the " +
            "games-calendar picker will render EMPTY (not a 'no writable calendars' result)")
        sportsLoading = false
        return
    }
    wv.post {
        wv.evaluateJavascript(
            """
            (async () => {
                try {
                    // Called through the FULL name, never an alias. `lint:bridge-members` greps
                    // these Kotlin string literals for `dashieSports.<method>(` to prove the method
                    // exists in JS; a `const s = window.dashieSports` alias hides the call from the
                    // gate, which then reports a green over zero call sites. Keep it greppable.
                    if (!window.dashieSports) {
                        window.DashieNative.onSportsError('Sports bridge not initialized');
                        return;
                    }
                    const list = await window.dashieSports.listWritableCalendars();
                    window.DashieNative.onSportsCalendarsLoaded(JSON.stringify(list));
                } catch (e) {
                    window.DashieNative.onSportsError(e.message || 'Failed to load calendars');
                }
            })()
            """.trimIndent(), null
        )
    }
}

/**
 * Write the household's chosen games calendar.
 *
 * 🔴 THE ORDER IS THE POINT, copied from `CalendarItemEditing.kt:227 addCalendarTag`: resolve the
 * WebView FIRST and refuse loudly, rather than mutating local state we cannot persist. An earlier
 * version of that function mutated and then silently returned, so the screen claimed a write that
 * was never dispatched. Debbie's rule from `CalendarSettings.kt:88` is the same lesson from the
 * user's side: optimistic UI that cannot observe failure is a lie.
 *
 * The ID is owned by JS (`user_settings`, contract row 2) and round-trips back down through
 * `SETTINGS_KEY_MAP`'s `setSportsTargetCalendar` native push. The display NAME is resolved here,
 * Kotlin-to-Kotlin, because the picker already has the list — that is why the
 * `setSportsTargetCalendarName` bridge method was eliminated in `501a2859` rather than registered.
 */
internal fun SettingsActivity.setSportsTargetCalendar(prefixedId: String, displayName: String) {
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        android.util.Log.w(TAG_SPORTS, "DROP: setSportsTargetCalendar('$prefixedId') — no dashboard " +
            "WebView; nothing written and local state deliberately left unchanged")
        android.widget.Toast.makeText(
            this, "Couldn't reach the dashboard — no change saved",
            android.widget.Toast.LENGTH_SHORT
        ).show()
        return
    }

    // Only past the guard above, i.e. only once the call is actually going out.
    //
    // 🔴 WRITE THE ID TOO, not just the display name. Until 2026-09-07 only the name was written
    // here and the ID was left to arrive later on the account-level native push
    // (SETTINGS_KEY_MAP.sports.targetCalendarId → setSportsTargetCalendar). It does arrive — John's
    // Samsung was measured empty at 18:0x and holding the correct id by 19:22 — but "eventually" is
    // not good enough for a picker the user is looking at, because until it lands:
    //   • createTargetPickerScreen compares every row against "" so NO ROW SHOWS A CHECKMARK, and
    //     every tap looks like it failed. John re-saved the same value repeatedly.
    //   • the card reads "no games calendar set" while the household IS set up
    //     (hasTarget = targetCalendarId.isNotEmpty()).
    // The account push stays the source of truth and will overwrite this with the same value; this
    // write only closes the window in which the UI contradicts the account.
    val sportsPrefs = com.dashieapp.Dashie.halite.HalitePreferences(this).sports
    sportsPrefs.targetCalendarId = prefixedId
    sportsPrefs.targetCalendarName = displayName

    // ⚠️ KNOWN, NOT FIXED HERE — the ordering flaw, named so the next reader does not think it was
    // missed. Both writes happen BEFORE the JS call returns, so a JS write that fails leaves the
    // native mirror claiming a target the account does not have. That was already true of the name
    // alone; this change does not worsen it, and it does not fix it either. The fix is
    // optimistic-then-verify — capture the previous pair, revert it from the existing
    // `onSportsError` path — which needs that listener threaded into this screen and is its own
    // unit, not a rider on a one-line repair John asked for ahead of other work.

    val escaped = prefixedId.replace("\\", "\\\\").replace("'", "\\'")
    wv.post {
        wv.evaluateJavascript(
            """
            (async () => {
                try {
                    // Full name, not an alias — see the note in loadSportsDataForTargetPicker.
                    if (!window.dashieSports) {
                        window.DashieNative.onSportsError('Sports bridge not initialized');
                        return;
                    }
                    const r = await window.dashieSports.setTargetCalendar('$escaped');
                    if (!r || r.ok !== true) {
                        window.DashieNative.onSportsError((r && r.error) || 'Save failed');
                    }
                } catch (e) {
                    window.DashieNative.onSportsError(e.message || 'Save failed');
                }
            })()
            """.trimIndent(), null
        )
    }
    refreshSportsScreens()
}

/**
 * Parse the `[{prefixedId, name, color}]` answer (row 107) and re-render.
 *
 * Parsed HERE rather than in the delegate, following that delegate family's own rule: the parse and
 * its fail-safe directions belong where they are testable without a bridge.
 */
internal fun SettingsActivity.applySportsCalendars(json: String) {
    val parsed = mutableListOf<WritableCalendar>()
    try {
        val arr = org.json.JSONArray(json)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("prefixedId", "")
            // A row with no id can never be selected, so it would be a dead row on screen.
            if (id.isEmpty()) continue
            parsed.add(WritableCalendar(id, o.optString("name", id), o.optString("color", "")))
        }
    } catch (e: Exception) {
        // An unparseable payload renders an EMPTY picker, which looks exactly like "nothing is
        // writable" — a different fact. Say which one happened.
        android.util.Log.w(TAG_SPORTS, "DROP: onSportsCalendarsLoaded — unparseable payload; the " +
            "picker will render empty as if no calendar were writable: ${e.message}")
    }
    runOnUiThread {
        sportsCalendars = parsed

        // 🔴 BACKFILL THE TARGET'S DISPLAY NAME, because the account push cannot carry it.
        //
        // `SETTINGS_KEY_MAP.sports.targetCalendarId` pushes the ID down to every device; the NAME is
        // resolved Kotlin-side and only written on the device where the user actually picked
        // (`setSportsTargetCalendar`, which has the picker list in hand). So on any OTHER device —
        // or after a reinstall — `targetCalendarName` is empty and the row rendered the raw
        // prefixed id: John's Samsung showed `primary-9aa0b17eb436c665fa736…` where it should say
        // "Sports" (device screenshot, 2026-09-11).
        //
        // This is the one place that can fix it without inventing a second write path: the list we
        // just received maps prefixedId → name, and it is the SAME list the picker resolves from.
        // ⚠️ Only ever FILLS AN EMPTY name; it never overwrites one, so a rename the user made
        // elsewhere is not clobbered by a stale enumeration.
        val sportsPrefs = com.dashieapp.Dashie.halite.HalitePreferences(this).sports
        if (sportsPrefs.hasTarget && sportsPrefs.targetCalendarName.isEmpty()) {
            val match = parsed.find { it.prefixedId == sportsPrefs.targetCalendarId }
            if (match != null && match.name.isNotEmpty()) {
                sportsPrefs.targetCalendarName = match.name
                android.util.Log.i(TAG_SPORTS, "SPORTS: resolved target calendar name → ${match.name}")
            } else {
                // Loud, per standing rule 2: the row will keep rendering the raw id, and "the name
                // never arrived" must be distinguishable from "nobody picked a calendar".
                android.util.Log.w(TAG_SPORTS, "DROP: target calendar ${sportsPrefs.targetCalendarId} " +
                    "is not in the writable list (${parsed.size} entries); the row will show the raw id")
            }
        }

        sportsLoading = false
        refreshSportsScreens()
    }
}

/** Re-render every schema fragment on screen (the picker's checkmark, the parent row's value). */
internal fun SettingsActivity.refreshSportsScreens() {
    runOnUiThread {
        supportFragmentManager.fragments
            .filterIsInstance<com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment>()
            .forEach { it.refresh() }
    }
}

/**
 * Persist one game-day boolean by asking JS — the write path for the shared
 * [com.dashieapp.Dashie.halite.settings.schemas.EventThemeSection] rows.
 *
 * 🔴 NOT an extension on SettingsActivity, unlike its neighbours, and that is deliberate: the
 * caller is `SportsSettingsWiring.registerSportsPreferences`, which holds a Context and no
 * Activity. `webViewProvider` is a companion-level provider (never a captured WebView reference —
 * that is the stale-ref rule), so this needs no receiver.
 *
 * 🔴 RETURNS FALSE WHEN THE CALL DID NOT GO OUT, and the caller must then leave the mirror alone.
 * Debbie's rule, already written into `setSelectedTeams` above: optimistic UI that cannot observe
 * failure is a lie. If the mirror were written regardless, the switch would sit ON while
 * `user_settings` said OFF, and the next boot would silently put it back — the user would conclude
 * the setting does not stick, with nothing in the log naming why.
 *
 * ⚠️ Booleans are injected as literal `true`/`false`, never string-concatenated from user data, so
 * there is nothing here to escape. The JS side still coerces, because the same method is reachable
 * from other callers.
 *
 * 🔴 THE JS METHOD NAME IS A LITERAL, NOT A PARAMETER — do not re-introduce one.
 * It used to be `method: String`, because there were TWO keys (`eventTheme.enabled` and
 * `sports.gameDayYouth`) and the interceptor looped over both. John retired the youth toggle on
 * 2026-09-11 (the SLOT is the control), which left a one-element loop feeding a parameter with
 * exactly one possible value.
 *
 * Eliminating it also removes a REAL blind spot rather than only some dead weight: interpolated
 * into a `"""…"""` template, `$method` is invisible to `lint:bridge-members`, which greps Kotlin
 * for `dashieSports.<name>(` and cannot resolve it — so it reported this call as an undefined
 * member and the umbrella gate sat red for four hours (Thread I, 09-11). A literal is checkable by
 * plain grep. ⚠️ That is the tier rule, not a concession to an instrument: the parameter was dead
 * weight independent of the gate, and teaching the gate to parse Kotlin interpolation is exactly
 * what contract row 107 says not to trust. **Eliminate > lint.**
 * If a second key ever returns, take the name back as a parameter and expect the gate to go
 * UNVERIFIABLE on it — which is what it now reports instead of a false failure.
 */
/**
 * Open the game-day theme prompt for a PRO follow, from the payload the injected script sent (row 159).
 *
 * 🔴 KOTLIN DECIDES NOTHING HERE. `offerThemePrompt` is computed once in JS (`saveRoster` →
 * `shouldOfferThemePrompt`) for all three writers; this only renders it. The rule is kind-shaped and caps the
 * prompt at two asks by construction, so a second implementation would drift from it immediately.
 *
 * ⚠️ STRICT `== true`, belt and braces with the script's own `=== true`. `optBoolean` would read the STRING
 * "true" as true, and a payload crossing a WebView bridge is text — so a future caller sending the wrong shape
 * would interrupt the household with a dialog nobody could explain.
 *
 * ⚠️ AFTER THE WRITE, by construction: the script awaits `setSelectedTeams` before calling back, so this
 * cannot land in front of a screen that has not finished saving.
 */
/**
 * Register the theme-prompt listener. Idempotent — a single-slot property, re-assigned per dispatch, exactly
 * as `wireYouthResults()` is. Called from [setSelectedTeams] rather than any page-load path; see the note
 * there for the device finding that moved it.
 */
internal fun SettingsActivity.wireEventThemePrompt() {
    com.dashieapp.Dashie.halite.settings.sportsDelegateOrDrop(
        site = "wireEventThemePrompt",
        lost = "the game-day theme prompt listener"
    )?.let { delegate ->
        delegate.onEventThemePromptDue = { json -> runOnUiThread { showEventThemePrompt(json) } }
    }
}

internal fun SettingsActivity.showEventThemePrompt(json: String) {
    val o = try {
        org.json.JSONObject(json)
    } catch (e: Exception) {
        android.util.Log.w(TAG_SPORTS, "DROP: onEventThemePromptDue — payload is not JSON " +
            "(${e.message}); the household is NOT asked about game-day themes")
        return
    }
    if (o.opt("offer") != true) {
        android.util.Log.w(TAG_SPORTS, "DROP: onEventThemePromptDue — payload does not say offer=true " +
            "(${o.opt("offer")}); not asking. The script only calls this when JS said true, so this is a " +
            "shape nobody should be sending")
        return
    }
    val teamName = (o.opt("teamName") as? String)?.takeIf { it.isNotBlank() }
    android.util.Log.i(TAG_SPORTS, "EVENTTHEME: first team of a new kind (${teamName ?: "unnamed"}); asking")
    com.dashieapp.Dashie.halite.settings.dialogs.EventThemePrompt.offer(this, teamName)
}

internal fun pushGameDayFlagToJs(value: Boolean): Boolean {
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        android.util.Log.w(TAG_SPORTS, "DROP: setEventThemeEnabled — no dashboard WebView; " +
            "nothing written and the toggle deliberately left unchanged")
        return false
    }
    wv.post {
        wv.evaluateJavascript(
            """
            (async () => {
                try {
                    if (!window.dashieSports || typeof window.dashieSports.setEventThemeEnabled !== 'function') {
                        window.DashieNative.onSportsError('Sports bridge not initialized');
                        return;
                    }
                    const r = await window.dashieSports.setEventThemeEnabled($value);
                    if (!r || r.ok !== true) {
                        window.DashieNative.onSportsError((r && r.error) || 'Save failed');
                    }
                } catch (e) {
                    window.DashieNative.onSportsError(e.message || 'Save failed');
                }
            })()
            """.trimIndent(), null
        )
    }
    android.util.Log.i(TAG_SPORTS, "SPORTS: setEventThemeEnabled($value) dispatched to JS")
    return true
}

/**
 * The sports WIDGET axis's JS write (John, 2026-11-21). Mirrors [pushGameDayFlagToJs] exactly: JS owns
 * `sports.widgetEnabled` in `user_settings`, so the mirror write is not the write that counts.
 *
 * Returns false WITHOUT writing anything when there is no dashboard WebView, so the interceptor can
 * `cancel()` and snap the Switch back rather than leaving it flipped over a value that never saved.
 */
internal fun pushSportsWidgetFlagToJs(value: Boolean): Boolean {
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        android.util.Log.w(TAG_SPORTS, "DROP: setSportsWidgetEnabled — no dashboard WebView; " +
            "nothing written and the toggle deliberately left unchanged")
        return false
    }
    wv.post {
        wv.evaluateJavascript(
            """
            (async () => {
                try {
                    if (!window.dashieSports || typeof window.dashieSports.setSportsWidgetEnabled !== 'function') {
                        window.DashieNative.onSportsError('Sports bridge not initialized');
                        return;
                    }
                    const r = await window.dashieSports.setSportsWidgetEnabled($value);
                    if (!r || r.ok !== true) {
                        window.DashieNative.onSportsError((r && r.error) || 'Save failed');
                    }
                } catch (e) {
                    window.DashieNative.onSportsError(e.message || 'Save failed');
                }
            })()
            """.trimIndent(), null
        )
    }
    android.util.Log.i(TAG_SPORTS, "SPORTS: setSportsWidgetEnabled($value) dispatched to JS")
    return true
}

internal const val TAG_SPORTS = "SportsSettings"
