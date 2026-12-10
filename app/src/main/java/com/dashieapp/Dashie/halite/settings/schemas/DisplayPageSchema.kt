package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SchemaPickerOption
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection
import com.dashieapp.Dashie.halite.settings.schema.SubScreenSchema

/**
 * Schema definition for the consolidated Display settings page.
 *
 * Sections:
 * 1. Dashboard — Layout mode, Theme
 * 2. Screen Management — Sleep Mode, Screensaver, Wake Mode, Calibration
 * 3. Display Preferences — Dashboard Zoom, Sidebar Icon Size, Screen Off, Auto Brightness
 */
object DisplayPageSchema {

    // Per-account dashboard items (Layout, Theme, Animations) are visible
    // whenever the user has a Dashie account, regardless of their current
    // layout mode. Previously gated on `display.layoutMode != 'kiosk'`,
    // which created a chicken-and-egg trap: signed-in users in kiosk mode
    // (e.g. trial-expired users who picked "Continue with HA Only") had no
    // way to switch back to widgets/single-panel because the Layout entry
    // was hidden. Account.isLinked is the correct gate per the schema's
    // intent: hide only in pure kiosk (no Dashie account at all).
    private val hasDashieAccount = Condition.IsTrue("account.isLinked")

    // D.56 — Dashie cloud "Dashboard" items (Layout, Theme, Animations,
    // Animation Level) are hidden when the user is in `ha_only` mode
    // (trial-expired → "Continue with HA Only"). The legitimate path
    // back to a Dashie experience is the B.2 subscribe-restore flow,
    // not Settings. Without this gate the user could escape ha_only
    // kiosk lockdown by switching Layout to Widgets via Settings —
    // which also corrupted the `kiosk_from_ha_only` flag (see D.56 in
    // the beta plan). The visibility shape mirrors the not-signed-in
    // case: no Dashie features visible in Settings.
    private val notHaOnly = Condition.IsFalse("subscription.isHaOnly")

    /**
     * 🔴 Product decision 2026-08-21: *"widget layout and themes can't work without a full paying
     * account, though. This is a shared voice account. There are no widgets active."* Reported
     * from a shared-voice-account device in HA mode showing Layout, Themes and Font Size.
     *
     * [hasDashieAccount] + [notHaOnly] BOTH PASS on such a device — it is linked, and its
     * subscription status is not `ha_only` — so the gate conflated "has an account" with "has
     * widgets to configure".
     *
     * `account.haOnlyDisplay` is the discriminator, and it is two-sided safe, which matters here
     * because over-gating strips Layout/Theme from a paying family:
     *  - shared voice account / self-provisioned kiosk → true  → widget rows hidden (the fix)
     *  - paying family device sitting in kiosk LAYOUT mode   → false → Layout/Theme still shown,
     *    so the `:20-38` chicken-and-egg rationale (switching back to widgets) is fully preserved
     *
     * 🔴 **Correction, row 182 (2026-09-06).** This paragraph used to justify the choice by
     * quoting `haOnlyDisplay`'s own KDoc — *"set once when a kiosk provisions itself… never set
     * for a full-app device"* — and that quoted sentence was **false**. The D2 voice-only
     * sign-in (`JsBridgeSystemDelegate.returnToKioskAfterSignIn`) is a second writer, nothing
     * ever cleared the flag, and John hand-tested the consequence on a Samsung: a device that
     * signed in from the HA view and then moved to the widgets dashboard sat here with
     * `haOnlyDisplay = true`, so **this gate hid Layout/Theme/Animations from a paying family
     * device with its dashboard on screen** — the exact over-gating the sentence above says
     * matters. The predicate is still right; its safety now rests on `clearHaOnlyDisplay`
     * enforcing the invariant at every transition, not on a claim about how many writers exist.
     *
     * 📌 Deliberately NOT `FeatureVisibilityPreferences.isHidden(<widget feature>)`, which the
     * handoff spec proposed: measured against `feature_access` on BOTH staging and prod
     * (2026-08-21), there is no widgets/dashboard row — the table holds 12 per-FEATURE ids
     * (calendar, photos, chores, …) and nothing representing the dashboard surface itself.
     * Inventing one would have needed a min_tier ruling, and gating on that snapshot would also
     * have inherited the un-deployed `ccb6a9ac5` refresh bug. This predicate needs neither.
     */
    private val notSharedVoiceKiosk = Condition.IsFalse("account.haOnlyDisplay")

    // internal: HomeAssistantPageSchema's Show HA Dashboard row uses this SAME "full Dashie mode" answer (HC 11-13).
    internal val dashieDashboardVisible = Condition.And(listOf(
        hasDashieAccount,
        notHaOnly,
        notSharedVoiceKiosk
    ))

