package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection

/**
 * The Game Day controls — ONE fragment, rendered on TWO pages.
 *
 * ── 🔴 WHY THIS IS A SHARED FUNCTION AND NOT TWO SETS OF ROWS ───────────────
 * John, 2026-09-10: *"We'll need to make these settings available on themes and sports."* Two
 * doorways, one piece of state — which is the seam rule's exact case. If the Sports page and the
 * Theme page each declared their own [SchemaItem.Toggle], the two would drift in the ordinary way
 * (one label edited, one default changed, one page bound to a key the other does not read) and the
 * failure would be SILENT: a household toggles it in Theme, opens Sports, sees it unchanged, and
 * reasonably concludes the feature is broken.
 *
 * So both pages call [section]. There is one row definition, bound to one `settingKey`, which means
 * one `SETTINGS_KEY_MAP` entry per key and therefore `npm run lint:settings` covers it — the tier
 * rule's answer (eliminate) rather than a hand-mirror plus a gate.
 *
 * 📌 A schema is plain data ([SettingsPageSchema] is a data class), so "one fragment rendered twice"
 * costs nothing structurally: the same [SettingsSection] instance can appear in two pages' section
 * lists. The single WRITER falls out of the same design — [SchemaItem.Toggle] routes through
 * `HaliteSettingsValueProvider`, which dispatches by KEY, so whichever page the user is standing on
 * reaches the identical registered setter.
 *
 * ── OWNERSHIP, because the obvious change here would break sync ─────────────
 * These two keys are JS-OWNED (`user_settings`), not Kotlin-owned. `SportsPreferences` is a display
 * mirror and `sports` deliberately has no `PREF_KEY_TO_CATEGORY` row, so a setter that only wrote
 * the pref would sync NOWHERE and `SettingsSyncNotifier` would log its unclassified DROP on every
 * flip. The registered setter writes the mirror (so the switch moves at once) and asks JS to
 * persist through `window.dashieSports`, the same shape as `CalendarItemEditing.addCalendarTag`.
 *
 * ── DEFAULTS ARE THE PRODUCT DECISION ───────────────────────────────────────
 * Both default OFF. John, correcting O: *"This is default off. Not default on."* Nothing takes over
 * a dashboard nobody opted in. `defaultValue = false` here is that ruling, not a cautious fallback.
 */
object EventThemeSection {

    /** Stable ids — a page may render this fragment, but nobody re-declares its rows. */
    const val ROW_EVENT_THEME = "event_theme"

    /**
     * The Game Day section.
     *
     * @param footer overridden per page so each doorway can say where the rest of the feature
     *   lives — the ROWS are shared, the surrounding orientation text is not. That is the line
     *   between "one piece of state" (must be shared) and "page context" (must not be).
     */
    fun section(footer: String? = null) = SettingsSection(
        // ⚠️ HEADER names the FEATURE, ROW says what the SWITCH does — deliberately not both
        // "Event themes", which is what they were and which read as `Event themes / Event themes`.
        // "Game day" was the older name and is wrong for the feature: a birthday is not a game day.
        // Wording and layout are Thread I's (it owns the Theme/Sports surface); the section gains a
        // second row ("Teams & priority") in its drawing, so a bare "Enable" reads correctly under
        // a header rather than as an orphan.
        header = "Event themes",
        footer = footer,
        items = listOf(
            SchemaItem.Toggle(
                id = ROW_EVENT_THEME,
                label = "Enable",
                // ⚠️ NO SUBLABEL — John ruled it off BOTH pages, 2026-09-11, from a Samsung
                // screenshot: "We don't need any of the subtext on this settings page." The
                // cross-surface consequence was put to him explicitly (this fragment renders on
                // Theme as well as Sports) and he chose to strip both rather than take a
                // show-sublabel flag — a parameter that lets one surface differ is the beginning of
                // the drift this fragment exists to prevent.
                //
                // 📌 It had ALSO drifted into overclaiming before it was removed: the shipped
                // string read "on a game day, birthday or anniversary", and neither birthdays nor
                // anniversaries are built — contradicting John's own earlier ruling that the
                // sublabel claims only what ships today. If a description ever comes back, that is
                // the constraint it comes back under.
                settingKey = "eventTheme.enabled",
                defaultValue = false
                // ⚠️ NO `onChanged`, and the absence is deliberate — it will look like an
                // omission to the next reader. The side effect these rows need is the JS write
                // that PERSISTS them, and that runs in the toggle INTERCEPTOR
                // (`SettingsCallbackWiring`), before the value is committed, because only the
                // interceptor can `cancel()` and snap the optimistically-flipped Switch back when
                // the dashboard is unreachable. An `onChanged` fires after the commit and cannot
                // undo it, so adding one here would be a second write path that is wrong in the
                // exact case the interceptor exists for.
            )
        )
    )

