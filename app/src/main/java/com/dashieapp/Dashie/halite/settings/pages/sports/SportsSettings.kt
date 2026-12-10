package com.dashieapp.Dashie.halite.settings.pages.sports

import com.dashieapp.Dashie.halite.preferences.SportsRoster
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.dialogs.AddToCalendarPrompt
import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment
import com.dashieapp.Dashie.halite.settings.schemas.SportsPageSchema

/**
 * The Sports settings page and its games-calendar picker.
 *
 * Navigation uses the `ext:` convention rather than `subScreens`, deliberately: the picker's rows
 * come from a JS round-trip that has not returned when `create()` runs, and `SchemaItem.Picker`
 * bakes its options in at schema-construction time. The codebase's answer for a runtime-loaded list
 * is a separate schema function plus an `isLoading` flag, re-created on `refresh()` — the shape
 * `CalendarPageSchema.createSelectCalendarsScreen` uses.
 */
internal fun SettingsActivity.createSportsFragment(): SchemaSettingsFragment {
    // 🔴 THE ROSTER-VERSION PROBE, RESTORED 2026-09-17 AFTER A DEVICE FINDING — and it must run on
    // every page open, because every write on this page is gated on its answer.
    //
    // `loadSportsDataForTargetPicker()` was here and was removed on 2026-09-16 (§4) because it fetched the
    // writable-calendar list for the retired games-calendar row. It also, incidentally, made the ONLY
    // reachable call to `probeSportsRosterVersion()` — and nothing said so, in the comment that
    // replaced it or anywhere else. The remaining caller is `showSportsTargetPickerScreen`, which
    // §4 made unreachable from this page.
    //
    // ⇒ `sportsJsRosterVersion` stayed at its initial 0, so `sportsJsUnderstandsRosterV2()` was
    // PERMANENTLY FALSE, so every roster write fell into the old-JS pre-flight. And that pre-flight
    // refuses any roster carrying authored fields — which a household with a kids' team ALWAYS does
    // (`SportsRosterTest.aYouthEntryAloneMakesTheOldFilterLoseSomething`). Measured on John's Samsung
    // at vc245: a tap on the new Game Day Teams screen produced `DROP: toggleGameDayTeam — dashboard
    // JS predates roster v2 … refusing`, with no probe line anywhere in the log. The same gate sits in
    // `toggleSportsTeam`, so FOLLOWING AND UNFOLLOWING WERE REFUSED TOO.
    //
    // ⚠️ SCOPE, CORRECTED 2026-09-17 (O caught me over-stating it, and I verified the correction at source):
    // **vc244 and vc245 ONLY** — two internal letter builds, on my desk and John's Samsung. I first wrote "vc244
    // and every build before it", which was wrong and would have sent someone chasing a store-build defect that
    // does not exist. At vc243 / 1.1.3, the build in the store, `loadSportsDataForTargetPicker()` is still the FIRST
    // statement of `createSportsFragment` (`git show release/1.1.3-vc243:…/SportsSettings.kt` line 18, with its
    // second call at :187 in the target picker), so the probe is reached on page entry and the shipped build is
    // unaffected.
    //
    // The probe alone is what this page needs: one `evaluateJavascript`, no calendar fetch.
    probeSportsRosterVersion()
    loadDetectedTeamsFromJs()
    // The sport labels and players for the Kids' teams sublabels; the rows themselves come from the roster mirror.
    loadYouthSportsFromJs()
    loadYouthPlayersFromJs()
    // The pickable children for the "Who plays" row and its picker. Household-wide, so one read serves every
    // team screen — and it is fetched HERE rather than lazily, because the row's own value names the children.
    loadYouthKidsFromJs()
    // The "When you remove a team" row's label. ⚖️ John, 2026-11-16: the remembered answer *"should be
    // changeable in settings"*.
    //
    // 🔴 `registerUnfavoriteDisplay(...)` REMOVED 2026-11-17, and `SportsUnfavoriteDisplay.kt` deleted
    // with it — the "When you remove a team" row it supplied is gone (John: always ask, no remembered
    // answer). `sports.unfavoriteCalendarDisplay` is no longer a registered value key.
    // 📌 That file existed only because adding its 18 lines to `ConnectionSettingsWiring` took it from
    // 798 to 813 against a budget of 800 and failed `:app:checkFileSizes`. Deleting this does NOT hand
    // that headroom back to anyone — the file was already full before the unit and is untouched by it —
    // but the lesson it recorded stands and is worth keeping where someone will meet it: that file is at
    // its ceiling because it is a grab-bag of every feature's provider, so a feature's own registration
    // belongs in the feature's package, exactly as CLAUDE.md rules for MainActivity callbacks.
    return SchemaSettingsFragment.create(
        schemaProvider = {
            SportsPageSchema.create(
                kids = com.dashieapp.Dashie.halite.settings.schemas.SportsYouthSchema.kidsTeamsSection(
                    com.dashieapp.Dashie.halite.HalitePreferences(this).sports.roster(), SportsYouthSession.sports,
                    SportsYouthSession.players
                ),
                detected = sportsDetected
            )
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            when {
                target == "ext:sports_target_picker" -> { showSportsTargetPickerScreen(); true }
                target == "ext:sports_leagues" -> { showSportsLeaguePickerScreen(); true }
                // The "Found on your Google account" rows carry the PICKER's toggle target — one
                // write path for the roster, never a second. On a SUCCESSFUL follow the offer is
                // spent, so the row goes: leaving it would invite a second tap that UNFOLLOWS the
                // team just followed (and unsubscribes its Google calendar). Only on success —
                // `toggleSportsTeam` refuses loudly (Toast + DROP) when it cannot write, and
                // dropping the row then would hide the failure behind a row that looks handled.
                // The re-opener for the sports-data notice (`SportsDataNotice`). Always shows, unlike the
                // first-follow trigger — that is the point of having a link at all.
                target == "ext:sports_data_notice" -> {
                    showSportsDataNotice()
                    true
                }
                target.startsWith("ext:toggle_sports_team:") -> {
                    val rest = target.removePrefix("ext:toggle_sports_team:")
                    // Split on the FIRST colon only — a teamKey never contains one, but splitting
                    // on all of them would silently truncate if that ever changed.
                    val idx = rest.indexOf(':')
                    if (idx > 0) {
                        val league = rest.substring(0, idx)
                        val teamKey = rest.substring(idx + 1)
                        if (toggleSportsTeam(league, teamKey)) {
                            sportsDetected = sportsDetected.filterNot {
                                it.league == league && it.teamKey == teamKey
                            }
                            refreshSportsScreens()
                        }
                    }
                    true
                }
                // `NAV_UNFAVORITE` branch REMOVED 2026-11-17 with the row and the screen it opened.
                // The route is now unemittable: the schema that produced it and this handler ship in the
                // same APK, so there is no cached caller to strand (unlike `sports.targetCalendarId`,
                // whose route is deliberately kept reachable).
                target == SportsPageSchema.NAV_GAMEDAY_TEAMS -> { showGameDayTeamsScreen(); true }
                target == com.dashieapp.Dashie.halite.settings.schemas.SportsYouthSchema.NAV_NEW -> { showYouthTeamEditor(null); true }
                target.startsWith(com.dashieapp.Dashie.halite.settings.schemas.SportsYouthSchema.NAV_TEAM_PREFIX) -> {
                    showYouthTeamEditor(target.removePrefix(com.dashieapp.Dashie.halite.settings.schemas.SportsYouthSchema.NAV_TEAM_PREFIX))
                    true
                }
                else -> false
            }
        }
    )
}

