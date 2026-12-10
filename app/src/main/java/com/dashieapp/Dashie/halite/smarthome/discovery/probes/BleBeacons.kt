package com.dashieapp.Dashie.halite.smarthome.discovery.probes

import kotlin.math.pow

/**
 * Presence beacons: a FIXED id that a phone app or a tag broadcasts (John, 2026-10-01: phone presence as an easy
 * way to test the Bluetooth listener). A phone's own Bluetooth address changes every few minutes for privacy, so a
 * phone is only recognisable when an app on it broadcasts a beacon: HA's Companion app ("BLE Transmitter") and
 * beacon-simulator apps send iBeacon. The beacon's id, not the address, identifies it ([Finding.fields] `beaconId`).
 *
 * - iBeacon: Apple company id 0x004C, `02 15`, 16-byte UUID, major and minor (big-endian), then the power measured
 *   at one metre (signed byte).
 * - Eddystone-UID: service 0xFEAA, frame 0x00, the power at ZERO metres (signed), 10-byte namespace, 6-byte instance.
 *
 * Pure, like [BleDecoders]: unit-tested without Android types.
 */
object BleBeacons {

    const val APPLE_ID = 0x004C
    const val EDDYSTONE = 0xFEAA
    /** Free-space loss between 0 m and 1 m that Eddystone's calibration includes and iBeacon's does not. */
    private const val EDDYSTONE_0M_TO_1M = 41

    fun decode(a: BleDecoders.Advert): Finding? = ibeacon(a) ?: eddystone(a)

    fun ibeacon(a: BleDecoders.Advert): Finding? {
        val d = a.manufacturer[APPLE_ID] ?: return null
        if (d.size < 23 || d[0] != 0x02.toByte() || d[1] != 0x15.toByte()) return null
        val uuid = hex(d, 2, 16).let { "${it.substring(0, 8)}-${it.substring(8, 12)}-${it.substring(12, 16)}-${it.substring(16, 20)}-${it.substring(20)}" }
        val major = u16(d, 18)
        val minor = u16(d, 20)
        return beacon(a, "iBeacon", "$uuid:$major:$minor", txAt1m = d[22].toInt(), label = "major $major, minor $minor")
    }

    fun eddystone(a: BleDecoders.Advert): Finding? {
        val d = a.service[EDDYSTONE] ?: return null
        if (d.size < 18 || d[0] != 0x00.toByte()) return null
        val namespace = hex(d, 2, 10)
        val instance = hex(d, 12, 6)
        return beacon(a, "Eddystone", "$namespace:$instance", txAt1m = d[1].toInt() - EDDYSTONE_0M_TO_1M, label = "instance $instance")
    }

    /** A rough distance from the one-metre power, free-space (n = 2). Indoors, walls and bodies make it a hint only. */
    fun metres(txAt1m: Int, rssi: Int): Double = 10.0.pow((txAt1m - rssi) / 20.0)

    private fun beacon(a: BleDecoders.Advert, model: String, id: String, txAt1m: Int, label: String) =
        Finding(a.mac, "ble", buildMap {
            put("brand", "Bluetooth beacon"); put("model", model)
            put("beaconId", id.lowercase()); put("beaconLabel", label)
            a.name?.takeIf { it.isNotBlank() }?.let { put("name", it) }
            put("rssi", a.rssi.toString())
            put("distanceM", "%.1f".format(metres(txAt1m, a.rssi)))
        })

    private fun u16(d: ByteArray, i: Int) = ((d[i].toInt() and 0xFF) shl 8) or (d[i + 1].toInt() and 0xFF)

    private fun hex(d: ByteArray, from: Int, n: Int) = (from until from + n).joinToString("") { "%02x".format(d[it]) }
}
