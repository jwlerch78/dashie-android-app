package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.lock.KidLockOverlayNeed
import com.dashieapp.Dashie.halite.lock.KidLockState
import com.dashieapp.Dashie.halite.kidboot.KidsFirstRelease

/**
 * The kid tablet's Parents page: WHAT it says and WHERE each tap goes. Pure, no Android. The look is
 * `fragment_kid_tablet_parent.xml`, approved by John 10-14 from the mock-ups in dashieapp_staging
 * `.reference/mockups/20261014_kid-tablet-parents-page/` (v3 boards V3*, John 10-15: "I like it! Let's build it out"). It is a navy card in Settings' usual frame (John 10-14: "Card,
 * like Settings"). [KidTabletParentSettings] binds this model to that layout.
 *
 * Opened by the Parents tile after the household PIN (`DashieNative.openKidTabletParent`, JsBridgeNavigationCallbacks).
 * Every tap REUSES a surface that already exists, so no setting has a second copy here ([destinationOf]):
 *  - Change               → Display › Layout's own page (LayoutModeDialog.kt; the web owns the value).
 *  - Household PIN Change → new PIN twice on the existing pad, saved by the phone's own writer (HouseholdPinChange).
 *  - Lock Dashie          → the kid lock's TOGGLE (KidLockSheet.show: lock now, or the unlock screen while locked; John
 *                           10-15). Only for an account the lock is offered to (AlphaSurfaces.kidLock); otherwise no tile.
 *  (Screen & sleep is gone, John 10-15: the kid's own Brightness & volume screen on My stuff replaces it.)
 *  - Software update      → the update controller's modal (the Control Center card's own action), or a check now.
 *  - All settings         → the Control Center. In Dashie Kids (no Control Center, John 10-16) the same tile is
 *                           "Settings" → KidsTabletSettingsSchema's page (John 10-26 renamed it from "Tablet settings"
 *                           and moved Software update and Delete account onto that page; see [KIDS_TOP_ROW]).
 *  - Reload / Exit        → the bridge's own reloadDashboard / exitApp (+ exitOnce while the lock is on).
 *  - Fix (alert)          → Advanced › Permissions' own "overlay" fix (PermissionsCatalog.fix), as the lock sheet's Allow.
 *  - Add/Edit Tasks & Rewards → (Dashie Kids only) the Kids page's EXISTING phone QR sheet (kid-phone-qr-sheet.js), via
 *                           the page event JsBridgeKidPinDelegate.showKidParentPhoneQr dispatches. John 10-20: "add an
 *                           'Add/Edit Tasks & Rewards' into the parent menu. For now we just call up a QR code from there.
 *                           Later they can go and do full add/edit from there." ⇒ the row is permanent and the QR is the
 *                           stopgap: a real editor changes only [destinationOf], never the tile, its place or the PIN.
 */
object KidTabletParentSchema {
    /** The Settings page id (SettingsActivity.navigateToPage). JS never names it: it calls openKidTabletParent(). */
    const val PAGE_ID = "kid_tablet"

    /** Everything a parent can tap on the page. */
    enum class Action { CHANGE_WHO, CHANGE_PIN, LOCK, RELOAD, UPDATE, ALL_SETTINGS, EXIT, FIX_OVERLAY, TASKS_REWARDS, CALENDARS, DELETE_ACCOUNT, PRIVACY, TERMS }

    /** The existing surface each [Action] opens. One per action, never shared: two taps landing on one screen is a bug. */
    enum class Destination { LAYOUT_PAGE, PIN_CHANGE, KID_LOCK_SHEET, RELOAD_DASHBOARD, UPDATE, CONTROL_CENTER, TABLET_SETTINGS, EXIT_APP, OVERLAY_FIX, TASKS_REWARDS_PHONE_QR, KID_CALENDARS, DELETE_ACCOUNT_WEB, PRIVACY_WEB, TERMS_WEB }

