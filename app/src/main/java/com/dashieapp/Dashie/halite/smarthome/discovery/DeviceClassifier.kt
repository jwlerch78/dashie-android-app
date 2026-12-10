package com.dashieapp.Dashie.halite.smarthome.discovery

import com.dashieapp.Dashie.halite.smarthome.discovery.probes.Finding

/**
 * Raw probe finding → a device a family would recognise: brand, kind, HA domain, and the plain-language access
 * label. Pure (no Android, no network) so it is unit-tested. Unknowns stay unknown ("Other devices") rather
 * than being guessed into a category.
 */
object DeviceClassifier {

    fun classify(f: Finding): DiscoveredDevice = when (f.source) {
        "onvif" -> onvif(f)
        "tplink-legacy", "tplink-klap" -> tplink(f)
        "mdns" -> mdns(f)
        "ssdp" -> ssdp(f)
        "ble" -> ble(f)
        else -> base(f, DeviceKind.OTHER, DiscoveredDevice.UNKNOWN_BRAND, null, null, LocalAccess.UNKNOWN)
    }

    private fun onvif(f: Finding): DiscoveredDevice {
        val model = f.fields["hardware"] ?: f.fields["name"]
        val brand = cameraBrand(model)
        return base(f, DeviceKind.CAMERA, brand, model, "camera", LocalAccess.LOCAL,
            name = listOfNotNull(brand.takeIf { it != DiscoveredDevice.UNKNOWN_BRAND }, model).joinToString(" ").ifBlank { "Camera" },
            protocols = setOf("onvif", "rtsp"),
            details = mapOfNotNull("ONVIF address" to f.fields["xaddrs"],
                "Stream" to "Needs the camera's own login (e.g. Tapo \"Camera Account\")"))
    }

    /** Model-prefix → brand for the common ONVIF families. Unmatched stays Unknown. */
    fun cameraBrand(model: String?): String {
        val m = model?.uppercase() ?: return DiscoveredDevice.UNKNOWN_BRAND
        return when {
            Regex("^C\\d{3}").containsMatchIn(m) || m.startsWith("TAPO") -> "TP-Link Tapo"
            m.startsWith("RLC") || m.startsWith("REOLINK") || m.startsWith("E1") -> "Reolink"
            m.startsWith("DS-") -> "Hikvision"
            m.startsWith("IPC") || m.startsWith("DH-") -> "Dahua"
            m.startsWith("IP") && m.contains("M-") || m.startsWith("AD") -> "Amcrest"
            else -> DiscoveredDevice.UNKNOWN_BRAND
        }
    }

    private fun tplink(f: Finding): DiscoveredDevice {
        val model = f.fields["model"]
        val isLight = model?.let { Regex("^(HS220|KS220|KS230|ES20|KL|L5|L6|L9)").containsMatchIn(it) } == true ||
            f.fields["type"]?.contains("BULB") == true
        val klap = f.source == "tplink-klap"
        return base(f, DeviceKind.LIGHT_SWITCH, if (f.fields["type"]?.contains("TAPO") == true) "TP-Link Tapo" else "TP-Link Kasa",
            model, if (isLight) "light" else "switch",
            // KLAP firmware needs the family's TP-Link cloud login to CONTROL (HC §8); legacy does not.
            if (klap) LocalAccess.NEEDS_ACCOUNT else LocalAccess.LOCAL,
            name = f.fields["name"] ?: listOfNotNull("TP-Link", model).joinToString(" "),
            protocols = setOf(f.source),
            details = mapOfNotNull("Encryption" to f.fields["encrypt"], "Type" to f.fields["type"]))
    }

