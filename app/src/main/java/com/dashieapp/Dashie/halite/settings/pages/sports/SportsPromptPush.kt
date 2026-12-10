package com.dashieapp.Dashie.halite.settings.pages.sports

import com.dashieapp.Dashie.halite.settings.SettingsActivity

/**
 * Dispatching a PROMPT'S ANSWER to the dashboard's JS — the two `window.dashieSports` calls that exist
 * only to carry what a household just chose in a native dialog.
 *
 * 🔴 EXTRACTED FROM `SportsBridgeWiring.kt` ON 2026-11-18 BECAUSE THE FILE-SIZE GATE SAID SO, and split
 * by responsibility rather than re-baselined — which the gate's own message asks for and CLAUDE.md's
 * Android bands back (a Wiring/Registry file maxes at 800; adding the second push took it to 826).
 * 📌 **Same package on purpose**, so every existing `import …pages.sports.pushUnfavoriteActionToJs`
 * keeps resolving: a Kotlin import names the package, not the file, so this move is invisible to callers
 * and the diff is a pure relocation.
 *
 * ⚠️ WHAT BOTH SHARE, and why they belong together rather than beside the wiring: each one FEATURE-DETECTS
 * its member before calling it, because a device's dashboard page can be older than the setting that
 * drives it — and a bare `?.` would swallow the call, closing the dialog while nothing happened. The
 * `onSportsError` branch is what turns that into a visible failure the dialog can keep itself open for.
 */

/**
 * Persist the household's unfavorite answer by asking JS — the write path for the Sports page's
 * "When you remove a team" row.
 *
 * ⚖️ John, 2026-11-16: the remembered answer *"should be changeable in settings"*. The value is
 * `""`/`"hide"`/`"keep"` (contracts row 268); JS owns the key in `user_settings` and pushes it back down
 * to `SportsPreferences` for this row to render.
 *
 * 🔴 RETURNS FALSE WHEN THE CALL DID NOT GO OUT, and the caller must then leave the mirror alone —
 * Debbie's rule, as `pushGameDayFlagToJs` records: optimistic UI that cannot observe failure is a lie.
 * ⚠️ TRUE MEANS DISPATCHED, NOT SAVED. The result comes back asynchronously through `onSportsError`,
 * exactly as its sibling does. Do not read `true` here as "the household's choice is stored".
 *
 * 🔴 TWO REFUSALS, NOT ONE, AND THE SECOND IS THE ONE THIS COMMENT EXISTS FOR (O's caution, 2026-11-16).
 * "No WebView" and "a WebView whose JS predates this member" are DIFFERENT states, and its sibling
 * conflates them into a single "Sports bridge not initialized". The second is a real configuration:
 * CLAUDE.md's compat section is written for old-APK-plus-new-JS, but the reverse ships too — staging is
 * Cloudflare-proxied with a ~4 h edge cache and the device holds its own HTTP cache, so a NEW APK can run
 * against a page fetched before `setUnfavoriteCalendarAction` existed. A feature detect in the JS→native
 * direction cannot cover it, because the call originates in Kotlin. Without a distinct marker the
 * household's choice is lost and the log says "bridge not initialized", which sends the next reader to
 * the boot sequence instead of to a stale page.
 *
 * ⚠️ The value is INTERPOLATED INTO A JS STRING LITERAL, so it is JSON-encoded rather than pasted: it is
 * a closed vocabulary today, but a quote reaching that template would break the script silently — the
 * `evaluateJavascript` callback is null, so a syntax error there produces no Kotlin-side symptom at all.
 * 🔴 THE JS METHOD NAME STAYS A LITERAL — `lint:bridge-members` greps Kotlin for `dashieSports.<name>(`
 * and cannot resolve an interpolated one (row 107; it sat red for four hours over exactly that).
 */