    /** [kidsApp] = KidsSurfaceGate.tabletSettingsInsteadOfControlCenter(): Dashie Kids has no Control Center. */
    fun destinationOf(action: Action, kidsApp: Boolean = false): Destination = when (action) {
        Action.CHANGE_WHO -> Destination.LAYOUT_PAGE
        Action.CHANGE_PIN -> Destination.PIN_CHANGE
        Action.LOCK -> Destination.KID_LOCK_SHEET
        Action.RELOAD -> Destination.RELOAD_DASHBOARD
        Action.UPDATE -> Destination.UPDATE
        Action.ALL_SETTINGS -> if (kidsApp) Destination.TABLET_SETTINGS else Destination.CONTROL_CENTER
        Action.EXIT -> Destination.EXIT_APP
        Action.FIX_OVERLAY -> Destination.OVERLAY_FIX
        Action.TASKS_REWARDS -> Destination.TASKS_REWARDS_PHONE_QR
        Action.CALENDARS -> Destination.KID_CALENDARS
        Action.DELETE_ACCOUNT -> Destination.DELETE_ACCOUNT_WEB
        // D-492 (Apple 5.1.1(i); KS structure, O ruled (A) 10-25): the Kids page opens config.js LEGAL_URLS for the page
        // KidTabletParentSettings names ("privacy" / "terms"); Kotlin holds NO URL (John 10-25: "a single source of truth").
        Action.PRIVACY -> Destination.PRIVACY_WEB
        Action.TERMS -> Destination.TERMS_WEB
    }

    /**
     * The tiles in rows, reading order (John 10-14: Exit Dashie bottom right). With the lock: 3 + 2; without it 2 + 2
     * (mock-ups V3Main / V3NoLock). The bottom row is the same in both.
     */
    val TOP_ROW = listOf(Action.LOCK, Action.RELOAD, Action.UPDATE)
    val BOTTOM_ROW = listOf(Action.ALL_SETTINGS, Action.EXIT)

    /** Dashie Kids' own two rows (John 10-26, mock https://claude.ai/artifact/ER7ZFbPmJA4ezK45QuuaWY: "We can keep the
     *  other items on the main parent menu"). Exit stays bottom right (John 10-14). Software update and Delete account
     *  are NOT here: they moved to the Settings page (KidsTabletSettingsSchema's "This tablet" and "Account" sections),
     *  each still opening the one implementation behind [destinationOf]. The family app keeps [TOP_ROW] / [BOTTOM_ROW].
     *  Tasks & Rewards is Kids only: the family app's page has no listener for its sheet (kid-app-start.js). */
    // KIDCAL3 (KS 11-18; John: "the tile and kid pickers look good", mock XKBuSCyvqyxU1gvQBZqk7x v11): Calendars, 3 + 3.
    val KIDS_TOP_ROW = listOf(Action.TASKS_REWARDS, Action.CALENDARS, Action.LOCK)
    val KIDS_BOTTOM_ROW = listOf(Action.RELOAD, Action.ALL_SETTINGS, Action.EXIT)

    /** Dashie Kids only: the legal pages, as one line of links under the tiles (D-492), not more tiles. Each opens through
     *  openExternal. Apple 1.3 asks for links out to sit in "a designated area behind a parental gate" - an AREA, not a
     *  gate per link (IR 10-26) - so since C (John 11-20: "we don't need a second PIN") a link from a Parents session
     *  entered with a VERIFIED PIN does not ask again (KidsParentsLinkPass), here and on Delete account.
     *  That is sound only because EVERY way into this area asks: first entry and a restore after process death
     *  (KidsParentsEntry, D-530, c5747eb19 - the old "a restored page opens with no PIN" note here was stale by then), and
     *  the WARM case, which was the real remaining gap (onResume never re-asked; read from source 11-20), now closed by
     *  closing the area when the app leaves the screen (KidsParentsCloseOnLeave). No PIN set: links stay refused. */
    val LEGAL_ROW = listOf(Action.PRIVACY, Action.TERMS)

    enum class Tone { PLAIN, LOCKED, UPDATE }

    /** What the update controller says right now (DashieUpdateController's CC-card getters). */
    enum class Update { NONE, READY, DOWNLOADING, INSTALLING, FAILED }

    /** The kid lock as the page needs it. [summary] = KidLockSummary.of, [chip] = KidLockSummary.chip. */
    data class Lock(val reason: String, val locked: Boolean, val summary: String, val chip: String)