    private fun mdns(f: Finding): DiscoveredDevice {
        val type = f.fields["type"].orEmpty()
        val txt = { k: String -> f.fields["txt.$k"]?.takeIf { it.isNotBlank() } }
        val instance = f.fields["instance"].orEmpty()
        val proto = setOf("mdns:$type")
        return when (type) {
            "_matter._tcp" -> base(f, DeviceKind.OTHER, "Matter", null, null, LocalAccess.ALREADY_SET_UP,
                name = "Matter device", protocols = proto, details = mapOfNotNull("Note" to "Already set up in another app (Google, Apple, Alexa…)"))
            "_matterc._udp" -> base(f, DeviceKind.OTHER, "Matter", null, null, LocalAccess.LOCAL,
                name = txt("DN") ?: "Matter device ready to set up", protocols = proto)
            "_meshcop._udp" -> base(f, DeviceKind.HUB, txt("vn") ?: "Thread", txt("mn"), null, LocalAccess.LOCAL,
                name = "Thread border router" + (txt("vn")?.let { " ($it)" } ?: ""), protocols = proto,
                details = mapOfNotNull("Thread network" to txt("nn")))
            "_hap._tcp" -> homekit(f, txt, instance, proto)
            "_hue._tcp" -> base(f, DeviceKind.HUB, "Philips Hue", txt("modelid"), "light", LocalAccess.LOCAL, name = instance.ifBlank { "Hue Bridge" }, protocols = proto)
            "_shelly._tcp" -> base(f, DeviceKind.LIGHT_SWITCH, "Shelly", txt("app") ?: txt("model"), "switch", LocalAccess.LOCAL, name = instance, protocols = proto)
            "_esphomelib._tcp" -> base(f, DeviceKind.OTHER, "ESPHome", txt("board"), null, LocalAccess.LOCAL, name = txt("friendly_name") ?: instance, protocols = proto)
            "_lutron._tcp" -> base(f, DeviceKind.HUB, "Lutron", null, "light", LocalAccess.LOCAL, name = instance.ifBlank { "Lutron bridge" }, protocols = proto)
            "_googlecast._tcp" -> base(f, DeviceKind.MEDIA, "Google Cast", txt("md"), "media_player", LocalAccess.LOCAL, name = txt("fn") ?: instance, protocols = proto)
            "_airplay._tcp" -> base(f, DeviceKind.MEDIA, airplayBrand(txt("model")), txt("model"), "media_player", LocalAccess.LOCAL, name = instance, protocols = proto)
            "_xboxda._tcp" -> base(f, DeviceKind.MEDIA, "Microsoft Xbox", null, "media_player", LocalAccess.LOCAL, name = instance.ifBlank { "Xbox" }, protocols = proto)
            "_sonos._tcp" -> base(f, DeviceKind.MEDIA, "Sonos", null, "media_player", LocalAccess.LOCAL, name = instance, protocols = proto)
            "_home-assistant._tcp" -> base(f, DeviceKind.HUB, "Home Assistant", txt("version"), null, LocalAccess.LOCAL,
                name = "Home Assistant", protocols = proto, details = mapOfNotNull("Note" to "You already run Home Assistant on this network"))
            "_wled._tcp" -> base(f, DeviceKind.LIGHT_SWITCH, "WLED", null, "light", LocalAccess.LOCAL, name = instance, protocols = proto)
            else -> base(f, DeviceKind.OTHER, DiscoveredDevice.UNKNOWN_BRAND, null, null, LocalAccess.UNKNOWN, name = instance, protocols = proto)
        }
    }

    /** AirPlay is not Apple-only (09-29: a Fire TV, model AFTTI43, advertised it and was labelled Apple). */
    fun airplayBrand(model: String?): String {
        val m = model.orEmpty()
        return when {
            listOf("AppleTV", "Mac", "iPhone", "iPad", "AudioAccessory", "AirPort").any { m.startsWith(it) } -> "Apple"
            m.startsWith("AFT") -> "Amazon Fire TV"
            else -> "AirPlay"
        }
    }

    /** Brand from a HomeKit accessory's model; HomeKit itself is only the protocol. */
    fun homekitBrand(model: String?): String {
        val m = model?.uppercase().orEmpty()
        return when {
            Regex("^M(SG|SS|SL|RS|TS)\\d").containsMatchIn(m) -> "Meross"
            m.startsWith("HS") || m.startsWith("KS") || m.startsWith("KP") || m.startsWith("EP") -> "TP-Link Kasa"
            else -> "HomeKit"
        }
    }

    /** HomeKit category ids (HAP spec): 5 lightbulb, 7 outlet, 8 switch, 17 camera, 18 video doorbell, 2 bridge, 4 garage door opener. */
    private fun homekit(f: Finding, txt: (String) -> String?, instance: String, proto: Set<String>): DiscoveredDevice {
        val ci = txt("ci")
        val kind = when (ci) {
            "5", "7", "8" -> DeviceKind.LIGHT_SWITCH; "17", "18" -> DeviceKind.CAMERA; "2" -> DeviceKind.HUB
            "4", "6" -> DeviceKind.GARAGE_LOCK; "10" -> DeviceKind.SENSOR; else -> DeviceKind.OTHER
        }
        val (domain, typeLabel) = when (ci) {
            "5" -> "light" to null; "7", "8" -> "switch" to null; "17", "18" -> "camera" to null
            "4" -> "cover" to "Garage door opener"; "6" -> "lock" to "Door lock"; "9" -> "climate" to "Thermostat"
            "10" -> "sensor" to "Sensor"; else -> null to null
        }
        // sf=0 means already paired to a HomeKit controller.
        val access = if (txt("sf") == "0") LocalAccess.ALREADY_SET_UP else LocalAccess.UNKNOWN
        return base(f, kind, homekitBrand(txt("md")), txt("md"), domain, access, name = instance.ifBlank { txt("md") ?: "HomeKit accessory" },
            protocols = proto, details = mapOfNotNull("Type" to typeLabel))
    }