    /**
     * 🎯 Gate for the WIDGET-SCOPED rows (Widget Zoom, Font Size) — board row 225.
     *
     * **John, 2026-09-09, verbatim:** *"the font size and widget zoom settings should not be
     * visible on the display settings page in kiosk mode. There are no widgets or font sizes to
     * change with those."* ⇒ the condition is **what is on screen**, not who is signed in.
     *
     * That distinction is the whole design. The obvious reading of his report — he found it after
     * signing out — points at [hasDashieAccount], and **that predicate would have left the bug
     * live for a SIGNED-IN device in kiosk mode**, which is most of the HA fleet. Sign-out was how
     * he reached it, not the condition.
     *
     * `account.showsDashboard` is the same predicate `MainUrlHandler.determineInitialUrl:101` uses
     * to decide whether the widget dashboard loads at all, so "this is true" and "widgets are on
     * screen" are one statement read in two places. Deliberately NOT composed here as
     * `And(isLinked, !forceKioskMode, !haOnlyDisplay)` — that would be a hand-mirror of
     * `AccountPreferences:210` (standing rule 1), and it would drift the moment that definition
     * gains a term.
     *
     * ⚠️ **This REPLACES `And(NotEquals(display.layoutMode,"kiosk"), notSharedVoiceKiosk)`, and
     * dropping `layoutMode` is the point rather than a simplification.** `display.layoutMode` is
     * a SYNCED key (`device-settings-writer.js:282`); the three terms inside `showsDashboard` are
     * all device-local. The `:245-248` comment that used to sit on these rows had already found
     * that leak in 2026-08-21 and added a device-scoped term *beside* the synced one instead of
     * removing it, so the gate still asked partly about some other tablet.
     *
     * 📌 Audited before the swap: no writer can produce `layoutMode=="kiosk"` with
     * `forceKioskMode==false` (`JsBridgeSystemDelegate:517` rejects "kiosk" outright; the schema,
     * lockdown and launch paths all write both). The two writers that diverge the other way —
     * `DashieJSBridge.setForceKioskMode` and the Account→Mode toggle — are handled CORRECTLY by
     * this predicate and were NOT by the old one.
     *
     * 🔴 Known, pre-existing, and NOT new exposure: `haOnlyDisplay` wrongly true on a paying
     * device (row 182) hides these rows with widgets on screen. The gate this replaces already
     * carried `haOnlyDisplay` via `notSharedVoiceKiosk`, and `clearHaOnlyDisplay` now enforces the
     * invariant at every transition.
     *
     * **Scope is VISIBILITY ONLY** (John: *"retaining those values is fine"*). Nothing here reads,
     * writes or clears `display.widgetZoom` / `display.widgetFontSize` — clearing them on kiosk
     * entry would repeat row 212's over-correction, which erased theme/layout/screensaver.
     */
    private val showingWidgetDashboard = Condition.IsTrue("account.showsDashboard")

    // Wake mode conditions (for calibration items on the wake mode sub-screen)
    private val isCameraMode = Condition.Equals("display.motionWakeMode", "camera")
    private val isFaceMode = Condition.Equals("display.motionWakeMode", "face")

    /** Advanced tablet-control visibility — see AdvancedPageSchema for the full rationale. */
    internal val advancedVisible = Condition.Or(listOf(
        Condition.IsTrue("home_assistant.enabled"),
        Condition.IsTrue("advanced.tabletControlsEnabled")
    ))

    /**
     * @param isHaEnabled controls whether the "Kiosk mode (HA-only)" picker
     *   option appears — kiosk requires a configured HA URL to land on.
     * @param isDevFlavor controls whether "Canvas (Dev)" is offered — only
     *   in the `dev` build flavor, hidden in staging + prod.
     */
    fun create(isHaEnabled: Boolean = false, isDevFlavor: Boolean = false, isTv: Boolean = false, showEventTheme: Boolean = false, previewing: Boolean = false,
               isLinked: Boolean = false, storedThemeName: String? = null) = SettingsPageSchema(
        id = "display",
        title = "Display",
        sections = listOf(
            dashboardSection(),
            ScreenManagementSection.section(),
            displayPreferencesSection()
        ),
        subScreens = mapOf(
            "display-orientation-lock" to orientationLockSubScreen(),
            "display-theme" to themeSubScreen(showEventTheme, previewing, isLinked, storedThemeName),
            // Its own file: this one was 712 lines against file-size-gate's 800 budget.
            "display-header-text" to HeaderTextSubScreen.subScreen(),
            "display-animation-level" to animationLevelSubScreen(),
            "display-dashboard-zoom" to dashboardZoomSubScreen(),
            "display-widget-zoom" to widgetZoomSubScreen(),
            "display-font-size" to fontSizeSubScreen(),
            "display-display-size" to displaySizeSubScreen(),
            "display-screen-off-behavior" to screenOffBehaviorSubScreen(isTv)
        )
    )

    // ── Section 1: Dashboard ──────────────────────────────────────────