    data class Inputs(
        /** "Winston" / "All kids" / "Family dashboard"; null while the web has not answered. */
        val who: String?,
        /** The one kid's name for the alert's sentence; null for all kids or unknown. */
        val kidName: String?,
        val deviceName: String,
        val appName: String,
        val versionName: String,
        /** null = the lock has nothing to say here (controller not bound, or not a kid tablet). */
        val lock: Lock?,
        val canDrawOverlays: Boolean,
        val update: Update,
        val updateVersion: String?,
        val hasHouseholdPin: Boolean,
        /** Dashie Kids: the settings tile reads "Tablet settings" (see [destinationOf]). */
        val kidsApp: Boolean = false,
    )

    /** [detail] = a quieter third line (the version on Software update, John 10-15); null = none. */
    data class Tile(
        val action: Action, val title: String, val subtitle: String,
        val tone: Tone = Tone.PLAIN, val dot: Boolean = false, val detail: String? = null,
    )

    data class Page(
        /** The header chip while locked ("until 7:00 AM"); null = no chip. */
        val chip: String?,
        val stripInitial: String?,
        val stripWho: String,
        val stripDetail: String,
        /** The bold first sentence and the rest; null = no alert. */
        val alert: Pair<String, String>?,
        /** "Household PIN · <pinLink>": "Change" with a PIN, "Set" without (John 10-15: "a way to update their PIN"). */
        val pinLink: String,
        val rows: List<List<Tile>>,
        /** Dashie Kids: [LEGAL_ROW] as links under the tiles (only title is drawn); empty elsewhere. */
        val legal: List<Tile> = emptyList(),
        /** null = no footer line (John 10-15: drop "Your household PIN always gets a grown-up back in here."). */
        val footer: String?,
    ) {
        val tiles: List<Tile> get() = rows.flatten()

        /** One line for PersistentLog, so a page that showed the wrong thing can be told apart after the fact. */
        fun logLine(inputs: Inputs): String =
            "alert=${if (alert != null) "overlay" else "none"} lock=${inputs.lock?.reason ?: "none"} " +
                "update=${inputs.update.name.lowercase()} overlayAllowed=${inputs.canDrawOverlays} pin=${inputs.hasHouseholdPin} " +
                "tiles=${tiles.size} legal=${legal.size}"
    }

    const val ALERT_TITLE = "The lock can't bring Dashie back."

    /** Is the lock tile on the page? Not without access (no-access) and not when the lock has nothing to say (null). */
    fun lockOffered(lock: Lock?): Boolean = lock != null && lock.reason != KidLockState.NO_ACCESS

    fun build(i: Inputs): Page {
        val locked = i.lock?.locked == true
        return Page(
            chip = if (locked) i.lock!!.chip.removePrefix("🔒").trim().ifBlank { "Locked" } else null,
            stripInitial = i.kidName?.trim()?.firstOrNull()?.uppercase(),
            stripWho = stripWho(i.who),
            // The version moved to the Software update tile (John 10-15).
            stripDetail = i.deviceName,
            alert = if (KidLockOverlayNeed.needsOverlay(i.lock?.reason, i.canDrawOverlays)) {
                ALERT_TITLE to "Allow “Display over other apps” so ${i.appName} returns at lock time when ${i.kidName ?: "your kid"} is in another app."
            } else null,
            pinLink = if (i.hasHouseholdPin) "Change" else "Set",
            rows = (if (i.kidsApp) listOf(KIDS_TOP_ROW, KIDS_BOTTOM_ROW) else listOf(TOP_ROW, BOTTOM_ROW))
                .map { row -> row.filter { it != Action.LOCK || lockOffered(i.lock) }.map { tile(it, i, locked) } },
            legal = if (i.kidsApp) LEGAL_ROW.map { tile(it, i, locked) } else emptyList(),
            // The lock has no times to change here any more (John 10-15: a toggle), so no line about them.
            footer = when {
                // John 10-15: no reassurance line when a PIN is set.
                i.hasHouseholdPin -> null
                // No PIN means KidPinGate lets anyone in: say how to fix that (the Set link is right above).
                else -> "Set a household PIN so only grown-ups get in here."
            },
        )
    }

    private fun stripWho(who: String?): String = when (who) {
        null -> "This tablet"
        "All kids" -> "This tablet is for all kids"
        "Family dashboard" -> "This tablet is the family dashboard"
        "One kid" -> "This tablet is for one kid"
        else -> "This tablet is $who's"
    }

