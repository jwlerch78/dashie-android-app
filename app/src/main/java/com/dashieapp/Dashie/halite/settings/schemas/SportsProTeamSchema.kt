package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection

/**
 * **One followed pro team's own screen: the calendar toggle, and removing it from favorites.**
 *
 * ⚖️ John, 2026-11-17, settling a model that had been three shapes in a day: following a team and
 * showing its games are TWO choices. A team is followed, and when followed it carries **one** toggle —
 * "Add games to my calendar". Both the add and the remove **always ask**; nothing is remembered. Each
 * followed pro team gets **its own Settings screen** holding both controls, and the team ROW on the lists
 * shows only the `On calendar` sublabel — no switch.
 *
 * 🔴 THIS SCREEN IS THE REASON THE "Your teams" ROWS STOP BEING TOGGLES. Until now a tap on those rows
 * UNFOLLOWED the team — `createGameDayTeamsScreen`'s own doc cites that as why game-day theming needed a
 * separate screen ("One gesture cannot mean both 'stop following' and 'stop theming'"). John's ruling
 * makes the tap a way IN, so the unfollow moves here, behind an ask. ⚠️ That means this screen is the
 * ONLY unfollow path on those two lists: it must exist before they stop toggling, or a household can
 * follow a team and have no way to stop.
 *
 * 🔴 WHY THIS SCREEN IS THIN, AND WHY THAT IS NOT A REASON TO SKIP IT. The calendar target is
 * HOUSEHOLD-WIDE today (`device-settings-writer.js`: `targetCalendarId … scope: 'household'`), so there
 * is nothing else per-team to configure yet. **The moment anyone wants the Oilers on Dad's calendar and
 * the Bucs on the family one, that per-team target lands here** — on a screen that already exists and
 * that households already know how to reach. Thin, not pointless.
 *
 * ⚠️ IT TAKES ITS STATE, IT DOES NOT READ IT. Every value arrives as a parameter, so the schema is a pure
 * function of what the caller measured — the same shape every other screen in this file's neighbourhood
 * uses, and what makes it testable without a device, a roster or a WebView.
 *
 * 🔴 NO DEAD CONTROLS: `allows` IS BOTH THE DRAWN SET AND THE WIRED SET. A control whose handler has not
 * landed is not drawn, rather than drawn and silent. That is the defect the youth team page's
 * `WIRED_ACTIONS` exists to prevent, and the reason an empty default is safe: a caller that passes
 * nothing gets a screen that states the team and offers nothing, never a row that does nothing.
 */
object SportsProTeamSchema {

    /** Flip whether this team's games go on the household's calendar. Suffix is the ROSTER id. */
    const val NAV_TOGGLE_CALENDAR = "ext:toggle_team_calendar:"

    /** Remove this team from favorites. An Action, not a route: it opens an ask. */
    const val ACTION_REMOVE_TEAM = "sports_pro_team_remove"

    /** The calendar toggle. */
    const val CONTROL_CALENDAR = "team-calendar"

    /** Remove from favorites. */
    const val CONTROL_REMOVE = "team-remove"

    // 🔴 THERE IS DELIBERATELY NO `CONTROL_LOGO`. `allows` is the WIRED set — "a control whose handler has
    // not landed is not drawn" — and the Logo row has no handler to land: it is read-only state, because the
    // crest is uploaded from the phone and native only reports it (`SportsYouthSchema`'s O -79 ruling ①).
    // Gating it on `allows` would mean inventing a capability nobody can implement, and a caller that passed
    // nothing would hide a fact that is true regardless. It is gated on knowing WHICH team instead.

    /**
     * The words.
     *
     * 🔴 A HAND-MIRROR OF `js/shared/sports/favorite-level.js`, GATED BY CONTRACTS ROW 276 — two languages
     * cannot share a literal, so this is the lint tier of standing rule 1 (eliminate → codegen → lint,
     * never a bare hand-mirror). The canonical source is that file; these three must match it exactly, and
     * `npm run lint:favorite-level-copy` fails if they drift (it shares row 158/270's engine).
     * ⚠️ Why a drift here is user-visible and not cosmetic: "Add games to my calendar" and "Add to
     * calendar" describe the same tap, but a household reading a different sentence on the tablet than in
     * the browser is being told Dashie does two different things with their Google account.
     *
     * ⚠️ [ON_CALENDAR] MUST NOT BEGIN WITH A DOUBLE QUOTE — `SettingsAdapter` renders such a sublabel in
     * `dashie_orange` (it is how a quoted voice phrase is highlighted), which would make a state read as
     * an alert.
     */
    object Words {
        /** Canonical: `favorite-level.js` `ADD_TO_CALENDAR_LABEL`. */
        const val ADD_TO_CALENDAR = "Add games to my calendar"

