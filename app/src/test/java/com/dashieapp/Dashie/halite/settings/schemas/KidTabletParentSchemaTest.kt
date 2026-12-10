package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schemas.KidTabletParentSchema.Action
import com.dashieapp.Dashie.halite.settings.schemas.KidTabletParentSchema.Destination
import com.dashieapp.Dashie.halite.settings.schemas.KidTabletParentSchema.Lock
import com.dashieapp.Dashie.halite.settings.schemas.KidTabletParentSchema.Tone
import com.dashieapp.Dashie.halite.settings.schemas.KidTabletParentSchema.Update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The kid tablet's Parents page (KS, John 10-14 mock-ups). The page model, plus three GATES:
 *  - every tap reaches the existing screen it is NAMED for, here and in the dispatch (O 10-14: a gate that only checks
 *    "each tile routes somewhere" passes when two tiles swap destinations);
 *  - its drops reach PersistentLog, not logcat alone (O 10-14, after D-265: a Log.w on a rotating Fire buffer is a
 *    silent drop in practice);
 *  - contracts row "KID TABLET PARENT PAGE": the bridge method JS feature-detects exists under that exact name.
 */
class KidTabletParentSchemaTest {
    // The overlay alert legs pin a build that can be granted it (KidLockOverlayNeedTest pins the store build's "never").
    private val beforeGrantable = com.dashieapp.Dashie.halite.lock.KidLockOverlayNeed.overlayGrantable
    @org.junit.Before fun grantable() { com.dashieapp.Dashie.halite.lock.KidLockOverlayNeed.overlayGrantable = true }
    @org.junit.After fun restore() { com.dashieapp.Dashie.halite.lock.KidLockOverlayNeed.overlayGrantable = beforeGrantable }

    private fun inputs(
        who: String? = "Winston",
        kidName: String? = "Winston",
        lock: Lock? = Lock("never", false, "Off", ""),
        canDraw: Boolean = true,
        update: Update = Update.NONE,
        updateVersion: String? = null,
        pin: Boolean = true,
    ) = KidTabletParentSchema.Inputs(who, kidName, "Lerch Tablet", "Dashie", "1.1.9l", lock, canDraw, update, updateVersion, pin)

    private fun page(i: KidTabletParentSchema.Inputs = inputs()) = KidTabletParentSchema.build(i)
    private fun tile(p: KidTabletParentSchema.Page, a: Action) = p.tiles.single { it.action == a }

    private val lockedTonight = Lock("schedule", true, "Locked until 7:00 AM", "🔒 until 7:00 AM")

    @Test
    fun `the approved page (v3) - 3 + 2 tiles, Exit bottom right, the quiet who line, the version on Update`() {
        val p = page()
        assertEquals(
            listOf(listOf("Lock Dashie", "Reload Dashie", "Software update"), listOf("All settings", "Exit Dashie")),
            p.rows.map { row -> row.map { it.title } },
        )
        assertEquals(Action.EXIT, p.tiles.last().action)
        assertEquals(
            // John 10-15: "it should just say: Lock Dashie (keep kids in Dashie as subtext)".
            listOf("Keep kids in Dashie", "If something looks stuck",
                "Up to date", "The full Control Center", "Use the rest of the tablet"),
            p.tiles.map { it.subtitle },
        )
        // John 10-15: "the dashie number ... should be at the bottom of the software update card", not in the who line.
        assertEquals("Dashie 1.1.9l", tile(p, Action.UPDATE).detail)
        assertTrue(p.tiles.filter { it.action != Action.UPDATE }.all { it.detail == null })
        assertEquals("This tablet is Winston's", p.stripWho)
        assertEquals("Lerch Tablet", p.stripDetail)
        assertEquals("Change", p.pinLink)
        assertEquals("W", p.stripInitial)
        assertNull(p.chip)
        assertNull(p.alert)
        assertNull("John 10-15: no footer line when a PIN is set and the lock is not on", p.footer)
        assertTrue(p.tiles.all { it.tone == Tone.PLAIN && !it.dot })
    }

    @Test
    fun `while locked - the chip, the purple lock tile, Exit once, and no line about times`() {
        val p = page(inputs(lock = lockedTonight))
        assertEquals("until 7:00 AM", p.chip)
        assertEquals("Locked · tap to unlock", tile(p, Action.LOCK).subtitle)
        assertEquals(Tone.LOCKED, tile(p, Action.LOCK).tone)
        assertEquals("Exit Dashie once", tile(p, Action.EXIT).title)
        assertEquals("The lock is back next time", tile(p, Action.EXIT).subtitle)
        assertNull("a toggle has no times to change (John 10-15)", p.footer)
        assertEquals("Locked", page(inputs(lock = Lock("always", true, "Locked", "🔒 Locked"))).chip)
    }

