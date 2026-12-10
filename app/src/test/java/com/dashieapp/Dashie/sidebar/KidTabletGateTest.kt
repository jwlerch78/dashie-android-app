package com.dashieapp.Dashie.sidebar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The kid-tablet native gate, and the two directions it must not get wrong.
 *
 * Rule 9 — every leg shown RED by mutation before being trusted (recorded in A-status s183):
 *  1. drop the `!isKid ||` escape ⇒ `parentKeepsEverything` + `unknownRoleKeepsEverything`
 *     fail. The mutation that matters most: it locks EVERY existing device out of its own
 *     Settings, because a wall display never pushes a role at all.
 *  2. `allowsAction` = `!isKid` (deny a kid everything) ⇒ `kidKeepsTheWayBackIn` fails.
 *     ⚠️ It does NOT fail the blocked-action legs — they still get `false`, which is why
 *     mutation 6 exists. Recorded as measured, not as predicted: my first draft of this
 *     list claimed those legs caught it and they do not.
 *  3. `visibleViews` filters unconditionally ⇒ `parentKeepsEveryView` +
 *     `restrictionIsReversible` fail.
 *  4. `"home"` added to `VIEW_ALLOW_LIST` ⇒ 4 legs fail.
 *  5. UNLOCK added to `BLOCKED_ACTIONS` ⇒ `kidKeepsTheWayBackIn` fails — the leg that
 *     protects the household's route out of a restricted tablet.
 *  6. CONTROL_CENTER removed from `BLOCKED_ACTIONS` ⇒ `kidCannotReachTheControlCentre`
 *     fails. Run because nothing else in the list exercised the headline assertion, and an
 *     assertion no mutation can break is one that has never been observed doing its job.
 */
class KidTabletGateTest {

    // ── The restriction itself ───────────────────────────────────────

    @Test
    fun kidCannotReachTheControlCentre() {
        // The gateway to native Settings and Account: the whole reason this gate exists.
        assertFalse(
            KidTabletGate.allowsAction(HamburgerPopout.HamburgerAction.CONTROL_CENTER, isKid = true)
        )
    }

    /**
     * 🔴 The ruling, as a test. John, 2026-09-03: "the kids app should be something the kid
     * can exit; it is not a dashboard." EXIT, RELOAD and SLEEP were in the blocked set for
     * about an hour and came out again. This leg exists so they cannot quietly go back in.
     */
    @Test
    fun kidCanStillLeaveOrRefreshTheApp() {
        listOf(
            HamburgerPopout.HamburgerAction.EXIT,
            HamburgerPopout.HamburgerAction.RELOAD,
            HamburgerPopout.HamburgerAction.SLEEP
        ).forEach {
            assertTrue(
                "$it only exits or refreshes the app and must stay reachable for a kid",
                KidTabletGate.allowsAction(it, isKid = true)
            )
        }
    }

    /** Hidden as screen-simplification: a PIN dialog whose PIN the child does not know. */
    @Test
    fun kidDoesNotSeeTheLockOrPinRows() {
        assertFalse(KidTabletGate.allowsAction(HamburgerPopout.HamburgerAction.LOCK, isKid = true))
        assertFalse(KidTabletGate.allowsAction(HamburgerPopout.HamburgerAction.PIN, isKid = true))
    }

    @Test
    fun kidCannotSwitchToTheHaDashboard() {
        assertFalse(KidTabletGate.allowsView("home", isKid = true))
    }

    @Test
    fun kidKeepsTheViewsTheWebMenuGivesThem() {
        listOf("calendar", "chores", "rewards", "location").forEach {
            assertTrue("$it is on the web kid allow-list", KidTabletGate.allowsView(it, isKid = true))
        }
    }

    /** UNLOCK and PIN_RECOVERY are how a grown-up gets back in — never blocked. */
    @Test
    fun kidKeepsTheWayBackIn() {
        assertTrue(
            KidTabletGate.allowsAction(HamburgerPopout.HamburgerAction.UNLOCK, isKid = true)
        )
        assertTrue(
            KidTabletGate.allowsAction(HamburgerPopout.HamburgerAction.PIN_RECOVERY, isKid = true)
        )
    }

    // ── The compatibility direction, which matters more ──────────────

    /**
     * A parent profile on a kid tablet keeps the parent chrome. This is what makes the
     * profile switcher — the household's route back to Settings — usable at all.
     */
    @Test
    fun parentKeepsEverything() {
        HamburgerPopout.HamburgerAction.values().forEach {
            assertTrue("$it must be allowed when not a kid", KidTabletGate.allowsAction(it, isKid = false))
        }
    }

    /**
     * The device that never reports a role at all — every wall display, TV and kiosk, and
     * any tablet running a webapp older than the push. `isKid` is false there, and false
     * must mean UNRESTRICTED or the next APK locks them all out of their own Settings.
     */
    @Test
    fun unknownRoleKeepsEverything() {
        assertTrue(
            KidTabletGate.allowsAction(HamburgerPopout.HamburgerAction.CONTROL_CENTER, isKid = false)
        )
        assertTrue(KidTabletGate.allowsView("home", isKid = false))
        assertTrue(KidTabletGate.allowsView("anything-at-all", isKid = false))
    }

