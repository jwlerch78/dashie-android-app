package com.dashieapp.Dashie.halite.settings.pages.sports

import com.dashieapp.Dashie.halite.settings.SettingsActivity

/**
 * The native "hide this team's games too?" prompt's PLUMBING — the listener and the renderer.
 *
 * ⚖️ John, 2026-11-15. Closes D-620: `offerUnfavoritePrompt` was returned by every roster write and read
 * by nothing on the device, so the web widget asked and the tablet's native team picker silently did not.
 *
 * 🔴 ITS OWN FILE BECAUSE A GATE SAID SO, AND THE GATE WAS RIGHT TWICE IN ONE UNIT. These two functions
 * began in `SportsBridgeWiring.kt`, beside `wireEventThemePrompt`/`showEventThemePrompt` — the obvious
 * home. That took it from 749 to **818 lines against a budget of 800** and failed `:app:checkFileSizes`.
 * The same thing happened earlier with `ConnectionSettingsWiring.kt` (798/800), and the same answer
 * applies: raising the baseline is how a file reaches its ceiling in the first place. Splitting by
 * responsibility is what the gate's own text asks for.
 * 📌 So the unfavorite prompt's plumbing is here and the Event Theme prompt's stays there — which reads as
 * inconsistent and is not: moving the theme one is a refactor of shipped code for cosmetic symmetry, and
 * this unit has no business doing that. Whoever next needs to touch `SportsBridgeWiring.kt` should move it
 * across and delete this note.
 *
 * ⚠️ `pushUnfavoriteActionToJs` STAYS in `SportsBridgeWiring.kt`: it is a sibling of
 * `pushGameDayFlagToJs` and the two belong together — one injected-script shape, read side by side.
 */
/**
 * Register the unfavorite-prompt listener. Idempotent — a single-slot property re-assigned per dispatch,
 * exactly as [wireEventThemePrompt] is, and called from the same place for the same reason.
 */
internal fun SettingsActivity.wireUnfavoritePrompt() {
    com.dashieapp.Dashie.halite.settings.sportsDelegateOrDrop(
        site = "wireUnfavoritePrompt",
        lost = "the hide-the-games prompt listener"
    )?.let { delegate ->
        delegate.onUnfavoritePromptDue = { json -> runOnUiThread { showUnfavoritePrompt(json) } }
    }
}

/**
 * Render the unfavorite question from the payload the injected script sent (D-620).
 *
 * 🔴 KOTLIN DECIDES NOTHING HERE. `offerUnfavoritePrompt` is computed once in JS (`sports-bridge.js`) for
 * all writers — a pro team actually left AND the household has never answered — and this only renders it.
 * The rule caps the asking by construction, so a second implementation would drift from it immediately.
 *
 * ⚠️ STRICT `== true`, belt and braces with the script's own `=== true`. `optBoolean` would read the
 * STRING "true" as true, and a payload crossing a WebView bridge is text — so a future caller sending the
 * wrong shape would interrupt the household with a dialog nobody could explain.
 *
 * ⚠️ THE TEAMS RIDE ALONG AS RAW JSON and are handed straight back to JS unparsed. Kotlin has no business
 * understanding a roster entry here: the answer applies to teams that have ALREADY left the roster, so
 * there is nothing on the device to look them up in — the payload IS the subject.
 */
internal fun SettingsActivity.showUnfavoritePrompt(json: String) {
    val o = try {
        org.json.JSONObject(json)
    } catch (e: Exception) {
        android.util.Log.w(TAG_SPORTS, "DROP: onUnfavoritePromptDue — payload is not JSON " +
            "(${e.message}); the household is NOT asked about the team's games. The calendar is unchanged")
        return
    }
    if (o.opt("offer") != true) {
        android.util.Log.w(TAG_SPORTS, "DROP: onUnfavoritePromptDue — payload does not say offer=true " +
            "(${o.opt("offer")}); not asking. The script only calls this when JS said true, so this is a " +
            "shape nobody should be sending")
        return
    }
    val teamName = (o.opt("teamName") as? String)?.takeIf { it.isNotBlank() }
    // The array as TEXT, exactly as it arrived. `optJSONArray(...)?.toString()` round-trips it rather than
    // re-encoding field by field, so a field JS adds later survives without a change here.
    val teamsJson = o.optJSONArray("teams")?.toString() ?: "[]"
    android.util.Log.i(TAG_SPORTS, "UNFAVORITE: asking about ${teamName ?: "an unnamed team"}'s games")
    com.dashieapp.Dashie.halite.settings.dialogs.UnfavoriteCalendarPrompt.offer(this, teamName, teamsJson)
}