    @Test
    fun `lock line - unlocked keeps the summary's own words`() {
        assertEquals("Keep kids in Dashie",
            tile(page(inputs(lock = Lock("outside-window", false, "Unlocked · locks at 7:30 PM", ""))), Action.LOCK).subtitle)
        assertEquals("Unlocked · 12 min left",
            tile(page(inputs(lock = Lock("unlock-for", false, "Unlocked · 12 min left", "🔓 12 min left"))), Action.LOCK).subtitle)
    }

    // Mutation: drop lockOffered from the top row => red. John 10-15: "We shouldn't show the lock at the top or the Keep
    // kids in Dashie option for non-alpha accounts" (cohort: beta + alpha).
    @Test
    fun `no lock for this account - no lock tile, 2 + 2, no chip and no lock footer even with a stored lock`() {
        listOf(Lock(com.dashieapp.Dashie.halite.lock.KidLockState.NO_ACCESS, false, "", ""), null).forEach { lock ->
            val p = page(inputs(lock = lock))
            assertEquals(listOf(listOf(Action.RELOAD, Action.UPDATE), listOf(Action.ALL_SETTINGS, Action.EXIT)), p.rows.map { r -> r.map { it.action } })
            assertNull(p.chip)
            assertNull(p.footer)
            assertEquals("Exit Dashie", tile(p, Action.EXIT).title)
        }
    }

    @Test
    fun `alert - only while the lock is in use AND the overlay is off, naming the kid`() {
        val needs = page(inputs(lock = lockedTonight, canDraw = false)).alert!!
        assertEquals(KidTabletParentSchema.ALERT_TITLE, needs.first)
        assertTrue(needs.second, needs.second.contains("“Display over other apps”") && needs.second.contains("when Winston is in another app"))
        assertNull("allowed: no alert", page(inputs(lock = lockedTonight, canDraw = true)).alert)
        assertNull("lock off: no alert", page(inputs(canDraw = false)).alert)
        assertTrue(page(inputs(kidName = null, lock = lockedTonight, canDraw = false)).alert!!.second.contains("when your kid is"))
    }

    @Test
    fun `no household PIN - the footer does not promise one`() {
        assertEquals("Set a household PIN so only grown-ups get in here.", page(inputs(pin = false)).footer)
        assertEquals("Set", page(inputs(pin = false)).pinLink)
    }

    @Test
    fun `update tile - each state the Control Center card has`() {
        val ready = tile(page(inputs(update = Update.READY, updateVersion = "1.1.9m")), Action.UPDATE)
        assertEquals("Update ready" to "1.1.9m · tap to install", ready.title to ready.subtitle)
        assertTrue(ready.dot)
        assertEquals(Tone.UPDATE, ready.tone)
        assertEquals("Tap to install", tile(page(inputs(update = Update.READY)), Action.UPDATE).subtitle)
        assertEquals("Downloading…", tile(page(inputs(update = Update.DOWNLOADING)), Action.UPDATE).subtitle)
        assertEquals("Installing…", tile(page(inputs(update = Update.INSTALLING)), Action.UPDATE).subtitle)
        val failed = tile(page(inputs(update = Update.FAILED)), Action.UPDATE)
        assertEquals("Update failed" to "Tap to try again", failed.title to failed.subtitle)
        assertTrue(failed.dot)
    }

    @Test
    fun `who line - all kids, family dashboard, unknown kid, not answered yet`() {
        assertEquals("This tablet is for all kids", page(inputs(who = "All kids", kidName = null)).stripWho)
        assertEquals("This tablet is the family dashboard", page(inputs(who = "Family dashboard", kidName = null)).stripWho)
        assertEquals("This tablet is for one kid", page(inputs(who = "One kid", kidName = null)).stripWho)
        assertEquals("This tablet", page(inputs(who = null, kidName = null)).stripWho)
        assertNull(page(inputs(who = null, kidName = null)).stripInitial)
    }

