package com.dashieapp.Dashie.halite.kidboot

import com.dashieapp.Dashie.halite.settings.schemas.KidTabletParentSchema

/**
 * Which native surfaces Dashie Kids has (KS-STRUCTURE-dashie-kids-tablet-settings.md, approved by O 10-16). John
 * 10-16: "remove the control center in general and create a more limited small group of settings relevant to this
 * tablet." So in a dashieKids* build there is NO Control Center and ONE Settings deep link, the Parents page, which
 * opens Tablet settings from inside itself.
 *
 * This object DECIDES and never logs: each caller reports its refusal through [com.dashieapp.Dashie.util.NativeRouteDrop],
 * the one drop logger for "asked for a native surface and did not get it" (O 10-16: no second drop mechanism).
 * In the family app every answer is "allowed", so nothing there changes.
 *
 * The doors this closes, counted from code (§3 of the structure): ControlCenterOverlay.show() is the only way the CC
 * becomes visible (both visibility writes sit in its private showUnlocked()), and SettingsActivity.navigateToPage is
 * the only deep-link router. No HA page is reachable, which is what keeps getHaConnectionSettings false in Kids.
 */
object KidsSurfaceGate {

    /** The one page a Settings deep link may open in Dashie Kids. Tablet settings and Layout open from inside it. */
    val SETTINGS_PAGES: Set<String> = setOf(KidTabletParentSchema.PAGE_ID)

    @Volatile internal var enabled: () -> Boolean = { com.dashieapp.Dashie.BuildConfig.KIDS_APP }

    /** True = refuse: Dashie Kids has no Control Center. */
    fun refuseControlCenter(): Boolean = enabled()

    /** May a Settings deep link open [page]? Always in the family app; only [SETTINGS_PAGES] in Dashie Kids. */
    fun settingsPageAllowed(page: String): Boolean = !enabled() || page in SETTINGS_PAGES

    /** The Parents page's settings tile opens Tablet settings (Kids) instead of the Control Center (family). */
    fun tabletSettingsInsteadOfControlCenter(): Boolean = enabled()

    /** The kid strip's Home button (John 10-20, the kid home screen): only Dashie Kids' page answers showHome. */
    fun kidHomeButton(): Boolean = enabled() && KidsFirstRelease.HOME_BUTTON

    /** False = Dashie Kids refuses the kid lock (first release, [KidsFirstRelease.KID_LOCK]); always true in the family app. */
    fun kidLockAllowed(): Boolean = !enabled() || KidsFirstRelease.KID_LOCK

    /** Dashie Kids sells nothing (John 10-16: "No"): every paywall surface refuses (HaEditionGate.blockPaywall). */
    fun sellsNothing(): Boolean = enabled()

    /**
     * Dashie Kids' one screensaver mode, or null (the family app: the stored choice). BW-SCOPE §E: Kids carries no
     * screensaver modes. `black` because every device class offers it (`off` is hidden on TV). O 10-16.
     */
    fun fixedScreensaverMode(): String? =
        if (enabled()) com.dashieapp.Dashie.halite.screensaver.ScreensaverPreferences.SCREENSAVER_MODE_BLACK else null

    /**
     * Dashie Kids has no HA-only mode (John 10-16: no HA in Kids): `maybeApplyHaOnlyKiosk` must not write the HA kiosk
     * flags (haEnabled / layoutMode=kiosk / forceKioskMode) that other code reads. Structure Addendum A.
     */
    fun refuseHaOnlyKiosk(): Boolean = enabled()

    /**
     * Layout ("Change who uses this tablet") offers ONLY the kid rows in Dashie Kids: no family layouts (John approved the
     * freeze's one MVP item, KS-BW-STRUCTURE-kids-webview-migration.md §1 (b)). The rows come from JS (row 99, installed by
     * the kid boot with eligible = row 228), so an empty page here is a bug to trace, and LayoutModeDialog says so.
     */
    fun layoutKidRowsOnly(): Boolean = enabled()

    /** `BuildConfig.KIDS_STORE_BUILD` (true only in dashieKidsProd; §⑨ S5). Injectable for tests. */
    @Volatile internal var storeBuild: () -> Boolean = { com.dashieapp.Dashie.BuildConfig.KIDS_STORE_BUILD }

    /**
     * True = refuse "Talk to a friend" (mic state, mic request, capture): the Dashie Kids STORE build has no such feature
     * (John 10-18: "Keep in staging and remove from AppStore build"). Its web entry has no friend code to call these,
     * so a call here means a stale page or a mis-built set: JsBridgeKidFriendDelegate reports it via NativeRouteDrop.
     * Staging Kids and the family app: allowed, unchanged.
     */
    fun refuseKidFriends(): Boolean = enabled() && storeBuild()

    internal fun resetForTest() {
        enabled = { com.dashieapp.Dashie.BuildConfig.KIDS_APP }
        storeBuild = { com.dashieapp.Dashie.BuildConfig.KIDS_STORE_BUILD }
    }
}
