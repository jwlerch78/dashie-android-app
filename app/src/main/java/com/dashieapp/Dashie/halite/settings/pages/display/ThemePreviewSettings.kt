package com.dashieapp.Dashie.halite.settings.pages.display

import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.schemas.SportsPageSchema
import com.dashieapp.Dashie.halite.settings.pages.sports.applySportsCatalogue
import com.dashieapp.Dashie.halite.settings.sportsDelegateOrDrop

/**
 * Settings → Display → Theme → **Preview a team theme**.
 *
 * John, 2026-09-16: *"I wonder if we should enable users to select a team theme even when the schedule is not
 * loaded. This would be useful for us for debugging and seeing the themes live."* Structure approved by O,
 * 2026-09-17, with Thread I's written agreement to share its pickers (I-SPORTS-CATALOGUE-EXPANSION §4).
 *
 * ── THE SCREENS ARE THREAD I'S, PARAMETERISED — NOT COPIED ───────────────────────────────────────────────
 * `SportsPageSchema.createLeaguePickerScreen` / `createTeamPickerScreen` render both this page and the Sports
 * page. I added `target` / `leagueTarget` / `isChecked` for exactly this (`b23e5a0a`); the difference between
 * the two callers is the navigate target and the tick, nothing else. A second copy of a grouped, hoisted
 * ~900-row picker is the hand-mirror the seam rule exists to prevent, and it would drift the week college
 * basketball lands. **Do not add an `if (preview)` branch to the schema builder** — that is I's condition and
 * it is the line between "one screen, two callers" and "two screens that used to agree".
 *
 * ── A PREVIEW IS NOT A FOLLOW ────────────────────────────────────────────────────────────────────────────
 * Tapping a row here paints the theme and nothing else: no `sports.teams` write, no calendar subscribe, no
 * sync. The state lives in JS (`game-day-preview.js`, `dashie-gameday-preview`), which is also what survives
 * a reload and what the sign-out sweep clears. **There is deliberately no Kotlin pref mirroring it** — two
 * stores for one fact is the defect, and the one that paints is the one that should own it.
 */

/** What is previewed right now, as JS last answered. Read for the tick and for the "Stop preview" row. */
internal object ThemePreviewState {
    /** `league to teamKey`, or null when nothing is previewed. */
    @Volatile
    var team: Pair<String, String>? = null
}

private const val TAG = "ThemePreview"

/**
 * The two navigate targets this page BUILDS and PARSES, each written once.
 *
 * O's triage rule (2026-09-17), and the reason these are constants rather than literals: a format built in one place
 * and parsed in another is a mirror even when both places are Kotlin — the same defect as I's `/g/` calendar id, and
 * tier-1 ELIMINATE beats a registry row. The build side (`leagueTarget` / `target` handed to Thread I's pickers) and
 * the parse side (this file's `navigationCallback`s) now read the SAME constant, so there is nothing to drift.
 * The two field-less route names (`ext:theme_preview_leagues` / `…_stop`) stay plain literals in the schema and the
 * factory, exactly like every other Display route (`ext:sleep_page`, …): no fields, so nothing to get wrong quietly.
 */
private const val PREVIEW_TEAMS_TARGET = "ext:preview_teams:"
private const val PREVIEW_TEAM_THEME_TARGET = "ext:preview_team_theme:"

/** The league list, then a team list per league — both I's screens, pointed at this page's targets. */
internal fun SettingsActivity.showThemePreviewLeagueScreen() {
    loadPreviewCatalogue(null)
    val fragment = SchemaSettingsFragment.create(
        schemaProvider = {
            SportsPageSchema.createLeaguePickerScreen(
                leagues = sportsLeagues,
                // No "Your teams" hoist here: this page is not about what the household follows, and a
                // previewed team is not a roster member. The rows are the leagues.
                chosen = emptyList(),
                isLoading = sportsTeamsLoading,
                leagueTarget = { league -> "$PREVIEW_TEAMS_TARGET$league" }
            )
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            if (target.startsWith(PREVIEW_TEAMS_TARGET)) {
                showThemePreviewTeamScreen(target.removePrefix(PREVIEW_TEAMS_TARGET))
                true
            } else {
                false
            }
        }
    )
    showFragment(fragment, "theme_preview_leagues", addToBackStack = true)
}

