package com.dashieapp.Dashie.halite.settings.pages.sports

import com.dashieapp.Dashie.halite.preferences.SportsRoster
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment
import com.dashieapp.Dashie.halite.settings.schemas.SportsPageSchema
import com.dashieapp.Dashie.halite.settings.schemas.SportsProTeamSchema
import org.json.JSONArray

/**
 * **Reaching, drawing and writing one followed pro team's screen** (favorite levels B7, John 11-17).
 *
 * 🔴 ITS OWN FILE, NOT MORE OF `SportsSettings.kt`. That file is already ~390 lines of every sports
 * screen's plumbing, and CLAUDE.md's rule for MainActivity generalises: a feature owns its own wiring.
 * `SportsSettings` keeps only the call sites.
 *
 * 🔴 THIS IS WHERE `calendarHidden` ACQUIRES ITS FIRST WRITER. Until 2026-11-17 the field was a READER
 * WITH NO WRITER anywhere in the codebase — `reconcile` honoured it, `afterSave` now honours it (B5), and
 * nothing had ever set it. So [toggleTeamCalendar] is not "wire up a boolean"; it is the boolean's only
 * origin, and every guard `toggleSportsTeam` learned the hard way applies to it unchanged.
 */

/** The nav route a FOLLOWED team's row carries: a way into that team's screen. */
internal fun proTeamTarget(league: String, teamKey: String): String =
    "ext:sports_pro_team:$league:$teamKey"

/** `league:teamKey` — the roster id for a pro entry, which is what [SportsRoster.idOf] builds. */
private fun proId(league: String, teamKey: String) = "$league:$teamKey"

/**
 * Does the roster hold an entry with this id?
 *
 * ⚠️ A LOCAL SCAN RATHER THAN A NEW `SportsRoster` MEMBER, on purpose. `SportsRoster` is a shared file
 * that several threads touch, and this question is asked in exactly one place for one reason — to tell a
 * STALE SCREEN from a real toggle. Adding a public member for one caller would be a shared-file edit
 * earning nothing. It uses [SportsRoster.idOf] so the id spelling stays owned by that file.
 */
private fun containsId(entries: JSONArray, id: String): Boolean {
    for (i in 0 until entries.length()) {
        val o = entries.optJSONObject(i) ?: continue
        if (SportsRoster.idOf(o) == id) return true
    }
    return false
}

/**
 * Read the roster, or null when it cannot be read.
 *
 * 🔴 `Refused` ≠ EMPTY, and conflating them is the bug this returns null for. An empty roster means
 * "follows nobody"; a refused one means THIS BUILD CANNOT READ what is stored — and a caller that
 * treated them alike would draw every team as calendar-on (the absent default) over a roster it could
 * not parse, then write that back. Reading is silent about a refusal because the DRAW path has nothing
 * useful to say; the WRITE path ([toggleTeamCalendar]) is loud, because there the stakes are the roster.
 */
private fun SettingsActivity.rosterOrNull(): JSONArray? =
    when (val r = com.dashieapp.Dashie.halite.HalitePreferences(this).sports.roster()) {
        is SportsRoster.Result.Ok -> r.entries
        is SportsRoster.Result.Refused -> null
    }

/** `calendarOff` for one pro team, defaulting to FALSE (= on the calendar) when it cannot be determined. */
internal fun SettingsActivity.teamCalendarOff(league: String, teamKey: String): Boolean {
    val entries = rosterOrNull() ?: return false
    val id = proId(league, teamKey)
    for (i in 0 until entries.length()) {
        val o = entries.optJSONObject(i) ?: continue
        if (SportsRoster.idOf(o) == id) return SportsRoster.calendarOff(o)
    }
    // Not in the roster: not followed, so there is no calendar state to report. FALSE rather than true,
    // because `true` would render a team the household does not follow as "deliberately switched off".
    return false
}

/**
 * Whether one pro team carries an uploaded crest, defaulting to FALSE when it cannot be determined.
 *
 * ⚠️ FALSE, not true, on an unreadable roster — and the two wrong answers are not symmetrical. False says
 * "Add a logo from the Dashie app on your phone", which is harmless and still true. True would say
 * "Logo set" about a team whose crest we could not confirm, which sends a household looking for an image
 * that may not exist. Same reasoning as [teamCalendarOff]'s default, for the same kind of unknown.
 */
internal fun SettingsActivity.teamHasLogo(league: String, teamKey: String): Boolean {
    val entries = rosterOrNull() ?: return false
    val id = proId(league, teamKey)
    for (i in 0 until entries.length()) {
        val o = entries.optJSONObject(i) ?: continue
        if (SportsRoster.idOf(o) == id) return SportsRoster.hasLogo(o)
    }
    return false
}