internal fun SettingsActivity.showSportsLeaguePickerScreen() {
    loadSportsTeamsFromJs()
    val fragment = SchemaSettingsFragment.create(
        schemaProvider = {
            SportsPageSchema.createLeaguePickerScreen(
                leagues = sportsLeagues,
                // Resolved against the loaded catalogue rather than rendered from the stored keys:
                // the roster holds `{league, teamKey}`, and a raw key is not a team NAME. A team
                // whose league has not loaded yet is simply absent for that moment, which is why
                // this is recomputed on every `refresh()` rather than captured once.
                chosen = com.dashieapp.Dashie.halite.HalitePreferences(this)
                    .sports.selectedTeams().toSet().let { sel ->
                        sportsTeams.values.flatten().filter { t -> sel.contains(t.league to t.teamKey) }
                    },
                isLoading = sportsTeamsLoading,
                // ⚖️ John, 2026-11-17: a followed team's row is a way INTO its own screen, where the
                // calendar toggle and "Remove from favorites" live. Unconditional here because every row
                // in this screen's "Your teams" section is followed by construction — `chosen` is built
                // from the selection two lines up. The LEAGUE rows below it use `leagueTarget`, not this.
                target = ::proTeamTarget,
                followedStyle = proTeamFollowedStyle()
            )
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            when {
                target.startsWith("ext:sports_teams:") -> {
                    showSportsTeamPickerScreen(target.removePrefix("ext:sports_teams:"))
                    true
                }
                // 🔴 THE "Your teams" ROWS NOW OPEN THE TEAM'S SCREEN instead of unfollowing on the tap
                // (John, 2026-11-17). The unfollow moved to that screen, behind an ask.
                // ⚠️ The toggle branch below STAYS REACHABLE and must: the "Found on your Google account"
                // rows on the Sports page carry the same route, and so does a page cached before this
                // change. It is not dead code.
                target.startsWith("ext:sports_pro_team:") -> {
                    val rest = target.removePrefix("ext:sports_pro_team:")
                    val idx = rest.indexOf(':')
                    if (idx > 0) showProTeamScreen(rest.substring(0, idx), rest.substring(idx + 1))
                    else android.util.Log.w(TAG_SPORTS, "DROP: sports_pro_team route has no team — '$target'")
                    true
                }
                target.startsWith("ext:toggle_sports_team:") -> {
                    val rest = target.removePrefix("ext:toggle_sports_team:")
                    val idx = rest.indexOf(':')
                    if (idx > 0) toggleSportsTeam(rest.substring(0, idx), rest.substring(idx + 1))
                    true
                }
                else -> false
            }
        }
    )
    showFragment(fragment, "sports_leagues", addToBackStack = true)
}