    @Test
    fun parentKeepsEveryView() {
        val enabled = listOf("home", "calendar", "chores", "rewards", "location")
        assertEquals(enabled, KidTabletGate.visibleViews(enabled, isKid = false))
    }

    // ── The set itself, and its correspondence with the rows ─────────

    /**
     * U's N65: pin the SET membership, not only the predicate's behaviour. The behavioural
     * legs above already cover this — mutation 6 (CONTROL_CENTER removed) reds
     * `kidCannotReachTheControlCentre`, and `kidCanStillLeaveOrRefreshTheApp` reds if
     * EXIT/RELOAD/SLEEP go back in — so this leg is a second lock on the same door,
     * expressed against the DATA rather than through `allowsAction`. Cheap, and it names
     * John's ruling at the place someone would edit the set.
     */
    @Test
    fun theBlockedSetIsExactlyWhatWasRuled() {
        // All three are ruled: Control Center by O/U's reading of row 127, and Lock + Pin by
        // John directly with the full set in front of him ("keep both hidden", 2026-09-03).
        listOf(
            HamburgerPopout.HamburgerAction.CONTROL_CENTER,
            HamburgerPopout.HamburgerAction.LOCK,
            HamburgerPopout.HamburgerAction.PIN
        ).forEach {
            assertTrue(
                "$it is in the ruled hidden set",
                it in KidTabletGate.BLOCKED_ACTIONS
            )
        }
        // ── 🔴 THE FOURTH, AND THIS LEG IS WHY IT IS DOCUMENTED RATHER THAN JUST ADDED ──────────────
        //
        // THEME (2026-10-18). This leg's own message was "adding a fourth needs a ruling, not a commit",
        // and it fired on exactly that attempt - the tripwire worked, so it keeps its teeth here rather
        // than being relaxed to a >= check.
        //
        // ⚠️ ITS PROVENANCE IS WEAKER THAN THE OTHER THREE, AND THAT IS STATED ON PURPOSE. Lock and Pin
        // are John's own words with the full set in front of him. THEME is **O's ruling of 2026-10-18**
        // while approving the hamburger Theme row, on the mechanism rather than the policy: the row leads
        // to native Settings, which is PIN-gated, so a visible row would show a child a wall instead of a
        // feature - a dead control by another route. John was told in one line; if he says a kid SHOULD
        // reach it, this entry comes out and the row then needs its own kid-safe destination.
        //
        // The split is kept visible (three + one, not a flat four) so the next reader can see which
        // entries carry John's word and which carry a thread's ruling. A FIFTH still needs a ruling.
        assertTrue(
            "THEME is blocked: it leads to PIN-gated Settings (O, 2026-10-18)",
            HamburgerPopout.HamburgerAction.THEME in KidTabletGate.BLOCKED_ACTIONS
        )
        assertEquals(
            "the set is John's three plus THEME - adding a fifth needs a ruling, not a commit",
            4,
            KidTabletGate.BLOCKED_ACTIONS.size
        )
        listOf(
            HamburgerPopout.HamburgerAction.EXIT,
            HamburgerPopout.HamburgerAction.RELOAD,
            HamburgerPopout.HamburgerAction.SLEEP
        ).forEach {
            assertFalse(
                "$it only exits or refreshes the app - John's ruling keeps it out of the blocked set",
                it in KidTabletGate.BLOCKED_ACTIONS
            )
        }
        listOf(
            HamburgerPopout.HamburgerAction.UNLOCK,
            HamburgerPopout.HamburgerAction.PIN_RECOVERY
        ).forEach {
            assertFalse("$it is how a grown-up gets back in", it in KidTabletGate.BLOCKED_ACTIONS)
        }
    }

    /**
     * Every blocked action must own at least one popout row, or the row stays on screen
     * while the tap is refused — a dead control, which is worse than either half alone.
     * The rows are DERIVED from this set now, so this leg guards the derivation's input:
     * an action added to the set with no row mapping.
     */
    @Test
    fun everyBlockedActionHasRowsToHide() {
        KidTabletGate.BLOCKED_ACTIONS.forEach { action ->
            val rows = HamburgerPopout.ROW_IDS_BY_ACTION[action]
            assertTrue(
                "$action is blocked for kids but owns no row in ROW_IDS_BY_ACTION",
                rows != null && rows.isNotEmpty()
            )
        }
    }

    // ── The list transform ───────────────────────────────────────────

    @Test
    fun visibleViewsDropsOnlyTheDisallowedOnes() {
        val enabled = listOf("home", "calendar", "chores", "rewards", "location")
        assertEquals(
            listOf("calendar", "chores", "rewards", "location"),
            KidTabletGate.visibleViews(enabled, isKid = true)
        )
    }

    /** Order is the caller's, not ours — the strip lays rows out in the order it is given. */
    @Test
    fun visibleViewsPreservesOrder() {
        val enabled = listOf("location", "home", "calendar")
        assertEquals(listOf("location", "calendar"), KidTabletGate.visibleViews(enabled, isKid = true))
    }

