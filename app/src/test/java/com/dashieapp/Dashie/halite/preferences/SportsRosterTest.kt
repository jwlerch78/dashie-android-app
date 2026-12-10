package com.dashieapp.Dashie.halite.preferences

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * **The v2 roster reader/editor — contract row 123.**
 *
 * ## The bug these tests exist for
 *
 * A household follows two pro teams and one kid's team. The user taps one pro team in the native
 * picker. Before 2026-09-11 that one tap **deleted the kid's team** — its colours, `cheerName`,
 * `memberId` and the `youthSlot` position — from `user_settings`, on every device, and
 * `sports-writer` then deleted the games it had already written to the calendar.
 *
 * 🔴 **Nothing was corrupt and nothing threw.** `SportsPreferences.selectedTeams()` returned
 * `List<Pair<league, teamKey>>`, a type that *cannot represent a youth team*; the toggle rebuilt the
 * roster from those pairs and handed it to `dashieSports.setSelectedTeams`, which REPLACES the
 * stored value. A correct parse, a successful write, a cheerful `ok:true`, and a child's games gone.
 *
 * That is why [rosterSurvivesAProToggle] is the centrepiece: it asserts on the fields a
 * `List<Pair>` round-trip is *structurally incapable* of carrying.
 *
 * ## Robolectric
 *
 * Only for a real `org.json` — the JVM stub throws on every call. No Android framework is touched;
 * `SportsRoster` is pure. Precedent: `SubscriptionPlanDisplayTest`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])   // Robolectric caps below this module's targetSdk; matches the sibling tests.
class SportsRosterTest {

    private fun v2(vararg entries: JSONObject): String =
        JSONObject().put("version", 2).put("teams", JSONArray().apply { entries.forEach { put(it) } })
            .toString()

    private fun pro(league: String, key: String, extras: JSONObject.() -> Unit = {}) =
        JSONObject().put("id", "$league:$key").put("kind", "pro")
            .put("league", league).put("teamKey", key).apply(extras)

    private fun youth(id: String, extras: JSONObject.() -> Unit = {}) =
        JSONObject().put("id", id).put("kind", "youth").put("sport", "soccer").apply(extras)

    private fun ok(raw: String): JSONArray {
        val r = SportsRoster.parse(raw)
        assertTrue("expected Ok, got $r", r is SportsRoster.Result.Ok)
        return (r as SportsRoster.Result.Ok).entries
    }

    // ── The regression, stated as the household sees it ────────────────────────

    /**
     * 🔴 THE ONE THAT MATTERS. Toggling a pro team must not disturb anything else in the roster.
     *
     * Asserts on `cheerName`, `colors` and the `youthSlot` specifically because those are exactly
     * what a `List<Pair<league, teamKey>>` rebuild drops — the test fails if anyone reintroduces
     * the pair-based editor, no matter how correct the parse is.
     */
    @Test
    fun rosterSurvivesAProToggle() {
        val raw = v2(
            pro("nfl", "buccaneers"),
            JSONObject().put("id", "youthSlot").put("kind", "youthSlot"),
            youth("kid-1") {
                put("cheerName", "Go Blue Crew")
                put("colors", JSONObject().put("primary", "#0044cc").put("secondary", "#ffffff"))
                put("memberId", "member-7")
                put("calendarId", "cal-99")
            }
        )

        val next = SportsRoster.withProToggled(ok(raw), "nfl", "lions")

        // The added team is there…
        assertTrue("the toggled-on team should be present",
            SportsRoster.proPairs(next).contains("nfl" to "lions"))

        // …and so is EVERYTHING ELSE, field for field.
        val kid = (0 until next.length()).map { next.getJSONObject(it) }
            .firstOrNull { it.optString("id") == "kid-1" }
        assertNotNull("the youth team was DELETED by a pro toggle — this is the shipped bug", kid)
        assertEquals("Go Blue Crew", kid!!.optString("cheerName"))
        assertEquals("#0044cc", kid.optJSONObject("colors")?.optString("primary"))
        assertEquals("member-7", kid.optString("memberId"))
        assertEquals("cal-99", kid.optString("calendarId"))

        assertTrue("the youthSlot position was lost — kids' games lose their place in the order",
            (0 until next.length()).any {
                next.getJSONObject(it).optString("kind") == "youthSlot"
            })
    }

