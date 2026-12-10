package com.dashieapp.Dashie.halite.settings.fragments

import com.dashieapp.Dashie.halite.smarthome.household.DeviceLabels
import android.os.Bundle
import android.util.Log
import androidx.activity.result.contract.ActivityResultContracts
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.permissions.LocationDisclosure
import com.dashieapp.Dashie.halite.settings.items.SettingsItem
import com.dashieapp.Dashie.halite.settings.pages.createVideoFeedsFragment
import com.dashieapp.Dashie.halite.smarthome.CameraFeedLink
import com.dashieapp.Dashie.halite.smarthome.SmartHomeBle
import com.dashieapp.Dashie.halite.smarthome.SmartHomeScanSession
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.ha.TabletHa
import com.dashieapp.Dashie.halite.smarthome.household.HomeDeviceRecord
import com.dashieapp.Dashie.halite.videofeed.VideoFeedSwitch
import com.dashieapp.Dashie.halite.videofeed.CameraLoginStatus
import com.dashieapp.Dashie.halite.videofeed.StreamUrlSecrets
import com.dashieapp.Dashie.halite.smarthome.RtspLoginCheck

/**
 * Smart Home level 2 (Option B): one device type — or, with no kind, "Also on your network".
 *
 * Cameras: Added (a Video Feed points at it) / New on your network / Options → the existing Video Feeds page.
 * Sensors: what was heard + "Listen for Bluetooth sensors", which is the ONLY place the Bluetooth permission is asked
 * for (John, 2026-09-29). Lights and garage/locks: found only until brand sign-in lands (HC §17 step 2).
 */
class SmartHomeCategoryFragment : BaseSettingsFragment() {

    private val kind: DeviceKind? get() = arguments?.getString(ARG_KIND)?.let { DeviceKind.valueOf(it) }
    override val title: String get() = kind?.label ?: "Also on your network"

