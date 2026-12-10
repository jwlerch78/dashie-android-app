package com.dashieapp.Dashie.halite.settings.schema.wiring

import com.dashieapp.Dashie.halite.settings.schema.HaliteSettingsValueProvider
import org.json.JSONArray
import org.json.JSONObject

/**
 * The native youth-team screen's draft (Thread A s198; structure approved by O -79 on `staging 80bce1413`).
 *
 * The `FamilyEditState` pattern: the team screen's text rows read and write these fields through the value-provider
 * keys below, and nothing is persisted until Save hands [toDraftJson] to `window.dashieSports.saveYouthTeam` — the
 * same method the phone's web form calls (`youth-team-form.js`), so there is one write path for both surfaces.
 *
 * 🔴 KOTLIN DECIDES NO ROSTER RULE. Every blank goes as `null` on create AND on update: `createYouthTeam` ignores a
 * null field and `updateYouthTeam` reads one as CLEAR, so a single payload shape is right for both. A missing name, a
 * bad colour and a calendar already on another team are all refused by `youth-teams.js`, and the screen shows that
 * refusal's own words rather than a Kotlin copy of the rule.
 *
 * ⚠️ `logoPath` is NEVER sent. The crest is set from the phone (O -79 ruling ①), and sending it as null would clear a
 * crest the household uploaded.
 */
object YouthTeamEditState {

    const val KEY_NAME = "sportsYouth.name"
    const val KEY_SHORT_NAME = "sportsYouth.shortName"
    const val KEY_ABBR = "sportsYouth.abbr"
    const val KEY_COLOR = "sportsYouth.color"
    const val KEY_ALTERNATE_COLOR = "sportsYouth.alternateColor"
    /** D-429 C5 ②: "Check for updates" — its VALUE is the server's (JS-worded) source; this key only carries the tap. */
    const val KEY_SOURCE_UPDATES = "sportsYouth.sourceUpdates"

    /** Null for "Add a team". */
    var teamId: String? = null
    var name: String = ""
    var shortName: String = ""
    /** The name plate's text. Blank = the initials of [name], which is what every team showed before 2026-10-23. */
    var abbr: String = ""
    var sport: String = ""
    var color: String = ""
    var alternateColor: String = ""
    var calendarIds: List<String> = emptyList()

    /**
     * Who plays on this team — 🔴 **NULL MEANS AUTOMATIC**, i.e. derive from calendar assignment.
     *
     * ⚖️ A TRI-STATE, exactly like `eventTheme.enabled`, and for the same reason it must not be collapsed:
     *   • `null`         ⇒ derive from who is assigned to the team's calendars (John, 2026-09-16)
     *   • a list         ⇒ these children, explicitly (what a shared family calendar forces — every child is
     *                      assigned to it, so deriving would cheer for all of them)
     *   • an EMPTY list  ⇒ nobody, explicitly — a real choice, and NOT the same as `null`
     *
     * 🔴 [playersTouched] IS WHY THIS NEEDS A SECOND FIELD. `null` has to mean two different things on the way
     * OUT: *"the household did not open the picker"* (send nothing, leave the stored value alone) and *"the
     * household chose Automatic"* (send `null`, which `updateYouthTeam` reads as CLEAR). Without the flag,
     * opening a team and pressing Save would either clear an explicit list nobody touched, or make choosing
     * Automatic impossible. Both are silent.
     */
    var playerMemberIds: List<String>? = null

    /** True once the household has used the picker on this screen — see [playerMemberIds]. */
    var playersTouched: Boolean = false

    /**
     * Whether this team is identified by a SERIES of events rather than by calendars it owns — John's flag football,
     * sharing the family calendar with Piano and Swim (`youth-series.js`).
     *
     * 🔴 READ-ONLY HERE, AND IT EXISTS TO STOP [toDraftJson] SENDING `calendarIds`. Before it did, every Save from
     * this screen sent `calendarIds: []` for such a team, and the roster wrote it: `calendarIds: []` +
     * `calendarId: null` is the DORMANT marker — "season over, keep the team" (John's decision 10) — so opening a
     * kids' team on a tablet and pressing Save marked it out of season while its games kept arriving. Silent, because
     * the series itself survived and the team went on theming. Fixed on both sides: the gateway now ignores an empty
     * list for a series team, and this screen no longer sends one.
     */
    var isSeriesTeam: Boolean = false

    /** Read-only: whether a crest is stored, for the Logo row. */
    var hasLogo: Boolean = false

    /** True while a save or remove is out and unanswered; the screen shows "Saving…" and ignores a second tap. */
    var saving: Boolean = false
    /** What the household just asked "Check for updates" to be; sent by SportsYouthSchema.ACTION_SOURCE_UPDATES. */
    var sourceUpdatesWanted: Boolean = false

    val isNew: Boolean get() = teamId == null

    /** The editable fields, compared to detect unsaved edits on Back. */
    data class Snapshot(
        val name: String,
        val shortName: String,
        // 🔴 IN THE SNAPSHOT, or an edited abbreviation is not an unsaved edit: Back would leave the screen
        // without the "discard?" prompt and the change would be gone with nothing said.
        val abbr: String,
        val sport: String,
        val color: String,
        val alternateColor: String,
        val calendarIds: List<String>
    )

    fun resetForNew() {
        teamId = null
        name = ""
        shortName = ""
        abbr = ""
        sport = ""
        color = ""
        alternateColor = ""
        calendarIds = emptyList()
        isSeriesTeam = false
        hasLogo = false
        // A NEW team starts on Automatic and untouched: nothing is sent, so `createYouthTeam` stores no
        // `playerMemberIds` and the team derives its kids — correct for a calendar-bound team, and the state a
        // household can then change deliberately.
        playerMemberIds = null
        playersTouched = false
        saving = false
    }