    /** A field this build has never heard of must survive a toggle — that is the pass-through rule. */
    @Test
    fun unknownFieldsSurviveAToggle() {
        val raw = v2(pro("nfl", "buccaneers") { put("someFutureField", "written by a newer device") })
        val next = SportsRoster.withProToggled(ok(raw), "nfl", "lions")
        val bucs = (0 until next.length()).map { next.getJSONObject(it) }
            .first { it.optString("teamKey") == "buccaneers" }
        assertEquals(
            "a newer device's field was stripped; one household updating one device first loses data",
            "written by a newer device", bucs.optString("someFutureField")
        )
    }

    @Test
    fun togglingOffRemovesOnlyThatTeam() {
        val raw = v2(pro("nfl", "buccaneers"), pro("nfl", "lions"), youth("kid-1"))
        val next = SportsRoster.withProToggled(ok(raw), "nfl", "lions")
        assertEquals(listOf("nfl" to "buccaneers"), SportsRoster.proPairs(next))
        assertTrue("removing a pro team must not remove the youth team",
            (0 until next.length()).any { next.getJSONObject(it).optString("id") == "kid-1" })
    }

    // ── Refused ≠ empty ───────────────────────────────────────────────────────

    /**
     * 🔴 An unreadable roster must REFUSE, never degrade to `[]`.
     *
     * `[]` is the un-follow state, and un-following deletes a household's written season. A future
     * version reaches an older client whenever one device updates first, so this is a real path.
     */
    @Test
    fun anUnknownVersionIsRefusedNotEmptied() {
        val r = SportsRoster.parse(JSONObject().put("version", 99).put("teams", JSONArray()).toString())
        assertTrue("a v99 roster must be Refused, never read as 'follows nobody'",
            r is SportsRoster.Result.Refused)
    }

    @Test
    fun garbageIsRefused() {
        assertTrue(SportsRoster.parse("not json at all") is SportsRoster.Result.Refused)
        assertTrue(SportsRoster.parse("{\"version\":2}") is SportsRoster.Result.Refused)
    }

    /**
     * ⚠️ ABSENT IS NOT UNREADABLE, and this test exists because I asserted the opposite and was
     * wrong. A never-configured device has no stored value; there is no prior selection, so there
     * is nothing to be wrong about and `Ok(empty)` is correct. Refusing here would brick the team
     * picker on every fresh install — the toggle refuses on `Refused`, so a new household could
     * never add its first team.
     *
     * The distinction the whole design rests on: **`Refused` means "a roster exists and this build
     * cannot read it"**, which is when writing would destroy something. Nothing exists here.
     */
    @Test
    fun aNeverConfiguredDeviceFollowsNobodyAndIsNotAnError() {
        assertEquals(0, ok(null.let { SportsRoster.serialize(JSONArray()) }).length())
        val fresh = SportsRoster.parse(null)
        assertTrue("an unset value must parse as 'follows nobody', not refuse",
            fresh is SportsRoster.Result.Ok)
        assertEquals(0, (fresh as SportsRoster.Result.Ok).entries.length())
        assertTrue(SportsRoster.parse("") is SportsRoster.Result.Ok)
    }

    /** Following nobody is a legitimate state and must parse, not refuse. */
    @Test
    fun emptyIsAValidRosterNotARefusal() {
        assertEquals(0, ok(v2()).length())
        assertEquals(0, ok("[]").length())
    }

    // ── v1 upgrade ────────────────────────────────────────────────────────────

    @Test
    fun v1ArraysUpgradeInMemory() {
        val entries = ok("""[{"league":"nfl","teamKey":"buccaneers"}]""")
        val e = entries.getJSONObject(0)
        assertEquals("pro", e.optString("kind"))
        assertEquals("nfl:buccaneers", e.optString("id"))
    }

    // ── The old-JS pre-flight ─────────────────────────────────────────────────