    private fun dashboardSection() = SettingsSection(
        header = "Dashboard",
        // D.56 follow-up — gate the entire Dashboard section, including
        // the "DASHBOARD" header. Previously items were individually
        // gated on hasDashieAccount; the section header rendered even
        // when all items were hidden (visible orphan), and ha_only users
        // saw Theme / Animations / Animation Level since those weren't
        // ha_only-aware.
        visibleWhen = dashieDashboardVisible,
        items = listOf(
            // Kid mode is the 4th option here (John, 2026-09-27). A Navigation to a native dialog, NOT a
            // Picker with settingKey: a Picker writes through the value provider, which would make Kotlin a
            // writer of kid-ness (U spec §5(a)). The dialog writes display.kidsMode through the JS single
            // writer and the layout pref directly (kid-tablet plan §7a; LayoutModeDialog.kt).
            SchemaItem.Navigation(
                id = "layout_mode",
                label = "Layout",
                navigateTo = "ext:layout_mode",
                displayValueKey = "display.layoutModeDisplay"
            ),
            // Orientation lock — only meaningful in Widgets mode. Single
            // Panel + Kiosk follow whatever orientation the device is in.
            // Hidden on TVs: their HDMI output is fixed landscape (no
            // rotatable display / accelerometer), so a portrait lock can't
            // truly rotate — it only pillar-boxes a portrait window into the
            // landscape frame. Portrait is a tablet-only feature for now.
            SchemaItem.Navigation(
                id = "orientation_lock",
                label = "Orientation",
                navigateTo = "display-orientation-lock",
                displayValueKey = "display.orientationLockDisplay",
                directPicker = true,
                visibleWhen = Condition.And(listOf(
                    Condition.Equals("display.layoutMode", "widgets"),
                    Condition.IsFalse("device.isTv")
                ))
            ),
            SchemaItem.Navigation(
                id = "theme",
                label = "Theme",
                navigateTo = "display-theme",
                // What is ON SCREEN (John 11-18: a Default row over a Thanksgiving dashboard was the confusion), e.g.
                // "Thanksgiving · today"; the household's own theme otherwise. ThemeTodayPage.
                displayValueKey = com.dashieapp.Dashie.halite.settings.pages.display.ThemeTodayPage.KEY_ROW_VALUE,
                // Still a direct picker where Theme holds only the picker (a kiosk / unlinked device): isPickerOnly.
                directPicker = true
            ),
            // Holiday themes moved INTO Theme → Automatic (John 11-18, Option A). It was here, under Theme, since 11-16.
            SchemaItem.Toggle(
                id = "animations_enabled",
                label = "Animations",
                settingKey = "display.animationsEnabled",
                onChanged = "notifyAnimationsEnabledChanged",
                // A family with no overlay has no themed animations to enable, so the toggle
                // (and Animation Level below) is meaningless there.
                //
                // ⚠️ This used to read `NotEquals(display.themeFamily, "default")` — a PROXY
                // that was true only while `default` was the only family without an overlay.
                // `blue` shipped without one, so Blue users got a toggle that controlled
                // nothing, and every new non-seasonal family would have added another. The
                // condition now asks the question it means: does this family have an overlay?
                // (derived in ThemeSettingsWiring, which owns the set and carries the gate).
                visibleWhen = Condition.IsTrue("display.themeHasOverlay")
            ),
            SchemaItem.Navigation(
                id = "animation_level",
                label = "Animation Level",
                navigateTo = "display-animation-level",
                displayValueKey = "display.animationLevelDisplay",
                directPicker = true,
                visibleWhen = Condition.And(listOf(
                    Condition.IsTrue("display.themeHasOverlay"),
                    Condition.IsTrue("display.animationsEnabled")
                ))
            ),
            // ── HEADER TEXT (John, 2026-10-01), "under animation level" ───────────────────
            // What the dashboard header says: today's event/holiday line (the default and the
            // behaviour every install had before this existed), the family name, or the
            // household's own string.
            //
            // 🔴 THE CONDITION IS NOT THE ANIMATIONS CONDITION, THOUGH HE SAID "same as
            // animations". The animation rows gate on `display.themeHasOverlay` — whether the
            // chosen family HAS an overlay — which is not a mode at all. Copying it would hide
            // Header Text on Default and Blue, families with no overlay, for no reason.
            //
            // ⚠️ AND THIS CONDITION IS A KNOWN APPROXIMATION — named here rather than
            // discovered later. The honest question is "does this screen render a header at
            // all", and MEASURED (2026-10-01) only two of the four default layouts place a
            // header widget: Classic Grid and Portrait Grid do; Single Panel and Mixed do NOT.
            // `layoutMode == "widgets"` covers kiosk and single-panel but NOT a widgets-layout
            // device whose header was deleted, or Mixed — there the row shows and controls
            // nothing. That is the shape of the `blue` defect the comment on `animations_enabled`
            // above describes, one level subtler.
            //
            // 📌 THE FIX IS AGREED AND NOT YET BUILT: a derived `display.hasHeaderWidget`, the
            // same shape as `display.themeHasOverlay` (ThemeSettingsWiring:82), computed in JS —
            // which owns the layout model and is the only side that can answer it — and pushed
            // here as a read-only boolean. ONE expression, two readers, so the web and native
            // surfaces cannot disagree about it. Swap this condition for it when it lands; this
            // is a DELIBERATE TEMPORARY, taken so the row ships on the 1.1.8a cadence, not an
            // oversight.
            SchemaItem.Navigation(
                id = "header_text",
                label = "Header Text",
                navigateTo = "display-header-text",
                displayValueKey = "display.headerTextModeDisplay",
                directPicker = true,
                visibleWhen = Condition.Equals("display.layoutMode", "widgets")
            ),
            // The free-text field, visible ONLY while the mode is Custom — John's words, and the
            // reason it is a SECOND key rather than a payload inside the mode: switching to
            // Family-name-only and back must not destroy what the household typed.
            //
            // ⚠️ `dialogMode` is not decoration. The inline-EditText path lets the on-screen
            // keyboard cover the field on a tablet, which is the surface this is for.
            //
            // 🔴 STORED VERBATIM. The renderer's `updateFamilyName` reformats what it is given
            // ("Smith Reunion" → "The Smith Reunion Family"); Custom bypasses that, so nothing
            // here may normalise it either. The dialog trims surrounding whitespace and writes
            // exactly what was typed. An empty custom string is a real stored value — the
            // RENDERER falls back to the family name, because the header widget's standing rule
            // is never a blank header.
            SchemaItem.TextInput(
                id = "header_text_custom",
                label = "Custom Text",
                settingKey = "display.headerTextCustom",
                placeholder = "What the header should say",
                dialogMode = true,
                dialogTitle = "Header Text",
                // 🔴 NO `onChanged` — deliberately, and this is option (A). These keys live in
                // `dashie_lite_prefs`, which IS in SettingsSyncNotifier.SYNCED_PREF_FILES, and
                // they carry PREF_KEY_TO_CATEGORY rows, so the notifier dispatches
                // `native-settings-changed` on its own and JS reads the category back. A bespoke
                // broadcast here would be a second path doing the notifier's job — which is what
                // `animation_level` has to do only because it sits in an UNWATCHED prefs file.
                visibleWhen = Condition.And(listOf(
                    Condition.Equals("display.layoutMode", "widgets"),
                    Condition.Equals("display.headerTextMode", "custom")
                ))
            )
        )
    )