    private fun tile(a: Action, i: Inputs, locked: Boolean): Tile = when (a) {
        // John 10-15: "it should just say: Lock Dashie (keep kids in Dashie as subtext)".
        Action.LOCK -> Tile(a, "Lock ${i.appName}", lockLine(i.lock, i.appName), if (locked) Tone.LOCKED else Tone.PLAIN)
        Action.RELOAD -> Tile(a, "Reload ${i.appName}", "If something looks stuck")
        Action.UPDATE -> updateTile(a, i).copy(detail = "${i.appName} ${i.versionName}".trim())
        Action.ALL_SETTINGS -> if (i.kidsApp) Tile(a, "Settings", if (KidsFirstRelease.BEDTIME_SECTION) "Bedtime, this tablet, account" else "This tablet, account")
            else Tile(a, "All settings", "The full Control Center")
        // First release (John 11-19): "just 'Exit Dashie' with no subtext" in Dashie Kids.
        Action.EXIT -> if (i.kidsApp && !KidsFirstRelease.EXIT_SUBTITLE) Tile(a, "Exit ${i.appName}", "")
            else if (locked) Tile(a, "Exit ${i.appName} once", "The lock is back next time")
            else Tile(a, "Exit ${i.appName}", "Use the rest of the tablet")
        // John's words, not shortened (O 10-20).
        Action.TASKS_REWARDS -> Tile(a, "Add/Edit Tasks & Rewards", "Opens on your phone")
        Action.CALENDARS -> Tile(a, "Calendars", "What each kid sees")
        Action.DELETE_ACCOUNT -> Tile(a, "Delete account", "Opens on the web")
        Action.PRIVACY -> Tile(a, "Privacy policy", "Opens on the web")
        Action.TERMS -> Tile(a, "Terms of service", "Opens on the web")
        Action.CHANGE_WHO, Action.CHANGE_PIN, Action.FIX_OVERLAY -> error("$a is not a tile")
    }

    private fun updateTile(a: Action, i: Inputs): Tile = when (i.update) {
        Update.NONE -> Tile(a, "Software update", "Up to date")
        Update.READY -> Tile(a, "Update ready", i.updateVersion?.let { "$it · tap to install" } ?: "Tap to install", Tone.UPDATE, dot = true)
        Update.DOWNLOADING -> Tile(a, "Software update", "Downloading…", Tone.UPDATE)
        Update.INSTALLING -> Tile(a, "Software update", "Installing…", Tone.UPDATE)
        Update.FAILED -> Tile(a, "Update failed", "Tap to try again", Tone.UPDATE, dot = true)
    }

    /** Dashie Kids' Settings row value for Software update (John 10-26 moved it off this page): the same states the
     *  family app's tile shows, as one line. The caller passes [KidsTabletSettingsSchema.UPDATE_UNKNOWN] instead when it
     *  has no update controller, because [Inputs.update] reads NONE then and NONE would say "Up to date". */
    fun updateLine(i: Inputs): String = when (i.update) {
        Update.NONE -> "Up to date · ${i.versionName}"
        Update.READY -> "Update ready" + (i.updateVersion?.let { " · $it" } ?: "")
        Update.DOWNLOADING -> "Downloading…"
        Update.INSTALLING -> "Installing…"
        Update.FAILED -> "Update failed · tap to try again"
    }

    /** "Keep kids in Dashie" when a tap locks; "Locked · tap to unlock" / "Unlocked · 12 min left" otherwise. */
    internal fun lockLine(lock: Lock?, appName: String = "Dashie"): String = when {
        lock == null || lock.reason == "never" || lock.reason == "outside-window" -> "Keep kids in $appName"
        lock.locked -> "Locked · tap to unlock"
        else -> lock.summary.ifBlank { "Keep kids in $appName" }
    }

    /** "Winston" / "All kids" from the device mode the page reported; null when it is not a kid tablet or unknown. */
    fun whoLabel(isKidTablet: Boolean, selection: String, kids: List<Pair<String, String>>): String? {
        if (!isKidTablet) return null
        if (selection == "all") return "All kids"
        return kids.firstOrNull { it.first == selection }?.second?.ifBlank { null } ?: "One kid"
    }
}