    /**
     * The predicate behind the compat refusal. Prod `sports-bridge.js` filters on string
     * `league`/`teamKey` and then maps to those two fields ONLY, and still returns `ok:true` — so
     * this must be decided BEFORE the write, because nothing afterwards can detect it.
     */
    @Test
    fun oldFilterLossIsDetectedBeforeTheWrite() {
        // A youth entry is dropped entirely by the old filter.
        assertNotNull("a youth entry would be dropped by pre-v2 JS and must be caught",
            SportsRoster.oldFilterWouldLose(ok(v2(pro("nfl", "bucs"), youth("kid-1")))))

        // A PRO team with an override is stripped too — the leg that a youth-only check misses.
        assertNotNull("a recoloured pro team loses its override on pre-v2 JS",
            SportsRoster.oldFilterWouldLose(
                ok(v2(pro("nfl", "bucs") { put("color", "#d50a0a") }))))

        // 🔴 The negative control, and it is what keeps the refusal SCOPED: a plain pro roster
        // round-trips through old JS losslessly (upgradeV1 re-derives id and kind), so it must NOT
        // be refused. Without this, every prod household loses the team picker until the next
        // web deploy — trading a data-loss bug for a much wider outage.
        assertNull("a plain pro roster is safe on old JS and must keep working",
            SportsRoster.oldFilterWouldLose(ok(v2(pro("nfl", "bucs"), pro("nfl", "lions")))))
    }

    // ── Counting ──────────────────────────────────────────────────────────────

    /** The `youthSlot` is a position, not a team: two kids' teams plus a slot is two teams. */
    @Test
    fun youthSlotIsNotCountedAsATeam() {
        val raw = v2(
            pro("nfl", "bucs"),
            JSONObject().put("id", "youthSlot").put("kind", "youthSlot"),
            youth("kid-1"), youth("kid-2")
        )
        assertEquals(3, SportsRoster.followedCount(ok(raw)))
    }

    @Test
    fun serializeRoundTrips() {
        val entries = ok(v2(pro("nfl", "bucs"), youth("kid-1")))
        assertEquals(2, ok(SportsRoster.serialize(entries)).length())
    }

    // ── Game-day participation (John, 2026-09-17) ─────────────────────────────

    /**
     * 🔴 ABSENT MEANS YES. Every roster stored before this field existed lacks it, so a default of
     * "no" would silently un-theme every household already following a team. JS owns the rule
     * (`team-roster.js` `themesGameDay`) and this is the mirror.
     */
    @Test
    fun absentThemesFieldMeansTheTeamThemes() {
        val entries = ok(v2(pro("nfl", "bucs"), youth("kid-1")))
        assertTrue(SportsRoster.themesGameDay(entries.getJSONObject(0)))
        assertTrue(SportsRoster.themesGameDay(entries.getJSONObject(1)))
    }

    /**
     * Strict about the boolean, exactly as JS is (`entry?.themes !== false`). Two different notions
     * of "off" over one stored field is how the tablet's checkmark starts disagreeing with what the
     * dashboard paints, so a stringly `"false"` counts as ON on BOTH sides.
     */
    @Test
    fun onlyARealBooleanFalseTurnsThemingOff() {
        val entries = ok(v2(
            pro("nfl", "bucs") { put("themes", false) },
            pro("nfl", "giants") { put("themes", "false") },
            pro("nfl", "jets") { put("themes", true) }
        ))
        assertEquals(false, SportsRoster.themesGameDay(entries.getJSONObject(0)))
        assertTrue(SportsRoster.themesGameDay(entries.getJSONObject(1)))
        assertTrue(SportsRoster.themesGameDay(entries.getJSONObject(2)))
    }

    /** Turning it back ON removes the key rather than writing `true` — one spelling of the default. */
    @Test
    fun toggleWritesFalseAndThenRemovesTheKey() {
        val entries = ok(v2(pro("nfl", "bucs")))
        val off = SportsRoster.withGameDayToggled(entries, "nfl:bucs")
        assertEquals(false, off.getJSONObject(0).opt("themes"))
        val backOn = SportsRoster.withGameDayToggled(off, "nfl:bucs")
        assertEquals(false, backOn.getJSONObject(0).has("themes"))
    }