internal fun pushUnfavoriteActionToJs(value: String, teamsJson: String = "[]"): Boolean {
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        android.util.Log.w(TAG_SPORTS, "DROP: setUnfavoriteCalendarAction — no dashboard WebView; " +
            "nothing written and the row deliberately left unchanged")
        return false
    }
    val encoded = org.json.JSONObject.quote(value)
    // ⚠️ ALSO QUOTED, so the ARRAY travels as a JS string literal that JS then `JSON.parse`s — the bridge
    // method's second argument is a string by contract (row 107), for the same reason the first is.
    // Pasting the raw array in would make it a JS expression, which works until a value inside it needs
    // escaping and then fails as a syntax error with no Kotlin-side symptom (the callback is null).
    val encodedTeams = org.json.JSONObject.quote(teamsJson)
    wv.post {
        wv.evaluateJavascript(
            """
            (async () => {
                try {
                    if (!window.dashieSports) {
                        window.DashieNative.onSportsError('Sports bridge not initialized');
                        return;
                    }
                    if (typeof window.dashieSports.setUnfavoriteCalendarAction !== 'function') {
                        window.DashieNative.onSportsError('DROP: setUnfavoriteCalendarAction missing — the dashboard JS on this device is older than this setting; reload the dashboard');
                        return;
                    }
                    const r = await window.dashieSports.setUnfavoriteCalendarAction($encoded, $encodedTeams);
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
    android.util.Log.i(TAG_SPORTS, "SPORTS: setUnfavoriteCalendarAction($value) dispatched to JS")
    return true
}

/**
 * Dispatch the ADD ask's yes: clear `calendarHidden` for these teams and let JS reconcile.
 *
 * ⚖️ John, 2026-11-18: *"I think an ask before putting the events on the calendar makes sense."*
 *
 * 🔴 KOTLIN DOES NOT WRITE THE ROSTER ITSELF HERE, AND THAT IS THE POINT. It could — it owns
 * `SportsRoster.withCalendarOff` and uses it on the follow path — but clearing the flag is only half the
 * answer: the games then have to be SUBSCRIBED, and that is a Google call only the dashboard can make.
 * Doing the local half natively and leaving the remote half undone is how a household ends up with a
 * team that says "on calendar" and has no games. One member owns the whole answer (contract row 277).
 *
 * ⚠️ MIRRORS [pushUnfavoriteActionToJs] EXACTLY, including the `JSONObject.quote` on the payload: the
 * bridge method's argument is a STRING by contract (row 107) which JS then `JSON.parse`s. Pasting the
 * raw array in would make it a JS expression, which works until a value inside needs escaping and then
 * fails as a syntax error with no Kotlin-side symptom.
 *
 * 🔴 FEATURE-DETECTED, because this member is NEWER THAN SOME SERVED JS. A device whose dashboard page
 * predates the 11-18 deploy has no `setTeamCalendarOn`, and `?.` would swallow the call silently — the
 * dialog would close and the games would never appear. The `onSportsError` branch is what turns that into
 * a visible failure that keeps the dialog open.
 *
 * @return false when the dispatch could not even be attempted, so the caller keeps its dialog open.
 */
internal fun pushTeamCalendarOnToJs(teamsJson: String = "[]"): Boolean {
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        android.util.Log.w(TAG_SPORTS, "DROP: setTeamCalendarOn — no dashboard WebView; the games were " +
            "NOT added and the team's calendar is deliberately left off")
        return false
    }
    val encodedTeams = org.json.JSONObject.quote(teamsJson)
    wv.post {
        wv.evaluateJavascript(
            """
            (async () => {
                try {
                    if (!window.dashieSports) {
                        window.DashieNative.onSportsError('Sports bridge not initialized');
                        return;
                    }
                    if (typeof window.dashieSports.setTeamCalendarOn !== 'function') {
                        window.DashieNative.onSportsError('DROP: setTeamCalendarOn missing — the dashboard JS on this device is older than this setting; reload the dashboard');
                        return;
                    }
                    const r = await window.dashieSports.setTeamCalendarOn($encodedTeams);
                    if (!r || r.ok !== true) {
                        window.DashieNative.onSportsError((r && r.error) || 'Could not add the games');
                    }
                } catch (e) {
                    window.DashieNative.onSportsError(e.message || 'Could not add the games');
                }
            })()
            """.trimIndent(), null
        )
    }
    android.util.Log.i(TAG_SPORTS, "SPORTS: setTeamCalendarOn dispatched to JS")
    return true
}
