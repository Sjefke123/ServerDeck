package nl.serverhub.app.ssh

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.net.*

/** Zoekt SSH-servers op het eigen netwerk. */
object LanSearch {
    data class Found(val address: String, val banner: String)
    /** Virtuele netwerken, VPN's en het mobiele netwerk: daar zoeken heeft geen zin, of het zijn andermans apparaten. */
    private val SKIP = listOf("docker", "br-", "veth", "virbr", "tun", "tap", "ppp", "wg", "tailscale", "rmnet", "ccmni", "pdp", "v4-")
    /** IPv4-adressen van de eigen /24-netwerken (alleen privéreeksen). */
    fun localCandidates(): List<String> = NetworkInterface.getNetworkInterfaces().asSequence().filter { n -> n.isUp && !n.isLoopback && SKIP.none { n.name.startsWith(it) } }
        .flatMap { it.interfaceAddresses.asSequence() }.mapNotNull { it.address as? Inet4Address }.filter { it.isSiteLocalAddress }
        .flatMap { a -> val base = a.hostAddress.orEmpty().substringBeforeLast('.'); (1..254).asSequence().map { "$base.$it" } }.distinct().take(1016).toList()

    /** Alleen verbinden en de SSH-groet lezen; er wordt niets geprobeerd in te loggen. */
    suspend fun findSsh(candidates: List<String>, port: Int = 22): List<Found> = coroutineScope {
        val io = Dispatchers.IO.limitedParallelism(64)
        candidates.map { ip -> async(io) {
            runCatching { Socket().use { s -> s.connect(InetSocketAddress(ip, port), 600); s.soTimeout = 1500
                val b = ByteArray(128); val n = s.getInputStream().read(b); val banner = if (n > 0) String(b, 0, n).trim() else ""
                if (banner.startsWith("SSH-")) Found(ip, banner.removePrefix("SSH-2.0-").take(60)) else null } }.getOrNull()
        } }.awaitAll().filterNotNull().sortedBy { it.address.substringAfterLast('.').toIntOrNull() ?: 0 }
    }
}