    /** Load a stored youth entry (the roster mirror, contract rows 123 + 107). Unknown fields are simply not editable here. */
    fun loadFrom(entry: JSONObject) {
        teamId = text(entry, "id").ifEmpty { null }
        name = text(entry, "name")
        shortName = text(entry, "shortName")
        abbr = text(entry, "abbr")
        sport = text(entry, "sport")
        color = text(entry, "color")
        alternateColor = text(entry, "alternateColor")
        calendarIds = calendarIdsOf(entry)
        isSeriesTeam = (entry.optJSONArray("series")?.length() ?: 0) > 0
        // 🔴 ABSENT STAYS NULL. `optJSONArray` returns null both for a missing key and for a non-array, and both
        // mean "this team derives its players" — the same answer, so no branch is needed. An EMPTY array is
        // preserved as an empty list, because "nobody, explicitly" is a state the household can have chosen.
        playerMemberIds = entry.optJSONArray("playerMemberIds")?.let { arr ->
            (0 until arr.length()).mapNotNull { (arr.opt(it) as? String)?.takeIf { s -> s.isNotEmpty() } }
        }
        // Reset per open: touched describes THIS visit to the screen, not the stored team.
        playersTouched = false
        hasLogo = text(entry, "logoPath").isNotEmpty()
        saving = false
    }

    fun snapshot(): Snapshot = Snapshot(name, shortName, abbr, sport, color, alternateColor, calendarIds)

    fun isDirtyFrom(s: Snapshot): Boolean = snapshot() != s

    /** The `saveYouthTeam` payload: `id` only for an existing team, every blank as JSON null, calendars in pick order. */
    fun toDraftJson(): String {
        val o = JSONObject()
        teamId?.let { o.put("id", it) }
        o.put("name", name.trim())
        // 🔴 EVERY KEY HERE MUST BE IN JS's accepted fields or it is dropped on the way in — `abbr` rides the
        // same blank-as-NULL rule as the rest, which is how a household clears it and goes back to initials.
        // `npm run lint:youth-draft` in the web repo asserts this list is a subset of what JS accepts.
        for ((key, value) in listOf("shortName" to shortName, "abbr" to abbr, "sport" to sport, "color" to color, "alternateColor" to alternateColor)) {
            o.put(key, value.trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
        }
        // 🔴 OMITTED, NOT EMPTIED, for a series team — the same distinction `seriesDraftFields` makes in JS. An empty
        // array here is not "no calendars", it is the DORMANT state, and sending it on every Save marked a team out
        // of season while its games kept arriving. A series team has no calendars to send, so the field is left off
        // and `updateYouthTeam` leaves that half of the entry alone.
        if (!isSeriesTeam) o.put("calendarIds", JSONArray(calendarIds))
        // 🔴 OMITTED UNLESS THE HOUSEHOLD TOUCHED THE PICKER. An untouched screen must leave the stored value
        // exactly as it was: sending `[]` would erase an explicit roster the event sheet had set, and sending
        // `NULL` would silently return an explicitly-picked team to Automatic. Both look like a no-op save.
        // ⚠️ Once touched, `null` is SENT as JSON null — `updateYouthTeam` reads that as CLEAR, which is how a
        // team goes back to deriving. That is a real choice and must round-trip, so it cannot be omitted too.
        if (playersTouched) {
            o.put("playerMemberIds", playerMemberIds?.let { JSONArray(it) } ?: JSONObject.NULL)
        }
        return o.toString()
    }

    /**
     * The calendars a stored entry is on: `calendarIds`, or the legacy single `calendarId` an older build wrote — the
     * same read as `calendarIdsOf` in `team-roster.js` (contract row 123).
     */
    fun calendarIdsOf(entry: JSONObject): List<String> {
        entry.optJSONArray("calendarIds")?.let { arr ->
            return (0 until arr.length()).mapNotNull { (arr.opt(it) as? String)?.takeIf { s -> s.isNotEmpty() } }.distinct()
        }
        val single = entry.opt("calendarId") as? String
        return if (single.isNullOrEmpty()) emptyList() else listOf(single)
    }

    /** Called once from `SportsSettingsWiring.registerSportsPreferences`, so the keys exist before any screen. */
    fun register(vp: HaliteSettingsValueProvider) {
        vp.registerString(KEY_NAME, getter = { name }, setter = { name = it })
        vp.registerString(KEY_SHORT_NAME, getter = { shortName }, setter = { shortName = it })
        vp.registerString(KEY_ABBR, getter = { abbr }, setter = { abbr = it })
        vp.registerString(KEY_COLOR, getter = { color }, setter = { color = it })
        vp.registerString(KEY_ALTERNATE_COLOR, getter = { alternateColor }, setter = { alternateColor = it })
        // The switch SHOWS the server's state (JS's answer); a tap only records the wish — the action sends it, and the
        // answer (not the tap) changes what is shown. No optimistic UI, like every write on this screen.
        vp.registerBoolean(KEY_SOURCE_UPDATES,
            getter = { com.dashieapp.Dashie.halite.settings.pages.sports.SportsYouthSession.source?.checkUpdates ?: false },
            setter = { sourceUpdatesWanted = it })
    }

    private fun text(o: JSONObject, key: String): String = (o.opt(key) as? String) ?: ""
}
