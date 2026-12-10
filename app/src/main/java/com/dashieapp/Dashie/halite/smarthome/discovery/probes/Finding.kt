package com.dashieapp.Dashie.halite.smarthome.discovery.probes

/**
 * What a probe heard, before classification: where it came from and the raw facts it carried.
 * Probes only parse the network; [com.dashieapp.Dashie.halite.smarthome.discovery.DeviceClassifier] decides
 * what the thing IS. Keeping the two apart is what makes both testable without a network.
 */
data class Finding(
    val ip: String,
    /** "onvif", "tplink-legacy", "tplink-klap", "mdns", "ssdp". */
    val source: String,
    val fields: Map<String, String>,
)

/** A blocking network probe. Runs until [timeoutMs] elapses, calling [emit] for each reply it can parse. */
interface Probe {
    val name: String
    fun run(timeoutMs: Long, emit: (Finding) -> Unit)
}