    @Test
    fun `who label - one kid by name, all kids, an unknown id, not a kid tablet`() {
        val kids = listOf("e6" to "Winston", "7a" to "Layla")
        assertEquals("Winston", KidTabletParentSchema.whoLabel(true, "e6", kids))
        assertEquals("All kids", KidTabletParentSchema.whoLabel(true, "all", kids))
        assertEquals("One kid", KidTabletParentSchema.whoLabel(true, "gone", kids))
        assertNull(KidTabletParentSchema.whoLabel(false, "e6", kids))
    }

    @Test
    fun `log line - says which alert, lock, update and pin the page showed`() {
        val i = inputs(lock = lockedTonight, canDraw = false, update = Update.READY, pin = false)
        assertEquals("alert=overlay lock=schedule update=ready overlayAllowed=false pin=false tiles=5 legal=0", page(i).logLine(i))
    }

    // ── Routing (O 10-14 condition 3) ──────────────────────────────────────────────────────────────────────────────

    /** Each action's destination, NAMED. Not derived from the code under test. */
    private val expected = mapOf(
        Action.CHANGE_WHO to Destination.LAYOUT_PAGE,
        Action.CHANGE_PIN to Destination.PIN_CHANGE,
        Action.LOCK to Destination.KID_LOCK_SHEET,
        Action.RELOAD to Destination.RELOAD_DASHBOARD,
        Action.UPDATE to Destination.UPDATE,
        Action.ALL_SETTINGS to Destination.CONTROL_CENTER,
        Action.EXIT to Destination.EXIT_APP,
        Action.FIX_OVERLAY to Destination.OVERLAY_FIX,
        Action.TASKS_REWARDS to Destination.TASKS_REWARDS_PHONE_QR,
        Action.CALENDARS to Destination.KID_CALENDARS,
        Action.DELETE_ACCOUNT to Destination.DELETE_ACCOUNT_WEB,
        Action.PRIVACY to Destination.PRIVACY_WEB,
        Action.TERMS to Destination.TERMS_WEB,
    )

    /** The one existing call each destination's dispatch branch must make (KidTabletParentSettings.kt). */
    private val callOf = mapOf(
        Destination.LAYOUT_PAGE to "createLayoutModeFragment",
        Destination.KID_LOCK_SHEET to "KidLockSheet.show(",
        Destination.PIN_CHANGE to "HouseholdPinChange.start(",
        Destination.OVERLAY_FIX to "PermissionsCatalog.fix(this, \"overlay\")",
        Destination.CONTROL_CENTER to "RESULT_REOPEN_CC",
        Destination.UPDATE to "showUpdateModal()",
        Destination.RELOAD_DASHBOARD to "reloadDashboard()",
        Destination.EXIT_APP to "exitApp()",
        Destination.TABLET_SETTINGS to "createKidsTabletSettingsFragment()",
        Destination.TASKS_REWARDS_PHONE_QR to "showKidParentPhoneQr(\"tasks-rewards\")",
        Destination.KID_CALENDARS to "showKidsCalendarPicker()",
        // C (edd0e4c8c): the request id is the Parents pass when one was issued, else the old id.
        Destination.DELETE_ACCOUNT_WEB to "openExternal(pass ?: \"parents-delete-account\"",
        Destination.PRIVACY_WEB to "openLegal(\"privacy\")",
        Destination.TERMS_WEB to "openLegal(\"terms\")",
    )

    @Test
    fun `GATE - every action goes to the destination it is named for, one each`() {
        assertEquals(Action.entries.toSet(), expected.keys)
        Action.entries.forEach { assertEquals("$it", expected[it], KidTabletParentSchema.destinationOf(it)) }
        assertEquals("no two actions share a destination", Action.entries.size, Action.entries.map(KidTabletParentSchema::destinationOf).toSet().size)
    }

    // Dashie Kids has no Control Center (John 10-16). Mutation: map ALL_SETTINGS to CONTROL_CENTER for kidsApp ⇒ red.
    @Test
    fun `GATE - in Dashie Kids the settings tile goes to Tablet settings, never the Control Center`() {
        Action.entries.forEach { a ->
            val want = if (a == Action.ALL_SETTINGS) Destination.TABLET_SETTINGS else expected.getValue(a)
            assertEquals("$a", want, KidTabletParentSchema.destinationOf(a, kidsApp = true))
        }
        assertFalse(Action.entries.any { KidTabletParentSchema.destinationOf(it, kidsApp = true) == Destination.CONTROL_CENTER })
        assertEquals("no two actions share a destination", Action.entries.size,
            Action.entries.map { KidTabletParentSchema.destinationOf(it, kidsApp = true) }.toSet().size)
    }

