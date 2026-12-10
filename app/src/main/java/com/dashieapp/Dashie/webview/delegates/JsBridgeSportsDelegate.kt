package com.dashieapp.Dashie.webview.delegates

import android.util.Log
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.sports.EspnDirectFetcher

/**
 * JS bridge surface for the Sports feature.
 *
 * A DELEGATE rather than methods on `DashieJSBridge` itself, per CLAUDE.md's rule that new
 * `@JavascriptInterface` methods live in `webview/delegates/` — `DashieJSBridge` keeps only the
 * one-line forwarder.
 *
 * ── OWNERSHIP, stated because it is the whole reason this file is small ──────
 * JS OWNS every value here. `sports.targetCalendarId` is an account-level household choice in
 * `user_settings`; the native picker writes it by asking JS through the WebView (the precedent
 * is `CalendarItemEditing.kt` `addCalendarTag`, which resolves the WebView FIRST and refuses
 * loudly rather than mutating local state it cannot persist). This delegate therefore only
 * RECEIVES — it mirrors what JS pushed so the settings row and the Control Center card can
 * render without a round trip.
 *
 * That is why `sports` sits in `NON_DEVICE_CATEGORIES` in the settings-wiring harness and has
 * no `PREF_KEY_TO_CATEGORY` row: there is no Kotlin-side write for the notifier to carry up.
 */
