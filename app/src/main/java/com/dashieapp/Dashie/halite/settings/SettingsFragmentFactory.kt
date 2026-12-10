package com.dashieapp.Dashie.halite.settings

import com.dashieapp.Dashie.halite.settings.pages.display.loadThemePreviewState
import com.dashieapp.Dashie.halite.settings.pages.display.showThemePreviewLeagueScreen
import com.dashieapp.Dashie.halite.settings.pages.display.stopThemePreview
import com.dashieapp.Dashie.halite.settings.pages.display.createLayoutModeFragment
import com.dashieapp.Dashie.halite.settings.pages.display.createDarkScheduleFragment
import com.dashieapp.Dashie.halite.settings.pages.display.HolidayThemesPage
import com.dashieapp.Dashie.halite.settings.pages.display.createHolidayThemesFragment
import com.dashieapp.Dashie.halite.settings.pages.display.createThemeTodayFragment
import com.dashieapp.Dashie.halite.settings.pages.display.watchTodayTheme
import com.dashieapp.Dashie.halite.settings.pages.DeviceModeState
import com.dashieapp.Dashie.halite.settings.pages.loadDeviceModeFromJs
import com.dashieapp.Dashie.halite.settings.pages.wireDeviceModeBridgeCallback
import com.dashieapp.Dashie.halite.settings.pages.createScreensaverFragment
import com.dashieapp.Dashie.halite.settings.pages.createWakeModeFragment
import com.dashieapp.Dashie.halite.settings.pages.createPermissionsFragment
import com.dashieapp.Dashie.halite.settings.pages.pollCameraStatus
import com.dashieapp.Dashie.halite.settings.pages.createBatteryChargingFragment
import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment

/**
 * Simple fragment factory methods extracted from SettingsActivity.
 *
 * Each function is an extension on SettingsActivity so that members like
 * `schemaContext`, `showFragment()`, `webViewRef`, etc. remain accessible
 * via `this` without any parameter plumbing.
 */

/**
 * `navigate_to` values that open a SUB-screen rather than a page. `SettingsActivity.navigateToPage` routes these;
 * a page tag stops one tap short on the page root. The header chooser's "Change default theme" (A s197) is the
 * first caller.
 */
object SettingsSubScreenLinks {
    const val DISPLAY_THEME = "display-theme"
    val DISPLAY: Set<String> = setOf(DISPLAY_THEME)

    /**
     * Sports → Kids' teams → Add a team, with one calendar already ticked: `sports-youth-new:<prefixedCalendarId>`.
     * The game card's "Add as kids' team" for a club feed (John, 2026-10-04: *"We already have a settings interface
     * for setting up a team. We just need a button to access it."*). Producer: `js/shared/sports/open-team-settings.js`.
     *
     * 🔴 THE FIRST `prefix:payload` LINK — every other id here is a bare token. SPLIT ON THE FIRST COLON ONLY: the
     * payload is a calendar id, and calendar ids are not ours to constrain. Contract row 181 pins the encoding.
     */
    const val SPORTS_YOUTH_NEW = "sports-youth-new"
    private const val SEP = ':'

    /** The calendar a youth-new link carries ("" for none), or null when [navigateTo] is not that link. */
    fun youthNewCalendarId(navigateTo: String): String? = when {
        navigateTo == SPORTS_YOUTH_NEW -> ""
        navigateTo.startsWith("$SPORTS_YOUTH_NEW$SEP") -> navigateTo.substringAfter(SEP)
        else -> null
    }

    /** The PAGE a link belongs to, for the page gates: a youth-new link is the Sports page's, alpha gate and all. */
    fun pageOf(navigateTo: String): String = if (youthNewCalendarId(navigateTo) != null) SettingsPageGate.PAGE_SPORTS else navigateTo

    /** What `DashieNative.canOpenSettingsSubScreen` answers: may JS hand this sub-screen id to `openSettingsPage`? */
    fun canOpen(id: String): Boolean = id in DISPLAY || id == SPORTS_YOUTH_NEW
}

// ── Camera ──────────────────────────────────────────────────────────

/**
 * Create the Camera Streaming schema fragment.
 * Polls RTSP status after enabling to show Connecting → Streaming transition.
 */
fun SettingsActivity.createCameraFragment(): SchemaSettingsFragment {
    return SchemaSettingsFragment.create(
        schemaProvider = com.dashieapp.Dashie.halite.settings.schemas.CameraPageSchema::create,
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        toggleCallback = { settingKey, _ ->
            if (settingKey == "camera.enabled") {
                // Poll for RTSP status changes after toggle
                pollCameraStatus()
            }
        }
    )
}

// ── MQTT ────────────────────────────────────────────────────────────