    // John 10-26: "relabel "tablet settings" to be "Settings"". IR 10-26 condition (a): labelled plainly "Settings", since
    // Delete account now lives behind it. Mutation: any other Kids title ⇒ red.
    // First release (John 11-19): "Change 'Exit Dashie once' to just 'Exit Dashie' with no subtext" - Dashie Kids only,
    // locked or not; the family app keeps both of its lines.
    @Test
    fun `Dashie Kids - Exit says Exit Dashie with no subtext, locked or not, family unchanged`() {
        for (locked in listOf(false, true)) {
            val lock = KidTabletParentSchema.Lock(reason = if (locked) "in-window" else "outside-window", locked = locked, summary = "", chip = "🔒 until 7:00 AM")
            val kids = tile(page(inputs().copy(kidsApp = true, lock = lock)), Action.EXIT)
            assertEquals("locked=$locked", "Exit Dashie" to "", kids.title to kids.subtitle)
        }
        assertEquals("Exit Dashie" to "Use the rest of the tablet", tile(page(), Action.EXIT).let { it.title to it.subtitle })
    }

    @Test
    fun `the settings tile says Settings in Dashie Kids and All settings in the family app`() {
        val kids = tile(page(inputs().copy(kidsApp = true)), Action.ALL_SETTINGS)
        // First release (John 11-19): Bedtime is hidden on that page, so the subtitle no longer names it.
        assertEquals("Settings" to "This tablet, account", kids.title to kids.subtitle)
        val family = tile(page(), Action.ALL_SETTINGS)
        assertEquals("All settings" to "The full Control Center", family.title to family.subtitle)
    }

    private fun src(path: String): String {
        val f = File("src/main/java/com/dashieapp/Dashie/$path")
        assertTrue("run from the app module: ${f.absolutePath}", f.exists())
        return f.readText()
    }

    // John 10-26 (mock https://claude.ai/artifact/ER7ZFbPmJA4ezK45QuuaWY): Tasks & Rewards and Lock on top; Reload,
    // Settings and Exit below, Exit bottom right; Software update and Delete account moved to the Settings page. The
    // family app's page is untouched. Mutations: put UPDATE or DELETE_ACCOUNT back in a Kids row ⇒ red; give the family
    // app the Kids rows ⇒ the control reds; drop the lock filter from the Kids rows ⇒ the no-access leg reds.
    @Test
    fun `Dashie Kids - Tasks and Lock, then Reload Settings Exit - no Update or Delete tile, family unchanged`() {
        val kids = page(inputs().copy(kidsApp = true))
        // KIDCAL3 (John 11-18, mock XKBuSCyvqyxU1gvQBZqk7x v11): Calendars between Tasks and Lock, 3 + 3.
        assertEquals(listOf(listOf(Action.TASKS_REWARDS, Action.CALENDARS, Action.LOCK), listOf(Action.RELOAD, Action.ALL_SETTINGS, Action.EXIT)),
            kids.rows.map { r -> r.map { it.action } })
        val c = tile(kids, Action.CALENDARS)
        assertEquals("Calendars" to "What each kid sees", c.title to c.subtitle)
        assertEquals("Exit stays bottom right", Action.EXIT, kids.tiles.last().action)
        assertFalse(kids.tiles.any { it.action == Action.UPDATE || it.action == Action.DELETE_ACCOUNT })
        val t = tile(kids, Action.TASKS_REWARDS)
        assertEquals("Add/Edit Tasks & Rewards" to "Opens on your phone", t.title to t.subtitle)
        val noLock = page(inputs(lock = null).copy(kidsApp = true))
        assertEquals(listOf(listOf(Action.TASKS_REWARDS, Action.CALENDARS), listOf(Action.RELOAD, Action.ALL_SETTINGS, Action.EXIT)),
            noLock.rows.map { r -> r.map { it.action } })
        val family = page()
        assertEquals("CONTROL: the family rows are today's",
            listOf(listOf(Action.LOCK, Action.RELOAD, Action.UPDATE), listOf(Action.ALL_SETTINGS, Action.EXIT)),
            family.rows.map { r -> r.map { it.action } })
        assertFalse(family.tiles.any { it.action == Action.TASKS_REWARDS || it.action == Action.CALENDARS })
        assertFalse("CONTROL: no deletion tile in the family app", family.tiles.any { it.action == Action.DELETE_ACCOUNT })
    }

