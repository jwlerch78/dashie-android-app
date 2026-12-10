package com.dashieapp.Dashie.halite.preferences

/**
 * The ONE decision for the alpha-only Sports family of native surfaces (John, 2026-09-06: "alpha gate
 * the sports functionality … so it only shows for my test accounts"; release gate, O -3d 2026-09-14).
 *
 * Every native doorway into Sports or Event Theme asks THIS, never its own copy:
 *  - the Control Center Sports card (`ControlCenterStateProvider`)
 *  - Settings → Display → Theme's "Event themes" section (`SettingsFragmentFactory.displaySchemaProvider`)
 *  - the Sports page deep link (`SettingsPageGate`)
 *  - the header's Event Theme chooser (`NativeSidebarController` → `EventThemeHeaderChooser.allowed`)
 *
 * 🔴 Graduation edits ONE line here. A graduation that finds three of four sites leaves one surface
 * gated (or ungated) with nothing in any log, which is why the sites do not call `hasAlphaAccess()`.
 *
 * Positive and closed on `""`: the access level is empty from process start until JS syncs, and the
 * fail-open `isHidden("sports")` would show every surface in that window (see
 * [FeatureVisibilityPreferences.hasAlphaAccess]). Not a live kill switch either — an alpha account is
 * short-circuited to allowed in JS before `rollout_status` is read.
 */
object AlphaSurfaces {

    /** Pure form, for plain JVM tests and callers that already hold the raw level. */
    fun sports(accessLevel: String): Boolean = FeatureVisibilityPreferences.grantsAlphaAccess(accessLevel)

    fun sports(prefs: FeatureVisibilityPreferences): Boolean = sports(prefs.accessLevel)

    /**
     * Smart Home (HC §17): open to the BETA account cohort (`special_access` beta or alpha; John 2026-10-13). This is a
     * COHORT gate, independent of `feature_access.rollout_status` by design (the two only share the words "alpha" and
     * "beta"), so a rollout move in the database never changes it. Allowed on a tablet WITHOUT the full Home Assistant dashboard: a FULL-HA tablet shows its HA dashboard and no Smart
     * Home (HC 11-12: John retired "Use Home Assistant as a Smart Home connection"; prod had it on for 0 of 127, O). HA devices
     * in Smart Home = full HA off + Connect (HaLink). Asked by the Control Center card and the page deep link. Graduation
     * edits THIS line.
     */
    // HC 11-13 (John: "let's not hide Smart Home as an option within Dashie ... the options for each are independently
    // able to be turned on and off in full dashie mode"): a FULL-HA tablet gets Smart Home too, as its OWN button beside
    // the HA one (Show HA Dashboard, HomeAssistantPageSchema). [haConfigured] no longer gates; kept so callers are unchanged.
    @Suppress("UNUSED_PARAMETER")
    fun smartHome(accessLevel: String, haConfigured: Boolean): Boolean =
        FeatureVisibilityPreferences.grantsBetaAccess(accessLevel)

    /**
     * "Keep kids in Dashie", the kid lock: open to the BETA account cohort (`special_access` beta or alpha; John 2026-10-15:
     * "The Keep kids in Dashie feature should move to a beta account feature", cohort "Beta + alpha accounts"). Same
     * cohort rule as [smartHome], independent of `rollout_status`. Asked by [KidLockState.evaluate]'s callers
     * ([com.dashieapp.Dashie.halite.lock.KidLockController], KidLockReceiver), so the Parents tile, the Control Center row and
     * the kid chip all follow its verdict (`no-access`). Without access the lock is treated as OFF: a lock set before the
     * gate must not keep a kid in with no visible way to manage it. Closed on `""` (before the first sync). Graduation
     * edits THIS line.
     */
    // First release (John 11-19: "Don't allow locking dashie"): Dashie Kids answers no-access, the path above.
    fun kidLock(accessLevel: String): Boolean =
        com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate.kidLockAllowed() && FeatureVisibilityPreferences.grantsBetaAccess(accessLevel)

    /**
     * The sports WIDGET's FALLBACK for a household that has never chosen — John, 2026-11-21:
     * *"turn it off by default and show it on for beta users."* Same BETA cohort rule as
     * [smartHome] and [kidLock], independent of `feature_access.rollout_status`.
     *
     * 🔴 THIS IS NOT THE GATE, it is only what an UNSET setting falls back to. `sports.widgetEnabled`
     * is tri-state and an explicit choice always wins, so the only caller is the Settings row's
     * value-provider getter, which asks this when [SportsPreferences.widgetEnabledChoice] is null.
     * Reading it as the gate would ignore a household that turned the widget on or off.
     *
     * ⚠️ And it is a different question from [sports] above, which governs the FUNCTIONALITY — the
     * Control Center card, the Theme page's Event themes section, the Sports page deep link and the
     * header chooser. A household can have those with the widget off; that split is the whole point.
     * Graduating the widget to GA edits THIS line; graduating the functionality edits [sports].
     */
    fun sportsWidgetDefault(accessLevel: String): Boolean =
        FeatureVisibilityPreferences.grantsBetaAccess(accessLevel)

    /** The same decision read from this tablet's prefs: the form native doorways use. */
    fun smartHome(accessLevel: String, conn: ConnectionPreferences): Boolean =
        smartHome(accessLevel, HaConfigured.of(conn))
}
