package com.dashieapp.Dashie.halite.net

/**
 * Picks the address to SHOW a user for a server on this device ("rtsp://<this>:8554/").
 *
 * Why it exists (Adam Tripp, contact form 2026-11-13, confirmed 11-22): on an Android Chromebase the
 * camera server displayed rtsp://100.115.x.x — ChromeOS's internal ARC address — because the old code
 * took the first up, non-loopback IPv4, and ARC's interface enumerates before the LAN one. The server
 * itself listened fine on the LAN address; only the address we printed was wrong.
 *
 * Preference: RFC1918 private (10/8, 172.16/12, 192.168/16) → any other non-loopback, non-link-local
 * IPv4 → 100.64.0.0/10 (carrier NAT / ARC) ONLY as a last resort. That last clause is load-bearing: a
 * device genuinely behind carrier NAT may have nothing else, and must still get an address, not null.
 *
 * ⚠️ NOT ChromeOS-proven: unit-tested only. The leg that proves it needs a Chromebase.
 *
 * 🔴 SEAM — other places pick "this device's address" their own way, and were deliberately NOT routed
 * here (O, 2026-12-02). Rule for the next person: ROUTE a new display site through this, or RECORD here
 * why not.
 *  - controlcenter/ControlCenterStateProvider.kt:1082 — display. Candidate; untouched, not reported broken.
 *  - api/handlers/DeviceInfoHandler.kt:463 — report. Candidate; untouched, not reported broken.
 *  - halite/HaDiscovery.kt:367 — PROTOCOL path. Not routed: the right address may be the interface
 *    discovery actually runs on, not the nicest-looking one; a wrong pick breaks it silently.
 *  - api/DashieSsdpService.kt:350 — PROTOCOL path (SSDP LOCATION). Not routed, same reason: it must
 *    match the interface the service is bound to.
 *  - api/ApiAccessObserver.kt:177 — already filters isSiteLocalAddress (so it skips ARC/CGNAT, but can
 *    return nothing on a CGNAT-only device).
 */
object LanAddressPicker {

    /** [candidates] = (interfaceName, IPv4 dotted quad) for every up interface. Returns null if none usable. */
    fun pick(candidates: List<Pair<String, String>>): String? {
        val v4 = candidates.mapNotNull { (_, a) -> parse(a)?.let { a to it } }
            .filter { (_, o) -> o[0] != 127 && !(o[0] == 169 && o[1] == 254) && o[0] != 0 }
        return v4.firstOrNull { isPrivate(it.second) }?.first
            ?: v4.firstOrNull { !isCgnat(it.second) }?.first
            ?: v4.firstOrNull()?.first
    }

    private fun isPrivate(o: IntArray) =
        o[0] == 10 || (o[0] == 172 && o[1] in 16..31) || (o[0] == 192 && o[1] == 168)

    private fun isCgnat(o: IntArray) = o[0] == 100 && o[1] in 64..127

    private fun parse(a: String): IntArray? {
        val p = a.split('.')
        if (p.size != 4) return null
        return IntArray(4) { i -> p[i].toIntOrNull()?.takeIf { it in 0..255 } ?: return null }
    }
}
