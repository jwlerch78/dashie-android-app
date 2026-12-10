package com.dashieapp.Dashie.halite.settings.pages.sports

import android.util.Log
import android.widget.Toast
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.preferences.SportsRoster
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment
import com.dashieapp.Dashie.halite.settings.schema.wiring.YouthTeamEditState
import com.dashieapp.Dashie.halite.settings.schemas.SportsYouthSchema
import com.dashieapp.Dashie.halite.settings.schemas.SportsYouthTeamPageSchema
import com.dashieapp.Dashie.halite.settings.showStyledConfirmDialog
import org.json.JSONObject

/**
 * The native youth-team screens (Thread A s198; O -79 approved `staging 80bce1413`): Control Center → Sports →
 * Kids' teams → a team, its Calendars and its Sport — the phone's web form (`youth-team-form.js`) on the tablet.
 * Round trips and answers live in `SportsYouthDispatch.kt`; the pure schema in `SportsYouthSchema`.
 */

/**
 * Open a team (null = "Add a team") from the roster mirror (contract rows 107 + 123).
 * [prefillCalendarId] ticks one calendar on a NEW team — the game card's link (`SettingsSubScreenLinks.SPORTS_YOUTH_NEW`).
 */
internal fun SettingsActivity.showYouthTeamEditor(teamId: String?, prefillCalendarId: String? = null) {
    val state = YouthTeamEditState
    if (teamId == null) {
        state.resetForNew()
        if (prefillCalendarId != null) {
            state.calendarIds = listOf(prefillCalendarId)
            // The Calendars row NAMES the ticked feed (John 2026-10-05: review before save), so it needs the list.
            // Opened straight from a game card, nothing has asked for it yet; the answer refreshes this screen.
            if (SportsYouthSession.calendars.none { it.prefixedId == prefillCalendarId }) loadYouthCalendarsFromJs()
        }
    } else {
        val entry = youthEntry(teamId) ?: run {
            Log.w(TAG_YOUTH, "DROP: SPORTS-YOUTH open team=$teamId — not in the roster mirror; screen not opened")
            Toast.makeText(applicationContext, "That team is no longer on this device's list", Toast.LENGTH_SHORT).show()
            return
        }
        state.loadFrom(entry)
    }
    val snapshot = state.snapshot()
    schemaContext.callbackRegistry.register(SportsYouthSchema.ACTION_SAVE) { saveYouthTeamDraft() }
    schemaContext.callbackRegistry.register(SportsYouthSchema.ACTION_REMOVE) { confirmRemoveYouthTeam() }
    // D-429 C5 ②: "Check for updates" — send the household's choice; JS's answer redraws the row.
    schemaContext.callbackRegistry.register(SportsYouthSchema.ACTION_SOURCE_UPDATES) { setYouthSourceFromJs(state.sourceUpdatesWanted) }
    // A1's two destructive controls. Each asks with JS's own sentence before anything happens, and the
    // bridge refuses the op outright without `confirmed: true` — so a bug here produces a refusal we have
    // to report, never a silent deletion.
    schemaContext.callbackRegistry.register(SportsYouthTeamPageSchema.ACTION_REMOVE_ALL) { confirmRemoveTeamGamesEverywhere() }
    schemaContext.callbackRegistry.register(SportsYouthTeamPageSchema.ACTION_DELETE_TEAM) { confirmDeleteTeamAndGames() }
    // Only an existing team can have a linked source; cleared first so another team's switch never shows here.
    state.teamId?.let { loadYouthSourceFromJs(it) } ?: run { SportsYouthSession.source = null; SportsYouthSession.sourceTeamId = null }
    // Board A1's payload. A new team has no page — nothing to count and nothing to remove from — so the
    // screen draws exactly what it drew before phase 3 until the first save gives it an id.
    state.teamId?.let { loadTeamPageFromJs(it) } ?: TeamPageSession.forget()
    if (SportsYouthSession.sports.isEmpty()) loadYouthSportsFromJs()

    val fragment = SchemaSettingsFragment.create(
        schemaProvider = {
            SportsYouthSchema.createTeamScreen(
                isNew = state.isNew,
                sportLabel = SportsYouthSession.sports.find { it.key == state.sport }?.label ?: state.sport,
                calendarsSummary = SportsYouthSchema.calendarsSummary(state.calendarIds, SportsYouthSession.calendars),
                hasLogo = state.hasLogo,
                isSeriesTeam = state.isSeriesTeam,
                saving = state.saving,
                color = state.color,
                alternateColor = state.alternateColor,
                playerMemberIds = state.playerMemberIds,
                kids = SportsYouthSession.kids,
                derivedPlayers = SportsYouthSession.players[state.teamId].orEmpty(),
                source = SportsYouthSession.source.takeIf { SportsYouthSession.sourceTeamId == state.teamId },
                // 🔴 ONLY THIS TEAM'S PAGE. The payload carries the per-calendar CONFIRM SENTENCES, so a
                // page left over from another team would offer to take that other team's games off a
                // calendar, naming it, from the screen in front of the household. `pageSeq` drops a late
                // answer; this drops a stale one already held.
                page = TeamPageSession.page.takeIf { TeamPageSession.teamId == state.teamId },
                teamPageControls = TEAM_PAGE_WIRED
            )
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            when (target) {
                SportsYouthSchema.NAV_CALENDARS -> { showYouthCalendarsScreen(); true }
                SportsYouthTeamPageSchema.NAV_GAMES -> { showTeamGamesScreen(); true }
                SportsYouthTeamPageSchema.NAV_ADD_CALENDAR -> { showTeamAddCalendarScreen(); true }
                SportsYouthSchema.NAV_PLAYERS -> { showYouthPlayersScreen(); true }
                SportsYouthSchema.NAV_SPORT -> { showYouthSportScreen(); true }
                else -> when {
                    target.startsWith(SportsYouthSchema.NAV_COLOR_PREFIX) -> {
                        showYouthColorScreen(target.removePrefix(SportsYouthSchema.NAV_COLOR_PREFIX)); true
                    }
                    // A3: tapping a calendar row ASKS, in that calendar's own words, found by id.
                    target.startsWith(SportsYouthTeamPageSchema.NAV_REMOVE_CALENDAR_PREFIX) -> {
                        confirmRemoveTeamCalendar(target.removePrefix(SportsYouthTeamPageSchema.NAV_REMOVE_CALENDAR_PREFIX))
                        true
                    }
                    else -> false
                }
            }
        },
        backNavigationInterceptor = { handleYouthEditBack(snapshot) }
    )
    showFragment(fragment, YOUTH_TEAM_TAG)
}