    /**
     * The caller keeps its RAW list and re-renders through this on a role change, so the
     * same input must give the full list back when the role flips. A one-way restriction
     * would strand a parent on a tablet that had been a kid's.
     */
    @Test
    fun restrictionIsReversible() {
        val enabled = listOf("home", "calendar", "chores")
        val restricted = KidTabletGate.visibleViews(enabled, isKid = true)
        assertEquals(listOf("calendar", "chores"), restricted)
        assertEquals(enabled, KidTabletGate.visibleViews(enabled, isKid = false))
    }

    // ── Control Center on a kid-tablet DASHBOARD (M1, kid-tablet plan §7b amendment) ─────────
    // Mutation: drop the `&& isKidTabletDevice` term (CC for any kid) ⇒ `aPhoneShellKidStillCannotOpenControlCenter` red.
    @Test
    fun aKidOnAKidTabletDashboardMayOpenControlCenter() {
        assertTrue(KidTabletGate.allowsAction(HamburgerPopout.HamburgerAction.CONTROL_CENTER, isKid = true, isKidTabletDevice = true))
    }

    @Test
    fun aPhoneShellKidStillCannotOpenControlCenter() {
        assertFalse(KidTabletGate.allowsAction(HamburgerPopout.HamburgerAction.CONTROL_CENTER, isKid = true, isKidTabletDevice = false))
    }

    // Mutation: widen the exception to any blocked action ⇒ red. LOCK and PIN stay blocked (09-03 ruling).
    @Test
    fun theDeviceBitOpensOnlyControlCenterNotLockOrPin() {
        assertFalse(KidTabletGate.allowsAction(HamburgerPopout.HamburgerAction.LOCK, isKid = true, isKidTabletDevice = true))
        assertFalse(KidTabletGate.allowsAction(HamburgerPopout.HamburgerAction.PIN, isKid = true, isKidTabletDevice = true))
    }

    // ── two tiers on a kid-tablet DASHBOARD (plan §8.3): the strip draws STRIP_VIEWS for whoever acts ──
    // Mutation: device branch filters VIEW_ALLOW_LIST instead of STRIP_VIEWS ⇒ red (menu-only views drawn).
    @Test
    fun aKidTabletDashboardDrawsNoViewButtonsForWhoeverActs() {
        // John, 2026-10-04: the kid strip is the avatar + My stuff only; navigation flows through the menu.
        // Mutation: device branch filters VIEW_ALLOW_LIST (or anything non-empty) instead of STRIP_VIEWS ⇒ red.
        val enabled = listOf("calendar", "calendar-week", "chores", "rewards", "location", "sports", "home")
        assertEquals(emptyList<String>(), KidTabletGate.visibleViews(enabled, isKid = true, isKidTabletDevice = true))
        assertEquals(emptyList<String>(), KidTabletGate.visibleViews(enabled, isKid = false, isKidTabletDevice = true))
    }

    // Smart Home (HC 10-14): never on a kid tablet - the widget mode is off there AND a tap on its button is refused.
    // Control: the same id is allowed for an adult, so the refusal is the kid term, not an unknown id.
    @Test
    fun theSmartHomeViewIsRefusedToAKidAndAllowedToAnAdult() {
        assertFalse(KidTabletGate.allowsView("smart-home", isKid = true))
        assertTrue(KidTabletGate.allowsView("smart-home", isKid = false))
    }

    // The strip tier is only what is DRAWN; refusal still allows a menu-only view (ALLOWED tier).
    @Test
    fun aMenuOnlyViewIsNotRefusedJustBecauseItIsOffTheStrip() {
        assertTrue(KidTabletGate.allowsView("location", isKid = true))
        assertTrue(KidTabletGate.allowsView("sports", isKid = true))
    }

    // Mutations: drop the device term ⇒ red (an unpinned kid tablet hides the strip, and the web layout
    // leaves the strip covering the dashboard); force true ⇒ red (every family dashboard pinned).
    @Test
    fun aKidTabletIsAlwaysPinnedAndNobodyElseIsForced() {
        assertTrue(KidTabletGate.effectivePinned(userPinned = false, isKidTabletDevice = true))
        assertTrue(KidTabletGate.effectivePinned(userPinned = true, isKidTabletDevice = true))
        assertTrue(KidTabletGate.effectivePinned(userPinned = true, isKidTabletDevice = false))
        assertFalse(KidTabletGate.effectivePinned(userPinned = false, isKidTabletDevice = false))
    }

    // The kid controls must fit INSIDE the unchanged 69dp strip (the web layout reserves that width):
    // a 50dp button and a 30dp icon scaled must stay narrower than the strip.
    @Test
    fun kidControlsAreLargerButStillFitTheStrip() {
        assertTrue(KidTabletGate.KID_CONTROL_SCALE > 1f)
        assertTrue(30f * KidTabletGate.KID_CONTROL_SCALE < 69f - 16f)
    }
}