class JsBridgeSportsDelegate(
    private val halitePrefs: () -> HalitePreferences?,
    /**
     * Resolved at CALL time, never held. `stale_webview_refs`: a delegate that captures the WebView
     * keeps answering into a destroyed one after a recreate, and the symptom is a silent no-op rather
     * than a crash. Nullable so every existing construction site is unchanged — a delegate built
     * without it simply has no device-direct transport and says so loudly.
     */
    private val webViewProvider: (() -> android.webkit.WebView?)? = null
) {

    companion object {
        private const val TAG = "SportsBridge"
    }

    /**
     * Receive the household's chosen write target from JS.
     *
     * Mapped from `SETTINGS_KEY_MAP.sports.targetCalendarId` (`native: 'setSportsTargetCalendar'`),
     * so it is pushed at boot and on every settings converge. `pushDeviceSettingsToNative`
     * feature-detects this method, so an older APK simply never receives it — the webapp/native
     * compatibility rule in CLAUDE.md.
     *
     * ⚠️ EXACTLY ONE PARAMETER, and that is a contract, not a style choice. The per-key push is
     * `setter.call(window.DashieNative, pushValue)` (`device-settings-writer.js:1073`) — one
     * argument, always. A two-parameter version would be a phantom mapping that the JS side
     * calls with a missing second argument, which the bridge turns into an empty string rather
     * than an error. The display NAME is therefore resolved separately, by the page wiring that
     * already asks JS for the writable-calendar list.
     *
     * @param calendarId prefixed calendar id, or EMPTY to clear
     */
    fun setSportsTargetCalendar(calendarId: String) {
        val prefs = halitePrefs() ?: run {
            // A silent drop here looks exactly like "the household chose nothing", which is a
            // state the UI renders legitimately — so say it out loud (standing rule 2).
            Log.w(TAG, "DROP: setSportsTargetCalendar('$calendarId') — no HalitePreferences; " +
                "the Sports page will render as if no target were chosen")
            return
        }

        val previous = prefs.sports.targetCalendarId
        prefs.sports.targetCalendarId = calendarId
        // The name is a render convenience owned by the page wiring, which has the calendar
        // list. Clear it here when the id clears so the two can never disagree on screen.
        if (calendarId.isEmpty()) prefs.sports.targetCalendarName = ""

        // ⚠️ Clearing is a REAL state, not an absence. The JS map deliberately omits
        // skipEmptyNative for this key so a cleared target arrives instead of leaving the old
        // one in place — log it as such, because "" arriving is otherwise indistinguishable
        // from a push that never happened.
        if (calendarId.isEmpty()) {
            Log.i(TAG, "SPORTS: target calendar CLEARED (was '$previous') — games will not be written")
        } else if (previous != calendarId) {
            Log.i(TAG, "SPORTS: target calendar → $calendarId (was '$previous')")
        }
    }

    // ── Answers to what the native Sports page ASKED JS for ─────────
    //
    // Wired in HaliteComponentWiring, not MainActivity. Both pass the payload through as a STRING
    // and parse at the consumer, following this delegate family's own rule (see
    // JsBridgeSettingsDataDelegate.onDeviceModeLoaded): the parse and its fail-safe directions
    // belong where they are unit-testable without a bridge.

    /** Set by the settings layer; receives the raw `[{prefixedId, name, color}]` JSON (row 107). */
    var onSportsCalendarsLoaded: ((String) -> Unit)? = null

    /** Set by the settings layer; receives the team catalogue payload
     *  `{leagues, teams, groups, alreadySubscribed}` (row 107). */
    var onSportsTeamsLoaded: ((String) -> Unit)? = null

    /** Set by the settings layer; receives `[{league, teamKey, name, calendarName, …}]` for teams
     *  whose Google team calendar the household already has but does not follow (row 107). */
    var onSportsDetectedLoaded: ((String) -> Unit)? = null

    /** Set by the settings layer; receives a human-readable failure from the JS side. */
    var onSportsError: ((String) -> Unit)? = null

    fun deliverSportsCalendars(json: String) {
        val cb = onSportsCalendarsLoaded ?: run {
            // Nobody listening means the answer arrived after the page closed — or that the
            // wiring was never hooked up, which looks identical on screen (an empty picker).
            Log.w(TAG, "DROP: onSportsCalendarsLoaded — no listener registered; the games-calendar " +
                "picker keeps whatever it had (an empty list reads as 'nothing is writable')")
            return
        }
        cb(json)
    }

    fun deliverSportsTeams(json: String) {
        val cb = onSportsTeamsLoaded ?: run {
            Log.w(TAG, "DROP: onSportsTeamsLoaded — no listener registered; the team picker keeps " +
                "whatever it had (an empty catalogue reads as 'no teams exist')")
            return
        }
        cb(json)
    }

    /**
     * Teams whose Google `#sports@` calendar the household ALREADY has but does not follow, answering
     * the Sports page's own request (`loadDetectedTeamsFromJs`). Contract row 107:
     * `[{league, teamKey, name, calendarName, prefixedId, alsoOn}]`.
     *
     * 🔴 Computed ONCE in JS (`detected-pro-teams.js`). Nothing on this side decides which teams are
     * worth offering, although it holds the pieces to — `CatalogueTeam.alreadySubscribed` plus the
     * stored roster — because a second copy of that rule drifts the first time either side changes
     * what it means (a team outside the catalogue, one calendar on two linked accounts).
     */
    fun deliverSportsDetected(json: String) {
        val cb = onSportsDetectedLoaded ?: run {
            // Silent absence is the whole failure mode here: with no listener the Sports page simply
            // shows no "found on your Google account" section, which is indistinguishable from the
            // household having no unfollowed team calendars. Say which one it was.
            Log.w(TAG, "DROP: onSportsDetectedTeamsLoaded — no listener registered; the Sports page " +
                "will show no discovered team calendars (identical on screen to 'there are none')")
            return
        }
        cb(json)
    }

    /**
     * Set by the native youth-team screens (A s198); receives `{op, seq, ok, …}` for EVERY youth request — one slot and
     * one forwarder for the calendar list, the sport list, save and remove (contract row 107). Parsed at the consumer.
     */
    var onSportsYouthResult: ((String) -> Unit)? = null

    /**
     * Set by the Sports page; receives `{offer: true, teamName: "…"}` when a roster write JUST GAVE the
     * household a team of a kind they did not have, and the game-day theme prompt should open (row 159).
     *
     * 🔴 WHY THIS EXISTS AT ALL — the pro write path cannot answer any other way. `setSelectedTeams`
     * (`SportsBridgeWiring.kt`) is dispatched with `evaluateJavascript(…, null)`: fire-and-forget, no result
     * callback, and until now its ONLY return channel was `onSportsError`. So a SUCCESS signal had nowhere to
     * go, and `offerThemePrompt` — which JS computes for all three writers — was unobservable on this path.
     * The injected script already calls back into `DashieNative` for the failure case; this is the same
     * mechanism for the other outcome, not a new shape.
     *
     * ⚠️ The youth path does NOT use this: it already round-trips through [onSportsYouthResult], and a second
     * transport for the same signal is the drift standing rule 1 names.
     */
    var onEventThemePromptDue: ((String) -> Unit)? = null

    /**
     * "You removed the Chiefs. Hide their games too?" — the SUCCESS channel for the unfavorite half of a
     * pro roster write, and the mirror of [onEventThemePromptDue] beside it.
     *
     * ⚖️ John, 2026-11-15: following a team and showing its games are two facts; an unfavorite ASKS once
     * and remembers. JS computes `offerUnfavoritePrompt` for every writer (`sports-bridge.js`) — a pro
     * team actually left AND the household has never answered — and until this existed, the native team
     * picker read that signal and DROPPED it (D-620). The web widget asked; the tablet silently did not.
     *
     * ⚠️ A SECOND LISTENER RATHER THAN REUSING THE THEME ONE, and that is not duplication: the two
     * questions fire on OPPOSITE edges of the same write (a team arriving vs a team leaving) and both can
     * be due from one `setSelectedTeams`. One channel would mean one of the two silently losing.
     */
    var onUnfavoritePromptDue: ((String) -> Unit)? = null

    fun deliverUnfavoritePrompt(json: String) {
        val cb = onUnfavoritePromptDue ?: run {
            // Standing rule 2, and the failure this very feature shipped with for a day: a publisher with
            // no subscriber. With no listener the household is simply never asked — indistinguishable on
            // screen from "the rule decided not to ask", which is the state it reaches most of the time.
            // ⚠️ IT DOES NOT CLAIM WHAT IS STORED, for the reason the theme one records: the stored answer
            // may be anything, and a DROP asserting a state it cannot see sends the next reader to check
            // the wrong thing. What IS safe to say is what did not happen to the calendar.
            Log.w(TAG, "DROP: onUnfavoritePromptDue — no listener registered; the household is NOT asked " +
                "whether to hide the team's games and nothing on screen will say so. The calendar is " +
                "UNCHANGED (the safe action already ran), so this ask is simply lost. Registration is " +
                "wireUnfavoritePrompt(), called from setSelectedTeams")
            return
        }
        cb(json)
    }

    fun deliverEventThemePrompt(json: String) {
        val cb = onEventThemePromptDue ?: run {
            // Standing rule 2, and the exact failure this feature already had once: a publisher with no
            // subscriber. With no listener the household simply is never asked — which on screen is
            // indistinguishable from "the prompt decided not to ask", the state it is SUPPOSED to reach most
            // of the time. Nothing else would ever reveal it.
            // ⚠️ THE MESSAGE DOES NOT CLAIM WHAT THE STORED VALUE IS, and an earlier version did — it said
            // "eventTheme.enabled stays absent", which is only true for a household that has never answered.
            // Read on John's Samsung during the 2026-09-28 device run, where the key is `true`: a DROP that
            // asserts a state it cannot see sends the next reader to check the wrong thing.
            Log.w(TAG, "DROP: onEventThemePromptDue — no listener registered; the household is NOT asked " +
                "about game-day themes and nothing on screen will say so. Whatever eventTheme.enabled holds " +
                "is left untouched, so this ask is simply lost. Registration is wireEventThemePrompt(), " +
                "called from setSelectedTeams")
            return
        }
        cb(json)
    }

    fun deliverYouthResult(json: String) {
        val cb = onSportsYouthResult ?: run {
            Log.w(TAG, "DROP: onSportsYouthResult — no listener registered; a youth-team answer lands nowhere and " +
                "its screen waits for the 15 s expiry")
            return
        }
        cb(json)
    }

    /**
     * `SETTINGS_KEY_MAP.sports.teams` native setter — JS pushes the household's selection down so
     * the picker and the Control Center card render without a round trip.
     *
     * RECEIVE-only, exactly like [setSportsTargetCalendar]: JS owns the value in `user_settings`.
     * `"[]"` is a real selection ("following nobody"), not an absence.
     */
    fun setSportsTeams(json: String) {
        val prefs = halitePrefs() ?: run {
            Log.w(TAG, "DROP: setSportsTeams — no HalitePreferences; the Sports page will render " +
                "as if no teams were followed")
            return
        }
        val previous = prefs.sports.selectedTeamCount
        prefs.sports.selectedTeamsJson = json
        val now = prefs.sports.selectedTeamCount
        if (previous != now) Log.i(TAG, "SPORTS: followed teams $previous → $now")
    }

    /**
     * `SETTINGS_KEY_MAP.eventTheme.enabled` native setter — the push DOWN so
     * the shared Event Theme fragment renders the household's current state on both the Sports page
     * and the Theme page.
     *
     * RECEIVE-only, exactly like [setSportsTeams] and [setSportsTargetCalendar]: JS owns these in
     * `user_settings`. When the USER flips a row it is the value provider that asks JS to persist;
     * the value arrives back here through this same setter.
     *
     * ⚠️ `false` is a real value, not an absence — the JS map carries no `skipEmptyNative` for
     * either key precisely so a household turning game day OFF reaches this mirror. Treating a
     * `false` as "nothing to apply" would leave the rows switched on after the user turned them
     * off, which is the shape of the displaySize bug `lint:settings` exists to catch.
     */
    fun setEventThemeEnabled(enabled: Boolean) {
        val prefs = halitePrefs() ?: run {
            Log.w(TAG, "DROP: setEventThemeEnabled — no HalitePreferences; the Event Theme rows will " +
                "render as OFF regardless of what the household actually chose")
            return
        }
        val previous = prefs.sports.eventThemeEnabled
        prefs.sports.eventThemeEnabled = enabled
        if (previous != enabled) Log.i(TAG, "EVENTTHEME: enabled $previous → $enabled")
    }

    /**
     * `SETTINGS_KEY_MAP.sports.widgetEnabled` — the sports WIDGET axis (John, 2026-11-21).
     * RECEIVE-only, like every other setter here: JS owns the value in `user_settings`.
     *
     * ⚠️ `false` is a real value, not an absence, and it must reach the mirror or the native toggle
     * keeps rendering ON after the household turned the widget off.
     *
     * 🔴 An arriving value is always an EXPLICIT choice, so this writes through
     * `setWidgetEnabledChoice` and can never produce the tri-state's empty third state. That is
     * deliberate: materialising the cohort fallback into the mirror would make it sticky.
     */
    fun setSportsWidgetEnabled(enabled: Boolean) {
        val prefs = halitePrefs() ?: run {
            Log.w(TAG, "DROP: setSportsWidgetEnabled — no HalitePreferences; the Sports page's widget " +
                "toggle will render from the cohort fallback regardless of what the household chose")
            return
        }
        val previous = prefs.sports.widgetEnabledChoice
        prefs.sports.setWidgetEnabledChoice(enabled)
        if (previous != enabled) Log.i(TAG, "SPORTSWIDGET: enabled $previous → $enabled")
    }

    /**
     * 🔴 RETIRED 2026-11-17 — A LOGGED NO-OP THAT MUST NOT BE DELETED.
     *
     * John moved the favorite model to ALWAYS ASK and had `sports.unfavoriteCalendar` deleted: there is
     * no pref, no Settings row and no `SETTINGS_KEY_MAP` entry left, so nothing in a current build calls
     * this.
     *
     * **It stays because removing it is a compat break, not a tidy-up.** CLAUDE.md lists removing or
     * renaming an existing `@JavascriptInterface` method among the things that break compatibility and
     * need a deprecation plan, and the skew is real in BOTH directions: a device can hold a page cached
     * from before this deploy (staging is Cloudflare-fronted with a ~4 h edge cache, and a wall dashboard
     * may not reload for days), and that page's `pushDeviceSettingsToNative` will still call this by
     * name. On a bundled runtime — kiosk, iOS — the JS cannot be hotfixed at all without shipping an
     * artifact.
     *
     * 🔴 IT LOGS A `DROP:` RATHER THAN RETURNING SILENTLY (standing rule 2). A silent no-op here is
     * indistinguishable from a working setter, which is exactly how an "authored but unreached" bug
     * survives: someone investigating "my choice did not stick" would find no trace either way. The
     * marker names the retirement so the next reader stops at this comment instead of hunting a mirror.
     *
     * **Removal trigger:** delete this once no client can be holding a pre-11-17 build — weeks, not
     * hours, for a dashboard built never to reload. There is nothing to gain by hurrying it.
     *
     * 📌 `UNFAVORITE_CALENDAR_VALUES` went with the body. It was a hand-mirror of `UNFAVORITE_CHOICE`
     * gated by `lint:unfavorite-values` (contracts row 268); with this side gone there is no longer a
     * two-language contract, so the gate and the row retire too — in this same change, because a gate
     * that cannot find its declaration REFUSES rather than passing.
     */
    fun setUnfavoriteCalendarAction(value: String) {
        Log.w(TAG, "DROP: setUnfavoriteCalendarAction('$value') — the remembered unfavorite answer was " +
            "retired 2026-11-17 (always ask). Nothing is stored and no Settings row reads it. This call " +
            "came from a page cached before that change; it is expected and harmless.")
    }

    // `setGameDayYouth` was here and is RETIRED (John, 2026-09-11): the youth toggle is gone
    // because the slot's position in the one ordered team list is the control.

    fun deliverSportsError(message: String) {
        Log.w(TAG, "SPORTS: JS reported an error: $message")
        onSportsError?.invoke(message)
            ?: Log.w(TAG, "DROP: onSportsError — no listener; the failure is not shown to the user")
    }

    /**
     * Fetch one ESPN slate for the page, which cannot fetch it itself.
     *
     * 🔴 WHY A BRIDGE METHOD EXISTS FOR THIS AT ALL: `User-Agent` is a forbidden header in
     * `fetch`/XHR, so the WebView always sends a browser-shaped one, and ESPN 403s every browser
     * string. CORS is open; CORS was never the obstacle. Measured 2026-09-21 — see
     * `EspnDirectFetcher`'s note for the table.
     *
     * 🔴 THIS DELEGATE STAYS A ROUTER. The transport is `EspnDirectFetcher` (A's review, 2026-09-21:
     * *"Do not put HTTP in the delegate"*), which is also what makes it testable without a WebView.
     * The note at the bottom of this file records what happened the last time this surface grew.
     *
     * ⚠️ ONE METHOD, and the answer comes back through `window.__dashieEspnDirect` rather than a
     * return value, because a fetch cannot block a `@JavascriptInterface` call. The envelope is the
     * same shape `callHAProxy` already uses — contract row registered with a gate on the KEY SETS.
     *
     * @param requestId the page's own id, echoed back so it can match the answer
     * @param url the slate URL, which THE GATEWAY chose (the league→path map stays server-side)
     */
    fun fetchEspnSlate(requestId: String, url: String) {
        if (webViewProvider == null) {
            // A delegate wired without a WebView provider. Loud, because the page will otherwise wait
            // out its full timeout and report a transport failure that never happened.
            Log.w(TAG, "DROP: SPORTS-ESPN-DIRECT no WebView provider; request $requestId not answered")
            com.dashieapp.Dashie.halite.diagnostics.PersistentLog.warn(
                TAG, "DROP: SPORTS-ESPN-DIRECT no WebView provider; request $requestId not answered"
            )
            return
        }
        EspnDirectFetcher.fetch(requestId, url) { json ->
            // Re-resolved HERE, not captured above: the fetch takes seconds and the WebView can be
            // replaced under it.
            val webView = webViewProvider.invoke()
            if (webView == null) {
                Log.w(TAG, "DROP: SPORTS-ESPN-DIRECT WebView gone before the answer for $requestId")
                return@fetch
            }
            webView.post {
                // 🔴 THE GUARDED CALL REPORTS WHETHER IT FIRED. `if (window.x) window.x(…)` with a null
                // callback is the silent-drop shape standing rule 2 names: when the global is absent
                // NOTHING happens, the page waits out its full 15 s and reports `failed:timeout` — which
                // blames the network for a missing module and sends the next person to the wrong layer.
                // ⚠️ It is also the blind spot `lint:bridge-globals` cannot cover: that gate proves the
                // global is DEFINED somewhere in the tree, never that the defining module is LOADED on
                // the path this call arrives from. A lazily-imported module keeps it green while the
                // global is absent at runtime. This is the runtime half of that contract.
                // BUNDLE-EXEMPT: __dashieEspnDirect — sports is FULL-MODE ONLY, so the kiosk bundle has
                // no business defining it: `SettingsPageGate` refuses the Sports page before any fragment
                // is built, and the kiosk shell contains the sports data path nowhere. Checked in the
                // BUILT artifact rather than reasoned: `kiosk-shell.bundle.js` has `sports-gateway` 0
                // times and `fetchLeagueWeek` 0 times (2026-09-21); its only `sports` hits are
                // SETTINGS_KEY_MAP entries. ⚠️ Re-check that grep if sports ever ships to kiosk — this
                // exemption is exactly as good as it, and the runtime guard below is what makes the
                // failure loud rather than silent if it stops being true.
                webView.evaluateJavascript(
                    "(function(){ if (typeof window.__dashieEspnDirect === 'function') " +
                        "{ window.__dashieEspnDirect($json); return 'ok'; } return 'missing'; })()"
                ) { result ->
                    if (result?.contains("ok") != true) {
                        val why = "window.__dashieEspnDirect is not defined on this page; answer for " +
                            "$requestId was dropped (the page will report a timeout it did not cause)"
                        Log.w(TAG, "DROP: SPORTS-ESPN-DIRECT $why")
                        com.dashieapp.Dashie.halite.diagnostics.PersistentLog.warn(
                            TAG, "DROP: SPORTS-ESPN-DIRECT $why"
                        )
                    }
                }
            }
        }
    }

    // ── There is deliberately NO setSportsTargetCalendarName bridge method ──────
    //
    // A first version had one, and it was the wrong shape: a SECOND @JavascriptInterface
    // method that `lint:settings` could not see. `setSportsTargetCalendar` is covered by
    // contract row 2 because it appears in SETTINGS_KEY_MAP as a `native:` setter — the
    // phantom-method detector proved it, going red on I1 until the method existed. A
    // name-setter is NOT in that map, so nothing would have gated it: rename it on either
    // side and the display name silently stops updating while the id keeps working.
    //
    // Registering it was the obvious fix and the worse one. The name is derivable where it
    // is needed: the Sports page wiring already fetches the writable-calendar list to render
    // the picker, so it can match the stored id to a name locally and set
    // `prefs.sports.targetCalendarName` directly — Kotlin to Kotlin, no bridge, no contract,
    // nothing to drift. Tier 1 (eliminate) rather than tier 3 (gate a mirror), which is the
    // order JS_KOTLIN_CONTRACTS.md asks for.
}
