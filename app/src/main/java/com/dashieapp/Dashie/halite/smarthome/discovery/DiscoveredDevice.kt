package com.dashieapp.Dashie.halite.smarthome.discovery

/**
 * One device found on the home network by the Smart Home scan (HC §17, v1 = discover and show only).
 *
 * Deliberately in Home Assistant's vocabulary ([haDomain]: camera / switch / light / media_player / …) so a
 * family that later graduates to HA gets a mapping, not a re-entry (HC-INPUT §1, HC-ASSESSMENT Q2).
 *
 * Carries NO credentials, ever: this shape is destined for a household list in the cloud (HC §17 step 2).
 */
data class DiscoveredDevice(
    val ip: String,
    val name: String,
    val brand: String,
    val model: String?,
    val kind: DeviceKind,
    val haDomain: String?,
    /** How it was found / what it speaks: "onvif", "tplink-legacy", "tplink-klap", "mdns:_hue._tcp", "ssdp" … */
    val protocols: Set<String>,
    val access: LocalAccess,
    val details: Map<String, String> = emptyMap(),
    /**
     * The device's own identifier, when its protocol gives one (ONVIF endpoint uuid, TP-Link MAC, SSDP uuid, HomeKit
     * id, Bluetooth address). It keys the household list, because an IP moves with DHCP (build plan P1, O 09-30).
     */
    val stableId: String? = null,
    /** Set only for a device the household chose from Home Assistant (an `ha:` row, T2). Its [ip] is "". */
    val ha: HaRef? = null,
) {
    /** Two probes that found the same IP describe one device: keep the more specific facts from each. */
    fun merge(other: DiscoveredDevice): DiscoveredDevice = copy(
        name = if (name == ip || name.isBlank() || name in GENERIC_NAMES) other.name.takeIf { it.isNotBlank() } ?: name else name,
        brand = if (brand == UNKNOWN_BRAND || (brand in GENERIC_BRANDS && other.brand != UNKNOWN_BRAND)) other.brand else brand,
        model = model ?: other.model,
        kind = if (kind == DeviceKind.OTHER) other.kind else kind,
        haDomain = haDomain ?: other.haDomain,
        protocols = protocols + other.protocols,
        access = if (access == LocalAccess.UNKNOWN) other.access else access,
        details = other.details + details,
        stableId = stableId ?: other.stableId,
        ha = ha ?: other.ha,
    )

    /**
     * Shown under a device-type page (John, 2026-09-29, Option B): cameras, lights & switches, sensors, garage & locks.
     * Everything else — routers, hubs, computers, TVs, speakers, Home Assistant itself, anything unidentified — goes
     * under "Also on your network".
     */
    val isPrimary: Boolean get() = kind.isCategory

    companion object {
        const val UNKNOWN_BRAND = "Unknown"
        const val NETWORK_DEVICE = "Network device"
        /** Placeholder names a probe uses when it has nothing better; any real name from another probe wins. */
        val GENERIC_NAMES = setOf("Matter device", "Matter device ready to set up", "Camera", "HomeKit accessory", NETWORK_DEVICE, "Router")
        /** Protocol names standing in for a brand; a real manufacturer from another probe wins. */
        val GENERIC_BRANDS = setOf("Matter", "HomeKit", "Thread", "AirPlay", "Router")
    }
}

/**
 * Where a Home Assistant device lives in HA. `entityId` is what HA is told to switch; the row's [DiscoveredDevice.stableId]
 * is the entity REGISTRY id, random per HA install, which is how a tablet proves a row came from ITS Home Assistant.
 */
data class HaRef(val entityId: String, val areaId: String? = null, val deviceId: String? = null)

/** How the pages group results. Order here is display order; [isCategory] kinds each get a page (Option B). */
enum class DeviceKind(val label: String, val isCategory: Boolean) {
    CAMERA("Cameras", true),
    LIGHT_SWITCH("Lights & switches", true),
    SENSOR("Sensors", true),
    GARAGE_LOCK("Garage & locks", true),
    HUB("Hubs & bridges", false),
    MEDIA("Media & speakers", false),
    OTHER("Other devices", false);

    companion object {
        val CATEGORIES: List<DeviceKind> = values().filter { it.isCategory }
    }
}

/** The plan's visible status label (HC-INPUT §2), in plain words rather than protocol names. */
enum class LocalAccess(val label: String) {
    LOCAL("Works locally"),
    NEEDS_ACCOUNT("Needs your account"),
    VIA_HUB("Through its hub"),
    ALREADY_SET_UP("Set up in another app"),
    UNKNOWN("Not identified yet"),
    HOME_ASSISTANT("Through Home Assistant"),
}