/**
 * How the two lists draw a FOLLOWED team now: a chevron into its screen, with `On calendar` as subtext.
 *
 * 🔴 `checked = null` IS THE LOAD-BEARING HALF, and it is not cosmetic. `SettingsAdapter` hides the
 * chevron whenever `checked` is non-null (`:248-255`), so leaving the tick on a row that NAVIGATES would
 * draw "tap to untoggle" over an action that means "open" — a lying affordance.
 *
 * ⚠️ AND IT MOVES THE ONLY UNFOLLOW PATH. Those rows' tap used to unfollow the team; it now opens the
 * screen, where "Remove from favorites" lives behind an ask. That is John's model, but it means this
 * style must never ship without [SportsProTeamSchema]'s remove control wired, or a household can follow
 * a team and have no way to stop.
 */
internal fun SettingsActivity.proTeamFollowedStyle() = SportsPageSchema.FollowedRowStyle(
    checked = null,
    sublabel = { league, teamKey -> SportsProTeamSchema.sublabelFor(teamCalendarOff(league, teamKey)) }
)

/**
 * One followed pro team's screen.
 *
 * ⚠️ THE NAME COMES FROM THE CATALOGUE, and empty when it has not loaded. A roster entry holds
 * `{league, teamKey}` and nothing else, so a raw key is not a team name — the schema renders "Team"
 * rather than "tampa-bay-buccaneers". `loadSportsTeamsFromJs()` is not re-asked here: a household
 * reaching this screen came through a list that already loaded the catalogue, and re-asking would make
 * the title flicker from "Team" to the name on a slow tablet.
 */
internal fun SettingsActivity.showProTeamScreen(league: String, teamKey: String) {
    // 🔴 REGISTERED PER ENTRY, AND IT CLOSES OVER THIS SCREEN'S TEAM. An Action is dispatched by NAME,
    // so the registry holds one callback for `sports_pro_team_remove` and the latest registration wins —
    // which is correct here because only one team's screen can be open. Re-registering on entry is what
    // keeps the callback pointing at the team the household is actually looking at.
    // ⚠️ MUST happen before the fragment is created, like `registerUnfavoriteDisplay` did: the schema is
    // built during creation and a control whose callback is not yet registered would be drawn dead.
    schemaContext.callbackRegistry.register(SportsProTeamSchema.ACTION_REMOVE_TEAM) {
        removeProTeamFromFavorites(league, teamKey)
    }
    val fragment = SchemaSettingsFragment.create(
        schemaProvider = {
            SportsProTeamSchema.create(
                teamName = sportsTeams[league].orEmpty().find { it.teamKey == teamKey }?.name ?: "",
                rosterId = proId(league, teamKey),
                calendarOff = teamCalendarOff(league, teamKey),
                // Reported, never set here: the crest is uploaded from the phone (SportsProTeamSchema.logoSection).
                hasLogo = teamHasLogo(league, teamKey),
                // 🔴 THE DRAWN SET IS THE WIRED SET — and BOTH are wired, which is not optional here.
                // The two lists that reach this screen stopped unfollowing on the tap (see
                // [proTeamFollowedStyle]), so this screen is now the ONLY unfollow path in native
                // Settings. Drawing the calendar toggle alone would let a household follow a team and
                // have no way to stop.
                allows = setOf(SportsProTeamSchema.CONTROL_CALENDAR, SportsProTeamSchema.CONTROL_REMOVE)
            )
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            if (target.startsWith(SportsProTeamSchema.NAV_TOGGLE_CALENDAR)) {
                toggleTeamCalendar(target.removePrefix(SportsProTeamSchema.NAV_TOGGLE_CALENDAR))
                true
            } else {
                false
            }
        }
    )
    showFragment(fragment, "sports_pro_team", addToBackStack = true)
}

/**
 * Flip whether one team's games go on the household's calendar — **the field's first and only writer.**
 *
 * ⚖️ John, 2026-11-17: one toggle, "Add games to my calendar". No ask on this control: the household is
 * looking at a switch they just chose to flip, so asking would be asking them to confirm the answer they
 * just gave. The ASKS belong to FOLLOWING (which says nothing about the calendar) and to REMOVING.
 *
 * 🔴 EVERY GUARD `toggleSportsTeam` LEARNED APPLIES HERE UNCHANGED, and they are repeated rather than
 * shared because that function writes a DIFFERENT shape (it adds/removes an entry; this edits a field on
 * one). What must not diverge is the ORDER: read whole → refuse on unreadable → compat pre-flight →
 * dispatch → mirror only on success.
 *
 *  1. **READ THE ROSTER WHOLE, NEVER A LIST OF PAIRS.** `List<Pair<league, teamKey>>` cannot represent a
 *     youth team, so rebuilding a selection from pairs drops every youth entry, its colours, `memberId`
 *     and the `youthSlot` — on a perfectly SUCCESSFUL parse. [SportsRoster.withCalendarToggled] edits in
 *     place and carries every other entry by reference, which is what keeps that impossible here.
 *  2. **`Refused` ≠ empty.** Writing over a roster this build cannot parse would replace it.
 *  3. **COMPAT PRE-FLIGHT, BEFORE the write.** Pre-v2 JS silently strips what it does not understand and
 *     still answers `ok:true`, so there is nothing to detect afterwards. `calendarHidden` is NOT in
 *     `V1_DERIVABLE`, so `oldFilterWouldLose` already names it — no change was needed there, and on an
 *     old dashboard this correctly refuses instead of appearing to work.
 *  4. **The mirror moves only if the dispatch went out.** Optimistic UI that cannot observe failure is a
 *     lie (`CalendarSettings.kt:88` cost a real user 35 minutes against a list that never changed).
 */
