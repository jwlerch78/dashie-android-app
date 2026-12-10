package com.dashieapp.Dashie.halite.settings.pages.sports

import android.util.Log
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.showStyledNoticeDialog

/**
 * The sports-data notice — where a household's sports data comes from, and that we cannot promise it stays
 * available.
 *
 * 🔴 JOHN'S WORDS, VERBATIM (2026-09-21), AND THEY ARE NOT OURS TO EDIT. He wrote both sentences and chose
 * the order: **the Google calendar subscription first**, because that is the thing the household actually
 * chose to do, and ESPN second. If this text needs changing, it is a product decision, not a tidy-up.
 *
 * ⚠️ WHY IT IS ONE CONSTANT IN ONE PLACE. Decision 13 gives ESPN a "library card" carrying the same
 * disclosure when the community library lands, and the web/phone Settings page needs the identical words
 * today. Two independently-written copies of one disclosure would drift — and **the drifting one is the one
 * nobody re-reads**. So this string is the single source and every surface renders it.
 *
 * ── WHY THE TWO CLAIMS ARE SEPARATE, which is the part most likely to be "simplified" away ───────
 * They are different risks and blurring them tells a household something untrue:
 *   • **Availability** is true of BOTH. Google's sports calendars are **undocumented and unsupported**
 *     (verified 2026-09-21: our own research rates them "High. Undocumented, unsupported", and Google's
 *     help page for browsing such calendars now resolves to "Manage birthdays on your calendar", with no
 *     occurrence of "sport"). ESPN's endpoints are its own internal JSON and are actively shrinking — date
 *     RANGE queries stopped working on 2026-09-15.
 *   • **"Unofficial"** in the permission sense is true of **ESPN only**. The Google calendars are public
 *     calendars subscribed through a documented API; calling them unofficial would be false, and false in
 *     the direction of alarm, about the half John himself said covers most of the use case.
 * ⇒ So: availability for both, unofficial for ESPN. Do not merge the sentences.
 */
object SportsDataNotice {

    const val TITLE = "About your sports data"

    /** 🔴 John's text, verbatim and in his order. See the class note before changing a word. */
    const val BODY =
        "Sports calendar subscriptions are to Google's sports calendars. Google may choose to make these " +
            "unavailable without warning.\n\n" +
            "Scores and team logos are delivered to your device from ESPN's public data. It's unofficial " +
            "and can stop working without warning."

    /** The re-opener's row label on the Sports settings page. A LINK, not a paragraph — John, 2026-09-21:
     *  *"I just want a hyperlink on the settings page to re-show that modal. It a lot of text slapped on the
     *  settings page"*. That is the third time text has been removed from this page (the `aboutSection()`
     *  Info row on 09-11, and the team picker's "Already on your Google Calendar" fine print before it), so
     *  the page's standing preference is one line, never a block. */
    const val LINK_LABEL = "About your sports data"
}

/**
 * Show the notice. Always shows — this is the re-opener the link calls, and a disclosure you cannot re-read
 * is a disclosure that expires.
 */
internal fun SettingsActivity.showSportsDataNotice(
    reason: String = "link",
    onDismiss: (() -> Unit)? = null
) {
    // 🔴 THE OBSERVABLE PROOF. Standing rule 3 says name the marker on the target runtime BEFORE coding, and
    // this was built the wrong way round — so the marker is added before anyone goes to the device, not after.
    // A dialog is the hardest kind of change to verify from a log, because the only evidence is on a screen
    // for as long as someone looks at it. `SPORTS-NOTICE:` makes the device pass produce a record:
    //     adb logcat -s SportsSettings | grep SPORTS-NOTICE
    // The same marker is emitted by the JS half, so one grep covers a tablet and a phone.
    Log.i(TAG_SPORTS, "SPORTS-NOTICE: shown ($reason)")
    showStyledNoticeDialog(
        title = SportsDataNotice.TITLE,
        message = SportsDataNotice.BODY,
        onDismiss = onDismiss
    )
}

/**
 * Show the notice the FIRST time this device follows a pro or college team, then remember.
 *
 * 🔴 ON A FOLLOW ONLY, NEVER AN UNFOLLOW. `toggleSportsTeam` is one function for both directions, so the
 * caller passes what actually happened rather than letting this guess from the target string.
 *
 * 🔴 ONCE, NOT EVERY TIME. A household following six teams would otherwise get six modals, which is how
 * people learn to dismiss a dialog without reading it — and then the disclosure has been made in form and
 * not in fact.
 *
 * ⚠️ REMEMBERED PER DEVICE, NOT PER HOUSEHOLD, AND THAT IS A DELIBERATE READING OF AN EXISTING RULE.
 * `SportsPreferences`' own header says the `sports` category is in `NON_DEVICE_CATEGORIES` with **no
 * `PREF_KEY_TO_CATEGORY` row**, because Kotlin writes there only to render and account-level sports values
 * are owned by JS in `user_settings`; it adds that if a change ever makes Kotlin the writer, "that
 * classification has to be revisited in the same change". Making this flag account-level would do exactly
 * that — a new bridge method, a JS handler, a new synced key and a compat story — **for one bit of
 * acknowledgement state.** Per-device is also defensible on its own merits: each device is a surface where
 * the data is displayed, and someone using the phone has not necessarily read the tablet's dialog.
 * ⇒ If John wants it once per household, that is a separate unit and it must revisit the classification.
 */
/**
 * @param onDismiss run once this notice is off screen, for a caller with something else to show. ⚠️ It
 *   runs ONLY when the notice was actually shown — the two `return false` paths above mean the caller
 *   still owns that case, which is why this function reports whether it showed rather than swallowing it.
 */
internal fun SettingsActivity.maybeShowSportsDataNoticeOnFollow(
    followed: Boolean,
    onDismiss: (() -> Unit)? = null
): Boolean {
    // Each of the three outcomes says which one it was, so the device pass can tell "correctly suppressed"
    // from "never ran" — the two look identical from the screen, and only one of them is the feature working.
    if (!followed) {
        Log.i(TAG_SPORTS, "SPORTS-NOTICE: not shown (unfollow)")
        return false
    }
    val prefs = HalitePreferences(this).sports
    if (prefs.sportsDataNoticeSeen) {
        Log.i(TAG_SPORTS, "SPORTS-NOTICE: suppressed (already seen on this device)")
        return false
    }
    prefs.sportsDataNoticeSeen = true
    // ⚠️ ONE log site for "shown", not two. Logging here as well as inside `showSportsDataNotice` made a
    // first-follow showing emit both "(first follow)" and "(link)" — a log that says the household went and
    // re-opened the notice when they did not. An ambiguous marker is worse than none.
    showSportsDataNotice(reason = "first follow", onDismiss = onDismiss)
    // 🔴 RETURNS WHETHER IT PUT A MODAL ON SCREEN, so the caller can avoid STACKING a second one. Added
    // 2026-11-18 with the add ask: both fire on a new follow, and this one fires at most once per device
    // — so the collision is exactly the household's FIRST follow, which is the worst possible place for
    // two dialogs on top of each other. The caller decides; this function only reports.
    return true
}