/**
 * Create the MQTT settings schema fragment.
 */
fun SettingsActivity.createMqttFragment(): SchemaSettingsFragment {
    return SchemaSettingsFragment.create(
        schemaProvider = com.dashieapp.Dashie.halite.settings.schemas.MqttPageSchema::create,
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry
    )
}

// ── Connections & Battery ─────────────────────────────────────────────

/**
 * The Connections & Battery hub (Smart Home P9): Bluetooth for HA is a sub-screen of its schema; MQTT and smart
 * charging open their existing pages.
 */
fun SettingsActivity.createConnectionsFragment(): SchemaSettingsFragment {
    return SchemaSettingsFragment.create(
        schemaProvider = { com.dashieapp.Dashie.halite.settings.schema.wiring.BluetoothHaSettingsWiring.connectionsSchema(this) },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            when (target) {
                "ext:mqtt" -> { showFragment(createMqttFragment(), "mqtt"); true }
                "ext:battery_charging" -> { showFragment(createBatteryChargingFragment(), "battery_charging"); true }
                else -> false
            }
        }
    )
}

// ── Performance ─────────────────────────────────────────────────────

/**
 * Create the Performance & Diagnostics schema fragment.
 */
fun SettingsActivity.createPerformanceFragment(): SchemaSettingsFragment {
    return SchemaSettingsFragment.create(
        schemaProvider = com.dashieapp.Dashie.halite.settings.schemas.PerformancePageSchema::create,
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            when (target) {
                "ext:battery_optimization" -> {
                    openBatteryOptimization()
                    true
                }
                else -> false
            }
        }
    )
}

// ── Display ─────────────────────────────────────────────────────────

/**
 * The Display schema as this device sees it. D.51 — Kiosk option requires HA configured; Canvas (Dev) only in
 * the dev build flavor. Read at fragment-create time so the schema reflects current state. Shared by the page
 * and its deep-linked sub-screens, so a sub-screen can never see a different schema from its page.
 */
private fun SettingsActivity.displaySchemaProvider(): () -> com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema {
    val isHaEnabled = com.dashieapp.Dashie.halite.HalitePreferences(this).connection.haEnabled
    val isDevFlavor = com.dashieapp.Dashie.BuildConfig.FLAVOR == "dev"
    val uiMode = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK
    val isTv = uiMode == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
    // `previewing` is read on EVERY build, not captured here: the provider lambda re-runs on refresh(), so the
    // "Stop preview" row appears and disappears as the preview starts and stops.
    return {
        com.dashieapp.Dashie.halite.settings.schemas.DisplayPageSchema.create(
            isHaEnabled, isDevFlavor, isTv,
            com.dashieapp.Dashie.halite.preferences.AlphaSurfaces.sports(com.dashieapp.Dashie.halite.preferences.FeatureVisibilityPreferences(this)),
            previewing = com.dashieapp.Dashie.halite.settings.pages.display.ThemePreviewState.team != null,
            // Theme's Now showing + Automatic (ThemeTodayPage; John 11-18). Read per build, like `previewing`.
            isLinked = schemaContext.valueProvider.getBoolean("account.isLinked"),
            storedThemeName = schemaContext.valueProvider.getString("display.themeDisplay")
        )
    }
}

/**
 * A Display sub-screen opened directly by `navigate_to` ([SettingsSubScreenLinks.DISPLAY]). Back closes Settings.
 *
 * 🔴 IT CARRIES THE SAME `navigationCallback` AS THE FULL PAGE, and until 2026-09-17 it carried NONE (Y, found while
 * proposing the theme preview). Any `ext:` row on a Display sub-screen — the Theme screen's preview rows, and the
 * Sports "Teams" row Thread I is holding back for this — did nothing at all when the screen was reached this way,
 * which is exactly how the header chooser's "Change default theme" reaches it. A row that silently does nothing on
 * the most likely route is the "authored but unreached" defect this estate keeps paying for; the two paths now
 * share one handler so a row added to the schema works from both, or from neither loudly.
 */
fun SettingsActivity.createDisplaySubScreenFragment(subScreenId: String): SchemaSettingsFragment =
    SchemaSettingsFragment.createSubScreen(
        displaySchemaProvider(), subScreenId, schemaContext.valueProvider, schemaContext.callbackRegistry,
        navigationCallback = displayNavigationCallback()
    ).also { refreshThemePreviewStateFromJs(); loadDeviceModeForDisplay(); watchTodayTheme() }

