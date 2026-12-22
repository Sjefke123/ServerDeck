package nl.serverhub.desktop

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import nl.serverhub.app.appmanager.AppCatalog
import nl.serverhub.app.model.AppEntry
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.time.Duration

/** Opent een adres in de browser. Op Linux via xdg-open: Java's eigen manier werkt op KDE vaak niet. */
fun openUrl(url: String): Boolean {
    if (!url.startsWith("http://") && !url.startsWith("https://")) return false
    val os = System.getProperty("os.name").orEmpty()
    if (!os.startsWith("Windows") && !os.startsWith("Mac")) runCatching {
        ProcessBuilder("xdg-open", url).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start(); return true
    }
    return runCatching { java.awt.Desktop.getDesktop().browse(URI(url)) }.isSuccess
}

object WebProbe {
    /** Bekende poorten zonder website (databases, mail, bestandsdeling): niet testen, dat kost alleen wachttijd. */
    private val NOT_WEB = setOf(21, 22, 23, 25, 53, 110, 111, 139, 143, 389, 445, 465, 514, 587, 636, 873, 993, 995, 1433, 1521, 1883, 2049, 3260, 3306, 3389, 5432, 5672, 5900, 6379, 11211, 25565, 27017)
    private val TITLE = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val http: HttpClient by lazy { HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NORMAL).build() }
    private val io = Dispatchers.IO.limitedParallelism(48)

    data class Hit(val url: String, val title: String?)
    fun skip(port: Int) = port in NOT_WEB

    /** http en https tegelijk, elk met een harde tijdslimiet over het HELE antwoord. */
    suspend fun probe(host: String, port: Int, limitMs: Long = 5000): Hit? = coroutineScope {
        val s = async { one("https", host, port, limitMs) }
        val h = one("http", host, port, limitMs)
        if (h != null) { s.cancel(); h } else s.await()
    }

    private suspend fun one(scheme: String, host: String, port: Int, limitMs: Long): Hit? {
        val url = "$scheme://$host:$port"; var early: Hit? = null
        val done = withTimeoutOrNull(limitMs) {
            Result.success(try {
                runInterruptible(io) {
                    val r = http.send(HttpRequest.newBuilder(URI(url)).timeout(Duration.ofMillis(limitMs)).GET().build(), HttpResponse.BodyHandlers.ofInputStream())
                    val ct = r.headers().firstValue("content-type").orElse("")
                    // is het zeker een webpagina, dan telt hij ook als de rest te traag is
                    if (r.statusCode() != 400 && ct.contains("html", true)) early = Hit(url, null)
                    val body = r.body().use { String(it.readNBytes(65536)) }
                    when {
                        r.statusCode() == 400 && scheme == "http" && body.contains("https", true) -> null   // http op een https-poort
                        ct.contains("html", true) || ct.contains("json", true) || body.contains("<html", true) || r.statusCode() in listOf(401, 403) ->
                            Hit(url, TITLE.find(body)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim()?.take(60)?.ifBlank { null })
                        else -> null
                    }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                // Eigen certificaat (zoals Proxmox): wel een https-site. Andere TLS-fouten betekenen juist dat er geen https draait.
                if (scheme == "https" && generateSequence<Throwable>(e) { it.cause }.take(8).any { it is CertificateException || it is CertPathValidatorException }) Hit(url, null) else null
            })
        }
        return if (done != null) done.getOrNull() else early
    }
}

/** Apps van een server. Leeft net zo lang als de verbinding: van tabblad wisselen onderbreekt het zoeken niet. */
class AppsModel(private val conn: Conn, private val scope: CoroutineScope) {
    private val pid = conn.profile.id
    var apps by mutableStateOf(AppCatalog.recategorize(conn.store.apps(pid))); private set
    var scanning by mutableStateOf(false); private set
    var progress by mutableStateOf(0f); private set
    var msg by mutableStateOf<String?>(null)
    private var tried = false

    /** app-id -> bereikbaar; ontbreekt = nog niet gemeten. */
    var online by mutableStateOf<Map<String, Boolean>>(emptyMap()); private set
    var lastScan by mutableStateOf(conn.store.setting("lastScan:$pid", "0").toLongOrNull() ?: 0L); private set
    private var job: Job? = null

    fun save(l: List<AppEntry>) = synchronized(this) { apps = l; conn.store.saveApps(pid, l) }
    /** Bij openen: zoeken als er nog niets is, of als de vorige keer lang geleden was. Anders de bewaarde lijst gebruiken. */
    fun scanOnce(now: Long = System.currentTimeMillis()) { if (!tried && (apps.isEmpty() || now - lastScan > STALE_MS)) scan() }
    fun cancel() { job?.cancel() }
    suspend fun refreshStatus() {
        val io = Dispatchers.IO.limitedParallelism(24)
        val result = coroutineScope { apps.filter { !it.hidden }.map { a -> async(io) { a.id to Net.reachable(a.url) } }.awaitAll() }
        online = result.toMap()
    }
    fun scan() {
        if (scanning) return   // nooit twee zoekacties tegelijk
        tried = true; scanning = true; progress = 0f; msg = "Looking for apps on your server…"
        job = scope.launch {
            try {
                val found = withTimeout(60_000) { conn.backend.discover() }.apps.filter { it.port != null && !WebProbe.skip(it.port!!) }
                var done = 0; var sites = 0; var added = 0
                coroutineScope {
                    found.forEach { d -> launch {
                        // gepubliceerde containerpoort die niet antwoordt: één herkansing met meer tijd (hij kan aan het opstarten zijn)
                        val hit = WebProbe.probe(conn.profile.sshHost, d.port!!) ?: if (d.source == "docker") WebProbe.probe(conn.profile.sshHost, d.port!!, 8000) else null
                        synchronized(this@AppsModel) {
                            if (hit != null) {
                                val name = if (d.name.startsWith("Port ") || d.source == "port") hit.title ?: d.name else d.name
                                val (m, n) = AppCatalog.merge(apps, listOf(AppCatalog.fromDiscovered(d.copy(url = hit.url, name = name), pid)))
                                sites++; added += n; save(AppCatalog.recategorize(m))   // meteen tonen, niet pas als alles klaar is
                            }
                            done++; progress = done.toFloat() / found.size; msg = "Checked $done of ${found.size}, $sites apps found…"
                        }
                    } }
                }
                lastScan = System.currentTimeMillis(); conn.store.setSetting("lastScan:$pid", lastScan.toString())
                msg = if (sites == 0) "No websites found on ${conn.profile.sshHost}. If your apps do run, this computer may not be able to reach them (firewall or Tailscale)." else "$sites apps found, $added new."
            } catch (e: TimeoutCancellationException) { msg = "The server took too long to answer. Try again." }
            catch (e: CancellationException) { msg = "Scan stopped. Apps found so far are kept."; throw e }
            catch (e: Exception) { msg = "Scan failed: ${e.message}" }
            finally { scanning = false }
        }
    }
    companion object { const val STALE_MS = 24 * 3600_000L }
}
