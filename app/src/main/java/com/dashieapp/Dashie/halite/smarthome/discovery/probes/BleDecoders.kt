package com.dashieapp.Dashie.halite.smarthome.discovery.probes

/**
 * Pure decoders for Bluetooth sensor adverts (no Android types, so they are unit-tested). Input is what a scan
 * record carries: the advertised name, manufacturer data by company id, and service data by 16-bit UUID.
 *
 * Only RECOGNISED sensors come back; everything else (phones, earbuds, watches) is null and only counted, so the
 * Sensors page lists things a family owns rather than every radio in the house (John, 2026-09-29).
 *
 * Formats follow the open-source parsers HA itself uses (Bluetooth-Devices: inkbird-ble, govee-ble, bthome-ble,
 * xiaomi-ble, switchbot). Readings are decoded only where the layout is simple and fixed; the rest are identified.
 */
object BleDecoders {

    data class Advert(
        val mac: String,
        val name: String?,
        val rssi: Int,
        val manufacturer: Map<Int, ByteArray> = emptyMap(),
        val service: Map<Int, ByteArray> = emptyMap(),
    )

    /** A sensor, else a presence beacon ([BleBeacons]: a fixed id from a phone app or a tag), else null. */
    fun decode(a: Advert): Finding? = inkbird(a) ?: govee(a) ?: identified(a) ?: BleBeacons.decode(a)

    /**
     * Inkbird IBS-TH / IBS-TH2 (advertised name "sps", or "tps" for the temperature-only probes).
     * The payload starts IN the company-id field: temp = int16 LE /100 °C, humidity = uint16 LE /100, battery = byte 7.
     */
    fun inkbird(a: Advert): Finding? {
        if (a.name != "sps" && a.name != "tps") return null
        val (id, rest) = a.manufacturer.entries.firstOrNull()?.toPair() ?: return null
        val data = byteArrayOf((id and 0xFF).toByte(), ((id shr 8) and 0xFF).toByte()) + rest
        if (data.size != 9) return null
        val temp = ((data[1].toInt() shl 8) or (data[0].toInt() and 0xFF)).toShort() / 100.0
        if (temp < -40 || temp > 125) return null
        val humidity = (((data[3].toInt() and 0xFF) shl 8) or (data[2].toInt() and 0xFF)) / 100.0
        return finding(a, "Inkbird", if (a.name == "tps") "IBS-TH2 / P01B" else "IBS-TH", buildMap {
            put("temperatureC", "%.2f".format(temp))
            if (a.name == "sps") put("humidity", "%.0f".format(humidity))
            put("battery", (data[7].toInt() and 0xFF).toString())
        })
    }

    /** Govee H5075 / H5072 / H5101 / H5102 / H5174 / H5177 family: company 0xEC88, 3-byte packed temp+humidity. */
    fun govee(a: Advert): Finding? {
        val d = a.manufacturer[GOVEE_ID] ?: return null
        if (d.size < 5) return null
        val packed = ((d[1].toInt() and 0xFF) shl 16) or ((d[2].toInt() and 0xFF) shl 8) or (d[3].toInt() and 0xFF)
        val negative = packed and 0x800000 != 0
        val v = packed and 0x7FFFFF
        val temp = (v / 1000) / 10.0 * if (negative) -1 else 1
        return finding(a, "Govee", a.name?.substringBefore('_')?.removePrefix("GV"), mapOf(
            "temperatureC" to "%.1f".format(temp), "humidity" to "%.0f".format((v % 1000) / 10.0),
            "battery" to (d[4].toInt() and 0x7F).toString()))
    }

    /** Sensors recognised by their advertised service, not decoded (yet). */
    private fun identified(a: Advert): Finding? {
        val brand = when {
            BTHOME in a.service -> "BTHome"
            XIAOMI in a.service -> "Xiaomi"
            ATC in a.service -> "Xiaomi (custom firmware)"
            SWITCHBOT in a.service || SWITCHBOT_ID in a.manufacturer -> "SwitchBot"
            else -> return null
        }
        return finding(a, brand, null, emptyMap())
    }

    private fun finding(a: Advert, brand: String, model: String?, readings: Map<String, String>) =
        Finding(a.mac, "ble", buildMap {
            put("brand", brand); model?.let { put("model", it) }
            // Inkbird advertises "sps"/"tps" — a protocol tag, not a name a family would recognise.
            a.name?.takeIf { it.isNotBlank() && it != "sps" && it != "tps" }?.let { put("name", it) }
            put("rssi", a.rssi.toString()); putAll(readings)
        })

    const val GOVEE_ID = 0xEC88
    const val SWITCHBOT_ID = 0x0969
    const val BTHOME = 0xFCD2
    const val XIAOMI = 0xFE95
    const val ATC = 0x181A
    const val SWITCHBOT = 0xFD3D
}
