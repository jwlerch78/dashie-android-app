package com.dashieapp.Dashie.sidebar

/**
 * What a kid profile may reach in the NATIVE chrome of a kid tablet (board row 115).
 *
 * ## Why this exists at all
 *
 * A kid tablet is a web shell inside otherwise-unchanged native chrome. `setUiMode('full')`
 * fires on every authenticated boot regardless of shell (`core-initializer.js`), so Kotlin
 * treats a kid tablet exactly like a wall display and shows the sidebar, the portrait bottom
 * bar, the hamburger and its Control Center entry. The web shell hides the equivalent rows
 * from a kid and cannot see any of the native ones, so the two halves of the same screen
 * disagreed: a simplified web menu with the full adult chrome around it.
 *
 * 🔴 **This is UI SIMPLIFICATION, not containment — John's ruling, 2026-09-03.** The kid
 * tablet is something a child can leave; it is not a kiosk that holds them. Nothing here
 * refuses a path that merely exits the app, and the way back to the adult view is the JS
 * profile switcher, which is why reversibility (a role change restoring every row) is a
 * property this gate is tested for.
 *
 * ## Two halves, deliberately
 *
 * The web side learned that filtering the menu is not the same as guarding navigation:
 * `navigateToPage()` validated nothing while the menu filtered correctly. So this gate is
 * consulted **twice** — once where rows are drawn ([HamburgerPopout] hides them, the strip
 * drops view buttons) and once where actions fire
 * ([NativeSidebarController.handleHamburgerAction], the single dispatcher every entry point
 * funnels through). A row that escapes the filter still cannot fire.
 *
 * ## What this is NOT
 *
 * ⚠️ **Advisory, and deliberately so.** The role arrives as a push from the web shell
 * ([com.dashieapp.Dashie.halite.widgets.ShellRoleGate]); a kid tablet whose JS fails to
 * construct the renderer pushes nothing and everything stays open. That is the deliberate
 * direction — a restricted default would lock every existing device out of its own Settings
 * on the next APK, since a wall display never pushes a role at all. The real limit on what a
 * child may *do* is the server-side class gate, not this. The boundary John does want —
 * a PIN on switching profiles — is BACKLOG 48 and is deliberately NOT built: *"Don't build
 * the pin gate yet. I want to see it without that first."* Nothing here is PIN-shaped.
 *
 * Every predicate takes `isKid` explicitly rather than reading global state, so the whole
 * gate is decidable in a unit test.
 */
object KidTabletGate {

    /**
     * Dashboard views a kid profile may switch to. Mirrors the web shell's role allow-list
     * in `js/modules/MobileDashboard/ui/menu-items.js`: a kid sees calendar, chores,
     * rewards, photos and gps/location. `photos` has no view-switcher row, and `home` is
     * the Home Assistant dashboard — the native counterpart of the "Dashboards" row, which
     * is parent/owner only. Cross-boundary contract row 96.
     */
    // ⚠️ `calendar-week` is the SEVENTH enumeration of the view ids and the second one that
    // `d4dc309b` missed (with `NativeSidebarController.viewButtons`). It is the SAME calendar
    // widget in a different mode, so allowing `calendar` and refusing `calendar-week` would hide
    // half a feature from a kid profile for no stated reason — and `visibleViews` filters on this
    // set too, so the button would vanish rather than fail, which is harder to notice.
    // "sports" is here because the WEB menu already shows a Sports row to a kid
    // (`check-kid-allowlist.mjs` lists it among the kid rows). Leaving it out natively would
    // recreate exactly the web-visible / native-hidden asymmetry contract row 97 exists to
    // catch, and would make the button vanish on a kid tablet rather than fail loudly.
    val VIEW_ALLOW_LIST = setOf("calendar", "calendar-week", "chores", "rewards", "location", "sports", "weather")

    /**
     * The views DRAWN on a kid tablet's strip / bottom bar: a subset of [VIEW_ALLOW_LIST]. EMPTY since
     * 2026-10-04 (John: "simplify the sidebar to menu and the avatar at the top left. We'll want the nav to
     * flow through the main menu"): every view is reached from My stuff and left with the page header's
     * Back. (History: three views per IU mockup v4, then Sports added 2026-10-01, then none.) Refusal still
     * checks [VIEW_ALLOW_LIST], never this: a menu-only view refused when tapped from My stuff would be a
     * dead menu entry.
     * Twin of `KID_STRIP_VIEWS` in js/shared/kid-tablet/kid-allow-list.js; `npm run lint:kid-allowlist`.
     */
    val STRIP_VIEWS = emptySet<String>()