    private fun ssdp(f: Finding): DiscoveredDevice {
        val server = f.fields["server"].orEmpty()
        val friendly = f.fields["friendlyName"]
        val tag = listOf(server, f.fields["st"], f.fields["usn"], f.fields["manufacturer"], f.fields["modelName"]).joinToString(" ").lowercase()
        val (kind, brand, domain) = when {
            "sonos" in tag -> Triple(DeviceKind.MEDIA, "Sonos", "media_player")
            "roku" in tag -> Triple(DeviceKind.MEDIA, "Roku", "media_player")
            "samsung" in tag -> Triple(DeviceKind.MEDIA, "Samsung TV", "media_player")
            "ipbridge" in tag -> Triple(DeviceKind.HUB, "Philips Hue", "light")
            "belkin" in tag || "wemo" in tag -> Triple(DeviceKind.LIGHT_SWITCH, "WeMo", "switch")
            "xbox" in tag -> Triple(DeviceKind.MEDIA, "Microsoft Xbox", "media_player")
            "internetgatewaydevice" in tag || "miniupnpd" in tag -> Triple(DeviceKind.OTHER, "Router", null)
            else -> Triple(DeviceKind.OTHER, f.fields["manufacturer"] ?: DiscoveredDevice.UNKNOWN_BRAND, null)
        }
        // The server banner ("Linux/4.9.118++, UPnP/1.0, Portable SDK…") is never a name: the device's own friendlyName
        // is, else the brand, else a placeholder any other probe's real name replaces in merge.
        return base(f, kind, brand, f.fields["modelName"], domain, if (brand == DiscoveredDevice.UNKNOWN_BRAND) LocalAccess.UNKNOWN else LocalAccess.LOCAL,
            name = friendly ?: brand.takeIf { it != DiscoveredDevice.UNKNOWN_BRAND } ?: DiscoveredDevice.NETWORK_DEVICE, protocols = setOf("ssdp"),
            details = mapOfNotNull("Server" to server.takeIf { it.isNotBlank() }))
    }

    /** A Bluetooth sensor [com.dashieapp.Dashie.halite.smarthome.discovery.probes.BleDecoders] recognised; [Finding.ip] holds its MAC. */
    private fun ble(f: Finding): DiscoveredDevice {
        if (f.fields["beaconId"] != null) return beacon(f)
        val brand = f.fields["brand"] ?: DiscoveredDevice.UNKNOWN_BRAND
        val reading = listOfNotNull(
            f.fields["temperatureC"]?.toDoubleOrNull()?.let { "%.1f°F".format(it * 9 / 5 + 32) },
            f.fields["humidity"]?.let { "$it% humidity" },
        ).joinToString(" · ")
        return base(f, DeviceKind.SENSOR, brand, f.fields["model"], "sensor", LocalAccess.LOCAL,
            name = f.fields["name"]?.takeIf { it.isNotBlank() } ?: "$brand sensor", protocols = setOf("ble"),
            details = mapOfNotNull("Reading" to reading.ifBlank { null }, "Battery" to f.fields["battery"]?.let { "$it%" },
                "Signal" to f.fields["rssi"]?.let { "$it dBm" }, "Bluetooth address" to f.ip))
    }

    /** A presence beacon ([com.dashieapp.Dashie.halite.smarthome.discovery.probes.BleBeacons]): how close, not a reading. */
    private fun beacon(f: Finding): DiscoveredDevice {
        val near = listOfNotNull(f.fields["distanceM"]?.let { "about $it m away" }, f.fields["rssi"]?.let { "$it dBm" }).joinToString(" · ")
        return base(f, DeviceKind.SENSOR, "Bluetooth beacon", f.fields["model"], "device_tracker", LocalAccess.LOCAL,
            name = f.fields["name"]?.takeIf { it.isNotBlank() } ?: "Beacon (${f.fields["beaconLabel"]})", protocols = setOf("ble"),
            details = mapOfNotNull("Reading" to near.ifBlank { null }, "Beacon ID" to f.fields["beaconId"],
                "Bluetooth address" to f.ip))
    }

    private fun base(
        f: Finding, kind: DeviceKind, brand: String, model: String?, domain: String?, access: LocalAccess,
        name: String = f.ip, protocols: Set<String> = setOf(f.source), details: Map<String, String> = emptyMap(),
    ) = DiscoveredDevice(f.ip, name.ifBlank { f.ip }, brand, model, kind, domain, protocols, access, details, stableIdOf(f))

    /** The protocol's own id for the device, normalised; null when the protocol has none (then the IP keys it). */
    fun stableIdOf(f: Finding): String? = when (f.source) {
        "onvif" -> f.fields["uid"]?.removePrefix("urn:uuid:")
        "tplink-legacy", "tplink-klap" -> f.fields["uid"]?.replace(Regex("[^0-9A-Fa-f]"), "")?.takeIf { it.length >= 12 }
        "ssdp" -> f.fields["usn"]?.substringBefore("::")?.removePrefix("uuid:")
        "mdns" -> f.fields["txt.id"]
        "ble" -> f.fields["beaconId"] ?: f.ip   // a beacon is its broadcast id: a phone's address changes
        else -> null
    }?.trim()?.lowercase()?.takeIf { it.isNotBlank() }

    private fun mapOfNotNull(vararg pairs: Pair<String, String?>): Map<String, String> =
        pairs.mapNotNull { (k, v) -> v?.let { k to it } }.toMap()
}