    // ── Section 3: Display Preferences ────────────────────────────────

    private fun displayPreferencesSection() = SettingsSection(
        header = "Display Preferences",
        items = listOf(
            SchemaItem.Navigation(
                id = "dashboard_zoom",
                label = "HA Dashboard Zoom",
                navigateTo = "display-dashboard-zoom",
                displayValueKey = "display.dashboardZoomDisplay",
                directPicker = true,
                // Only meaningful when HA is configured — HA-only users
                // expect this control to be present, full-Dashie users
                // without HA see only the Widget Zoom row below.
                visibleWhen = Condition.IsTrue("home_assistant.enabled")
            ),
            SchemaItem.Navigation(
                id = "widget_zoom",
                label = "Widget Zoom",
                navigateTo = "display-widget-zoom",
                displayValueKey = "display.widgetZoomDisplay",
                directPicker = true,
                // Hidden whenever this device is not showing the widget dashboard — kiosk
                // shows only HA, so Dashie core widgets (calendar/chores/rewards/locations)
                // aren't on screen and Widget Zoom would be a dead control.
                visibleWhen = showingWidgetDashboard
            ),
            SchemaItem.Navigation(
                id = "font_size",
                label = "Font Size",
                navigateTo = "display-font-size",
                displayValueKey = "display.widgetFontSizeDisplay",
                directPicker = true,
                // Scales web widget text (calendar, chores, weather, photos).
                // Like Widget Zoom, only meaningful when Dashie widgets are on screen.
                visibleWhen = showingWidgetDashboard
            ),
            // The screensaver forecast card's light/dark choice USED TO LIVE HERE as "Weather Card"
            // (D-026, Atif 09-11). Moved 2026-09-29 on John's word — "The Weather card setting for
            // dark/light was put in the wrong place. It should be in the screensaver settings menu
            // right next to Forecast Card Size (call it forecast card style)."
            // It is now ScreensaverPageSchema.forecastCardStyleItem(), rendered in all three modes
            // that show the card. 🔴 The KEY did not move: it is still `display.weatherCardStyle`,
            // because that is what decides the sync category in user_devices.settings and renaming
            // it would orphan every device's stored value. Nothing to migrate; nothing to add back
            // here.
            SchemaItem.Navigation(
                id = "display_size",
                label = "Display Size",
                navigateTo = "display-display-size",
                displayValueKey = "display.displaySizeDisplay",
                directPicker = true
                // Scales native chrome/overlays (sidebar, control center, music/
                // video/timer/voice). Useful on every device class, so no kiosk gate.
                // DECIDED DELIBERATELY, 2026-08-21 (it was flagged beside the widget
                // rows): it stays UNGATED. Unlike Layout/Theme/Font Size/Widget Zoom this scales
                // NATIVE chrome, and a shared-voice kiosk has all of it — sidebar, control
                // center, the voice overlay. It is not a widget-scoped control, so the ruling
                // ("there are no widgets active") does not reach it.
            ),
            SchemaItem.Navigation(
                id = "screen_off_behavior",
                label = "Screen Off Behavior",
                navigateTo = "display-screen-off-behavior",
                displayValueKey = "display.screenOffBehaviorDisplay",
                directPicker = true,
                visibleWhen = advancedVisible
            ),
            SchemaItem.Toggle(
                id = "auto_brightness_enabled",
                label = "Auto Brightness",
                sublabel = "Adjust brightness using light sensor",
                settingKey = "display.autoBrightnessEnabled",
                visibleWhen = advancedVisible
            ),
            SchemaItem.Action(
                id = "configure_auto_brightness",
                label = "Configure Auto-Brightness",
                action = "openAutoBrightnessSettings",
                visibleWhen = Condition.And(listOf(
                    advancedVisible,
                    Condition.IsTrue("display.autoBrightnessEnabled")
                ))
            )
        )
    )