        /** Canonical: `favorite-level.js` `REMOVE_LABEL`. ⚖️ John: *"have both say remove from favorites"* — "Unfollow" is dropped everywhere. */
        const val REMOVE = "Remove from favorites"

        /** Canonical: `favorite-level.js` `ON_CALENDAR_SUBLABEL`. The followed row's sublabel; there is deliberately NO "off" string. */
        const val ON_CALENDAR = "On calendar"

        /**
         * What a "Found on your Google account" row says, because those teams are EXEMPT from the add ask.
         *
         * ⚖️ John, 2026-11-18, ruling on the conflict it created (see [SportsPageSchema]'s own note): it
         * SUPERSEDES his 2026-09-11 *"We don't need any of the subtext on this settings page"*, which is
         * narrowed to "except these rows". It exists so a household can tell WHY some teams asked about
         * their calendar and some did not.
         *
         * 🔴 CANONICAL COPY LIVES IN `js/shared/sports/add-to-calendar-prompt.js`, NOT beside its three
         * siblings in `favorite-level.js` — that file became SERVED on 2026-11-18, and a new named export
         * on an already-served module is the D-586 link-time detonation. Gated by
         * `lint:favorite-level-copy`, which reads this one string from the second file.
         */
        const val ALREADY_ON_CALENDAR = "Already on your calendar"

        // ── Kotlin's own chrome. NOT mirrors: no JS surface draws these, so there is nothing to agree with.
        const val CALENDAR_HEADER = "Games"

        /** The Logo section's header and its row label. Kotlin's own chrome; the youth screen words its row the same way. */
        const val LOGO_HEADER = "Logo"
        const val CALENDAR_FOOTER = "Dashie subscribes to the team's schedule on your Google account, " +
            "as its own calendar you can switch off any time."
        const val REMOVE_FOOTER = "Dashie will ask what to do with the games already on your calendar."
    }

    /**
     * @param teamName  the team's display name, from the catalogue. Empty when it could not be resolved —
     *                  NEVER a `teamKey`, which would put "tampa-bay-buccaneers" in front of a household.
     * @param rosterId  the roster entry's id (`SportsRoster.idOf`), which the routes carry. A screen with
     *                  no id can still be DRAWN (it states the team) but offers no control, because every
     *                  control needs something to act on.
     * @param calendarOff  `SportsRoster.calendarOff` for this entry. 🔴 ABSENT IS ON — see that function;
     *                  the polarity is the opposite of `themesGameDay`'s.
     * @param hasLogo   whether this entry carries a `logoPath`. REPORTED, never set here — see [logoSection].
     * @param allows    which controls are wired. See the class note: this is the drawn set too.
     */
    fun create(
        teamName: String = "",
        rosterId: String = "",
        calendarOff: Boolean = false,
        hasLogo: Boolean = false,
        allows: Set<String> = emptySet()
    ) = SettingsPageSchema(
        id = "sports_pro_team",
        // A sentence that reads without a name rather than a blank bar or a raw key.
        title = teamName.ifEmpty { "Team" },
        sections = buildList {
            calendarSection(rosterId, calendarOff, allows)?.let { add(it) }
            logoSection(rosterId, hasLogo)?.let { add(it) }
            removeSection(allows)?.let { add(it) }
            // Neither control available ⇒ say so, rather than presenting an empty screen that reads as
            // a failed load. This is reachable in exactly one real case: a build where the handlers have
            // not landed yet, which is what `allows` is for.
            if (isEmpty()) {
                add(SettingsSection(items = listOf(
                    SchemaItem.Info(id = "sports_pro_team_none", label = "Nothing to change for this team yet.")
                )))
            }
        }
    )