    /**
     * 🔴 THE SAME PROMISE [rosterSurvivesAProToggle] MAKES, for the other editor: a field this build
     * has never heard of survives the flip. The entry is cloned rather than re-authored, so an
     * unknown key cannot be dropped on the way through.
     */
    @Test
    fun togglingThemingPreservesEveryOtherFieldAndEveryOtherEntry() {
        val entries = ok(v2(
            pro("nfl", "bucs") { put("color", "#d50a0a"); put("aFieldFromTheFuture", "keep me") },
            youth("kid-1") { put("name", "Raptors"); put("cheerName", "Jack") }
        ))
        val next = SportsRoster.withGameDayToggled(entries, "nfl:bucs")
        assertEquals(2, next.length())
        val bucs = next.getJSONObject(0)
        assertEquals("#d50a0a", bucs.opt("color"))
        assertEquals("keep me", bucs.opt("aFieldFromTheFuture"))
        // The untouched entry is carried over whole.
        val kid = next.getJSONObject(1)
        assertEquals("Raptors", kid.opt("name"))
        assertEquals("Jack", kid.opt("cheerName"))
        assertTrue(SportsRoster.themesGameDay(kid))
    }

    /** A kid's team themes on its game day like any other, so it must be governable the same way. */
    @Test
    fun aYouthTeamCanBeDeSelectedByItsOwnId() {
        val entries = ok(v2(pro("nfl", "bucs"), youth("kid-1")))
        val next = SportsRoster.withGameDayToggled(entries, "kid-1")
        assertTrue(SportsRoster.themesGameDay(next.getJSONObject(0)))
        assertEquals(false, SportsRoster.themesGameDay(next.getJSONObject(1)))
    }

    /** An id nothing matches changes nothing — the caller detects the no-op and refuses loudly. */
    @Test
    fun anUnknownIdLeavesTheRosterAlone() {
        val entries = ok(v2(pro("nfl", "bucs")))
        val next = SportsRoster.withGameDayToggled(entries, "nfl:not-followed")
        assertEquals(entries.toString(), next.toString())
    }

    /**
     * ⚠️ THE MIRROR IS NOT THIS FUNCTION'S TO MUTATE. `prefs.roster()` can hand its JSONArray
     * straight in, and an in-place edit would flip the stored value even on a path that then
     * REFUSES to write (old JS, or a dead WebView) — leaving the tablet showing a change that was
     * never persisted.
     */
    @Test
    fun theSourceArrayIsNotMutated() {
        val entries = ok(v2(pro("nfl", "bucs")))
        val snapshot = entries.toString()
        SportsRoster.withGameDayToggled(entries, "nfl:bucs")
        assertEquals(snapshot, entries.toString())
    }

    /** A pro entry with no stored `id` is still addressable — `league:teamKey`, as JS derives it. */
    @Test
    fun idIsDerivedWhenAbsent() {
        val bare = JSONObject().put("kind", "pro").put("league", "nfl").put("teamKey", "bucs")
        assertEquals("nfl:bucs", SportsRoster.idOf(bare))
        assertNull(SportsRoster.idOf(JSONObject().put("kind", "youth")))
    }

    /**
     * 🔴 HOW WIDE THE PRE-FLIGHT'S REFUSAL ACTUALLY IS — the measurement behind the vc245 device
     * finding. A YOUTH entry always carries authored fields (a name at minimum), so `oldFilterWouldLose`
     * returns non-null for ANY roster that contains one — including when the entry being toggled is a
     * bare pro team. Combined with `sportsJsRosterVersion` never being probed on a reachable path
     * (SportsSettings.kt, fixed in the same change as this test), that made EVERY roster write refuse
     * on a household with a kids' team, follow/unfollow included.
     */
    @Test
    fun aYouthEntryAloneMakesTheOldFilterLoseSomething() {
        val entries = ok(v2(pro("nfl", "bucs"), youth("kid-1") { put("name", "Raptors") }))
        val loss = SportsRoster.oldFilterWouldLose(entries)
        assertNotNull("a roster with a kids' team can never round-trip through old JS", loss)
        assertTrue("the message should name the dropped entry, got: $loss", loss!!.contains("DROPPED"))
        // And the control: an all-pro roster with nothing authored IS safe on old JS, which is why the
        // pre-flight is scoped rather than a blanket refusal.
        assertNull(SportsRoster.oldFilterWouldLose(ok(v2(pro("nfl", "bucs"), pro("nfl", "giants")))))
    }