    // ── Sub-screens ───────────────────────────────────────────────────


    private fun orientationLockSubScreen() = SubScreenSchema(
        title = "Orientation",
        parent = "display",
        sections = listOf(
            SettingsSection(
                footer = "Auto follows the device's rotation sensor. The fixed orientations lock the dashboard regardless of how the device is held — useful for wall-mounted TVs and tablets without a usable accelerometer. \"Reverse\" variants flip 180° so you can mount the device upside-down without flipping content too.",
                items = listOf(
                    SchemaItem.Picker(
                        id = "orientation_lock_picker",
                        label = "Orientation",
                        settingKey = "display.orientationLock",
                        options = listOf(
                            SchemaPickerOption("auto", "Auto"),
                            SchemaPickerOption("landscape", "Landscape"),
                            SchemaPickerOption("landscape_reverse", "Landscape (reversed)"),
                            SchemaPickerOption("portrait", "Portrait"),
                            SchemaPickerOption("portrait_reverse", "Portrait (reversed)")
                        ),
                        onChanged = "notifyOrientationLockChanged"
                    )
                )
            )
        )
    )

    /** @param showEventTheme `AlphaSurfaces.sports` for this account; false (unknown) leaves Event themes out. */
    private fun themeSubScreen(showEventTheme: Boolean, previewing: Boolean = false, isLinked: Boolean = false,
                               storedThemeName: String? = null) = SubScreenSchema(
        title = "Theme",
        parent = "display",
        sections = listOfNotNull(
            // ⚖️ John 11-18 (Option A): NOW SHOWING first, only while an automatic theme is eligible today, with
            // "Change today's theme" — the dashboard chooser's own options. null = nothing today; the screen is as before.
            com.dashieapp.Dashie.halite.settings.pages.display.ThemeTodayPage.nowSection(storedThemeName),
            // 🔴 THEME FIRST — AND THIS REVERSES AN EARLIER RULING OF JOHN'S. Read both halves
            // before reordering again. John, 2026-09-29: "theme is by itself at the top, then
            // Event themes is the next section with the enable toggle as the first item and then
            // [the preview] as the second option." The family picker had been sitting in a
            // HEADERLESS section directly beneath the "Event themes" header, so it read as part
            // of that feature rather than as the control this page exists for.
            //
            // 📌 WHY THE EARLIER RULING NO LONGER APPLIES, rather than merely being outvoted.
            // On 2026-09-11 John put Event themes first because "we'll be adding more themes that
            // might bury that below" — a list growing one entry per season pushing everything
            // under it down. That premise is now FALSE: a SchemaItem.Picker renders as ONE row
            // showing its current value (SchemaSettingsFragment:256) and the options live on
            // their own PickerSubScreenFragment. The families list can grow without limit and
            // this page does not get one line longer, so nothing below it can sink.
            SettingsSection(
                // "Your theme" (John 11-18): the household's pick, what shows on an ordinary day.
                header = "Your theme".takeIf { isLinked || showEventTheme },
                items = listOf(
                    SchemaItem.Picker(
                        id = "theme_family_picker",
                        label = "Theme",
                        settingKey = "display.themeFamily",
                        options = listOf(
                            SchemaPickerOption("default", "Default"),
                            SchemaPickerOption("blue", "Blue"),
                            // Row 167 unit ② — the dim-panel families, for a user
                            // on a low-contrast monitor who could not tell which
                            // calendar column was today. Not seasonal; year-round
                            // choices that sit in the list like Blue does.
                            //
                            // ⚠️ These ids are a CROSS-BOUNDARY CONTRACT with
                            // THEME_FAMILIES in js/ui/themes/theme-registry.js,
                            // which is the single writer. A family missing HERE is
                            // unreachable on a tablet (native Settings is the
                            // primary surface); an id here that JS does not know
                            // writes a themeFamily no CSS matches and the dashboard
                            // falls back to default light with no error. Both
                            // failures are silent, which is why
                            // `npm run lint:theme-families` cross-checks the two
                            // lists. See .reference/JS_KOTLIN_CONTRACTS.md.
                            SchemaPickerOption("marigold", "Marigold"),
                            SchemaPickerOption("fern", "Fern"),
                            SchemaPickerOption("orchid", "Orchid"),
                            // ── HOLIDAY starts here (index 5) ──────────────────
                            // Board row 207, John 2026-09-07: separate Standard
                            // and Holiday themes with section labels.
                            SchemaPickerOption("halloween", "Halloween"),
                            SchemaPickerOption("christmas", "Christmas"),
                            SchemaPickerOption("thanksgiving", "Thanksgiving"),
                            SchemaPickerOption("hanukkah", "Hanukkah"),
                            SchemaPickerOption("newyear", "New Year"),
                            SchemaPickerOption("valentines", "Valentine's"),
                            SchemaPickerOption("stpatricks", "St. Patrick's"),
                            // Birthday (tier 3, 2026-10-06): four colours, picked by hand for now.
                            SchemaPickerOption("birthday-blue", "Birthday Blue"),
                            SchemaPickerOption("birthday-purple", "Birthday Purple"),
                            SchemaPickerOption("birthday-pink", "Birthday Pink"),
                            SchemaPickerOption("birthday-green", "Birthday Green")
                        ),
                        // Row 207. ⚠️ THE BOUNDARY IS NOT A CHOICE — it is DERIVED
                        // from `seasonal: { month }` in THEME_FAMILIES
                        // (js/ui/themes/theme-registry.js). A family with that key
                        // auto-activates in its month (`getSeasonalThemeFamily()`);
                        // one without is a year-round choice, and the registry
                        // already documents that distinction as deliberate at
                        // theme-registry.js:92. So this surfaces a taxonomy the
                        // codebase already maintains rather than inventing one.
                        //
                        // 🔴 The INDEX is the mirrored fact, and it is gated:
                        // `npm run lint:theme-families` now fails if any family at
                        // or after this boundary lacks `seasonal`, or any family
                        // before it has one. Move a family across this line without
                        // changing the registry and the gate names it. Adding a new
                        // seasonal family and appending it to the END of this list
                        // is therefore correct by construction; inserting it above
                        // index 5 is caught.
                        sectionHeaders = listOf("Standard" to 0, "Holiday" to 5),
                        onChanged = "notifyThemeFamilyChanged"
                    )
                )
                // ⚠️ NO FOOTER. It read "Seasonal themes (Halloween, Christmas) auto-activate
                // during their respective months" — true, informative, and it had NEVER BEEN
                // VISIBLE, because `directPicker` discarded it along with everything else below
                // the picker. So keeping it hidden is the no-user-visible-change option and making
                // it appear is the change. John spent 2026-09-11 stripping subtext from these
                // surfaces, so a NEW sentence arriving on a screen he is actively curating is the
                // surprising outcome, not the safe one. Deleted rather than surfaced (O ruled,
                // John informed, one line to restore if he wants the explanation).
            ),
            // AUTOMATIC (John 11-18, Option A): Holiday themes moved here from the Display page. Signed-in only, as before (the
            // kiosk shell has no holiday controller), so an unlinked device's Theme stays the bare picker (isPickerOnly).
            SettingsSection(header = "Automatic",
                items = listOf(com.dashieapp.Dashie.halite.settings.pages.display.HolidayThemesPage.displayRow())).takeIf { isLinked },
            // 🔴 EVENT THEMES SECOND, WITH THE OLD "Sports" SECTION FOLDED INTO IT (John,
            // 2026-09-29). The preview row used to be its own `header = "Sports"` section at the
            // bottom; John asked for it as the second item under Event themes, so that header is
            // gone and the row moves up.
            //
            // ⚠️ THE LABEL GAINS "sports" — John's own wording — BECAUSE THE HEADER CARRIED IT.
            // Under a "Sports" header "Preview a team theme" was unambiguous; under "Event
            // themes" it would read as a preview of any team theme at all.
            //
            // ⚠️ It was previously LAST on the screen deliberately ("a debugging surface, not a
            // choice a household makes on the way past"). John's 09-29 ordering supersedes that.
            //
            // 🔴 THE SAME FRAGMENT THE SPORTS PAGE RENDERS — see EventThemeSection. John,
            // 2026-09-10: "We'll need to make these settings available on themes and sports."
            // Two doorways, one piece of state. The preview rows are appended with `copy`, the
            // same shape `EventThemeSection.sportsSection()` already uses for its extra row, so
            // the SHARED toggle definition stays untouched. Do NOT re-declare that toggle here —
            // a hand-mirror of one piece of state fails silently and reads as a broken feature.
            //
            // ⚠️ This belongs on THIS sub-screen rather than the Display root because an event
            // theme overrides the family chosen above it, so a user asking "why is my dashboard
            // orange" finds both in one place.
            //
            // ⚠️ `directPicker` IS STILL LIVE FOR NON-ALPHA ACCOUNTS and this reordering does not
            // change that: with showEventTheme=false the screen is one section holding one
            // Picker, so `isPickerOnly` still shortcuts straight to the family list. Read
            // `isPickerOnly` before adding any section here — it swallowed this whole fragment
            // until 2026-09-11.
            //
            // 🔒 ALPHA ONLY (release gate, O -3d 2026-09-14): the provider passes
            // AlphaSurfaces.sports. The Sports page keeps its own copy because that page is
            // refused at its own door (SettingsPageGate). The preview is a way INTO the sports
            // themes, never a way around the gate on them — the JS refuses it too
            // (game-day-controller.previewTeam). The preview screens are THREAD I's pickers,
            // parameterised (pages/display/ThemePreviewSettings.kt).
            EventThemeSection.themeSection().let { s ->
                s.copy(items = s.items + SchemaItem.Navigation(
                    id = "theme_preview_team",
                    label = "Preview a sports team theme",
                    navigateTo = "ext:theme_preview_leagues"
                ) + listOfNotNull(
                    // Only while something IS previewed (Y, 2026-09-20, on the device pass — it
                    // used to show always, which is not what O approved, and offered to stop a
                    // preview nobody had started). `previewing` comes from ThemePreviewState via
                    // the schema provider, refreshed by the JS read-back.
                    SchemaItem.Navigation(
                        id = "theme_preview_stop",
                        label = "Stop preview",
                        navigateTo = "ext:theme_preview_stop"
                    ).takeIf { previewing }
                ))
            }.takeIf { showEventTheme }
            // ⚠️ THE "Dark Mode" TOGGLE WAS HERE AND IS DELETED (John, 2026-09-11: "i dont' need
            // dark mode there. We have it elsewhere."). It was a DUPLICATE, not the control: dark
            // mode lives in the sidebar brightness popout — the sun icon —
            // `sidebar/BrightnessPopout.kt:15,27,35,77-82` plus `bindTV` at `:90-94`, which is what
            // John actually uses. 📌 It had also never rendered here (same `directPicker` swallow),
            // so nothing a user could reach is being removed. Do not re-add it: two controls for
            // one pref is how they come to disagree.
        )
    )

