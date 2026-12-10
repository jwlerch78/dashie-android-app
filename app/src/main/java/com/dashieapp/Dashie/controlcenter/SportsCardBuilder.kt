package com.dashieapp.Dashie.controlcenter

import com.dashieapp.Dashie.halite.preferences.SportsPreferences

/**
 * The Sports Control Center card.
 *
 * Lives in its own file rather than in [ControlCenterStateProvider] because that file is already
 * over its size budget (`file-size-gate.gradle`) — adding a fifth card builder to it pushed it
 * past the line. Extracting the new code was the honest fix; raising the baseline would have
 * spent someone else's budget on my feature.
 *
 * Prefs-only by design: it takes the mirrored [SportsPreferences] rather than reaching for a
 * provider, so the decision is a pure function of stored state with no async count to wait on.
 * That is also why there is no "Loading…" state here, unlike the calendar card — the target is a
 * persisted pref, readable synchronously, so "unknown" and "unset" cannot be confused.
 *
 * ⚠️ Its KDoc used to say this was "testable without a Context". That was never true —
 * [SportsPreferences] takes a `Context` and reads real SharedPreferences — and the claim is worth
 * correcting rather than deleting, because it is probably WHY this file went 13 days with no test
 * at all while carrying the defect below. `SportsCardBuilderTest` uses Robolectric, like its
 * siblings.
 *
 * ── 🔴 GREEN MEANS "FOLLOWING TEAMS", AND IT USED TO MEAN MORE THAN THAT ────
 * John, 2026-09-29: *"We should make it green if there are any sports teams selected."*
 *
 * Until now ON required BOTH teams AND `hasTarget` — a chosen games calendar — and otherwise the
 * card read "N teams · no games calendar set". That was correct when it was written on 2026-09-06
 * (`889bfcaf`): the games-calendar row existed and the user could set it.
 *
 * 🔴 THEN THE THING IT MEASURED WAS DELETED. On 2026-09-16 (`fc9d3da3`, §4 writer retirement,
 * John's word) the games-calendar row was retired ALONG WITH THE WRITER: nothing writes games any
 * more, because a followed team subscribes to Google's own `#sports@` calendar, which the
 * household already sees. `targetCalendarSection()` is gone; there is no control anywhere that
 * sets `targetCalendarId`.
 *
 * ⚠️ So for ten days this card graded Sports on a setting that had been deliberately removed. The
 * card could NEVER go green on any account that did not already hold a legacy value, and it told
 * the household to set something with no control — a setting retired *precisely because* the
 * sports calendars they were looking at made it unnecessary. John hit exactly this on 2026-09-29
 * with four teams followed and a grey dot.
 *
 * 📌 THE GENERAL SHAPE, worth naming: retiring a feature retires its writer and its row, but every
 * INSTRUMENT that reads its config keeps reading — and a stale instrument does not crash, it just
 * quietly reports a state nobody can leave.
 *
 * ⚠️ `sports.targetCalendarId` is deliberately NOT deleted, and neither is [SportsPreferences.hasTarget].
 * The key stays in `SETTINGS_KEY_MAP` and keeps mirroring because OLD APKs still render the retired
 * row and their writes must keep round-tripping. This card simply stops consulting it.
 *
 * ⚠️ This builder is ALPHA-GATED by its caller ([ControlCenterStateProvider.buildDashieFeatureCards]
 * filters on `hasAlphaAccess()`), not here. Do not add a gate inside it — two gates in different
 * places for one feature is how a card ends up visible for reasons nobody can trace.
 */
internal fun buildSportsCard(sports: SportsPreferences?): ControlCenterCard {
    if (sports == null) {
        return ControlCenterCard("sports", "Sports", CardStatus.OFF, "Inactive", "open-sports")
    }
    val teamPart = when (val teams = sports.selectedTeamCount) {
        0 -> null
        1 -> "1 team"
        else -> "$teams teams"
    }

    // Following at least one team IS the feature being on: the games already arrive on the
    // household's own subscribed calendars, so there is no second half left to wait for.
    return if (teamPart != null) {
        ControlCenterCard("sports", "Sports", CardStatus.ON, teamPart, "open-sports")
    } else {
        // The only OFF state that remains. "Not set up" and "No teams followed" used to be
        // separate branches, split on hasTarget; with the target retired they are one state.
        ControlCenterCard("sports", "Sports", CardStatus.OFF, "No teams followed", "open-sports")
    }
}