internal fun SettingsActivity.showSportsTeamPickerScreen(league: String) {
    val fragment = SchemaSettingsFragment.create(
        schemaProvider = {
            // 🔴 READ ONCE AND CLOSED OVER, because `target` below must ask the SAME question the
            // hoisting asked. Re-reading inside the closure would let the two disagree mid-draw.
            val selected = com.dashieapp.Dashie.halite.HalitePreferences(this)
                .sports.selectedTeams().toSet()
            SportsPageSchema.createTeamPickerScreen(
                leagueName = sportsLeagues.find { it.first == league }?.second ?: "Teams",
                teams = sportsTeams[league].orEmpty(),
                groups = sportsGroups[league].orEmpty(),
                selected = selected,
                isLoading = sportsTeamsLoading,
                // 🔴 IT BRANCHES, UNLIKE THE LEAGUE PICKER'S, AND IT HAS TO. `target` is handed to EVERY
                // section on this screen — the hoisted "Your teams" one AND the conference catalogues
                // below it. An unconditional `::proTeamTarget` would make a CATALOGUE row open a team
                // screen for a team the household does not follow, which is also the only way to follow
                // one: the screen would become unreachable-by-design and following would break entirely.
                // The closure can decide because it holds `selected`, which is the same set that decides
                // the hoisting.
                target = { l, k ->
                    if (selected.contains(l to k)) proTeamTarget(l, k) else SportsPageSchema.followTarget(l, k)
                },
                followedStyle = proTeamFollowedStyle()
            )
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            // league:teamKey — split on the FIRST colon only; a teamKey never contains one, but
            // splitting on all of them would silently truncate if that ever changed.
            when {
                target.startsWith("ext:sports_pro_team:") -> {
                    val rest = target.removePrefix("ext:sports_pro_team:")
                    val idx = rest.indexOf(':')
                    if (idx > 0) showProTeamScreen(rest.substring(0, idx), rest.substring(idx + 1))
                    else android.util.Log.w(TAG_SPORTS, "DROP: sports_pro_team route has no team — '$target'")
                    true
                }
                // STILL REACHABLE and still the only way to FOLLOW a team: a catalogue row carries this.
                target.startsWith("ext:toggle_sports_team:") -> {
                    val rest = target.removePrefix("ext:toggle_sports_team:")
                    val idx = rest.indexOf(':')
                    if (idx > 0) toggleSportsTeam(rest.substring(0, idx), rest.substring(idx + 1))
                    true
                }
                else -> false
            }
        }
    )
    showFragment(fragment, "sports_team_picker", addToBackStack = true)
}

/**
 * Add or remove one team.
 *
 * 🔴 The checkmark moves only if the write actually dispatched. `CalendarSettings.kt:88` cost a
 * real user 35 minutes of toggling a switch against a list that never changed; the lesson recorded
 * there is that optimistic UI which cannot observe failure is a lie. [setSelectedTeams] returns
 * false when the WebView is gone, and this leaves prefs untouched in that case — the authoritative
 * value comes back down through SETTINGS_KEY_MAP's `setSportsTeams` push either way.
 */
