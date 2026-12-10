package com.dashieapp.Dashie.halite.smarthome.share

import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Is a request's TCP peer on one of this tablet's own subnets, not routed in (plan P3)?
 *
 * CONTAINMENT, not authorization (O, 10-13): it narrows who can reach the listener, and it is AND'd so it fails
 * closed, but the signature and the server's membership answer carry the decision. Never relax either of those
 * because this passed. It is also the one refusal with a USER-VISIBLE reason, because mesh bands, VLANs and
 * wired-vs-Wi-Fi put real household devices on different subnets.
 */
object SubnetCheck {

    data class Subnet(val address: InetAddress, val prefixLength: Int)

    /** This device's own subnets, from every up, non-loopback interface. */
    fun localSubnets(): List<Subnet> = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { ni -> ni.interfaceAddresses.map { Subnet(it.address, it.networkPrefixLength.toInt()) } }
    }.getOrDefault(emptyList())

    /**
     * True when [peer] falls inside one of [subnets]. Loopback, a family mismatch, and a prefix too short to mean
     * "this LAN" (< /8 IPv4, < /48 IPv6: a misreported mask would otherwise contain the whole internet) are false.
     */
    fun sameSubnet(peer: InetAddress, subnets: List<Subnet>): Boolean {
        if (peer.isLoopbackAddress || peer.isAnyLocalAddress) return false
        val p = peer.address
        return subnets.any { s ->
            val a = s.address.address
            val min = if (a.size == 4) 8 else 48
            a.size == p.size && s.prefixLength in min..(a.size * 8) && prefixEquals(a, p, s.prefixLength)
        }
    }

    private fun prefixEquals(a: ByteArray, b: ByteArray, bits: Int): Boolean {
        val full = bits / 8
        for (i in 0 until full) if (a[i] != b[i]) return false
        val rem = bits % 8
        if (rem == 0) return true
        val mask = (0xFF shl (8 - rem)) and 0xFF
        return (a[full].toInt() and mask) == (b[full].toInt() and mask)
    }
}
