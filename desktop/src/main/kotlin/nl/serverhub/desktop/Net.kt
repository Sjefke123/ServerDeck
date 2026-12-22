package nl.serverhub.desktop

import kotlinx.coroutines.*
import java.net.*

/** Netwerkhulp: waarom is een app onbereikbaar, en welke SSH-servers staan er op dit netwerk. */
object Net {
    /** Stap voor stap: naam -> verbinding -> antwoord. Geeft gewone taal terug. */
    suspend fun diagnose(url: String): List<String> = withContext(Dispatchers.IO) {
        val out = ArrayList<String>()
        val u = runCatching { URI(url) }.getOrNull()
        val host = u?.host ?: return@withContext listOf("✗ This is not a valid address: $url")
        val port = if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80
        val ip = try { InetAddress.getByName(host).hostAddress } catch (e: UnknownHostException) { return@withContext listOf("✗ The name \"$host\" could not be found. Check the address, or whether Tailscale/VPN is on.") }
        out += "✓ Address found: $ip"
        try { Socket().use { it.connect(InetSocketAddress(host, port), 4000) }; out += "✓ Port $port accepts connections" }
        catch (e: SocketTimeoutException) { return@withContext out + "✗ No answer on port $port. A firewall is blocking it, or the server is off." }
        catch (e: ConnectException) { return@withContext out + "✗ Port $port refuses the connection. The app or container is probably not running." }
        catch (e: Exception) { return@withContext out + "✗ Cannot connect: ${e.message}" }
        val hit = WebProbe.probe(host, port, 8000)
        out += if (hit == null) "✗ The port is open but no web page answered within 8 seconds. It may be starting, stuck, or not a website."
        else "✓ A web page answers at ${hit.url}" + if (!url.startsWith(hit.url.substringBefore(':'))) " (note: it uses ${hit.url.substringBefore(':')}, your app is set to ${u.scheme})" else ""
        out
    }

    suspend fun reachable(url: String, timeoutMs: Int = 3000): Boolean = withContext(Dispatchers.IO) {
        runCatching { val u = URI(url); Socket().use { it.connect(InetSocketAddress(u.host, if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80), timeoutMs) } }.isSuccess
    }

    data class Found(val address: String, val banner: String)
    /** IPv4-adressen van de eigen /24-netwerken (alleen privéreeksen). */
    fun localCandidates(): List<String> = NetworkInterface.getNetworkInterfaces().asSequence().filter { it.isUp && !it.isLoopback }
        .flatMap { it.interfaceAddresses.asSequence() }.mapNotNull { it.address as? Inet4Address }.filter { it.isSiteLocalAddress }
        .flatMap { a -> val base = a.hostAddress.substringBeforeLast('.'); (1..254).asSequence().map { "$base.$it" }.filter { it != a.hostAddress } }.distinct().take(1016).toList()

    /** Zoekt naar een SSH-groet op [port]. Alleen verbinden en lezen; er wordt niets geprobeerd in te loggen. */
    suspend fun findSsh(candidates: List<String>, port: Int = 22): List<Found> = coroutineScope {
        val io = Dispatchers.IO.limitedParallelism(64)
        candidates.map { ip -> async(io) {
            runCatching { Socket().use { s -> s.connect(InetSocketAddress(ip, port), 600); s.soTimeout = 1500
                val b = ByteArray(128); val n = s.getInputStream().read(b); val banner = if (n > 0) String(b, 0, n).trim() else ""
                if (banner.startsWith("SSH-")) Found(ip, banner.removePrefix("SSH-2.0-").take(60)) else null } }.getOrNull()
        } }.awaitAll().filterNotNull().sortedBy { it.address.substringAfterLast('.').toIntOrNull() ?: 0 }
    }
}
