package com.dashieapp.Dashie.halite.preferences

import org.json.JSONArray
import org.json.JSONObject

/**
 * The `sports.teams` v2 roster, as Kotlin READS and EDITS it.
 *
 * The shape itself is JS's — `js/data/sports/team-roster.js`, contract row 123. This file is the
 * native mirror of that reader, and it is gated by `npm run lint:sports-roster` because the two
 * cannot share a definition across the language boundary (tier 3; the tier rule is in
 * `.reference/JS_KOTLIN_CONTRACTS.md`).
 *
 * ── 🔴 THE RULE THAT SHAPES EVERY FUNCTION HERE: KOTLIN NEVER RE-AUTHORS AN ENTRY ──
 *
 * [withProToggled] adds or removes exactly ONE entry and passes every other entry object through
 * untouched, references and all. It does not read an entry's fields, rebuild it, or normalise it.
 *
 * That is not tidiness; it is the whole reason this file exists. Until 2026-09-11 the native picker
 * rebuilt the ENTIRE roster from `List<Pair<league, teamKey>>` on every tap
 * (`SportsSettings.toggleSportsTeam` → `SportsBridgeWiring.setSelectedTeams`), so one tap on a v2
 * household would have replaced the household's whole roster with a single pro team — every other
 * pro team, every YOUTH team with its colours, names, `memberId` and logo, and the `youthSlot`
 * position, gone from `user_settings` on every device. `sports-bridge.setSelectedTeams` replaces the
 * stored value with exactly what it is handed, and then fires the write trigger, so
 * `sports-writer` would go on to DELETE the dropped teams' written games.
 *
 * ⚠️ Note what that means for anyone tempted to "improve" this into a data class: a correct v2
 * PARSE would not have saved it. The parse is the visible half; the lossy re-serialisation is the
 * one that destroys data. A data class drops any field this build has not been taught — which is
 * precisely what happens when a household's other device is newer than this one.
 *
 * ── An unreadable roster is NEVER an empty one ──
 *
 * `[]` is the un-follow state and un-following DELETES a household's written season (Unit A,
 * `supabase/functions/sports-writer/settings.ts`). So [parse] REFUSES a shape it does not recognise
 * — including a FUTURE version, which reaches this build the moment a household updates one device
 * first — and every caller renders "we cannot read this" rather than "you follow nobody".
 */
object SportsRoster {

    /** Must equal `ROSTER_VERSION` in `js/data/sports/team-roster.js`. Gated by `lint:sports-roster`. */
    const val VERSION = 2

    // The kind vocabulary, mirroring `KIND_*` in team-roster.js. `youthSlot` is ONE entry standing
    // for ALL of the household's kids' games — its POSITION is the priority of every youth team,
    // while an individual `youth` entry's index means nothing (John, 2026-09-11). Kotlin never has
    // to resolve that order, but it must not lose the slot, which is why it is named here.
    const val KIND_PRO = "pro"
    const val KIND_YOUTH = "youth"
    const val KIND_YOUTH_SLOT = "youthSlot"

    sealed class Result {
        /** [entries] holds the roster's entry objects in PRIORITY ORDER, exactly as stored. */
        data class Ok(val entries: JSONArray) : Result()

        /** [reason] is written into a `DROP:` line — it names the shape, so a future version is
         *  diagnosable from a log without the payload. */
        data class Refused(val reason: String) : Result()
    }

    /**
     * Read the mirrored JSON into a roster, or refuse it.
     *
     * Mirrors `parseRoster` in team-roster.js, including its v1 branch: a bare array is the old
     * all-pro shape and is upgraded IN MEMORY only. This object never writes — the stored value is
     * rewritten as v2 by JS the next time the household changes anything.
     */
    fun parse(raw: String?): Result {
        // Never configured. There is no prior selection, so there is nothing to be wrong about.
        if (raw.isNullOrBlank()) return Result.Ok(JSONArray())

        val trimmed = raw.trim()
        if (trimmed.startsWith("[")) {
            val arr = try { JSONArray(trimmed) } catch (e: Exception) {
                return Result.Refused("sports.teams is not valid JSON (${e.message})")
            }
            return upgradeV1(arr)
        }

        val obj = try { JSONObject(trimmed) } catch (e: Exception) {
            return Result.Refused("sports.teams is not valid JSON (${e.message})")
        }

        // A FUTURE version is refused rather than guessed at: guessing would mean writing back a
        // shape that silently drops whatever the newer client added.
        val version = obj.opt("version")
        if (version !is Int || version != VERSION) {
            return Result.Refused("sports.teams version $version is not $VERSION")
        }
        val teams = obj.opt("teams") as? JSONArray
            ?: return Result.Refused("sports.teams.teams is not an array")

        for (i in 0 until teams.length()) {
            val entry = teams.opt(i) as? JSONObject
                ?: return Result.Refused("sports.teams[$i] is not an object")
            val bad = rejectionFor(entry)
            // 🔴 Refuse the WHOLE roster rather than dropping the bad entry. Filtering here would
            // mean a payload whose entries had all drifted reads as "follow nobody" — which deletes
            // a season. Same call JS makes, for the same reason.
            if (bad != null) return Result.Refused("sports.teams[$i]: $bad")
        }
        return Result.Ok(teams)
    }