    /**
     * 🔴 THE COMPAT PRE-FLIGHT MUST CATCH THIS FIELD, and it needed no teaching about it: prod's
     * old `.map(t => ({league, teamKey}))` strips `themes` while answering `ok:true`, so a household
     * on old JS would see the checkmark move and the dashboard keep theming. `oldFilterWouldLose`
     * flags any key outside the four derivable ones, so the toggle refuses loudly instead.
     */
    @Test
    fun oldJsWouldLoseTheThemesFieldSoThePreflightNamesIt() {
        val next = SportsRoster.withGameDayToggled(ok(v2(pro("nfl", "bucs"))), "nfl:bucs")
        val loss = SportsRoster.oldFilterWouldLose(next)
        assertNotNull("the pre-flight must refuse a roster carrying themes on old JS", loss)
        assertTrue("the message should name the field, got: $loss", loss!!.contains("themes"))
    }

    // ── followsPro — the predicate the sports-data notice depends on ─────────────────────────────
    //
    // Added 2026-09-21. The notice must fire on a FOLLOW and never on an unfollow, and
    // `toggleSportsTeam` is ONE function for both directions — so it asks `followsPro` before it writes.
    // If this predicate and `withProToggled` ever disagreed, a household would get the disclosure when
    // they REMOVED a team and not when they added one. They cannot disagree now: both call the same
    // private `matchesPro`, which is why it was extracted rather than copied.

    @Test
    fun `followsPro finds a followed pro team and misses one that is not there`() {
        val raw = v2(pro("nfl", "buccaneers"), pro("ncaaf", "florida-gators"))
        assertTrue(SportsRoster.followsPro(ok(raw), "nfl", "buccaneers"))
        assertTrue(SportsRoster.followsPro(ok(raw), "ncaaf", "florida-gators"))
        assertEquals(false, SportsRoster.followsPro(ok(raw), "nfl", "lions"))
        // Same teamKey, different league, is a different team.
        assertEquals(false, SportsRoster.followsPro(ok(raw), "ncaaf", "buccaneers"))
    }

    @Test
    fun `followsPro ignores a YOUTH entry that happens to share a teamKey`() {
        // A youth team is not a pro follow, so the notice must not think one is already followed.
        val raw = v2(youth("buccaneers") { put("cheerName", "Go"); put("teamKey", "buccaneers") })
        assertEquals(false, SportsRoster.followsPro(ok(raw), "nfl", "buccaneers"))
    }

    @Test
    fun `followsPro agrees with withProToggled about the DIRECTION of every toggle`() {
        // 🔴 THE INVARIANT THE NOTICE RESTS ON, asserted rather than assumed: not-followed means the
        // toggle ADDS, followed means it REMOVES. This is the leg that would go red if the two ever
        // drifted apart — which is the failure that would show a household the disclosure when they
        // REMOVED a team.
        val raw = v2(pro("nfl", "buccaneers"))
        val entries = ok(raw)

        val wasFollowing = SportsRoster.followsPro(entries, "nfl", "lions")
        assertEquals(false, wasFollowing)
        val added = SportsRoster.withProToggled(entries, "nfl", "lions")
        assertTrue("not followed ⇒ the toggle must ADD",
            SportsRoster.proPairs(added).contains("nfl" to "lions"))
        assertTrue("and it is now followed", SportsRoster.followsPro(added, "nfl", "lions"))

        val removed = SportsRoster.withProToggled(added, "nfl", "lions")
        assertEquals("followed ⇒ the toggle must REMOVE", false,
            SportsRoster.proPairs(removed).contains("nfl" to "lions"))
        assertEquals("and it is no longer followed", false,
            SportsRoster.followsPro(removed, "nfl", "lions"))
    }