private fun SettingsActivity.youthEntry(teamId: String): JSONObject? {
    val roster = HalitePreferences(this).sports.roster() as? SportsRoster.Result.Ok ?: return null
    for (i in 0 until roster.entries.length()) {
        val o = roster.entries.optJSONObject(i) ?: continue
        if ((o.opt("kind") as? String) == SportsRoster.KIND_YOUTH && o.opt("id") == teamId) return o
    }
    return null
}

/**
 * The "Who plays" picker.
 *
 * ⚖️ John, 2026-09-25: *"the add a team area should also allow us to assign kids to the team"*. Before this,
 * only the event sheet could set players, so a team made from Settings derived them from calendar assignment
 * and a WRONG derivation could not be corrected anywhere in the product.
 *
 * 🔴 EVERY TICK SETS `playersTouched`, and that flag is what lets `toDraftJson` tell *"the household chose
 * Automatic"* from *"the household never opened this screen"* — both of which are `playerMemberIds == null`.
 * Without it, opening a team and pressing Save would either wipe an explicit roster nobody touched or make
 * choosing Automatic impossible, and both are silent.
 */
private fun SettingsActivity.showYouthPlayersScreen() {
    // The kid list is household-wide and fetched on page entry; re-ask only if that has not happened yet, so
    // reopening the picker does not flash "Loading…" over a list we already hold.
    if (SportsYouthSession.kids.isEmpty()) loadYouthKidsFromJs()
    val fragment = SchemaSettingsFragment.create(
        schemaProvider = {
            SportsYouthSchema.createPlayersScreen(
                kids = SportsYouthSession.kids,
                selected = YouthTeamEditState.playerMemberIds,
                // JS's answer for what Automatic resolves to — never recomputed here (contract row 107).
                derivedPlayers = SportsYouthSession.players[YouthTeamEditState.teamId].orEmpty(),
                isLoading = SportsYouthSession.kidsLoading && SportsYouthSession.kids.isEmpty()
            )
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            when {
                target == SportsYouthSchema.NAV_PLAYERS_AUTO -> {
                    YouthTeamEditState.playerMemberIds = null
                    YouthTeamEditState.playersTouched = true
                    refreshSportsScreens()
                    true
                }
                target.startsWith(SportsYouthSchema.NAV_TOGGLE_PLAYER_PREFIX) -> {
                    YouthTeamEditState.playerMemberIds = SportsYouthSchema.togglePlayer(
                        YouthTeamEditState.playerMemberIds,
                        target.removePrefix(SportsYouthSchema.NAV_TOGGLE_PLAYER_PREFIX)
                    )
                    YouthTeamEditState.playersTouched = true
                    refreshSportsScreens()
                    true
                }
                else -> false
            }
        }
    )
    showFragment(fragment, "sports_youth_players", addToBackStack = true)
}