    /**
     * Hamburger actions hidden from a kid profile.
     *
     * ⚠️ **This set SHRANK on 2026-09-03, on John's ruling.** It first held EXIT, RELOAD and
     * SLEEP as well. John: *"the kids app should be something the kid can exit; it is not a
     * dashboard"* — so nothing that merely exits or refreshes the app may be refused here.
     * EXIT, RELOAD and SLEEP are deliberately absent and must stay absent.
     *
     * What remains is screen-removal, not containment:
     *  · CONTROL_CENTER — the gateway to Settings and Account. A kid has no use for it, and
     *    the web menu already hides the equivalent rows.
     *    ⚠️ EXCEPT on a kid-tablet DASHBOARD, where it is the Parents route and the only way out
     *    (John's M1 ruling, 2026-09-27): see [allowsAction]. The set itself is unchanged.
     *  · LOCK — tapping it raises a PIN dialog whose PIN the child does not know. Hiding it
     *    protects the child from trapping themselves, which is the opposite of containment.
     *  · PIN — pin/unpin the sidebar: a configuration control, not a use.
     * ⚠️ LOCK and PIN began as my judgement and are now RULED — John, 2026-09-03, asked with
     * the full set in front of him: *"keep both hidden."* So all three members of this set
     * are a product decision, not an implementation preference. `theBlockedSetIsExactlyWhatWasRuled`
     * asserts the whole set, in both directions, so a future edit has to argue with the ruling.
     */
    val BLOCKED_ACTIONS = setOf(
        HamburgerPopout.HamburgerAction.CONTROL_CENTER,
        HamburgerPopout.HamburgerAction.LOCK,
        HamburgerPopout.HamburgerAction.PIN,
        // Theme (2026-10-18). Blocked because of where it LEADS: on a non-alpha account the row opens
        // native Settings, which is PIN-gated, so leaving it visible would show a child a wall rather
        // than a feature - a dead control by another route. The row hides itself: applyKidRestrictions
        // derives the hidden ids from THIS set through ROW_IDS_BY_ACTION, so there is no second list.
        HamburgerPopout.HamburgerAction.THEME
    )

    /**
     * UNLOCK and PIN_RECOVERY are NOT blocked: they are how a grown-up gets back in.
     *
     * 🔑 **Control Center on a kid-tablet DASHBOARD (John's M1 ruling, 2026-09-27):** the kid menu's
     * Parents entry opens Control Center, and that is the ONLY way out of kid mode on the dashboard
     * shell (rulings 12-13, kid-tablet plan §9a). So a kid may open it when [isKidTabletDevice] is
     * true. That bit is only ever true on the DASHBOARD shell (the web shell pushes it as
     * `kidsModeEnabled && isDashboardShell`), so on today's PHONE-shell kid tablets CONTROL_CENTER
     * stays blocked exactly as before, and [BLOCKED_ACTIONS] (John's 09-03 ruling) is unchanged. This
     * decouples the Parents route from the fork flip instead of pairing the two.
     */
    fun allowsAction(
        action: HamburgerPopout.HamburgerAction,
        isKid: Boolean,
        isKidTabletDevice: Boolean = false
    ): Boolean =
        !isKid || action !in BLOCKED_ACTIONS ||
            (action == HamburgerPopout.HamburgerAction.CONTROL_CENTER && isKidTabletDevice)

    fun allowsView(viewId: String, isKid: Boolean): Boolean =
        !isKid || viewId in VIEW_ALLOW_LIST

    /**
     * The view-switcher rows to render. Callers must keep their RAW enabled list and call
     * this on every render — filtering the stored list in place would make the restriction
     * one-way, and a switch back to a parent profile could not restore the rows. The
     * profile switcher is the household's route back to Settings, so that matters.
     */
    /**
     * The strip is ALWAYS pinned on a kid-tablet device (John, 2026-09-28: "the sidebar needs to be pinned
     * in kids mode"). An override, never a write: the user's own pin pref is untouched, so a tablet taken
     * out of kid mode is back on whatever it had. Pinned also makes the web layout reserve the strip's
     * width, so the strip stops covering the dashboard's left edge.
     */
    fun effectivePinned(userPinned: Boolean, isKidTabletDevice: Boolean): Boolean = userPinned || isKidTabletDevice

    /** Kid-mode control size relative to the normal strip (buttons + icons; the strip WIDTH is unchanged,
     *  so the web layout's reserved width still matches). John, 2026-09-28: "icons larger". */
    const val KID_CONTROL_SCALE = 1.4f

    fun visibleViews(enabledViewIds: List<String>, isKid: Boolean, isKidTabletDevice: Boolean = false): List<String> =
        when {
            // Kid-tablet DASHBOARD (device-keyed, ruling 13): the DRAWN tier, for whoever is acting.
            // Refusal still checks VIEW_ALLOW_LIST (allowsView), never this: two tiers, plan §8.3.
            isKidTabletDevice -> enabledViewIds.filter { it in STRIP_VIEWS }
            isKid -> enabledViewIds.filter { it in VIEW_ALLOW_LIST }
            else -> enabledViewIds
        }

    // ⚠️ There is deliberately NO predicate here for the system-Settings escape chords
    // (long-press BACK, KEYCODE_SETTINGS). One was written on 2026-09-03 and REMOVED the
    // same day on John's ruling: "the kids app should be something the kid can exit; it is
    // not a dashboard." Blocking the way out would have contradicted the product, and the
    // escape is not a hole to close. If a future change wants containment, that is the PIN
    // gate on profile switching (BACKLOG 48), not a key-event refusal here.
}