    // ─────────────────────────────────────────────────────────────────────────────────────────────
    // `calendarHidden` — "Add games to my calendar" (favorite levels, John 2026-11-17)
    //
    // 🔴 THE POLARITY IS THE OPPOSITE OF `themes`, AND THAT IS WHAT THESE TESTS ARE REALLY FOR.
    // `themesGameDay` is `!= false` (absent = YES); `calendarOff` is `== true` (absent = NOT off).
    // Copying the former's form into the latter would make EVERY team in EVERY household read as
    // hidden — every roster predates the field — and no followed team's games would ever reach a
    // calendar again. A reviewer skimming two adjacent one-line readers would not notice.
    // ─────────────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `absent calendarHidden means the games ARE on the calendar`() {
        // Every roster in existence predates the field, so this is the state of all of them.
        val entries = ok("""{"version":2,"teams":[{"kind":"pro","league":"nfl","teamKey":"lions"}]}""")
        assertEquals("absent must NOT read as off", false, SportsRoster.calendarOff(entries.getJSONObject(0)))
    }

    @Test
    fun `only a strict true reads as off`() {
        // Mirrors JS `favorite-level.js#isCalendarOff` and `team-roster.js#normalizeEntry`, which stores
        // the field ONLY when strictly true. A stray value from an older build must not hide a team.
        for (odd in listOf("false", "\"yes\"", "\"true\"", "1", "0", "null")) {
            val raw = """{"version":2,"teams":[{"kind":"pro","league":"nfl","teamKey":"lions","calendarHidden":$odd}]}"""
            val entries = ok(raw)
            assertEquals("calendarHidden:$odd must not read as off", false,
                SportsRoster.calendarOff(entries.getJSONObject(0)))
        }
        val on = ok("""{"version":2,"teams":[{"kind":"pro","league":"nfl","teamKey":"lions","calendarHidden":true}]}""")
        assertEquals("and a real true does", true, SportsRoster.calendarOff(on.getJSONObject(0)))
    }

    @Test
    fun `toggling off writes true, and toggling back on REMOVES the key`() {
        // Absence is the only representation of "on" that exists, so turning it back on must not leave
        // `calendarHidden: false` behind — a second spelling of the default that JS's normaliser strips
        // on the next save anyway.
        val entries = ok("""{"version":2,"teams":[{"kind":"pro","league":"nfl","teamKey":"lions"}]}""")
        val id = SportsRoster.idOf(entries.getJSONObject(0))!!
        val off = SportsRoster.withCalendarToggled(entries, id)
        assertEquals("now off", true, SportsRoster.calendarOff(off.getJSONObject(0)))
        assertEquals("stored as a real true", true, off.getJSONObject(0).opt("calendarHidden"))
        val back = SportsRoster.withCalendarToggled(off, id)
        assertEquals("on again", false, SportsRoster.calendarOff(back.getJSONObject(0)))
        assertEquals("and the key is GONE, not false", false, back.getJSONObject(0).has("calendarHidden"))
    }

    @Test
    fun `toggling one team leaves every other entry and every unknown field untouched`() {
        // The bug this whole file exists for, in its newest form: one tap must not cost a kid's team its
        // colours, nor drop a field this build has never been taught.
        // ⚠️ The youth entry carries `id` and `sport` because the PARSER REFUSES one without them
        // ("youth entry needs an id"). My first fixture omitted both and the parse was Refused — a
        // fixture describing a state the producer cannot emit, which would have made this leg measure
        // the refusal path rather than the toggle. The file's own `youth()` builder encodes the real
        // shape; this literal now matches it.
        val raw = """{"version":2,"teams":[
            {"kind":"pro","league":"nfl","teamKey":"lions","futureField":"keep me"},
            {"kind":"pro","league":"nfl","teamKey":"bears"},
            {"id":"y-1","kind":"youth","sport":"soccer","name":"Celtic","calendarId":"c","calendarIds":["c"],"color":"#005A9C","memberId":"m1"}
        ]}"""
        val entries = ok(raw)
        val lions = SportsRoster.idOf(entries.getJSONObject(0))!!
        val out = SportsRoster.withCalendarToggled(entries, lions)
        assertEquals("no entry lost", 3, out.length())
        assertEquals("the unknown field survives the flip", "keep me", out.getJSONObject(0).opt("futureField"))
        assertEquals("the other pro team is untouched", false, out.getJSONObject(1).has("calendarHidden"))
        assertEquals("the kid's team keeps its colour", "#005A9C", out.getJSONObject(2).opt("color"))
        assertEquals("and its memberId", "m1", out.getJSONObject(2).opt("memberId"))
    }

    @Test
    fun `an id that matches nothing changes nothing`() {
        // A stale screen can ask to toggle a team the household has since removed. That must be inert
        // rather than dropping an entry or appending one.
        val entries = ok("""{"version":2,"teams":[{"kind":"pro","league":"nfl","teamKey":"lions"}]}""")
        val out = SportsRoster.withCalendarToggled(entries, "nfl:not-a-team")
        assertEquals(1, out.length())
        assertEquals(false, out.getJSONObject(0).has("calendarHidden"))
        assertEquals("lions", out.getJSONObject(0).opt("teamKey"))
    }

    // ── B14: a NEW follow starts with its games OFF (John, 2026-11-18) ─────────
    //
    // 🔴 THE MIGRATION LEG IS THE ONE THAT MATTERS. `proEntry` is shared between the follow and
    // `upgradeV1`, so the tempting one-line "default in the factory" would hide every game for every
    // household still on a v1 roster — invisibly, because no pre-existing roster carries the field.
    // The `upgradeV1 output is CLEAN` leg below is the only thing that reds on that change.

    @Test
    fun `withCalendarOff switches the matched team off and leaves the rest alone`() {
        val entries = ok(v2(pro("nfl", "lions"), pro("nhl", "oilers")))
        val out = SportsRoster.withCalendarOff(entries, "nhl", "oilers")
        assertEquals(2, out.length())
        val lions = (0 until out.length()).map { out.getJSONObject(it) }.first { it.opt("teamKey") == "lions" }
        val oilers = (0 until out.length()).map { out.getJSONObject(it) }.first { it.opt("teamKey") == "oilers" }
        assertEquals("the followed team is off", true, SportsRoster.calendarOff(oilers))
        assertEquals("the other team must NOT acquire the field", false, lions.has("calendarHidden"))
    }

    @Test
    fun `withCalendarOff is idempotent and never writes false`() {
        // ⚠️ v2, NOT a bare array: a bare array is the v1 shape, and `upgradeV1` rebuilds every entry
        // through `proEntry`, which DROPS `calendarHidden`. A v1 fixture carrying the field expresses a
        // state the producer cannot emit — v1 predates the field entirely.
        val entries = ok(v2(pro("nhl", "oilers") { put("calendarHidden", true) }))
        val out = SportsRoster.withCalendarOff(entries, "nhl", "oilers")
        assertEquals(true, SportsRoster.calendarOff(out.getJSONObject(0)))
        // Only ever `true`; absence is the on state, so a stored `false` would be a second spelling.
        assertEquals(true, out.getJSONObject(0).opt("calendarHidden"))
    }

    @Test
    fun `withCalendarOff does NOT reuse the toggle - an already-off team stays off`() {
        // 🔴 The whole reason this is a SETTER. `withCalendarToggled` on an off entry turns it back ON,
        // which on the follow path would silently put a household's games back without being asked.
        val entries = ok(v2(pro("nhl", "oilers") { put("calendarHidden", true) }))
        val toggled = SportsRoster.withCalendarToggled(entries, "nhl:oilers")
        assertEquals("the toggle clears it - which is why it must not be used here",
            false, SportsRoster.calendarOff(toggled.getJSONObject(0)))
        val set = SportsRoster.withCalendarOff(entries, "nhl", "oilers")
        assertEquals("the setter does not", true, SportsRoster.calendarOff(set.getJSONObject(0)))
    }

    @Test
    fun `withCalendarOff on a team that is not there changes nothing`() {
        val entries = ok(v2(pro("nfl", "lions")))
        val out = SportsRoster.withCalendarOff(entries, "nhl", "not-a-team")
        assertEquals(1, out.length())
        assertEquals(false, out.getJSONObject(0).has("calendarHidden"))
    }

    @Test
    fun `withCalendarOff leaves a youth entry untouched - the field is pro-only`() {
        // ⚠️ v2 again — a v1 array is "all-pro by construction", so a youth entry in one is refused.
        val entries = ok(v2(youth("y-1"), pro("nhl", "oilers")))
        val out = SportsRoster.withCalendarOff(entries, "nhl", "oilers")
        val youth = (0 until out.length()).map { out.getJSONObject(it) }.first { it.opt("kind") == "youth" }
        assertEquals("a youth entry can never carry it", false, youth.has("calendarHidden"))
    }

    @Test
    fun `🔴 CONTROL - upgradeV1 output is CLEAN, so a v1 household keeps its games`() {
        // A v1 array is every team the household ALREADY follows, with calendars already on their Google
        // account. If the default ever moves into `proEntry`, THIS is the leg that reds — and it is the
        // only one, because every other input to `proEntry` is a genuine new follow.
        // 🔴 A BARE ARRAY ON PURPOSE — that IS the v1 shape, so this exercises `upgradeV1` itself.
        val upgraded = ok("""[{"league":"nfl","teamKey":"lions"},{"league":"nhl","teamKey":"oilers"},""" +
            """{"league":"ncaaf","teamKey":"florida-gators"}]""")
        assertEquals(3, upgraded.length())
        for (i in 0 until upgraded.length()) {
            val o = upgraded.getJSONObject(i)
            assertEquals("a MIGRATED team must not be hidden (${o.opt("teamKey")})",
                false, o.has("calendarHidden"))
            assertEquals(false, SportsRoster.calendarOff(o))
        }
    }

    @Test
    fun `🔴 CONTROL - withProToggled's own add arm does NOT hide, so the policy stays at the call site`() {
        // The roster editor must remain policy-free: whether a household's games reach Google is decided
        // by the one caller that knows whether the team was already on their Google account.
        val entries = ok(v2(pro("nfl", "lions")))
        val added = SportsRoster.withProToggled(entries, "nhl", "oilers")
        val oilers = (0 until added.length()).map { added.getJSONObject(it) }.first { it.opt("teamKey") == "oilers" }
        assertEquals("the editor does not decide this", false, oilers.has("calendarHidden"))
    }

    /**
     * `hasLogo` (John 2026-11-19, pro/college logo uploads) — reported natively, never set here.
     *
     * 🔴 THE BLANK CASE IS THE WHOLE REASON THIS IS NOT `has("logoPath")`. A blank string is a shape a
     * half-finished save or an older writer can leave behind, and `has()` would answer true for it — so the
     * tablet would print "Logo set" over a team with no crest, which a household cannot act on: nothing to
     * replace and nothing to see. The absent and blank legs are therefore the same answer, deliberately.
     */
    @Test
    fun `hasLogo is a non-blank path, so a cleared crest never reads as set`() {
        assertTrue(SportsRoster.hasLogo(JSONObject("""{"logoPath": "u/1/team.png"}""")))
        assertFalse("absent — the ordinary case for a pro team", SportsRoster.hasLogo(JSONObject("""{}""")))
        assertFalse("blank is not a path", SportsRoster.hasLogo(JSONObject("""{"logoPath": ""}""")))
        assertFalse("whitespace is not a path", SportsRoster.hasLogo(JSONObject("""{"logoPath": "   "}""")))
        assertFalse("a non-string is not a path", SportsRoster.hasLogo(JSONObject("""{"logoPath": 7}""")))
        assertFalse("JSON null is not a path", SportsRoster.hasLogo(JSONObject("""{"logoPath": null}""")))
    }

    /** It reads the same on a PRO entry as a youth one — the field is kind-agnostic, which is what the feature needs. */
    @Test
    fun `hasLogo does not care about kind`() {
        assertTrue(SportsRoster.hasLogo(JSONObject("""{"kind": "pro", "league": "nfl", "logoPath": "u/1/a.png"}""")))
        assertTrue(SportsRoster.hasLogo(JSONObject("""{"kind": "youth", "logoPath": "u/1/b.png"}""")))
        // PRESENT: a pro entry with no crest still answers, rather than throwing on a missing youth field.
        assertFalse(SportsRoster.hasLogo(JSONObject("""{"kind": "pro", "league": "nfl", "teamKey": "bucs"}""")))
    }

}