private fun SettingsActivity.showYouthCalendarsScreen() {
    // Re-ask on entry: a calendar can have been added, or put on another team, since this screen last opened.
    loadYouthCalendarsFromJs()
    val fragment = SchemaSettingsFragment.create(
        schemaProvider = {
            SportsYouthSchema.createCalendarsScreen(
                SportsYouthSession.calendars, YouthTeamEditState.calendarIds,
                YouthTeamEditState.teamId, SportsYouthSession.calendarsLoading
            )
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            if (target.startsWith(SportsYouthSchema.NAV_TOGGLE_CALENDAR_PREFIX)) {
                val toggle = SportsYouthSchema.toggleCalendar(
                    SportsYouthSession.calendars, YouthTeamEditState.calendarIds, YouthTeamEditState.teamId,
                    target.removePrefix(SportsYouthSchema.NAV_TOGGLE_CALENDAR_PREFIX)
                )
                if (toggle.refusal != null) {
                    Toast.makeText(applicationContext, toggle.refusal, Toast.LENGTH_SHORT).show()
                } else {
                    YouthTeamEditState.calendarIds = toggle.selected
                }
                refreshSportsScreens()
                true
            } else {
                false
            }
        }
    )
    showFragment(fragment, "sports_youth_calendars")
}

private fun SettingsActivity.showYouthSportScreen() {
    if (SportsYouthSession.sports.isEmpty()) loadYouthSportsFromJs()
    val fragment = SchemaSettingsFragment.create(
        schemaProvider = {
            SportsYouthSchema.createSportScreen(SportsYouthSession.sports, YouthTeamEditState.sport, SportsYouthSession.sportsLoading)
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            if (target.startsWith(SportsYouthSchema.NAV_PICK_SPORT_PREFIX)) {
                YouthTeamEditState.sport = target.removePrefix(SportsYouthSchema.NAV_PICK_SPORT_PREFIX)
                supportFragmentManager.popBackStack()
                refreshSportsScreens()
                true
            } else {
                false
            }
        }
    )
    showFragment(fragment, "sports_youth_sport")
}

private fun SettingsActivity.saveYouthTeamDraft() {
    val state = YouthTeamEditState
    if (state.saving) {
        Log.i(TAG_YOUTH, "SPORTS-YOUTH: save ignored — one is already out")
        return
    }
    val draft = state.toDraftJson()
    state.saving = true
    if (!dispatchYouth("save", YOUTH_NO_CHANGE) { YouthScripts.save(it, draft) }) state.saving = false
    refreshSportsScreens()
}