    /**
     * The one toggle.
     *
     * 🔴 A NAVIGATION ROW WITH `checked`, NOT A [SchemaItem.Toggle], and the reason is mechanical. A
     * `Toggle` binds to a `settingKey` in the value provider — one named key — and this state is PER
     * TEAM, living on a roster entry. Binding it would mean registering a key per followed team, or one
     * key that silently described whichever team was last drawn. `createGameDayTeamsScreen` and
     * `createTargetPickerScreen` both make the same call for the same reason: the row IS the choice, so
     * it carries a checkmark instead of a chevron and writes through an `ext:` route that can REFUSE
     * (the WebView may be unreachable).
     *
     * ⚠️ `checked = !calendarOff` — the row states what IS, so it is ticked when the games ARE on the
     * calendar. The stored field is the negative (`calendarHidden`), so this is the one place the two
     * polarities meet and it is written out rather than inlined.
     */
    private fun calendarSection(rosterId: String, calendarOff: Boolean, allows: Set<String>): SettingsSection? {
        if (!allows.contains(CONTROL_CALENDAR) || rosterId.isEmpty()) return null
        return SettingsSection(
            header = Words.CALENDAR_HEADER,
            footer = Words.CALENDAR_FOOTER,
            items = listOf(
                SchemaItem.Navigation(
                    id = "sports_pro_team_calendar",
                    label = Words.ADD_TO_CALENDAR,
                    navigateTo = NAV_TOGGLE_CALENDAR + rosterId,
                    checked = !calendarOff
                )
            )
        )
    }

    /**
     * The uploaded crest — REPORTED, not set.
     *
     * ⚖️ John, 2026-11-19: logo uploads for followed pro/college teams, shown in event previews and in the
     * game-day header. The UPLOAD is the phone's: there is no image picker anywhere in this app, and the
     * youth screen has said *"Add a logo from the Dashie app on your phone"* since O -79 ruling ① — so this
     * row is the same promise for a pro team, in the same words.
     *
     * 🔴 THE TWO STRINGS ARE SHARED FROM [SportsYouthSchema], NOT RETYPED. Same language, same module, so
     * seam rule 1's FIRST tier applies (eliminate) and there is nothing for a lint to gate. Retyping them
     * here would have been a bare hand-mirror of a sentence a household reads on two screens — and the
     * drift would be invisible, because both would still read like instructions.
     *
     * ⚠️ GATED ON [rosterId], NOT ON `allows`, and that is the whole reason there is no `CONTROL_LOGO`: a
     * row with no handler cannot be unwired, only uninformed. No id ⇒ we do not know whose crest to report,
     * so we say nothing rather than report the absence of a logo belonging to no team.
     * 📌 CONSEQUENCE, STATED SO IT IS NOT A SURPRISE: on a build where neither handler has landed but the id
     * is known, the screen now shows this row INSTEAD of "Nothing to change for this team yet." That is an
     * improvement — the sentence is true and the household can act on it from their phone — but it does
     * shrink the `isEmpty()` fallback's reach to the genuinely id-less case.
     */
    private fun logoSection(rosterId: String, hasLogo: Boolean): SettingsSection? {
        if (rosterId.isEmpty()) return null
        return SettingsSection(
            header = Words.LOGO_HEADER,
            items = listOf(
                SchemaItem.Info(
                    id = "sports_pro_team_logo",
                    label = Words.LOGO_HEADER,
                    staticValue = if (hasLogo) SportsYouthSchema.LOGO_SET else SportsYouthSchema.LOGO_ADD
                )
            )
        )
    }

    /**
     * Remove from favorites.
     *
     * 🔴 AN [SchemaItem.Action] WITH `destructive = true`, NOT A NAVIGATION, and the distinction is what
     * the household sees: an Action is styled as a consequence and opens an ask, where a Navigation row
     * reads as a way in. ⚖️ John, 2026-11-17: the remove **always asks**, so this never acts on the tap.
     *
     * ⚠️ It does NOT need `rosterId` — the caller knows which team's screen it opened, and threading the
     * id through an Action's `action` string would make the one destructive control in this feature
     * depend on parsing a suffix. The toggle takes one because it is a route and routes carry their
     * subject; an Action is dispatched by name.
     */
    private fun removeSection(allows: Set<String>): SettingsSection? {
        if (!allows.contains(CONTROL_REMOVE)) return null
        return SettingsSection(
            footer = Words.REMOVE_FOOTER,
            items = listOf(
                SchemaItem.Action(
                    id = ACTION_REMOVE_TEAM,
                    label = Words.REMOVE,
                    action = ACTION_REMOVE_TEAM,
                    destructive = true
                )
            )
        )
    }

    /**
     * The sublabel for a followed team's row on the lists, or `null` for \"say nothing\".
     *
     * ⚖️ John, 2026-11-17, verbatim: *"Ok - that's fine. Just go with on calendar but make it subtext."*
     * 🔴 THERE IS NO "OFF" STRING. John: say nothing when a team is not calendar-synced, so the ABSENCE
     * of the sublabel is the off state. An earlier draft of this feature had "Not on calendar"; it was
     * cut. Mirrors `favorite-level.js#sublabelFor`.
     */
    fun sublabelFor(calendarOff: Boolean): String? = if (calendarOff) null else Words.ON_CALENDAR
}
