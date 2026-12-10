package com.dashieapp.Dashie.halite.settings.pages.sports

import com.dashieapp.Dashie.halite.preferences.SportsRoster
import com.dashieapp.Dashie.halite.settings.schemas.YouthSource
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The native youth screens' side of `window.dashieSports` (A s198): the scripts Kotlin injects, the one
 * `onSportsYouthResult` answer they send back, and the request tracking that drops a late answer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SportsYouthBridgeTest {

    // ── The scripts ─────────────────────────────────────────────────────────────────────────────────

    @Test fun `🔴 every script calls its member by its FULL literal name, guarded, and answers through one callback`() {
        val scripts = mapOf(
            "listYouthTeamCalendars" to YouthScripts.listCalendars(4),
            "listYouthSports" to YouthScripts.listSports(4),
            "saveYouthTeam" to YouthScripts.save(4, "{}"),
            "removeYouthTeam" to YouthScripts.remove(4, "y1"),
            "listYouthTeamPlayers" to YouthScripts.listPlayers(4),
        )
        for ((member, js) in scripts) {
            assertTrue("$member: literal call (lint:bridge-members greps it)", js.contains("window.dashieSports.$member("))
            assertTrue("$member: old JS answers 'update needed' instead of throwing",
                js.contains("typeof window.dashieSports.$member !== 'function'") && js.contains(YouthResult.UPDATE_NEEDED))
            assertTrue("$member: answers through onSportsYouthResult", js.contains("window.DashieNative.onSportsYouthResult("))
            assertTrue("$member: carries its seq", js.contains("seq = 4"))
        }
    }

    @Test fun `🔴 a team name cannot break out of the injected string`() {
        val draft = JSONObject().put("name", "a'); alert(1); ('\" </script>").toString()
        val js = YouthScripts.save(1, draft)
        val arg = js.substringAfter("window.dashieSports.saveYouthTeam(").substringBefore(");\n")
        assertEquals(JSONObject.quote(draft), arg)
        assertFalse(js.contains("saveYouthTeam('a')"))
        assertEquals(JSONObject.quote("y'1"), YouthScripts.remove(1, "y'1")
            .substringAfter("window.dashieSports.removeYouthTeam(").substringBefore(");\n"))
    }

    // ── Who plays on the team (John, 2026-09-16: the kids assigned to its calendars, decided in JS) ───────────────

    @Test fun `🔴 the players are asked with no argument, answering as op players`() {
        val js = YouthScripts.listPlayers(9)
        assertTrue(js.contains("window.dashieSports.listYouthTeamPlayers();"))
        assertTrue(js.contains("op: 'players'"))
    }

    @Test fun `🔴 a players answer maps each team to its names in JS's order, and drops a row with no team id`() {
        val r = YouthResult.parse("""{"op":"players","seq":6,"ok":true,"list":[
            {"teamId":"y-celtic","names":["Jack","Char"]},
            {"names":["Ghost"]},
            {"teamId":"y-old","names":[]}]}""")
        r as YouthResult.Players
        assertEquals(6, r.seq)
        assertEquals(mapOf("y-celtic" to listOf("Jack", "Char"), "y-old" to emptyList<String>()), r.byTeam)
    }

    @Test fun `🔴 an old dashboard without the players shows no Toast - the summary just has no names`() {
        val r = YouthResult.parse("""{"op":"players","seq":2,"ok":false,"error":"update needed"}""") as YouthResult.Failed
        assertTrue(r.updateNeeded)
        assertNull(youthFailureToast(r))
    }

    // ── The answer ──────────────────────────────────────────────────────────────────────────────────

    @Test fun `🔴 an OLD dashboard must not Toast on every Sports page open — kids degrades silently`() {
        // `kids` is fetched on page ENTRY, so without the exemption a household on a dashboard that predates
        // `listYouthTeamKids` gets "needs an update" every single time they open Settings › Sports, for a picker
        // they may never open. The picker's own screen says what it cannot do; a page-entry Toast is noise.
        val kids = YouthResult.parse("""{"op":"kids","seq":1,"ok":false,"error":"update needed"}""") as YouthResult.Failed
        assertTrue(kids.updateNeeded)
        assertNull("a read that degrades must not Toast", youthFailureToast(kids))
        // 🔴 CONTROL: a WRITE on the same old dashboard still Toasts, so the exemption is scoped and not blanket.
        val save = YouthResult.parse("""{"op":"save","seq":2,"ok":false,"error":"update needed"}""") as YouthResult.Failed
        assertEquals(YOUTH_UPDATE_TOAST, youthFailureToast(save))
    }

    @Test fun `🔴 save ok with a roster returns the team and the roster to mirror`() {
        val r = YouthResult.parse("""{"op":"save","seq":3,"ok":true,"team":{"id":"y7"},
            "teams":[{"id":"y7","kind":"youth","name":"A198 Test"}],"renameFailed":["c1"]}""")
        r as YouthResult.Saved
        assertEquals(3, r.seq)
        assertEquals("y7", r.teamId)
        assertEquals(1, r.teams!!.length())
        assertEquals(1, r.renameFailed)
    }

    // ── The game-day theme prompt signal (⚖️ John, 2026-09-24) ──────────────────────────────────────
    //
    // 🔴 THESE LEGS ARE ABOUT AN INTERRUPTION, so both directions are expensive and neither is symmetric.
    // A missed `true` leaves the household where John found his sister-in-law's: teams followed, dashboard
    // never themed, nothing on screen saying why. A spurious `true` throws a dialog at somebody who never
    // did anything to earn it, and on a wall tablet that is somebody walking past.

    @Test fun `🔴 save carries JS's offerThemePrompt and the team name the question needs`() {
        val r = YouthResult.parse(
            """{"op":"save","seq":3,"ok":true,"team":{"id":"y7","name":"Flag Football"},"offerThemePrompt":true}"""
        ) as YouthResult.Saved
        assertTrue("the prompt signal must survive the parse", r.offerThemePrompt)
        assertEquals("Flag Football", r.teamName)
    }

    @Test fun `🔴 an OLDER dashboard omits the signal, which must read as false and not as absent-so-ask`() {
        // The control for the leg above: same shape, field removed. Without this, `offerThemePrompt = true`
        // hard-coded in the parse would pass that test. A dashboard that cannot compute the signal must never
        // have one guessed on its behalf — that would interrupt every save on every old build.
        val r = YouthResult.parse("""{"op":"save","seq":3,"ok":true,"team":{"id":"y7","name":"Flag Football"}}""")
            as YouthResult.Saved
        assertFalse("a missing signal is not an invitation to ask", r.offerThemePrompt)
    }

    @Test fun `a non-boolean signal is not coerced into an interruption`() {
        // `optBoolean` would read "true" (the STRING) as true. Values cross a WebView bridge as text often
        // enough that this is a real shape, and the failure would be a dialog nobody could explain.
        for (junk in listOf("\"true\"", "1", "\"yes\"", "null")) {
            val r = YouthResult.parse("""{"op":"save","seq":1,"ok":true,"team":{"id":"y7"},"offerThemePrompt":$junk}""")
                as YouthResult.Saved
            assertFalse("offerThemePrompt=$junk must not ask", r.offerThemePrompt)
        }
    }

    @Test fun `a team with no name still parses — the prompt has its own fallback sentence`() {
        val r = YouthResult.parse("""{"op":"save","seq":1,"ok":true,"team":{"id":"y7"},"offerThemePrompt":true}""")
            as YouthResult.Saved
        assertTrue(r.offerThemePrompt)
        assertNull("no name is null, never the string \"null\"", r.teamName)
    }

    @Test fun `🔴 save ok WITHOUT a roster (web not updated) carries none, and the container form is accepted`() {
        assertNull((YouthResult.parse("""{"op":"save","seq":1,"ok":true,"team":{"id":"y7"}}""") as YouthResult.Saved).teams)
        val boxed = YouthResult.parse("""{"op":"remove","seq":2,"ok":true,"team":{"id":"y7"},
            "teams":{"version":2,"teams":[{"id":"nfl:kc","kind":"pro","league":"nfl","teamKey":"kc"}]}}""")
        boxed as YouthResult.Removed
        assertEquals("y7", boxed.teamId)
        assertEquals(1, boxed.teams!!.length())
    }

    @Test fun `🔴 old JS - update needed is a failure that says so, and nothing is mirrored`() {
        val r = YouthResult.parse("""{"op":"save","seq":5,"ok":false,"error":"update needed"}""")
        r as YouthResult.Failed
        assertTrue(r.updateNeeded)
        assertEquals("save", r.op)
    }

    @Test fun `🔴 old JS on a new APK - the update Toast is the ONLY outcome, and a list screen shows none`() {
        val save = YouthResult.parse("""{"op":"save","seq":5,"ok":false,"error":"update needed"}""") as YouthResult.Failed
        assertEquals(YOUTH_UPDATE_TOAST, youthFailureToast(save))
        val remove = YouthResult.parse("""{"op":"remove","seq":6,"ok":false,"error":"update needed"}""") as YouthResult.Failed
        assertEquals(YOUTH_UPDATE_TOAST, youthFailureToast(remove))
        val sports = YouthResult.parse("""{"op":"sports","seq":7,"ok":false,"error":"update needed"}""") as YouthResult.Failed
        assertNull("the Sport screen already says it needs an update", youthFailureToast(sports))
        val refused = YouthResult.parse("""{"op":"save","seq":8,"ok":false,"error":"color is not a colour"}""") as YouthResult.Failed
        assertEquals("color is not a colour", youthFailureToast(refused))
    }

    @Test fun `🔴 a refusal keeps JS's own words`() {
        val r = YouthResult.parse("""{"op":"save","seq":6,"ok":false,"error":"that calendar is already on TBU 2012B"}""")
        r as YouthResult.Failed
        assertFalse(r.updateNeeded)
        assertEquals("that calendar is already on TBU 2012B", r.error)
    }

    @Test fun `🔴 calendars and sports parse, and a JSON null team is not the string null`() {
        val cal = YouthResult.parse("""{"op":"calendars","seq":7,"ok":true,"list":[
            {"prefixedId":"c1","name":"Celtic U13","color":"#111111","looksLikeClub":true,"teamId":null,"teamName":null},
            {"prefixedId":"","name":"no id"}]}""")
        cal as YouthResult.Calendars
        assertEquals(1, cal.list.size)
        assertNull(cal.list[0].teamId)
        assertTrue(cal.list[0].looksLikeClub)
        val sp = YouthResult.parse("""{"op":"sports","seq":8,"ok":true,"list":[{"key":"soccer","label":"Soccer"}]}""")
        sp as YouthResult.Sports
        assertEquals("Soccer", sp.list.single().label)
    }

    @Test fun `🔴 unparseable is its own result`() {
        assertTrue(YouthResult.parse("not json") is YouthResult.Unreadable)
        assertTrue(YouthResult.parse("""{"seq":1,"ok":true}""") is YouthResult.Unreadable)
    }

    @Test fun `🔴 the mirror is written only from a roster this build can read`() {
        val ok = YouthResult.mirrorJson(JSONArray("""[{"id":"y7","kind":"youth","name":"A198 Test"}]"""))!!
        assertTrue(SportsRoster.parse(ok) is SportsRoster.Result.Ok)
        assertNull("a youth entry without an id is refused, never written",
            YouthResult.mirrorJson(JSONArray("""[{"kind":"youth","name":"no id"}]""")))
    }

    // ── Request tracking ────────────────────────────────────────────────────────────────────────────

    @Test fun `🔴 an answer is accepted once, for the request that is pending, with the op it was sent as`() {
        val requests = YouthRequests(now = { 0L })
        val seq = requests.start("save")
        assertFalse("unknown seq", requests.accept(seq + 1, "save"))
        assertFalse("wrong op", requests.accept(seq, "remove"))
        assertTrue(requests.accept(seq, "save"))
        assertFalse("answered once already", requests.accept(seq, "save"))
    }

    @Test fun `🔴 a request unanswered for 15 s expires exactly once`() {
        var t = 1_000L
        val requests = YouthRequests(now = { t })
        val seq = requests.start("remove")
        t += YouthRequests.TIMEOUT_MS - 1
        assertTrue(requests.expire().isEmpty())
        t += 1
        assertEquals(listOf(seq to "remove"), requests.expire())
        assertTrue(requests.expire().isEmpty())
        assertFalse("a late answer after expiry is stale", requests.accept(seq, "remove"))
    }

    // ── D-429 C5 ②: the team's import source ("Check for updates"; contract row 107) ──────────────────────────────

    @Test fun `🔴 C5 the source scripts call their members LITERALLY and JSON-quote the team id`() {
        val get = YouthScripts.source(7, "yt-\"1")
        assertTrue(get.contains("window.dashieSports.getYouthTeamSource("))
        assertTrue("guarded like every member", get.contains("typeof window.dashieSports.getYouthTeamSource !== 'function'"))
        assertTrue("household-ish text is quoted, never concatenated", get.contains(JSONObject.quote("yt-\"1")))
        val set = YouthScripts.setSource(7, "yt-1", false)
        assertTrue(set.contains("window.dashieSports.setYouthTeamSourceUpdates("))
        assertTrue("a real boolean literal, never a string", set.contains(", false)"))
    }

    @Test fun `🔴 C5 a source answer parses to JS's worded state — Kotlin renders, never words`() {
        val r = YouthResult.parse("""{"op":"source","seq":3,"ok":true,"source":{"checkUpdates":true,"statusText":"Checks daily · last checked Thu 6:02 AM"}}""")
        assertEquals(YouthResult.Source(3, YouthSource(true, "Checks daily · last checked Thu 6:02 AM")), r)
        val set = YouthResult.parse("""{"op":"source-set","seq":4,"ok":true,"source":{"checkUpdates":false,"statusText":"Not checking for updates"}}""")
        assertEquals(YouthResult.SourceSet(4, YouthSource(false, "Not checking for updates")), set)
    }

    @Test fun `🔴 C5 source null (no linked source, or kiosk) parses to NO source — the screen then draws no row`() {
        assertEquals(YouthResult.Source(5, null), YouthResult.parse("""{"op":"source","seq":5,"ok":true,"source":null}"""))
        // a malformed source is NOT a row with an invented sentence
        assertEquals(YouthResult.Source(6, null), YouthResult.parse("""{"op":"source","seq":6,"ok":true,"source":{"checkUpdates":"yes","statusText":"Checks daily"}}"""))
        // ⚠️ the sentence IS present above, so only the non-boolean can make this null (a first fixture lacked it and a
        // lenient optBoolean mutant survived).
    }

    @Test fun `C5 a refusal keeps JS's words (update needed on an old dashboard)`() {
        val r = YouthResult.parse("""{"op":"source","seq":8,"ok":false,"error":"update needed"}""")
        assertTrue(r is YouthResult.Failed && r.updateNeeded)
    }

    @Test fun `🔴 C5 an OLD dashboard must not Toast on every team-screen open — the source READ degrades silently, the SET says so`() {
        val read = YouthResult.Failed(1, "source", YouthResult.UPDATE_NEEDED)
        assertNull("the row is simply absent, like kids", youthFailureToast(read))
        val set = YouthResult.Failed(2, "source-set", YouthResult.UPDATE_NEEDED)
        assertEquals("the household pressed something: tell them", YOUTH_UPDATE_TOAST, youthFailureToast(set))
    }
}
