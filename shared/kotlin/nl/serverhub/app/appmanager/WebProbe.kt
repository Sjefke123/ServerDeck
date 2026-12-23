package nl.serverhub.app.appmanager

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URI
import java.net.URL
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException

/**
 * Kijkt of er op een poort een website antwoordt. Elke stap heeft een harde tijdslimiet: een dienst die nooit klaar is met
 * antwoorden kan het zoeken dus niet ophouden. Certificaatcontrole blijft altijd aan.
 */
object WebProbe {
    /** Bekende poorten zonder website (databases, mail, bestandsdeling): niet testen, dat kost alleen wachttijd. */
    val NOT_WEB = setOf(21, 22, 23, 25, 53, 110, 111, 139, 143, 389, 445, 465, 514, 587, 636, 873, 993, 995, 1433, 1521, 1883, 2049, 3260, 3306, 3389, 5432, 5672, 5900, 6379, 11211, 25565, 27017)
    private val TITLE = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TAGS = Regex("</?(html|head|body|title|script|div|meta)\\b", RegexOption.IGNORE_CASE)
    @OptIn(ExperimentalCoroutinesApi::class) private val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(48)

    /** [html] = begin van de pagina, om het logo in te vinden. */
    data class Hit(val url: String, val title: String?, val html: String = "")
    fun skip(port: Int) = port in NOT_WEB

    fun title(html: String): String? = TITLE.find(html)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim()?.let(::unescape)?.take(60)?.ifBlank { null }
    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ").replace("&ndash;", "–").replace("&mdash;", "—")

    /** Alleen verbinden: is de poort vanaf dit apparaat bereikbaar? */
    suspend fun reachable(host: String, port: Int, timeoutMs: Int = 2500): Boolean = withContext(io) { runCatching { Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) } }.isSuccess }

    /** Antwoordt dit adres zonder serverfout? Een eigen certificaat of een vraag om in te loggen telt ook als antwoord. */
    suspend fun answers(url: String, timeoutMs: Int = 4000): Boolean = withContext(io) {
        val c = runCatching { URL(url).openConnection(Proxy.NO_PROXY) as HttpURLConnection }.getOrNull() ?: return@withContext false
        try { c.instanceFollowRedirects = false; c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs; c.setRequestProperty("User-Agent", "Mozilla/5.0 (ServerDeck)"); c.responseCode in 100..499 && c.responseCode != 404 }
        catch (e: Exception) { certificateProblem(e) } finally { c.disconnect() }
    }

    /** Probeert http en https tegelijk; http wint als beide antwoorden. */
    suspend fun probe(host: String, port: Int, limitMs: Long = 5000): Hit? = coroutineScope {
        val s = async(io) { one("https", host, port, limitMs) }
        val h = withContext(io) { one("http", host, port, limitMs) }
        h ?: s.await()
    }

    fun hostForUrl(host: String) = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host

    private fun one(scheme: String, host: String, port: Int, limitMs: Long): Hit? {
        val url = "$scheme://${hostForUrl(host)}:$port"; val end = System.nanoTime() + limitMs * 1_000_000
        var target = url; var redirected = false
        repeat(5) {
            val left = (end - System.nanoTime()) / 1_000_000
            if (left <= 0) return if (redirected) Hit(url, null) else null
            val c = try { URL(target).openConnection(Proxy.NO_PROXY) as HttpURLConnection } catch (_: Exception) { return if (redirected) Hit(url, null) else null }
            try {
                c.instanceFollowRedirects = false; c.connectTimeout = minOf(3000, left.toInt()); c.readTimeout = minOf(4000, left.toInt()).coerceAtLeast(300)
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (ServerDeck)"); c.setRequestProperty("Accept", "text/html,*/*;q=0.8")
                val code = c.responseCode; val ct = c.contentType.orEmpty()
                if (code == -1) return null   // geen geldig HTTP
                if (code in 300..399) {
                    // een doorverwijzing is al een website, ook als het doel (bv. een domeinnaam) vanaf hier niet bestaat
                    redirected = true
                    val next = c.getHeaderField("Location")?.let { runCatching { URI(target).resolve(it.trim()).toString() }.getOrNull() }
                    if (next == null || !next.startsWith("http")) return Hit(url, null)
                    target = next; return@repeat
                }
                val body = read(c, end)
                if (code == 400 && scheme == "http" && !redirected && body.contains("https", true)) return null   // http op een https-poort
                val web = ct.contains("html", true) || ct.contains("json", true) || (code == 200 && ct.startsWith("text/plain", true)) || TAGS.containsMatchIn(body) || code == 401 || code == 403 || redirected
                return if (web) Hit(url, title(body), body) else null
            } catch (e: Exception) {
                if (redirected) return Hit(url, null)
                // Eigen certificaat (zoals Proxmox): wel een https-site. Andere TLS-fouten betekenen juist dat er geen https draait.
                return if (scheme == "https" && certificateProblem(e)) Hit(url, null) else null
            } finally { c.disconnect() }
        }
        return if (redirected) Hit(url, null) else null
    }

    private fun certificateProblem(e: Throwable) = generateSequence(e) { it.cause }.take(8).any { it is CertificateException || it is CertPathValidatorException }

    /** Leest hooguit 128 kB en stopt op tijd; wat er al binnen is telt mee. */
    private fun read(c: HttpURLConnection, end: Long): String {
        val s = (if (c.responseCode >= 400) c.errorStream else c.inputStream) ?: return ""
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192)
        try { while (out.size() < 131_072 && System.nanoTime() < end) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n) } } catch (_: Exception) {}
        return out.toString("UTF-8")
    }

    /** Haalt een klein bestand op (logo), met limieten. */
    suspend fun fetch(url: String, maxBytes: Int = 600_000): ByteArray? = withContext(io) {
        runCatching {
            var u = url
            repeat(4) {
                val c = URL(u).openConnection(Proxy.NO_PROXY) as HttpURLConnection
                try {
                    c.instanceFollowRedirects = false; c.connectTimeout = 3000; c.readTimeout = 4000; c.setRequestProperty("User-Agent", "Mozilla/5.0 (ServerDeck)")
                    if (c.responseCode in 300..399) { u = URI(u).resolve(c.getHeaderField("Location")).toString(); return@repeat }
                    if (c.responseCode != 200) return@runCatching null
                    val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16384)
                    c.inputStream.use { s -> while (true) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > maxBytes) return@runCatching null } }
                    return@runCatching out.toByteArray()
                } finally { c.disconnect() }
            }
            null
        }.getOrNull()
    }

    /** Stap voor stap: naam -> verbinding -> antwoord, in gewone taal. */
    suspend fun diagnose(url: String): List<String> = withContext(Dispatchers.IO) {
        val out = ArrayList<String>()
        val u = runCatching { URI(url) }.getOrNull()
        val host = u?.host ?: return@withContext listOf("✗ This is not a valid address: $url")
        val port = if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80
        val ip = try { java.net.InetAddress.getByName(host).hostAddress } catch (e: java.net.UnknownHostException) { return@withContext listOf("✗ The name \"$host\" could not be found. Check the address, or whether Tailscale/VPN is on.") }
        out += "✓ Address found: $ip"
        try { Socket().use { it.connect(InetSocketAddress(host, port), 4000) }; out += "✓ Port $port accepts connections" }
        catch (e: java.net.SocketTimeoutException) { return@withContext out + "✗ No answer on port $port. A firewall is blocking it, or the server is off." }
        catch (e: java.net.ConnectException) { return@withContext out + "✗ Port $port refuses the connection. The app or container is probably not running." }
        catch (e: Exception) { return@withContext out + "✗ Cannot connect: ${e.message}" }
        val hit = probe(host, port, 8000)
        out += if (hit == null) "✗ The port is open but no web page answered within 8 seconds. It may be starting, stuck, or not a website."
        else "✓ A web page answers at ${hit.url}" + if (!url.startsWith(hit.url.substringBefore(':') + ":")) " (note: it uses ${hit.url.substringBefore(':')}, your app is set to ${u.scheme})" else ""
        out
    }
}