/**
 * 🔴 ASK JS WHAT IS PREVIEWED, on every way INTO a Display screen.
 *
 * `ThemePreviewState` is process memory; the preview itself lives in the dashboard's own storage. They agree until the
 * app process restarts (or something else clears the preview), and then Settings would show a stale tick and offer —
 * or withhold — "Stop preview" against a fact it no longer knows. The read-back existed from the first commit and
 * **nothing called it** (Y, found by tapping on the device 2026-09-20, three days after writing it): a function with
 * no caller is invisible to the compiler, the gates and the unit suites. Both entry points call it now.
 */
private fun SettingsActivity.refreshThemePreviewStateFromJs() {
    loadThemePreviewState {
        supportFragmentManager.fragments.forEach { (it as? SchemaSettingsFragment)?.refresh() }
    }
}

/**
 * Every `ext:` target a Display page or sub-screen can carry. ONE list, shared by the full page and the deep-link
 * sub-screen — a second copy is how the two routes start disagreeing about what a row does.
 */
private fun SettingsActivity.displayNavigationCallback(): (String) -> Boolean = { target ->
    when {
        target == "ext:sleep_page" -> { showFragment(createSleepFragment(), "sleep"); true }
        target == com.dashieapp.Dashie.halite.settings.schemas.DarkModeSchedulePageSchema.ROUTE -> { showFragment(createDarkScheduleFragment(), "dark_schedule"); true }
        target == HolidayThemesPage.ROUTE -> { showFragment(createHolidayThemesFragment(), "holiday_themes"); true }
        target == com.dashieapp.Dashie.halite.settings.pages.display.ThemeTodayPage.ROUTE -> {
            showFragment(createThemeTodayFragment(), "theme_today"); true
        }
        target == "ext:screensaver_page" -> { showFragment(createScreensaverFragment(), "screensaver"); true }
        target == "ext:wake_mode_page" -> { showFragment(createWakeModeFragment(), "wake_mode"); true }
        // The game-day theme preview (John, 2026-09-16). The screens are Thread I's pickers, parameterised.
        target == "ext:theme_preview_leagues" -> { showThemePreviewLeagueScreen(); true }
        target == "ext:theme_preview_stop" -> { stopThemePreview(); true }
        // Display → Layout, with kid mode as the 4th option (kid-tablet plan §7a).
        target == "ext:layout_mode" -> { showFragment(createLayoutModeFragment { refreshDisplayFragments() }, "layout_mode"); true }
        else -> false
    }
}

/** Re-render whatever Display screen is showing (after a layout or device-mode change lands). */
private fun SettingsActivity.refreshDisplayFragments() = runOnUiThread {
    supportFragmentManager.fragments.filterIsInstance<SchemaSettingsFragment>().filter { it.isAdded }.forEach { it.refresh() }
}

/**
 * Ask JS for the device mode on the way INTO Display, so the Layout row can offer (and label) the
 * kid-tablet option. Until JS answers the state is UNAVAILABLE and the option is simply absent.
 */
private fun SettingsActivity.loadDeviceModeForDisplay() {
    DeviceModeState.reset()
    wireDeviceModeBridgeCallback { refreshDisplayFragments() }
    loadDeviceModeFromJs()
}

fun SettingsActivity.createDisplayFragment(): SchemaSettingsFragment {
    refreshThemePreviewStateFromJs()
    loadDeviceModeForDisplay()
    watchTodayTheme()   // the Theme row's "Thanksgiving · today" redraws when today's theme changes (ThemeTodayPage)
    return SchemaSettingsFragment.create(
        schemaProvider = displaySchemaProvider(),
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = displayNavigationCallback()
    )
}

// ── Advanced ────────────────────────────────────────────────────────

/**
 * Create the Advanced schema fragment with Performance & Diagnostics navigation.
 */
fun SettingsActivity.createAdvancedFragment(): SchemaSettingsFragment {
    return SchemaSettingsFragment.create(
        schemaProvider = com.dashieapp.Dashie.halite.settings.schemas.AdvancedPageSchema::create,
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            when (target) {
                "ext:performance" -> {
                    showFragment(createPerformanceFragment(), "performance")
                    true
                }
                "ext:permissions_page" -> {
                    showFragment(createPermissionsFragment(), "permissions")
                    true
                }
                "ext:edit_device_name" -> {
                    showEditDeviceNameDialog()
                    true
                }
                "ext:mqtt" -> {
                    showFragment(createMqttFragment(), "mqtt")
                    true
                }
                "ext:calibrate_motion" -> {
                    openWakeCalibrationDialog("camera")
                    true
                }
                "ext:calibrate_face" -> {
                    openWakeCalibrationDialog("face")
                    true
                }
                else -> false
            }
        }
    )
}

// ── Locations ───────────────────────────────────────────────────────