    private fun animationLevelSubScreen() = SubScreenSchema(
        title = "Animation Level",
        parent = "display",
        sections = listOf(
            SettingsSection(
                items = listOf(
                    SchemaItem.Picker(
                        id = "animation_level_picker",
                        label = "Animation Level",
                        settingKey = "display.animationLevel",
                        // Still: no movers and every picture still (John 11-20); the TV default (AnimationLevel.kt).
                        options = listOf(
                            SchemaPickerOption("still", "Still"),
                            SchemaPickerOption("low", "Low"),
                            SchemaPickerOption("high", "High")
                        ),
                        onChanged = "notifyAnimationLevelChanged"
                    )
                )
            )
        )
    )

    private fun dashboardZoomSubScreen() = SubScreenSchema(
        title = "HA Dashboard Zoom",
        parent = "display",
        sections = listOf(
            SettingsSection(
                items = listOf(
                    SchemaItem.Picker(
                        id = "dashboard_zoom_picker",
                        label = "Zoom Level",
                        settingKey = "display.dashboardZoom",
                        options = listOf(
                            SchemaPickerOption("25", "25%"),
                            SchemaPickerOption("50", "50%"),
                            // Row 163 — John, 2026-09-06: "Add 60" (60 ONLY, not 65). The report
                            // behind it is a beta user who finds 50 % too far out and 75 % too far
                            // in, so the gap between those two rungs is the entire point of this
                            // option. ⚠️ This is the HA DASHBOARD zoom; `display.widgetZoom` below
                            // has a near-identical ladder and is a DIFFERENT setting — an edit
                            // aimed here that lands there changes the wrong product surface and
                            // nothing would fail.
                            SchemaPickerOption("60", "60%"),
                            SchemaPickerOption("75", "75%"),
                            SchemaPickerOption("90", "90%"),
                            SchemaPickerOption("100", "100%"),
                            SchemaPickerOption("110", "110%"),
                            SchemaPickerOption("125", "125%"),
                            SchemaPickerOption("150", "150%"),
                            SchemaPickerOption("175", "175%"),
                            SchemaPickerOption("200", "200%"),
                            SchemaPickerOption("250", "250%"),
                            SchemaPickerOption("300", "300%"),
                            SchemaPickerOption("custom", "Custom", isCustomInput = true)
                        ),
                        onChanged = "notifyZoomChanged",
                        customInputPlaceholder = "10–300"
                    )
                )
            )
        )
    )