    // The Settings page's update row: one line per state the family tile shows. Mutation: NONE without the version ⇒ red.
    @Test
    fun `update line - each state as one line, the version when up to date`() {
        assertEquals("Up to date · 1.1.9l", KidTabletParentSchema.updateLine(inputs()))
        assertEquals("Update ready · 1.1.9m", KidTabletParentSchema.updateLine(inputs(update = Update.READY, updateVersion = "1.1.9m")))
        assertEquals("Update ready", KidTabletParentSchema.updateLine(inputs(update = Update.READY)))
        assertEquals("Downloading…", KidTabletParentSchema.updateLine(inputs(update = Update.DOWNLOADING)))
        assertEquals("Installing…", KidTabletParentSchema.updateLine(inputs(update = Update.INSTALLING)))
        assertEquals("Update failed · tap to try again", KidTabletParentSchema.updateLine(inputs(update = Update.FAILED)))
    }

    // Every tile's icon is looked up with getValue (KidTabletParentFragment.bindTile): a tile with no ICONS entry crashes
    // the page. Mutation: drop TASKS_REWARDS from ICONS => red.
    @Test
    fun `GATE - every action that can be a tile has an icon on the page`() {
        val fragment = src("halite/settings/pages/kidtablet/KidTabletParentFragment.kt")
        (KidTabletParentSchema.TOP_ROW + KidTabletParentSchema.BOTTOM_ROW + KidTabletParentSchema.KIDS_TOP_ROW +
            KidTabletParentSchema.KIDS_BOTTOM_ROW).forEach {
            assertTrue("$it has no ICONS entry", fragment.contains("Action.${it.name} to ("))
        }
    }

    @Test
    fun `GATE - each dispatch branch makes ITS destination's call and no other's`() {
        val text = src("halite/settings/pages/kidtablet/KidTabletParentSettings.kt")
        val block = text.substringAfter("when (destination) {").substringBefore("\nprivate fun")
        // Split into branches at each "Destination.X ->" head.
        val heads = Regex("""\n\s+Destination\.(\w+) ->""").findAll(block).toList()
        assertEquals("one branch per destination", Destination.entries.map { it.name }.toSet(), heads.map { it.groupValues[1] }.toSet())
        val bodies = heads.mapIndexed { i, m ->
            Destination.valueOf(m.groupValues[1]) to block.substring(m.range.last + 1, heads.getOrNull(i + 1)?.range?.first ?: block.length)
        }.toMap()
        callOf.forEach { (d, call) ->
            assertTrue("$d must call $call", bodies.getValue(d).contains(call))
            bodies.filterKeys { it != d }.forEach { (other, body) ->
                assertFalse("$other must not call $d's $call", body.contains(call))
            }
        }
    }

    @Test
    fun `GATE - Back and Done go to the kid screen - the page is a dashboard launch, closed through closeResult`() {
        val frag = src("halite/settings/pages/kidtablet/KidTabletParentFragment.kt")
        assertTrue(frag.contains("R.id.kidparentBack).setOnClickListener { host.finishWithReopenCC() }"))
        assertTrue(frag.contains("R.id.kidparentDone).setOnClickListener { host.finishWithReopenCC() }"))
        assertTrue(frag.contains("R.id.kidparentPinChange).setOnClickListener { host.onKidParentAction(Action.CHANGE_PIN) }"))
        // finishWithReopenCC returns SettingsReturnTarget.closeResult(intent): CLOSE_NO_CC for a dashboard intent ...
        assertTrue(src("halite/settings/SettingsActivity.kt").contains("setResult(SettingsReturnTarget.closeResult(intent))"))
        // ... and the Parents tile launches through the launcher that builds one.
        assertTrue(src("webview/callbacks/JsBridgeNavigationCallbacks.kt").contains("nativeSettingsPageLauncher(com.dashieapp.Dashie.halite.settings.schemas.KidTabletParentSchema.PAGE_ID)"))
        val launcher = src("MainActivity.kt").substringAfter("nativeSettingsPageLauncher = { pageId ->").substringBefore("settingsActivityLauncher.launch(intent)")
        assertTrue(launcher.contains("SettingsReturnTarget.dashboardIntent(this, pageId)"))
        assertTrue("the update tile needs the provider", launcher.contains("SettingsActivity.updateControllerProvider = { updateController }"))
    }