    // ⚠️ THE "Include youth teams" TOGGLE WAS HERE AND IS RETIRED (John, 2026-09-11). All kids'
    // games occupy a SINGLE SLOT in the one ordered team list, so the slot's POSITION is the
    // control: they are in the list or they are not. John rejected keeping the toggle as a gate
    // explicitly, because a toggle and a row can visibly disagree. Do not re-add it.

    /**
     * The Sports page's doorway. **NO FOOTER** — John, 2026-09-11, from a Samsung screenshot:
     * *"We don't need any of the subtext on this settings page."* Both doorways are now bare.
     *
     * 📌 The removed sentence had already been corrected once the same day, after John's SLOT
     * ruling falsified it: "the one highest in your list wins" stopped being true when all kids'
     * games became a single slot, since list order cannot separate two children inside it. It is
     * recorded here rather than lost, because the RULE it described is still live and still
     * un-surfaced — if the ordering ever needs explaining to a parent, it explains that the earlier
     * kickoff breaks a tie between two kids' games, not the list position.
     *
     * ⚠️ `section(footer = …)` now has no caller that passes one. By Thread Y's own tier argument
     * (a parameter with one possible value is dead weight) that parameter is a candidate for
     * deletion — left in place because this file is Y's and its drawing anticipates a second row
     * here. Y's call, flagged rather than taken.
     */
    fun sportsSection() = section().let { s ->
        // 🔴 THE SECOND ROW THIS SECTION'S DRAWING ANTICIPATED — "which of your teams may theme the
        // dashboard" (John, 2026-09-17: *"we probably need to have a way for us to set game day
        // theming at the selected team level"*). Added by `copy` rather than inside [section] so the
        // SHARED row definition above is untouched: the toggle stays one piece of state with one
        // writer, and this is a link, not state.
        //
        // ⚠️ SPORTS ONLY, AND NOT BECAUSE THE THEME PAGE SHOULDN'T HAVE IT. It should, and this
        // belongs in [section] the moment it can work there. Y's 2026-09-17 note here named ONE
        // blocker — that no `navigationCallback` reached a Display sub-screen, so any `ext:` row on
        // one was dead. That blocker is now GONE on all three routes (deep link, 2026-09-17; the
        // in-page tap, 2026-09-30, after John found the theme preview dead by it).
        //
        // 🔴 BUT THERE WERE TWO BLOCKERS, AND THE SECOND IS STILL STANDING — so do not read the
        // first being cleared as permission to move this row. `NAV_GAMEDAY_TEAMS` is handled ONLY
        // by the Sports page's own callback (`SportsSettings.kt:97`); `displayNavigationCallback()`
        // has never known that target. Moving this row into [section] today would render it on the
        // Theme page and it would still do nothing — the exact "control that renders and does
        // nothing" defect the Sports page's header warns about, arriving via a note that said the
        // way was clear. Moving it needs Display's callback to handle the target too, and that is
        // a product decision (does the Theme page own a route into per-team game-day config?), not
        // the plumbing fix it now looks like. Y's and I's call.
        s.copy(items = s.items + SchemaItem.Navigation(
            id = "event_theme_teams",
            label = "Teams",
            navigateTo = SportsPageSchema.NAV_GAMEDAY_TEAMS
        ))
    }

    /** The Theme page's framing: point at where the per-team detail lives, without duplicating it. */
    /**
     * The Theme doorway. **NO FOOTER, deliberately** — John, 2026-09-11: *"We don't need the
     * explanation that an event theme clears in the morning. that sentence can go."*
     *
     * 🔴 Do not reinstate one. It had three drafts and each was wrong in its own way: the first
     * pointed at "Settings → Sports" (there is no Settings surface — it is the Control Center) and
     * named the team list while saying nothing about turning today's theme off; the second pointed
     * at a sidebar override control that **does not exist yet** (measured: nothing in `sidebar/`
     * references event themes); the third merely narrated behaviour. Deleting it fixed all three at
     * once. The behaviour is unchanged and still ruled — the theme resets the next morning — it
     * simply does not need narrating on screen.
     */
    fun themeSection() = section()
}