    private fun widgetZoomSubScreen() = SubScreenSchema(
        title = "Widget Zoom",
        parent = "display",
        sections = listOf(
            SettingsSection(
                items = listOf(
                    SchemaItem.Picker(
                        id = "widget_zoom_picker",
                        label = "Zoom Level",
                        settingKey = "display.widgetZoom",
                        options = listOf(
                            SchemaPickerOption("50", "50%"),
                            SchemaPickerOption("75", "75%"),
                            SchemaPickerOption("90", "90%"),
                            SchemaPickerOption("100", "100%"),
                            SchemaPickerOption("110", "110%"),
                            SchemaPickerOption("125", "125%"),
                            SchemaPickerOption("150", "150%"),
                            SchemaPickerOption("175", "175%"),
                            SchemaPickerOption("200", "200%"),
                            SchemaPickerOption("custom", "Custom", isCustomInput = true)
                        ),
                        onChanged = "notifyWidgetZoomChanged"
                    )
                )
            )
        )
    )

    private fun fontSizeSubScreen() = SubScreenSchema(
        title = "Font Size",
        parent = "display",
        sections = listOf(
            SettingsSection(
                items = listOf(
                    SchemaItem.Picker(
                        id = "font_size_picker",
                        label = "Font Size",
                        settingKey = "display.widgetFontSize",
                        options = listOf(
                            SchemaPickerOption("75", "75%"),
                            SchemaPickerOption("100", "100%"),
                            SchemaPickerOption("125", "125%"),
                            SchemaPickerOption("150", "150%"),
                            SchemaPickerOption("175", "175%"),
                            SchemaPickerOption("200", "200%"),
                            SchemaPickerOption("custom", "Custom", isCustomInput = true)
                        ),
                        onChanged = "notifyFontSizeChanged"
                    )
                )
            )
        )
    )