    @Test
    fun `GATE - the page's drops reach PersistentLog, never logcat alone`() {
        listOf("halite/settings/pages/kidtablet/KidTabletParentSettings.kt", "halite/settings/pages/kidtablet/KidTabletParentFragment.kt",
            "halite/settings/pages/kidtablet/HouseholdPinChange.kt").forEach { path ->
            val text = src(path)
            assertFalse("$path: Log.w/Log.e is logcat-only (D-265)", Regex("""\bLog\.[we]\(""").containsMatchIn(text))
            Regex("""(\w+(?:\.\w+)?)\(TAG, "DROP:""").findAll(text).forEach {
                assertEquals("$path: a DROP goes to PersistentLog.warn", "PersistentLog.warn", it.groupValues[1])
            }
        }
        assertTrue(src("halite/settings/pages/kidtablet/KidTabletParentSettings.kt").contains("PersistentLog.warn(TAG, \"DROP: KIDPARENT"))
    }

    @Test
    fun `GATE - the bridge method JS detects exists under that name, and JS detects it with typeof`() {
        val kt = File("src/main/java/com/dashieapp/Dashie/webview/bridge/BridgeHaliteSurface.kt")
        assertTrue("run from the app module: ${kt.absolutePath}", kt.exists())
        assertTrue(
            Regex("""@JavascriptInterface\s+fun openKidTabletParent\(\)""").containsMatchIn(kt.readText()),
        )
        val js = listOf("../../dashieapp_staging", "../../../projects/dashieapp_staging", System.getProperty("user.home") + "/projects/dashieapp_staging")
            .map { File(it, "js/shared/kid-tablet/kid-menu-head-actions.js") }.firstOrNull { it.exists() } ?: return
        assertTrue(
            "the JS detect must be a typeof check on this exact name",
            js.readText().contains("typeof win?.DashieNative?.openKidTabletParent === 'function'"),
        )
    }

    // D-492 (Apple 5.1.1(i)): Privacy policy + Terms, Dashie Kids only, as a line of links - not tiles, so the approved
    // grid and the tasks row are untouched. Mutations: drop the kidsApp check => the family leg reds; swap the two
    // destinations => the routing GATE reds; send a URL instead of a page name => the delegate GATE below reds.
    @Test
    fun `Dashie Kids has Privacy policy and Terms as links under the tiles - the family app does not`() {
        val kids = page(inputs().copy(kidsApp = true))
        assertEquals(listOf(Action.PRIVACY, Action.TERMS), kids.legal.map { it.action })
        assertEquals(listOf("Privacy policy", "Terms of service"), kids.legal.map { it.title })
        assertFalse("links, not tiles", kids.tiles.any { it.action == Action.PRIVACY || it.action == Action.TERMS })
        assertEquals("the links sit under the Kids rows (3 + 3 since KIDCAL3, John 11-18)", listOf(3, 3), kids.rows.map { it.size })
        assertTrue("CONTROL: no legal links in the family app", page().legal.isEmpty())
    }

    // O's condition on (A), standing rule 2: a link that opens nothing must be LOUD. The dispatch runs only when the Kids
    // page says it listens, logs a DROP otherwise, sends a page NAME (never a URL), and is not callable from a page.
    @Test
    fun `GATE - the legal dispatch checks the page listens, DROPs when it does not, and sends only a name`() {
        val d = src("webview/delegates/JsBridgeKidPinDelegate.kt")
        val body = d.substringAfter("fun showKidParentLegal(doc: String, pass: String? = null) {")  // C added the pass (edd0e4c8c).substringBefore("\n    }\n")
        assertTrue("checks the listener flag", body.contains("window.\$KID_PARENT_LEGAL_READY!==true)return 'no-listener'"))
        assertTrue("DROPs loudly", body.contains("PersistentLog.warn(TAG, \"DROP: KIDPARENT legal"))
        assertTrue("detail is the name only", body.contains("JSONObject().put(\"doc\", doc)"))
        assertFalse("no URL in Kotlin", Regex("https?://").containsMatchIn(body))
        val surface = src("webview/bridge/BridgeVoiceSurface.kt")
        val at = surface.indexOf("fun showKidParentLegal(")
        assertTrue(at > 0)
        assertFalse("not a @JavascriptInterface", surface.substring(0, at).trimEnd().lines().last().trim() == "@JavascriptInterface")
    }
}
