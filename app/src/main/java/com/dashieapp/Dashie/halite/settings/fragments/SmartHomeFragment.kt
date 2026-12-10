package com.dashieapp.Dashie.halite.settings.fragments

import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences
import com.dashieapp.Dashie.halite.settings.items.SettingsItem
import com.dashieapp.Dashie.halite.smarthome.CameraFeedLink
import com.dashieapp.Dashie.halite.smarthome.SmartHomeScanSession
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice

/**
 * Settings → Smart Home, level 1 (ALPHA, and only on a tablet with no Home Assistant — HC §17). Option B
 * (John, 2026-09-29): the Enable switch, one row per device type with what's added and what's new, Connections,
 * and everything else under "Also on your network". Each row opens a [SmartHomeCategoryFragment].
 *
 * Scans when opened if the last scan is over 5 minutes old; "Scan now" forces one. Nothing is logged in to or
 * controlled from here — adding a camera goes through the existing Video Feed editor ([CameraFeedLink]).
 */
class SmartHomeFragment : BaseSettingsFragment() {

    override val title: String = "Smart Home"

    private val prefs by lazy { SmartHomePreferences(requireContext()) }
    private val listener = SmartHomeScanSession.Listener { _, _ -> if (isAdded) refreshItems() }
    /** Registered here, before the fragment starts: it owns an activity-result launcher (the HA sign-in). */
    private val connections = SmartHomeConnections { context }

    override fun onResume() {
        super.onResume()
        SmartHomeScanSession.addListener(listener)
        SmartHomeScanSession.startIfStale(requireContext())
        SmartHomeScanSession.pullHousehold(requireContext())
        refreshItems()
    }

    override fun onPause() {
        SmartHomeScanSession.removeListener(listener)
        super.onPause()
    }

    override fun getItems(): List<SettingsItem> = buildList {
        val ctx = context ?: return@buildList
        val devices = SmartHomeScanSession.current(ctx)
        val feeds = VideoFeedPreferences(ctx).getVisibleRules()
        add(SettingsItem.Toggle(TOGGLE_ENABLED, "Enable Smart Home", prefs.enabled,
            sublabel = "Show your devices on the Smart Home card in Control Center"))
        add(SettingsItem.Info("status", statusLine(devices)))

        add(SettingsItem.SectionHeader("devices", "Devices"))
        for (kind in DeviceKind.CATEGORIES) {
            val found = devices.filter { it.kind == kind }
            val new = if (kind == DeviceKind.CAMERA) found.count { it.ha == null && !CameraFeedLink.isAdded(it, feeds) } else 0
            add(SettingsItem.Navigation(
                id = "$CATEGORY_PREFIX${kind.name}",
                label = kind.label,
                value = categorySummary(kind, found, feeds),
                colorDot = if (new > 0) NEW_DOT else null,
            ))
        }

        addAll(SmartHomeConnections.rows(ctx))   // HC 11-11: TP-Link + Home Assistant (replaces the Accounts placeholder)

        add(SettingsItem.SectionHeader("network", "Network"))
        add(SettingsItem.Navigation(OTHERS, "Also on your network", value = devices.count { !it.isPrimary }.toString(),
            sublabel = "Routers, TVs, computers, Home Assistant"))
        add(SettingsItem.Action("scan", if (SmartHomeScanSession.scanning) "Scanning…" else "Scan now",
            isEnabled = !SmartHomeScanSession.scanning))
        add(SettingsItem.Info("alpha", "Alpha preview."))
    }

    private fun statusLine(devices: List<DiscoveredDevice>): String {
        val n = devices.count { it.isPrimary }
        return when {
            SmartHomeScanSession.scanning -> "Scanning your network… $n found so far"
            prefs.lastScanAt == 0L -> "Not scanned yet"
            n == 0 -> "Nothing found. Make sure this tablet is on your home Wi-Fi, then scan again."
            else -> "$n smart home device${if (n == 1) "" else "s"} found · scanned ${ago(prefs.lastScanAt)}"
        }
    }

    private fun categorySummary(kind: DeviceKind, all: List<DiscoveredDevice>, feeds: List<org.json.JSONObject>): String {
        if (all.isEmpty()) return "None found"
        val (fromHa, found) = all.partition { it.ha != null }   // T2: Home Assistant devices are counted on their own
        val ha = fromHa.size.takeIf { it > 0 }?.let { "$it from Home Assistant" }
        if (kind != DeviceKind.CAMERA) return listOfNotNull(found.size.takeIf { it > 0 }?.let { "$it found" }, ha).joinToString(" · ")
        val added = found.count { CameraFeedLink.isAdded(it, feeds) }
        val new = found.size - added
        return listOfNotNull(added.takeIf { it > 0 }?.let { "$it added" }, new.takeIf { it > 0 }?.let { "$it new" }, ha).joinToString(" · ")
    }

    override fun handleToggleChange(item: SettingsItem.Toggle, newValue: Boolean) {
        if (item.id == TOGGLE_ENABLED) {
            prefs.enabled = newValue; refreshItems()
            if (newValue) com.dashieapp.Dashie.halite.smarthome.keys.DeviceKeyRegistrar.ensureRegisteredAsync(requireContext())
            com.dashieapp.Dashie.halite.smarthome.share.LoginShareListener.syncAsync(requireContext(), "settings_toggle")   // P3: holder follows the switch
            // The widget's own button (mode own_button) follows the switch too: JS re-checks the mode and rebuilds the layout.
            requireContext().sendBroadcast(android.content.Intent(com.dashieapp.Dashie.MainBroadcastManager.ACTION_SMART_HOME_MODE_CHANGED)
                .apply { setPackage(requireContext().packageName) })
        }
        else super.handleToggleChange(item, newValue)
    }

    override fun handleItemClick(item: SettingsItem) {
        when {
            connections.handleClick(item.id) -> Unit
            item.id == SmartHomeConnections.ROW_HA -> navigateTo(SmartHomeHaFragment(), "smart_home_ha")   // HC 11-12: its own page
            item.id == "scan" -> SmartHomeScanSession.start(requireContext())
            item.id == OTHERS -> navigateTo(SmartHomeCategoryFragment.newInstance(null), "smart_home_others")
            item.id.startsWith(CATEGORY_PREFIX) -> {
                val kind = DeviceKind.valueOf(item.id.removePrefix(CATEGORY_PREFIX))
                navigateTo(SmartHomeCategoryFragment.newInstance(kind), "smart_home_${kind.name.lowercase()}")
            }
            else -> super.handleItemClick(item)
        }
    }

    companion object {
        private const val TOGGLE_ENABLED = "enabled"
        private const val OTHERS = "others"
        private const val CATEGORY_PREFIX = "cat:"
        /** The "new" marker — the platform blue the mock-up uses; the row's colorDot slot, no new widget. */
        const val NEW_DOT = "#007AFF"

        fun ago(at: Long): String {
            val min = (System.currentTimeMillis() - at) / 60_000
            return when { min < 1 -> "just now"; min < 60 -> "$min min ago"; min < 1440 -> "${min / 60} h ago"; else -> "${min / 1440} d ago" }
        }
    }
}