    /** v1 arrays are all-pro by construction — youth teams did not exist in that shape. */
    private fun upgradeV1(arr: JSONArray): Result {
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val t = arr.opt(i) as? JSONObject
                ?: return Result.Refused("sports.teams[$i] is not {league, teamKey}")
            val league = t.opt("league") as? String
            val teamKey = t.opt("teamKey") as? String
            if (league.isNullOrEmpty() || teamKey.isNullOrEmpty()) {
                return Result.Refused("sports.teams[$i] is not {league, teamKey}")
            }
            out.put(proEntry(league, teamKey))
        }
        return Result.Ok(out)
    }

    /**
     * Why one entry is unacceptable, or null when it is fine.
     *
     * Deliberately validates ONLY the identity fields, and deliberately reports rather than repairs:
     * everything else an entry carries belongs to JS and passes through this build untouched, which
     * is what lets a household run one device ahead of another without losing fields.
     */
    private fun rejectionFor(o: JSONObject): String? {
        val kind = when {
            !o.has("kind") -> KIND_PRO              // absent means pro, as in normalizeEntry
            o.isNull("kind") -> return "unknown kind null"
            else -> o.opt("kind") as? String ?: return "unknown kind ${o.opt("kind")}"
        }
        return when (kind) {
            KIND_YOUTH_SLOT -> null                 // a position, not a team: it carries nothing
            KIND_PRO -> when {
                (o.opt("league") as? String).isNullOrEmpty() -> "pro entry needs a league"
                (o.opt("teamKey") as? String).isNullOrEmpty() -> "pro entry needs a teamKey"
                else -> null
            }
            KIND_YOUTH ->
                if ((o.opt("id") as? String).isNullOrEmpty()) "youth entry needs an id" else null
            else -> "unknown kind \"$kind\""
        }
    }

    /** A pro entry's id is DERIVED, so it cannot drift from the identity it names (`proId` in JS). */
    private fun proEntry(league: String, teamKey: String): JSONObject = JSONObject()
        .put("id", "$league:$teamKey")
        .put("kind", KIND_PRO)
        .put("league", league)
        .put("teamKey", teamKey)

    private fun isPro(o: JSONObject): Boolean =
        !o.has("kind") || (o.opt("kind") as? String) == KIND_PRO

    /**
     * The pro selection, for the picker's checkmarks. Youth entries have no `{league, teamKey}` to
     * return — they are in no catalogue — so they are absent here by nature, not filtered out.
     */
    fun proPairs(entries: JSONArray): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (i in 0 until entries.length()) {
            val o = entries.opt(i) as? JSONObject ?: continue
            if (!isPro(o)) continue
            val league = o.opt("league") as? String ?: continue
            val teamKey = o.opt("teamKey") as? String ?: continue
            out.add(league to teamKey)
        }
        return out
    }

    /**
     * One entry's identity, as JS writes it: the stored `id`, else a pro entry's derived
     * `"league:teamKey"`. Null when neither is available, which is an entry nothing can address.
     */
    fun idOf(o: JSONObject): String? {
        (o.opt("id") as? String)?.takeIf { it.isNotEmpty() }?.let { return it }
        val league = o.opt("league") as? String ?: return null
        val teamKey = o.opt("teamKey") as? String ?: return null
        if (league.isEmpty() || teamKey.isEmpty()) return null
        return "$league:$teamKey"
    }

    /**
     * Does this team drive the game-day theme ON ITS OWN?
     *
     * 🔴 ABSENT MEANS YES, and JS owns the rule — `team-roster.js` `themesGameDay`, which this
     * mirrors deliberately character for character: `entry?.themes !== false` there, `!= false`
     * here. Both are STRICT about the boolean, so a stringly `"false"` counts as participating on
     * BOTH sides. Two different notions of "off" over one stored field is the drift that would make
     * the tablet's checkmark disagree with what the dashboard actually paints.
     *
     * Every roster in existence predates this field, so the default must be YES: "no" would
     * silently un-theme every household already following a team.
     */
    // 🔴 JS_KOTLIN_CONTRACTS row 187 (`lint:gameday-themes-flag`): this reader and [withGameDayToggled] must agree with
    // JS `team-roster.js` on the DIRECTION — same roster, so a disagreement reads inverted on the phone. Keep the form
    // `o.opt("themes") != false`; the gate evaluates it.
    fun themesGameDay(o: JSONObject): Boolean = o.opt("themes") != false

    /**
     * Flip ONE team's game-day participation, leaving every other entry — and every other field on
     * this one — exactly as it was.
     *
     * ⚠️ Turning it back ON **removes** the key rather than writing `themes: true`. Absence is the
     * on state (see [themesGameDay]), so writing `true` would store a second spelling of the
     * default that only this build knows how to read, and JS's own normaliser drops it on the next
     * save anyway. One spelling, chosen by the owner.
     *
     * The matched entry is CLONED before it is changed: the mirror's JSONArray can be handed
     * straight from [roster] and is not this function's to mutate in place.
     */
    fun withGameDayToggled(entries: JSONArray, id: String): JSONArray {
        val out = JSONArray()
        for (i in 0 until entries.length()) {
            val o = entries.opt(i) as? JSONObject ?: continue
            if (idOf(o) != id) {
                out.put(o)
                continue
            }
            // A string round-trip clone, so a field this build has never heard of survives the flip
            // (the same promise the header makes about not turning this file into a data class).
            val copy = JSONObject(o.toString())
            if (themesGameDay(o)) copy.put("themes", false) else copy.remove("themes")
            out.put(copy)
        }
        return out
    }

    /**
     * Are this team's games kept OFF the household's calendar?
     *
     * ⚖️ John, 2026-11-17: following a team and putting its games on the calendar are TWO choices. A
     * followed team carries one toggle — "Add games to my calendar" — stored as this field.
     *
     * 🔴 ABSENT MEANS THE GAMES ARE **ON** THE CALENDAR, which is the OPPOSITE POLARITY to
     * [themesGameDay] immediately above, and copying that function's form here is a catastrophic and
     * very easy mistake. `themes` is `!= false` because absent means YES; this field is `== true`
     * because absent means NO. **Writing `o.opt("calendarHidden") != false` would make EVERY team in
     * every household read as hidden** — including every roster that predates the field, which is all of
     * them — and the symptom would be that no followed team's games ever reach a calendar again.
     *
     * JS owns the rule and this mirrors it exactly: `favorite-level.js` `isCalendarOff` is
     * `entry?.calendarHidden === true`, and `team-roster.js` `normalizeEntry` STORES the field only when
     * strictly `true` (`false` and `'yes'` are stripped). So absent is not merely the default, it is the
     * only representation of "on" that exists — which is why the feature needs no migration.
     */
    // 🔴 JS_KOTLIN_CONTRACTS: this reader and [withCalendarToggled] must agree with JS
    // `favorite-level.js#isCalendarOff` on the DIRECTION, for the same reason row 187 gates
    // `themesGameDay` — one stored field, two readers, and a disagreement reads INVERTED on the phone.
    // Keep the form `o.opt("calendarHidden") == true`.
    fun calendarOff(o: JSONObject): Boolean = o.opt("calendarHidden") == true

    /**
     * Does this entry carry an uploaded crest? **Reported only — native never sets one.**
     *
     * ⚖️ John, 2026-11-19, asking for logo uploads on followed pro/college teams. The upload is the
     * phone's (there is no image picker in this app), so the only native question is whether one EXISTS.
     *
     * 🔴 A NON-BLANK STRING, NOT `has("logoPath")`. A cleared crest can leave an empty string behind —
     * JS clears by `delete`, but a blank is the shape a half-finished save or an older writer could
     * leave, and `has()` would report a logo that resolves to nothing. The tablet would then say
     * "Logo set" over a team with no crest, which is a sentence a household cannot act on: there is
     * nothing to replace and nothing to see.
     * ⚠️ DELIBERATELY NOT A `logoPath()` GETTER. Nothing native can do with the path — it cannot resolve
     * it (that needs the project URL) and must not write it — so returning one would invite a caller to
     * try. The only honest native question is the boolean.
     */
    fun hasLogo(o: JSONObject): Boolean = (o.opt("logoPath") as? String)?.isNotBlank() == true

    /**
     * Flip ONE team's calendar participation, leaving every other entry — and every other field on this
     * one — exactly as it was.
     *
     * ⚠️ Turning the calendar back ON **removes** the key rather than writing `calendarHidden: false`.
     * Absence is the on state (see [calendarOff]) and JS's normaliser strips a stored `false` on the next
     * save anyway, so writing it would store a second spelling of the default that only this build can
     * read. One spelling, chosen by the owner. ⚠️ Note this is the MIRROR of [withGameDayToggled], which
     * writes `false` to turn its feature off — here `true` turns the feature off. Same principle (absence
     * is the friendly default), opposite stored polarity.
     *
     * The matched entry is CLONED before it is changed: the mirror's JSONArray can be handed straight
     * from [roster] and is not this function's to mutate in place.
     */
    fun withCalendarToggled(entries: JSONArray, id: String): JSONArray {
        val out = JSONArray()
        for (i in 0 until entries.length()) {
            val o = entries.opt(i) as? JSONObject ?: continue
            if (idOf(o) != id) {
                out.put(o)
                continue
            }
            // A string round-trip clone, so a field this build has never heard of survives the flip
            // (the same promise the header makes about not turning this file into a data class).
            val copy = JSONObject(o.toString())
            if (calendarOff(o)) copy.remove("calendarHidden") else copy.put("calendarHidden", true)
            out.put(copy)
        }
        return out
    }

    /**
     * Switch ONE pro team's calendar OFF, by identity. Idempotent; every other entry is untouched.
     *
     * ⚖️ John, 2026-11-18: *"I think an ask before putting the events on the calendar makes sense."* A
     * newly followed team starts with its games OFF and goes on only when the household says yes, so
     * this is the SETTER that the follow path needs. JS's twin is `planNewFollows`
     * (`js/data/sports/new-follow-calendar-default.js`), which carries the full reasoning.
     *
     * 🔴 A SETTER, AND [withCalendarToggled] MUST NOT BE REUSED FOR THIS. From an entry with no field a
     * toggle happens to produce `true`, so it would appear to work — and would silently CLEAR the flag
     * on any entry that already carried it. "Works by coincidence on the common input" is the whole
     * failure mode; a new follow is only usually fieldless.
     *
     * 🔴 AND THE DEFAULT DOES NOT LIVE IN [proEntry], WHICH IS THE TRAP THIS FUNCTION EXISTS TO AVOID.
     * `proEntry` is shared between the follow (in [withProToggled]) and [upgradeV1] — the v1 -> v2
     * migration of a roster the household ALREADY follows, whose calendars are already on their Google
     * account. A default in the factory would hide **every game for every household still on a v1
     * roster**, invisibly, because no pre-existing roster carries the field. ⚠️ JS is immune to this for
     * free (its migration runs on READ, so migrated teams appear in the diff's `before`); Kotlin has no
     * such diff, which is why the policy sits at the CALL SITE and this function is only ever called
     * from one.
     *
     * The matched entry is CLONED, as in [withCalendarToggled]: the caller's JSONArray may come straight
     * from [roster] and is not this function's to mutate.
     */
    fun withCalendarOff(entries: JSONArray, league: String, teamKey: String): JSONArray {
        val out = JSONArray()
        for (i in 0 until entries.length()) {
            val o = entries.opt(i) as? JSONObject ?: continue
            if (!matchesPro(o, league, teamKey)) {
                out.put(o)
                continue
            }
            out.put(JSONObject(o.toString()).put("calendarHidden", true))
        }
        return out
    }

    /**
     * Add or remove ONE pro team, leaving everything else exactly as it was.
     *
     * A newly followed team is APPENDED, i.e. lowest priority — the household reorders deliberately
     * rather than having a tap re-rank its list. Every other entry object is carried over by
     * reference: this function reads no field it is not matching on, so a field it has never heard
     * of survives a toggle untouched. See the header.
     */
    fun withProToggled(entries: JSONArray, league: String, teamKey: String): JSONArray {
        val out = JSONArray()
        var removed = false
        for (i in 0 until entries.length()) {
            val o = entries.opt(i) as? JSONObject ?: continue
            if (matchesPro(o, league, teamKey)) {
                removed = true
                continue
            }
            out.put(o)
        }
        if (!removed) out.put(proEntry(league, teamKey))
        return out
    }

    /**
     * Is this pro/college team already followed?
     *
     * 🔴 EXTRACTED SO THE PREDICATE EXISTS ONCE. `withProToggled` above uses the same
     * [matchesPro], so "is this the same team" cannot drift between the thing that toggles a team
     * and the thing that asks whether it was followed. Added 2026-09-21 for the sports-data notice,
     * which fires on a FOLLOW and must not fire on an unfollow — and `toggleSportsTeam` is one
     * function for both directions, so it has to ask before it writes.
     */
    fun followsPro(entries: JSONArray, league: String, teamKey: String): Boolean {
        for (i in 0 until entries.length()) {
            val o = entries.opt(i) as? JSONObject ?: continue
            if (matchesPro(o, league, teamKey)) return true
        }
        return false
    }

    /** The ONE "same pro team" rule. See [followsPro]. */
    private fun matchesPro(o: JSONObject, league: String, teamKey: String): Boolean =
        isPro(o) && (o.opt("league") as? String) == league &&
            (o.opt("teamKey") as? String) == teamKey

    /**
     * How many TEAMS the household follows, for the card and the settings row.
     *
     * The `youthSlot` is excluded because it is a position in the priority order, not a team — a
     * household with two kids' teams and a slot follows two teams, not three.
     */
    fun followedCount(entries: JSONArray): Int {
        var n = 0
        for (i in 0 until entries.length()) {
            val o = entries.opt(i) as? JSONObject ?: continue
            if ((o.opt("kind") as? String) != KIND_YOUTH_SLOT) n++
        }
        return n
    }

    /**
     * The versioned container, as JS stores it: `{version, teams}`.
     *
     * The container is this function's business, not its callers' — mirroring `sports-bridge.js`,
     * where the same rule is written at `:222`. A caller that builds the wrapper itself is a second
     * place the version number lives, and the two drift.
     */
    fun serialize(entries: JSONArray): String =
        JSONObject().put("version", VERSION).put("teams", entries).toString()

    /**
     * The only four keys a v1 round-trip can put back, so they are the only ones it is safe to lose.
     *
     * [proEntry] DERIVES `id` (`"league:teamKey"`) and `kind` from the two identity fields, so a pro
     * entry carrying nothing else survives a strip-to-`{league, teamKey}` and a re-upgrade byte for
     * byte. Anything outside this set is authored, not derived, and is gone for good.
     */
    private val V1_DERIVABLE = setOf("id", "kind", "league", "teamKey")

    /**
     * Why the OLD (pre-v2) JS filter would lose data from this roster, or null when it would not.
     *
     * 🔴 **THIS IS A PRE-FLIGHT CHECK AND IT HAS TO BE, BECAUSE THE RESPONSE CANNOT TELL YOU.**
     * Prod `sports-bridge.js:244-246` is
     * `.filter(t => typeof t.league === 'string' && typeof t.teamKey === 'string')
     *  .map(t => ({ league: t.league, teamKey: t.teamKey }))`
     * and then returns `{ok: true}`. A household that just lost every youth team gets the same
     * answer as one that lost nothing — success is indistinguishable from partial destruction
     * AFTER the call, so the decision must be made BEFORE it.
     *
     * ⚠️ **TWO losses, not one.** The `filter` drops entries with no string `league`/`teamKey`
     * (youth, youthSlot) **entirely**; the `map` then strips **every other field** from the
     * survivors — colours, `cheerName`, `logoPath`, a per-team `name`. Checking only the first leg
     * would let a pro roster with a colour override through, and it would come back stripped.
     *
     * 📌 Deliberately NOT a blanket "is this v2" refusal: an all-pro roster with no overrides is
     * genuinely safe on old JS, and refusing it would take the team picker away from every prod
     * household that was never in danger — trading a data-loss bug for a much wider outage.
     */
    fun oldFilterWouldLose(entries: JSONArray): String? {
        for (i in 0 until entries.length()) {
            val o = entries.opt(i) as? JSONObject ?: continue
            val league = o.opt("league") as? String
            val teamKey = o.opt("teamKey") as? String
            if (league.isNullOrEmpty() || teamKey.isNullOrEmpty()) {
                val kind = (o.opt("kind") as? String) ?: KIND_PRO
                return "entry $i (kind=$kind) would be DROPPED entirely"
            }
            val extras = mutableListOf<String>()
            for (key in o.keys()) if (key !in V1_DERIVABLE) extras.add(key)
            if (extras.isNotEmpty()) {
                return "entry $i ($league:$teamKey) would lose ${extras.sorted().joinToString(", ")}"
            }
        }
        return null
    }
}