    private val prefs by lazy { SmartHomePreferences(requireContext()) }
    private val listener = SmartHomeScanSession.Listener { _, _ -> if (isAdded) refreshItems() }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        val ok = granted.values.all { it }
        Log.i(TAG, "SMARTHOME_BLE_PERMISSION granted=$ok")
        if (ok) SmartHomeScanSession.start(requireContext()) else prefs.bleEnabled = false
        refreshItems()
    }

    override fun onResume() {
        super.onResume()
        SmartHomeScanSession.addListener(listener)
        SmartHomeScanSession.pullHousehold(requireContext())
        refreshItems()
        if (kind == DeviceKind.CAMERA) recheckLogins()
        refreshHaStates()
    }

    /** In connection mode, re-read this tablet's HA so HA rows show their current state (T3). */
    private fun refreshHaStates() {
        val ctx = requireContext().applicationContext
        if (!TabletHa.connectionMode(ctx) || SmartHomeScanSession.current(ctx).none { it.ha != null }) return
        Thread({ TabletHa.inventory(ctx); recyclerView.post { if (isAdded) refreshItems() } }, "SmartHomeHaRead").start()
    }

    /** Ask each added camera whether its saved login still works, so a wrong one is marked here (John, 09-30). */
    private fun recheckLogins() {
        val ctx = requireContext().applicationContext
        val rules = VideoFeedPreferences(ctx).getVisibleRules()
        val cams = SmartHomeScanSession.current(ctx).filter { it.kind == DeviceKind.CAMERA && it.ha == null }
        Thread({
            cams.forEach { d ->
                val url = CameraFeedLink.ruleFor(d, rules)?.optString("streamSourceUrl") ?: return@forEach
                if (!StreamUrlSecrets.hasUserInfo(url)) return@forEach   // no login on this tablet: nothing to check
                val result = RtspLoginCheck.check(url)
                Log.i(TAG, "SMARTHOME_CAMERA_LOGIN_CHECK ip=${d.ip} result=$result by=cameras-page")
                if (result == RtspLoginCheck.Result.OK || result == RtspLoginCheck.Result.WRONG_LOGIN)
                    CameraLoginStatus.set(d.ip, result == RtspLoginCheck.Result.WRONG_LOGIN)
            }
            recyclerView.post { if (isAdded) refreshItems() }
        }, "CameraLoginRecheck").start()
    }

    override fun onPause() {
        SmartHomeScanSession.removeListener(listener)
        super.onPause()
    }

    override fun getItems(): List<SettingsItem> = buildList {
        val ctx = context ?: return@buildList
        names = DeviceLabels.userNames(ctx); tplinkKeys = DeviceLabels.tplinkSignedIn(ctx)
        val all = SmartHomeScanSession.current(ctx)
        val k = kind
        val (fromHa, devices) = (if (k == null) all.filter { !it.isPrimary } else all.filter { it.kind == k }).partition { it.ha != null }
        when (k) {
            DeviceKind.CAMERA -> cameras(devices, VideoFeedPreferences(ctx).getVisibleRules())
            DeviceKind.SENSOR -> sensors(devices)
            null -> list("others", "On your network", devices,
                "Things Dashie found but doesn't use yet: routers, TVs, computers, speakers, Home Assistant.")
            else -> list("found", "Found on your network", devices,
                "Adding and controlling these comes next. TP-Link dimmers will need your TP-Link sign-in.")
        }
        if (fromHa.isNotEmpty()) homeAssistant(fromHa)
        if (SmartHomeScanSession.scanning) add(SettingsItem.Info("scanning", "Scanning…"))
    }

    /** T2: the household's Home Assistant devices (chosen on the iPhone). In connection mode, each shows HA's state. */
    private fun MutableList<SettingsItem>.homeAssistant(devices: List<DiscoveredDevice>) {
        val ctx = requireContext()
        val live = TabletHa.connectionMode(ctx)
        val inv = TabletHa.cached()?.takeIf { live && it.ok }
        add(SettingsItem.SectionHeader("ha", "From Home Assistant"))
        devices.forEach { d ->
            val e = inv?.let { TabletHa.match(d, it) }
            val value = when {
                !live -> "Home Assistant"
                inv == null -> "…"
                e == null -> "Not in this Home Assistant"
                e.state == "unavailable" || e.state == "unknown" -> "Offline"
                else -> SmartHomeHaControls.stateOf(e).let { s -> s.word?.replaceFirstChar { it.uppercase() } ?: if (s.on) "On" else "Off" }
            }
            add(row(d, value))
        }
        if (!live) add(SettingsItem.Info("ha_note", "Chosen on your phone. To control them from this tablet, connect Home Assistant in Smart Home → Connections."))
    }

    private fun MutableList<SettingsItem>.cameras(devices: List<DiscoveredDevice>, feeds: List<org.json.JSONObject>) {
        val on = VideoFeedSwitch.isOn(requireContext())
        add(SettingsItem.Toggle(TOGGLE_CAMERAS, "Show cameras", on,
            sublabel = if (on) "The camera button is on the sidebar" else "Cameras are off on this tablet"))
        val (added, new) = devices.partition { CameraFeedLink.isAdded(it, feeds) }
        if (added.isNotEmpty()) {
            add(SettingsItem.SectionHeader("added", "Added"))
            added.forEach { d ->
                val live = on && CameraFeedLink.ruleFor(d, feeds)?.optBoolean("enabled", true) != false
                val badLogin = CameraLoginStatus.isRejected(d.ip)
                val noLogin = !StreamUrlSecrets.hasUserInfo(CameraFeedLink.ruleFor(d, feeds)?.optString("streamSourceUrl").orEmpty())
                add(row(d, value = if (noLogin) "Needs login" else if (badLogin) "Login wrong" else if (live) "On" else "Off",
                    dotColor = if (live && !badLogin && !noLogin) null else OFF_DOT))
            }
        }
        add(SettingsItem.SectionHeader("new", "New on your network"))
        if (new.isEmpty()) add(SettingsItem.Info("none_new", "No new cameras found."))
        new.forEach { add(row(it, value = "Add", dotColor = SmartHomeFragment.NEW_DOT)) }
        add(SettingsItem.Info("cams_note", "Added cameras show on every tablet on your account that doesn't use Home Assistant. Each tablet needs the camera's login once."))
        add(SettingsItem.SectionHeader("options", "Options"))
        add(SettingsItem.Navigation(VIDEO_FEEDS, "Video feed settings", value = "Display, size, alerts"))
    }

    private fun MutableList<SettingsItem>.sensors(devices: List<DiscoveredDevice>) {
        list("nearby", "Found nearby", devices,
            "Bluetooth sensors are heard by the tablet closest to them. A phone shows here only while an app on it broadcasts a beacon.")
        val status = SmartHomeBle.status(requireContext(), prefs)
        add(SettingsItem.SectionHeader("ble", "Bluetooth"))
        add(SettingsItem.Toggle(TOGGLE_BLE, "Listen for Bluetooth sensors", prefs.bleEnabled,
            sublabel = if (prefs.bleEnabled) status.label else "Asks for Nearby devices and Location the first time"))
        if (status == SmartHomeBle.Status.NEEDS_PERMISSION) add(SettingsItem.Action(GRANT, "Allow Bluetooth access"))
    }

    private fun MutableList<SettingsItem>.list(id: String, header: String, devices: List<DiscoveredDevice>, note: String) {
        add(SettingsItem.SectionHeader(id, header))
        if (devices.isEmpty()) add(SettingsItem.Info("${id}_none", if (SmartHomeScanSession.scanning) "Looking…" else "None found."))
        devices.forEach { add(row(it, value = DeviceLabels.status(it, tplinkKeys))) }
        add(SettingsItem.Info("${id}_note", note))
    }

    // Per page build (getItems): the person's names and whether this tablet holds TP-Link keys (DeviceLabels, HC 11-13).
    private var names: Map<String, String> = emptyMap()
    private var tplinkKeys = false

    private fun row(d: DiscoveredDevice, value: String, dotColor: String? = null) = SettingsItem.Navigation(
        id = "$DEVICE_PREFIX${HomeDeviceRecord.key(d)}",
        label = DeviceLabels.name(d, names),
        value = value,
        sublabel = listOfNotNull(d.brand.takeIf { it != DiscoveredDevice.UNKNOWN_BRAND }, d.model, d.details["Reading"], d.ip)
            .filter { it.isNotBlank() }.distinct().joinToString(" · "),
        colorDot = dotColor,
    )

    override fun handleToggleChange(item: SettingsItem.Toggle, newValue: Boolean) {
        if (item.id == TOGGLE_CAMERAS) { VideoFeedSwitch.set(requireContext(), newValue); refreshItems(); return }
        if (item.id != TOGGLE_BLE) return super.handleToggleChange(item, newValue)
        prefs.bleEnabled = newValue
        when {
            !newValue -> Unit
            !SmartHomeBle.hasPermission(requireContext()) -> askBlePermission()
            else -> SmartHomeScanSession.start(requireContext())
        }
        refreshItems()
    }

    /** The location disclosure first (Play prominent disclosure, KS 10-19, O approved), then Android's prompt. */
    private fun askBlePermission() {
        val perms = SmartHomeBle.requiredPermissions()
        LocationDisclosure.thenAsk(perms, LocationDisclosure.Purpose.SMART_HOME, LocationDisclosure.dialog(requireActivity()),
            ask = { permissionLauncher.launch(perms) })
    }

    override fun handleItemClick(item: SettingsItem) {
        when {
            item.id == GRANT -> askBlePermission()
            item.id == VIDEO_FEEDS -> (activity as? SettingsActivity)?.let { it.showFragment(it.createVideoFeedsFragment(), "video_feeds") }
            item.id.startsWith(DEVICE_PREFIX) ->
                navigateTo(SmartHomeDeviceDetailFragment.newInstance(item.id.removePrefix(DEVICE_PREFIX)), "smart_home_device")
            else -> super.handleItemClick(item)
        }
    }

    companion object {
        private const val TAG = "SmartHomeScan"
        private const val ARG_KIND = "kind"
        private const val DEVICE_PREFIX = "dev:"
        private const val TOGGLE_BLE = "ble"
        private const val TOGGLE_CAMERAS = "cameras_on"
        /** A camera that is set up but not showing (cameras off, or this camera ignored here). */
        const val OFF_DOT = "#FF3B30"
        private const val GRANT = "grant_ble"
        private const val VIDEO_FEEDS = "video_feeds"

        fun newInstance(kind: DeviceKind?) = SmartHomeCategoryFragment().apply {
            arguments = Bundle().apply { kind?.let { putString(ARG_KIND, it.name) } }
        }
    }
}