fun SettingsActivity.createLocationsFragment(): SchemaSettingsFragment {
    return SchemaSettingsFragment.create(
        schemaProvider = com.dashieapp.Dashie.halite.settings.schemas.LocationsPageSchema::create,
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry
    )
}

// ── Chores & Rewards ────────────────────────────────────────────────

fun SettingsActivity.createChoresRewardsFragment(): SchemaSettingsFragment {
    return SchemaSettingsFragment.create(
        schemaProvider = com.dashieapp.Dashie.halite.settings.schemas.ChoresRewardsPageSchema::create,
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            if (target == "ext:chores_participants_picker") {
                showChoresParticipantsPicker()
                true
            } else false
        }
    )
}

fun SettingsActivity.showChoresParticipantsPicker() {
    val choresPrefs = com.dashieapp.Dashie.halite.preferences.ChoresRewardsPreferences(this)
    val currentParticipants = choresPrefs.getParticipants() // null = all

    // Load family members via JS bridge, then show picker
    val wv = settingsWebViewOrDrop(
        "SettingsFragmentFactory.showChoresParticipantsPicker",
        "the chores-participants list request"
    ) ?: return
    wv.post {
        wv.evaluateJavascript("""
            (async () => {
                try {
                    const svc = window.familyService;
                    if (!svc) throw new Error('Family service not initialized');
                    const members = await svc.listMembers({ forceRefresh: false });
                    window.DashieNative.onChoresParticipantsLoaded(JSON.stringify(members));
                } catch (e) {
                    console.error('[ChoresParticipants] Failed to load members:', e.message);
                }
            })()
        """.trimIndent(), null)
    }

    // Wire one-shot callback via JS bridge
    val delegate = settingsDataDelegateOrDrop(
        "SettingsFragmentFactory.showChoresParticipantsPicker",
        "the chores-participants reply callback"
    ) ?: return
    delegate.onChoresParticipantsLoaded = { members ->
        delegate.onChoresParticipantsLoaded = null
        runOnUiThread {
            showChoresParticipantsFragment(members, currentParticipants, choresPrefs)
        }
    }
}

fun SettingsActivity.showChoresParticipantsFragment(
    members: List<com.dashieapp.Dashie.halite.settings.data.FamilyMember>,
    currentParticipants: List<String>?,
    choresPrefs: com.dashieapp.Dashie.halite.preferences.ChoresRewardsPreferences
) {
    // null = all members. Convert to explicit set of all IDs for toggling.
    val participantIds = (currentParticipants ?: members.map { it.id }).toMutableSet()

    val fragment = SchemaSettingsFragment.create(
        schemaProvider = {
            com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema(
                id = "chores_participants",
                title = "Task Participants",
                sections = listOf(
                    com.dashieapp.Dashie.halite.settings.schema.SettingsSection(
                        footer = "Select which family members participate in tasks. Uncheck all to include everyone.",
                        items = members.map { member ->
                            val isSelected = participantIds.contains(member.id)
                            com.dashieapp.Dashie.halite.settings.schema.SchemaItem.Navigation(
                                id = "participant_${member.id}",
                                label = member.shortName,
                                colorDot = member.assignedColor,
                                checked = isSelected,
                                navigateTo = "ext:toggle_participant:${member.id}"
                            )
                        }
                    )
                )
            )
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            if (target.startsWith("ext:toggle_participant:")) {
                val memberId = target.removePrefix("ext:toggle_participant:")
                if (participantIds.contains(memberId)) {
                    participantIds.remove(memberId)
                } else {
                    participantIds.add(memberId)
                }
                // If all selected or none selected, save as "all" (null)
                if (participantIds.size == members.size || participantIds.isEmpty()) {
                    choresPrefs.setParticipants(null)
                    participantIds.clear()
                    participantIds.addAll(members.map { it.id })
                } else {
                    choresPrefs.setParticipants(participantIds.toList())
                }
                // Notify the webapp so settingsStore.chores.participants stays in sync
                // (mirrors the onChanged="notifyChoresRewardsConfigChanged" used by schema toggles)
                schemaContext.callbackRegistry.invoke("notifyChoresRewardsConfigChanged")
                supportFragmentManager.fragments.filterIsInstance<
                    SchemaSettingsFragment>().lastOrNull()?.refresh()
                true
            } else false
        }
    )
    showFragment(fragment, "chores_participants")
}

// ── Sleep ────────────────────────────────────────────────────────────

/**
 * Create the Sleep / Wake schema fragment.
 * No custom navigation needed — all items use standard schema pickers/toggles.
 */
fun SettingsActivity.createSleepFragment(): SchemaSettingsFragment {
    return SchemaSettingsFragment.create(
        schemaProvider = com.dashieapp.Dashie.halite.settings.schemas.SleepPageSchema::create,
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry
    )
}