internal fun SettingsActivity.showThemePreviewTeamScreen(league: String) {
    // Narrowed on purpose (I's `leagueId`, `7498efe3d`): the no-arg form returns every league and computes
    // `alreadySubscribed`, which enumerates every calendar on every Google account. This page needs neither,
    // and it opens often — a "temporary" fat call here is the kind that becomes permanent.
    loadPreviewCatalogue(league)
    val fragment = SchemaSettingsFragment.create(
        schemaProvider = {
            SportsPageSchema.createTeamPickerScreen(
                leagueName = sportsLeagues.find { it.first == league }?.second ?: "Teams",
                teams = sportsTeams[league].orEmpty(),
                groups = sportsGroups[league].orEmpty(),
                // `selected` still drives I's hoisting, so followed teams sit on top here too — which is what
                // someone previewing wants first. The TICK is the previewed team, not the followed ones.
                selected = com.dashieapp.Dashie.halite.HalitePreferences(this)
                    .sports.selectedTeams().toSet(),
                isLoading = sportsTeamsLoading,
                target = { l, k -> "$PREVIEW_TEAM_THEME_TARGET$l:$k" },
                isChecked = { l, k -> ThemePreviewState.team == (l to k) }
            )
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            if (target.startsWith(PREVIEW_TEAM_THEME_TARGET)) {
                val rest = target.removePrefix(PREVIEW_TEAM_THEME_TARGET)
                // Split on the FIRST colon only — the same rule as the follow target, for the same reason:
                // a teamKey does not contain one today, and splitting on all of them would truncate silently.
                val idx = rest.indexOf(':')
                if (idx > 0) previewTeamTheme(rest.substring(0, idx), rest.substring(idx + 1))
                true
            } else {
                false
            }
        }
    )
    showFragment(fragment, "theme_preview_teams", addToBackStack = true)
}

/** Ask the dashboard to paint a team's game-day theme now. Optimistic tick, corrected by the read-back. */
internal fun SettingsActivity.previewTeamTheme(league: String, teamKey: String) {
    ThemePreviewState.team = league to teamKey
    evalGameDay("window.dashieGameDay.previewTeam(${jsString(league)}, ${jsString(teamKey)})") { ok ->
        if (ok != "true") {
            // A refusal is not a paint: the tick must not claim a theme the dashboard declined (a non-alpha
            // account, or a team with no stored colours). JS says so loudly in its own log.
            ThemePreviewState.team = null
            android.util.Log.w(TAG, "DROP: preview refused by the dashboard for $league:$teamKey; tick cleared")
        }
        runOnUiThread { refreshThemePreviewScreens() }
    }
}

/** Stop previewing — the ordinary game-day rules decide again (usually: nothing painted). */
internal fun SettingsActivity.stopThemePreview() {
    ThemePreviewState.team = null
    evalGameDay("window.dashieGameDay.stopPreview()") { runOnUiThread { refreshThemePreviewScreens() } }
}

/** Read what JS is previewing, so a screen opened later shows the truth rather than this process's memory. */
internal fun SettingsActivity.loadThemePreviewState(onDone: () -> Unit = {}) {
    evalGameDay("JSON.stringify(window.dashieGameDay.previewingTeam())") { raw ->
        val key = raw?.trim('"')?.takeIf { it.isNotEmpty() && it != "null" }
        // The league is not part of the answer (JS stores it, the paint does not need it back), so a tick is
        // matched on the team key alone when the pair's league is unknown.
        ThemePreviewState.team = key?.let { k -> ThemePreviewState.team?.takeIf { it.second == k } ?: ("" to k) }
        runOnUiThread { onDone() }
    }
}

private fun SettingsActivity.refreshThemePreviewScreens() {
    supportFragmentManager.fragments.forEach { (it as? SchemaSettingsFragment)?.refresh() }
}

/**
 * One league of the catalogue, or all of it when `league` is null. Reuses Thread I's parser and the same
 * activity state its own screens render from, so the two pages cannot disagree about what a league contains.
 */
private fun SettingsActivity.loadPreviewCatalogue(league: String?) {
    sportsTeamsLoading = true
    sportsDelegateOrDrop(site = "loadPreviewCatalogue", lost = "the team-catalogue answer listener")?.let { d ->
        d.onSportsTeamsLoaded = { json -> applySportsCatalogue(json) }
    }
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        android.util.Log.w(TAG, "DROP: loadPreviewCatalogue — no dashboard WebView; the preview picker will " +
            "render EMPTY (not a 'no teams exist' result)")
        sportsTeamsLoading = false
        return
    }
    val arg = if (league.isNullOrEmpty()) "" else jsString(league)
    wv.post {
        wv.evaluateJavascript(
            """
            (async () => {
                try {
                    // FULL name, never an alias — lint:bridge-members greps these literals for
                    // `dashieSports.<method>(` and cannot follow a local binding.
                    if (!window.dashieSports) {
                        window.DashieNative.onSportsError('Sports bridge not initialized');
                        return;
                    }
                    const cat = await window.dashieSports.listTeamCatalogue($arg);
                    window.DashieNative.onSportsTeamsLoaded(JSON.stringify(cat));
                } catch (e) {
                    window.DashieNative.onSportsError(e.message || 'Failed to load teams');
                }
            })()
            """.trimIndent(), null
        )
    }
}

/** Evaluate against the dashboard WebView, or drop LOUDLY — a silent no-op here reads as "preview is broken". */
private fun SettingsActivity.evalGameDay(js: String, onResult: (String?) -> Unit = {}) {
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        android.util.Log.w(TAG, "DROP: $js — no dashboard WebView; nothing was previewed")
        onResult(null)
        return
    }
    wv.post {
        // FULL name on purpose: lint:bridge-members greps for `dashieGameDay.<method>(` literals.
        wv.evaluateJavascript("(function(){ try { return $js; } catch (e) { return 'false'; } })()") { onResult(it) }
    }
}

private fun jsString(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