    private fun displaySizeSubScreen() = SubScreenSchema(
        title = "Display Size",
        parent = "display",
        sections = listOf(
            SettingsSection(
                items = listOf(
                    SchemaItem.Picker(
                        id = "display_size_picker",
                        label = "Display Size",
                        settingKey = "display.displaySize",
                        options = listOf(
                            SchemaPickerOption("100", "100%"),
                            SchemaPickerOption("125", "125%"),
                            SchemaPickerOption("150", "150%"),
                            SchemaPickerOption("175", "175%"),
                            SchemaPickerOption("200", "200%"),
                            SchemaPickerOption("custom", "Custom", isCustomInput = true)
                        ),
                        onChanged = "notifyDisplaySizeChanged"
                    )
                )
            )
        )
    )

    // ── Sidebar Icon Size: RETIRED 2026-09-30 (John: "Yes - let's remove sidebar icon size") ──
    //
    // It multiplied into the SAME pixels as Display Size — SidebarScaling.effectiveMultiplier was
    // deviceBoost × sidebarIconSize × displaySize — so two user-facing knobs produced one outcome and
    // neither one's effect was predictable from its own label. Display Size reaches the same chrome
    // and stays.
    //
    // 🔴 The pref is no longer READ (SidebarScaling now uses a literal 1f). That was deliberate and is
    // the whole point: leaving the read in place would strand any device that had set 1.3 at 1.3
    // forever with no UI to discover or change it — an unattributable per-device offset, strictly
    // worse than the redundancy being removed. O read staging before this landed: 17 rows at the
    // default "1", 20 absent, ZERO non-default. ⚠️ That count is STAGING ONLY — prod (~14 external
    // households) was not readable and is unmeasured, so a prod device that did set a non-default
    // value will visibly change on upgrade. Accepted knowingly, not overlooked.
    //
    // DisplayPreferences.sidebarIconSize and the SETTINGS_KEY_MAP readback entry are intentionally
    // KEPT: the property still backs the Console's historical view and keeps `lint:settings`
    // consistent between the two repos. Retired means unread and unreachable, not deleted.

    private fun screenOffBehaviorSubScreen(isTv: Boolean) = SubScreenSchema(
        title = "Screen Off Behavior",
        parent = "display",
        sections = listOf(
            SettingsSection(
                items = listOf(
                    SchemaItem.Picker(
                        id = "screen_off_picker",
                        label = "Behavior",
                        settingKey = "display.screenOffBehavior",
                        // Black Overlay leaves the LED backlight on — on TVs
                        // that's indistinguishable from "do nothing" and not
                        // a useful screen-off behavior. Only offer Power Off.
                        options = buildList {
                            if (!isTv) {
                                add(SchemaPickerOption("black_overlay", "Black Overlay",
                                    "Screen goes black but LED backlight stays on"))
                            }
                            add(SchemaPickerOption("power_off", "Power Off Screen",
                                "Turns off display hardware (saves power)"))
                        },
                        onChanged = "notifyScreenOffChanged"
                    )
                )
            )
        )
    )

}