/** Zoekt het echte logo van een app: het icoon dat de website zelf aanbiedt (apple-touch-icon / favicon). */
object IconLinks {
    private val LINK = Regex("<link\\s[^>]*>", RegexOption.IGNORE_CASE)
    private fun attr(tag: String, name: String) = Regex("""\b$name\s*=\s*("([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE).find(tag)?.let { it.groups[2]?.value ?: it.groups[3]?.value ?: it.groups[4]?.value }

    /** Kandidaten, beste eerst: apple-touch-icon, grootste "sizes", daarna overige; svg wordt overgeslagen. */
    fun candidates(html: String, base: String): List<String> {
        data class C(val url: String, val score: Int)
        val b = runCatching { URI(base).let { if (it.path.isNullOrEmpty()) URI(it.scheme, it.authority, "/", null, null) else it } }.getOrNull() ?: return emptyList()
        val found = LINK.findAll(html).mapNotNull { m ->
            val tag = m.value; val rel = attr(tag, "rel")?.lowercase() ?: return@mapNotNull null
            if (!rel.contains("icon")) return@mapNotNull null
            val href = attr(tag, "href")?.trim() ?: return@mapNotNull null
            if (href.startsWith("data:") || href.substringBefore('?').endsWith(".svg", true) || attr(tag, "type")?.contains("svg", true) == true) return@mapNotNull null
            val url = runCatching { b.resolve(href.replace(" ", "%20")).toString() }.getOrNull()?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            val size = attr(tag, "sizes")?.substringBefore('x')?.toIntOrNull() ?: 0
            C(url, (if (rel.contains("apple-touch")) 1000 else 0) + size)
        }.sortedByDescending { it.score }.map { it.url }.toList()
        return (found + listOf(b.resolve("/apple-touch-icon.png").toString(), b.resolve("/favicon.ico").toString())).distinct()
    }
}