/**
 * ⚠️ `teamName` IS FOR THE ADD ASK'S TITLE ONLY, and every caller currently passes nothing — which is
 * correct, not a TODO. A pro team's display name lives in the JS catalogue, not the roster, and the
 * `ext:toggle_sports_team:<league>:<teamKey>` nav target carries neither.
 *
 * 🔴 THE ONE PLACE A NAME IS AVAILABLE IS THE ONE PLACE THE ASK CANNOT FIRE, and this is worth stating
 * because the obvious "improvement" is to thread it through from there. `DetectedTeam.name` exists on the
 * "Found on your Google account" rows — but a detected team is, by definition, one whose calendar the
 * household ALREADY has, so `alreadyOnGoogle` is true and the ask is skipped. ⇒ passing that name would
 * add a parameter that can never reach the dialog.
 * 📌 So native always shows the dialog's BARE title today. That form is written for exactly this case and
 * is not a degraded fallback. Give this a real name only when a catalogue lookup exists on this side.
 */
internal fun SettingsActivity.toggleSportsTeam(
    league: String,
    teamKey: String,
    teamName: String? = null
): Boolean {
    val prefs = com.dashieapp.Dashie.halite.HalitePreferences(this).sports

    // 🔴 READ THE ROSTER, NEVER A LIST OF PAIRS. `List<Pair<league, teamKey>>` cannot represent a
    // youth team, so building the new selection out of pairs drops every youth entry, its colours,
    // `memberId` and the `youthSlot` — on a perfectly SUCCESSFUL parse, no corruption required.
    // The old code did exactly that and then sent the result through a door that REPLACES the
    // stored value.
    val entries = when (val r = prefs.roster()) {
        is SportsRoster.Result.Ok -> r.entries
        is SportsRoster.Result.Refused -> {
            // Refused ≠ empty. An empty roster means "follows nobody" and a toggle is fine; a
            // refused one means this build cannot read what is stored, and writing anything at all
            // would replace a roster we could not even parse.
            android.util.Log.w(
                TAG_SPORTS,
                "DROP: toggleSportsTeam — roster unreadable (${r.reason}); refusing to write. " +
                    "Writing here would replace a roster this build cannot read."
            )
            android.widget.Toast.makeText(
                this, "Can't change teams — this app version can't read your team list",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return false
        }
    }

    // 🔴 ASKED BEFORE THE WRITE, because after it there is nothing left to compare. The sports-data
    // notice fires on a FOLLOW and must never fire on an unfollow, and this is one function for both
    // directions — so the direction is derived here, from the roster as it stands, using the same
    // membership predicate `withProToggled` uses (`SportsRoster.followsPro`).
    val wasFollowing = SportsRoster.followsPro(entries, league, teamKey)

    // 🔴 READ BEFORE THE WRITE, AND BEFORE THE DETECTED LIST IS FILTERED — both halves matter.
    // ⚖️ John, 2026-11-18: *"I think an ask before putting the events on the calendar makes sense."* So a
    // NEW follow starts with its games OFF and goes on only on a yes. The one exemption is a team whose
    // Google calendar the household ALREADY HAS — the "Found on your Google account" rows: defaulting
    // those off would HIDE A CALENDAR THEY ALREADY HAD (a regression, not a new default), and asking
    // about games already sitting there is a question with no subject.
    // ⚠️ `sportsDetected` is filtered further down this flow (the just-followed team is removed from the
    // section), so a read taken afterwards reports "not detected" for EVERY team just followed and the
    // exemption would never fire — a silent always-hide, indistinguishable from the feature working.
    // That is why this sits beside `wasFollowing`, whose own comment gives the same reason.
    val alreadyOnGoogle = sportsDetected.any { it.league == league && it.teamKey == teamKey }

    val toggled = SportsRoster.withProToggled(entries, league, teamKey)
    // The policy lives HERE, not in the roster editor and not in `proEntry` — see
    // `SportsRoster.withCalendarOff`'s KDoc for why a default in the factory would hide every game for
    // every household still on a v1 roster.
    val next = if (!wasFollowing && !alreadyOnGoogle) {
        android.util.Log.i(
            TAG_SPORTS,
            "SPORTS: new follow $league:$teamKey starts with its games OFF the calendar; " +
                "the household is asked before anything reaches Google"
        )
        SportsRoster.withCalendarOff(toggled, league, teamKey)
    } else {
        if (!wasFollowing) {
            android.util.Log.i(
                TAG_SPORTS,
                "SPORTS: new follow $league:$teamKey is ALREADY on this household's Google account; " +
                    "not hidden and not asked"
            )
        }
        toggled
    }

    // ⚠️ COMPAT PRE-FLIGHT, and it must happen BEFORE the write. On JS older than roster v2 the
    // bridge silently strips what it does not understand and still answers `ok:true`, so there is
    // nothing to detect afterwards. Scoped deliberately: only refuse when THIS roster actually
    // carries something that filter would lose — an all-pro roster with no overrides round-trips
    // losslessly and must keep working on old JS.
    if (!sportsJsUnderstandsRosterV2()) {
        val loss = SportsRoster.oldFilterWouldLose(next)
        if (loss != null) {
            android.util.Log.w(
                TAG_SPORTS,
                "DROP: toggleSportsTeam — dashboard JS predates roster v2 and $loss; refusing."
            )
            android.widget.Toast.makeText(
                this, "Can't change teams until the dashboard updates — some of your teams " +
                    "would be lost", android.widget.Toast.LENGTH_LONG
            ).show()
            return false
        }
    }

    if (!setSelectedTeams(next)) return false

    // Optimistic, but only past the dispatch guard above. JS remains the owner and its push
    // overwrites this the moment it lands. Mirrors the FULL roster — never a re-authored subset.
    prefs.selectedTeamsJson = SportsRoster.serialize(next)
    refreshSportsScreens()

    // 🔴 AFTER THE WRITE SUCCEEDED, AND IN THE SHARED PATH — not in either handler. Both
    // `ext:toggle_sports_team:` sites call this one function (deliberately: two writers for one roster is
    // how a selection starts disagreeing with itself), so hooking here gives the league picker AND the
    // "Found on your Google account" rows the notice without a second call site to keep in step.
    // ⚠️ AFTER, never before: every early `return false` above is a refusal that already says so loudly
    // (Toast + DROP), and a modal in front of one would hide a real failure behind a dialog that looks
    // handled.
    // ⚖️ John, 2026-11-18: *"I think an ask before putting the events on the calendar makes sense."* The
    // games are already OFF by now (the `withCalendarOff` above), so this is a real question rather than
    // a notification — and the same shared-path reasoning as the notice applies: both
    // `ext:toggle_sports_team:` sites reach this one function, so hooking here covers the league picker
    // AND the detected rows.
    val askIsOwed = !wasFollowing && !alreadyOnGoogle
    val ask = {
        val entry = org.json.JSONArray().put(
            org.json.JSONObject()
                .put("id", "$league:$teamKey")
                .put("kind", SportsRoster.KIND_PRO)
                .put("league", league)
                .put("teamKey", teamKey)
        )
        AddToCalendarPrompt.offer(this, teamName, entry.toString())
    }

    // 🔴 CHAINED, NOT STACKED, AND NOT SKIPPED EITHER. Both this and the first-follow sports-data notice
    // fire on a new follow, and the notice fires at most ONCE PER DEVICE — so the collision is exactly a
    // household's FIRST follow. Two modals on top of each other is the worst possible first impression;
    // but SKIPPING the ask there (the first version of this, 2026-11-18) is worse, for three reasons that
    // are O's and are right:
    //   1. it is a SILENT DROP OF A DECISION — the log is for us, the household gets nothing;
    //   2. once-per-device means the hole is GUARANTEED for every new household and IMPOSSIBLE for every
    //      established one, so it is invisible to everyone testing with an existing account — the row-115
    //      shape, a defect reachable only on the surface none of us occupies;
    //   3. it inverts the ruling on the one follow that matters most: following would quietly put NOTHING
    //      on the calendar and not ask, and "recoverable from the team's own screen" assumes a household
    //      who was never told there was a question.
    // ⇒ the ask runs when the notice is GONE. `showStyledNoticeDialog` grew an optional `onDismiss`
    // (default null, so its one other caller is untouched) wired to `setOnDismissListener` rather than the
    // button, because the notice is cancelable and Back must not swallow the chained ask.
    val noticeShown = maybeShowSportsDataNoticeOnFollow(
        followed = !wasFollowing,
        onDismiss = if (askIsOwed) ask else null
    )
    if (askIsOwed && !noticeShown) {
        // The ordinary path: no notice in the way, so ask immediately.
        ask()
    } else if (askIsOwed) {
        android.util.Log.i(
            TAG_SPORTS,
            "SPORTS: add-to-calendar ask for $league:$teamKey is CHAINED behind the first-follow " +
                "sports-data notice; it opens when that notice is dismissed"
        )
    }
    return true
}

internal fun SettingsActivity.showSportsTargetPickerScreen() {
    // Re-ask on entry: the list can have changed since the page opened (an account was added on
    // another screen), and a stale picker would offer a calendar that is no longer writable.
    loadSportsDataForTargetPicker()
    val fragment = SchemaSettingsFragment.create(
        schemaProvider = {
            SportsPageSchema.createTargetPickerScreen(
                calendars = sportsCalendars,
                currentId = com.dashieapp.Dashie.halite.HalitePreferences(this).sports.targetCalendarId,
                isLoading = sportsLoading
            )
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            if (target.startsWith("ext:pick_sports_calendar:")) {
                val prefixedId = target.removePrefix("ext:pick_sports_calendar:")
                val name = sportsCalendars.find { it.prefixedId == prefixedId }?.name ?: ""
                setSportsTargetCalendar(prefixedId, name)
                true
            } else {
                false
            }
        }
    )
    showFragment(fragment, "sports_target_picker", addToBackStack = true)
}

// ── Which teams may theme the dashboard (John, 2026-09-17) ──────────────────

/**
 * The Game Day Teams screen: every followed team, ticked when it may drive the theme on its own.
 *
 * ⚠️ The pro rows need the CATALOGUE, not just the roster — a roster entry holds `{league, teamKey}`
 * and a raw key is not a team name — so this re-asks on entry and shows "Loading…" until it returns,
 * exactly as the league picker's `chosen` list does. Kids' teams carry their own `name` in the
 * roster and need no round trip.
 */
// 🔴 `showUnfavoriteActionScreen()` DELETED 2026-11-17 with the row that opened it and the schema that
// drew it (John: always ask, so there is no remembered answer to change). ~47 lines.
//
// 📌 TWO THINGS IT KNEW THAT THE NEXT WRITE ON THIS PAGE STILL NEEDS, so they are not lost with it:
//   · THE MIRROR IS WRITTEN ONLY WHEN THE CALL WENT OUT. `pushUnfavoriteActionToJs` returns false when
//     there is no dashboard WebView, and writing `SportsPreferences` anyway would leave a row ticking an
//     answer `user_settings` never received — which the next boot silently undoes, so the household
//     concludes the setting does not stick and nothing in the log names why.
//   · AND THEN OPTIMISTICALLY ON SUCCESS, because `true` means DISPATCHED, not SAVED; the real answer
//     arrives via `onSportsError` → `deliverSportsError`. The alternative — a row that does not move
//     until the round trip lands — reads as a dead control on a slow tablet.
// `setSelectedTeams` and the Event Theme interceptor both still follow that pair.

internal fun SettingsActivity.showGameDayTeamsScreen() {
    loadSportsTeamsFromJs()
    val fragment = SchemaSettingsFragment.create(
        schemaProvider = {
            val rows = gameDayTeamRows()
            SportsPageSchema.createGameDayTeamsScreen(
                teams = rows.first,
                off = rows.second,
                // Only the PRO names need the catalogue, so a roster of kids' teams alone must not
                // sit on "Loading…" forever: this is the same condition the league picker uses, and
                // it is false once the round trip lands either way.
                isLoading = sportsTeamsLoading && rows.first.isEmpty()
            )
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            if (target.startsWith(SportsPageSchema.NAV_TOGGLE_GAMEDAY)) {
                toggleGameDayTeam(target.removePrefix(SportsPageSchema.NAV_TOGGLE_GAMEDAY))
                true
            } else {
                false
            }
        }
    )
    showFragment(fragment, "sports_gameday_teams", addToBackStack = true)
}

/**
 * The rows for [showGameDayTeamsScreen]: `(id to display name)` in ROSTER order, plus the ids that
 * are de-selected.
 *
 * Roster order rather than alphabetical on purpose — it is the household's own priority order, the
 * same order the team list shows, and re-sorting here would make the two screens disagree about
 * which team is "first".
 *
 * A pro entry whose league has not loaded yet is ABSENT rather than rendered as a bare key (the rule
 * `createLeaguePickerScreen`'s `chosen` already follows); the `youthSlot` is absent because it is a
 * position, not a team.
 */
private fun SettingsActivity.gameDayTeamRows(): Pair<List<Pair<String, String>>, Set<String>> {
    val entries = when (val r = com.dashieapp.Dashie.halite.HalitePreferences(this).sports.roster()) {
        is SportsRoster.Result.Ok -> r.entries
        // Refused ≠ empty. An unreadable roster must not render as "you follow nobody" — the screen
        // would invite a tap that `toggleGameDayTeam` then correctly refuses.
        is SportsRoster.Result.Refused -> return emptyList<Pair<String, String>>() to emptySet()
    }
    val catalogue = sportsTeams.values.flatten()
    val rows = mutableListOf<Pair<String, String>>()
    val off = mutableSetOf<String>()
    for (i in 0 until entries.length()) {
        val o = entries.opt(i) as? org.json.JSONObject ?: continue
        val kind = (o.opt("kind") as? String) ?: SportsRoster.KIND_PRO
        if (kind == SportsRoster.KIND_YOUTH_SLOT) continue
        val id = SportsRoster.idOf(o) ?: continue
        val name = if (kind == SportsRoster.KIND_YOUTH) {
            (o.opt("name") as? String)?.takeIf { it.isNotEmpty() } ?: continue
        } else {
            val league = o.opt("league") as? String ?: continue
            val teamKey = o.opt("teamKey") as? String ?: continue
            catalogue.find { it.league == league && it.teamKey == teamKey }?.name ?: continue
        }
        rows.add(id to name)
        if (!SportsRoster.themesGameDay(o)) off.add(id)
    }
    return rows to off
}

/**
 * Flip one team's game-day participation.
 *
 * 🔴 NO NEW BRIDGE METHOD, and that is the point. This writes the WHOLE roster through
 * `setSelectedTeams`, the one door the roster already has — the same path [toggleSportsTeam] uses,
 * with the same read-refuse-preflight-write shape. A second write path for one roster is how a
 * selection starts disagreeing with itself, and the JS side needed only to stop STRIPPING the new
 * field (`team-roster.js` `normalizeEntry`).
 *
 * ⚠️ The v2 pre-flight matters MORE here, not less: `themes` is exactly the kind of field prod's old
 * `.map(t => ({league, teamKey}))` silently drops while answering `ok:true`, so on old JS this
 * refuses loudly rather than appearing to work. `oldFilterWouldLose` already catches any key outside
 * `{id, kind, league, teamKey}` — it needed no teaching about this one.
 */
internal fun SettingsActivity.toggleGameDayTeam(id: String): Boolean {
    if (id.isEmpty()) return false
    val prefs = com.dashieapp.Dashie.halite.HalitePreferences(this).sports
    val entries = when (val r = prefs.roster()) {
        is SportsRoster.Result.Ok -> r.entries
        is SportsRoster.Result.Refused -> {
            android.util.Log.w(
                TAG_SPORTS,
                "DROP: toggleGameDayTeam — roster unreadable (${r.reason}); refusing to write. " +
                    "Writing here would replace a roster this build cannot read."
            )
            android.widget.Toast.makeText(
                this, "Can't change this — this app version can't read your team list",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return false
        }
    }

    val next = SportsRoster.withGameDayToggled(entries, id)
    if (next.length() == entries.length() && next.toString() == entries.toString()) {
        // Nothing matched: the row addressed an entry that is no longer in the roster (another
        // device unfollowed it while this screen was open). Say so rather than writing a no-op.
        android.util.Log.w(TAG_SPORTS, "DROP: toggleGameDayTeam — no roster entry with id=$id; nothing written")
        return false
    }

    if (!sportsJsUnderstandsRosterV2()) {
        val loss = SportsRoster.oldFilterWouldLose(next)
        if (loss != null) {
            android.util.Log.w(
                TAG_SPORTS,
                "DROP: toggleGameDayTeam — dashboard JS predates roster v2 and $loss; refusing."
            )
            android.widget.Toast.makeText(
                this, "Can't change this until the dashboard updates",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return false
        }
    }

    if (!setSelectedTeams(next)) return false

    // Optimistic only past the dispatch guard, and the FULL roster — never a re-authored subset.
    prefs.selectedTeamsJson = SportsRoster.serialize(next)
    refreshSportsScreens()
    return true
}