internal fun SettingsActivity.toggleTeamCalendar(rosterId: String): Boolean {
    if (rosterId.isEmpty()) {
        android.util.Log.w(TAG_SPORTS, "DROP: toggleTeamCalendar — empty roster id; nothing to toggle")
        return false
    }
    val prefs = com.dashieapp.Dashie.halite.HalitePreferences(this).sports
    val entries = when (val r = prefs.roster()) {
        is SportsRoster.Result.Ok -> r.entries
        is SportsRoster.Result.Refused -> {
            android.util.Log.w(
                TAG_SPORTS,
                "DROP: toggleTeamCalendar — roster unreadable (${r.reason}); refusing to write. " +
                    "Writing here would replace a roster this build cannot read."
            )
            android.widget.Toast.makeText(
                this, "Can't change this — this app version can't read your team list",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return false
        }
    }

    // A toggle that matches nothing is a stale screen, not a reason to write. Loud, because the household
    // tapped something and silence would read as the switch being broken.
    if (!containsId(entries, rosterId)) {
        android.util.Log.w(
            TAG_SPORTS,
            "DROP: toggleTeamCalendar — '$rosterId' is not in the roster; the screen is stale"
        )
        return false
    }

    val next = SportsRoster.withCalendarToggled(entries, rosterId)

    if (!sportsJsUnderstandsRosterV2()) {
        val loss = SportsRoster.oldFilterWouldLose(next)
        if (loss != null) {
            android.util.Log.w(
                TAG_SPORTS,
                "DROP: toggleTeamCalendar — dashboard JS predates roster v2 and $loss; refusing."
            )
            android.widget.Toast.makeText(
                this, "Can't change this until the dashboard updates", android.widget.Toast.LENGTH_LONG
            ).show()
            return false
        }
    }

    if (!setSelectedTeams(next)) return false

    prefs.selectedTeamsJson = SportsRoster.serialize(next)
    refreshSportsScreens()
    return true
}

/**
 * Remove this team from favorites — the unfollow that moved off the list rows.
 *
 * ⚖️ John, 2026-11-17: *"have both say remove from favorites"*, and the remove **always asks**.
 *
 * 🔴 IT REUSES `toggleSportsTeam`, WHICH IS THE WHOLE POINT. That function already carries every guard
 * this write needs — read the roster whole (never a list of pairs, which cannot represent a youth team),
 * refuse on `Refused`, the pre-v2 compat pre-flight, and the mirror only on a successful dispatch — and
 * it is already the single writer shared by the league picker and the "Found on your Google account"
 * rows. A second unfollow path would be a second writer for one roster, which is how a selection starts
 * disagreeing with itself.
 *
 * 🔴 AND THE ASK IS ALREADY BUILT: it is not written here and must not be. `setSelectedTeams` returns
 * `offerUnfavoritePrompt` from JS (computed once for every writer in `sports-bridge.js`), which arrives
 * through `onUnfavoritePromptDue` and opens `UnfavoriteCalendarPrompt` — the "Hide this team's games
 * too?" question, gated across both surfaces by contract row 270. ⚠️ Since 2026-11-17 that question is
 * asked on EVERY remove rather than once, because the remembered answer was deleted. So the ask this
 * control owes the household is already in flight the moment the unfollow dispatches.
 *
 * ⚠️ THE SCREEN IS LEFT OPEN ON FAILURE and popped only on success. `toggleSportsTeam` already says why
 * it failed (a Toast plus a `DROP:`), and popping a screen over a refused write would leave the household
 * looking at a list that still holds the team with nothing connecting the two.
 */
internal fun SettingsActivity.removeProTeamFromFavorites(league: String, teamKey: String) {
    if (!toggleSportsTeam(league, teamKey)) return
    // The team is gone, so its screen is describing something that no longer exists.
    supportFragmentManager.popBackStack()
}