private fun SettingsActivity.confirmRemoveYouthTeam() {
    val id = YouthTeamEditState.teamId ?: return
    if (YouthTeamEditState.saving) return
    showStyledConfirmDialog(
        title = "Remove ${YouthTeamEditState.name.ifEmpty { "this team" }}?",
        message = SportsYouthSchema.REMOVE_NOTE,
        confirmLabel = "Remove",
        isDestructive = true
    ) {
        YouthTeamEditState.saving = true
        if (!dispatchYouth("remove", YOUTH_NO_CHANGE) { YouthScripts.remove(it, id) }) YouthTeamEditState.saving = false
        refreshSportsScreens()
    }
}

/** Back with unsaved edits: Save / Discard / Cancel, the Family form's dialog. */
private fun SettingsActivity.handleYouthEditBack(snapshot: YouthTeamEditState.Snapshot): Boolean {
    if (YouthTeamEditState.saving || !YouthTeamEditState.isDirtyFrom(snapshot)) return false
    val dialogView = layoutInflater.inflate(R.layout.dialog_confirm_3, null)
    dialogView.findViewById<android.widget.TextView>(R.id.dialogTitle).text = "Save Changes?"
    dialogView.findViewById<android.widget.TextView>(R.id.dialogMessage).text = "You have unsaved changes. Save before exiting?"
    val dialog = android.app.AlertDialog.Builder(this).setView(dialogView).setCancelable(true).create()
    dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
    dialogView.findViewById<android.widget.Button>(R.id.buttonNegative).apply {
        text = "Cancel"
        setOnClickListener { dialog.dismiss() }
    }
    dialogView.findViewById<android.widget.Button>(R.id.buttonNeutral).apply {
        text = "Discard"
        setOnClickListener {
            dialog.dismiss()
            supportFragmentManager.popBackStack(YOUTH_TEAM_TAG, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        }
    }
    dialogView.findViewById<android.widget.Button>(R.id.buttonPositive).apply {
        text = "Save"
        setOnClickListener {
            dialog.dismiss()
            saveYouthTeamDraft()
        }
    }
    dialog.show()
    com.dashieapp.Dashie.halite.sidebar.dialogs.DialogHelper.applyImmersiveModeToDialog(dialog)
    com.dashieapp.Dashie.halite.sidebar.dialogs.DialogHelper.setDefaultFocusOnCancel(dialogView)
    return true
}

/**
 * Board **A2** — every game, grouped and headed by JS.
 *
 * ⚠️ READ-ONLY, so it is not gated on `TEAM_PAGE_WIRED`: there is nothing here to refuse. It re-reads on
 * entry because a commit or a removal elsewhere can have changed the list since the page was fetched.
 */
private fun SettingsActivity.showTeamGamesScreen() {
    TeamPageSession.teamId?.let { loadTeamPageFromJs(it) }
    val fragment = SchemaSettingsFragment.create(
        schemaProvider = { SportsYouthTeamPageSchema.createGamesScreen(TeamPageSession.page) },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry
    )
    showFragment(fragment, "sports_youth_team_games")
}

/**
 * A1's "Add to another calendar" chooser.
 *
 * ⚖️ THE CHOICE IS THE CONFIRMATION, and `team-page-prompts.js` says why: adding games to a calendar the
 * household just picked is not destructive and is undone by the Remove beside it. So picking a row acts —
 * there is no second ask — and the screen pops first so the progress sheet is not stacked on a chooser the
 * household has finished with.
 */
private fun SettingsActivity.showTeamAddCalendarScreen() {
    val fragment = SchemaSettingsFragment.create(
        schemaProvider = { SportsYouthTeamPageSchema.createAddCalendarScreen(TeamPageSession.page) },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            if (target.startsWith(SportsYouthTeamPageSchema.NAV_PICK_ADD_CALENDAR_PREFIX)) {
                val calendarId = target.removePrefix(SportsYouthTeamPageSchema.NAV_PICK_ADD_CALENDAR_PREFIX)
                supportFragmentManager.popBackStack()
                addTeamCalendar(calendarId)
                true
            } else {
                false
            }
        }
    )
    showFragment(fragment, "sports_youth_team_add_calendar")
}
