package nl.serverhub.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import nl.serverhub.app.appmanager.AppCatalog
import nl.serverhub.app.appmanager.AppLauncher
import nl.serverhub.app.appmanager.AppScanner
import nl.serverhub.app.appmanager.WebProbe
import nl.serverhub.app.model.AppEntry
import java.net.URI

/** Opent een adres in de browser. Op Linux via xdg-open: Java's eigen manier werkt op KDE vaak niet. */
fun openUrl(url: String): Boolean {
    if (!url.startsWith("http://") && !url.startsWith("https://")) return false
    val os = System.getProperty("os.name").orEmpty()
    if (!os.startsWith("Windows") && !os.startsWith("Mac")) runCatching {
        ProcessBuilder("xdg-open", url).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start(); return true
    }
    return runCatching { java.awt.Desktop.getDesktop().browse(URI(url)) }.isSuccess
}

/** Apps van een server. Leeft net zo lang als de verbinding: van pagina wisselen onderbreekt het zoeken niet. */
class AppsModel(private val conn: Conn) {
    private val pid = conn.profile.id; private val scope get() = conn.scope
    var apps by mutableStateOf(AppCatalog.recategorize(conn.store.apps(pid))); private set
    var scanning by mutableStateOf(false); private set
    var progress by mutableStateOf(AppScanner.Progress(0, 0, 0)); private set
    /** Resultaat van de laatste keer zoeken in één zin; [failed] als dat niet lukte. */
    var summary by mutableStateOf<String?>(null); private set
    var failed by mutableStateOf(false); private set
    /** Verslag om te kunnen doorsturen bij problemen. */
    var details by mutableStateOf(""); private set
    /** app-id -> bereikbaar; ontbreekt = nog niet gemeten. */
    var online by mutableStateOf<Map<String, Boolean>>(emptyMap()); private set
    var lastScan by mutableStateOf(conn.store.setting("lastScan:$pid", "0").toLongOrNull() ?: 0L); private set
    private var tried = false; private var job: Job? = null

    fun save(l: List<AppEntry>) = synchronized(this) { apps = l; conn.store.saveApps(pid, l) }
    fun change(id: String, f: (AppEntry) -> AppEntry) = synchronized(this) { save(apps.map { if (it.id == id) f(it) else it }) }
    fun put(a: AppEntry) = synchronized(this) { save(AppCatalog.recategorize(if (apps.any { it.id == a.id }) apps.map { if (it.id == a.id) a else it } else apps + a)) }
    fun remove(id: String) = synchronized(this) { save(apps.filterNot { it.id == id }) }

    /** Alleen zoeken als er nog niets is, als het lang geleden is of als een nieuwere versie meer kan herkennen. Anders de bewaarde lijst. */
    fun scanOnce(now: Long = System.currentTimeMillis()) {
        if (!tried && (apps.isEmpty() || now - lastScan > STALE_MS || conn.store.setting("scanner:$pid", "") != SCANNER)) scan() else scope.launch { refreshStatus() }
    }
    fun cancel() { job?.cancel() }

    fun scan() {
        if (scanning) return   // nooit twee zoekacties tegelijk
        tried = true; scanning = true; failed = false; summary = null; progress = AppScanner.Progress(0, 0, 0)
        job = scope.launch {
            try {
                val r = AppScanner(conn.backend, conn.profile).scan({ progress = it }) { found -> synchronized(this@AppsModel) { val (m, n) = AppCatalog.merge(apps, found); save(AppCatalog.recategorize(m)); online = online + apps.filter { a -> found.any { AppCatalog.sameApp(a, it) } }.associate { it.id to true }; n } }
                lastScan = System.currentTimeMillis(); conn.store.setSetting("lastScan:$pid", lastScan.toString()); conn.store.setSetting("scanner:$pid", SCANNER)
                details = "ServerDeck ${Updates.version}, ${System.getProperty("os.name")}\n${r.details}"
                summary = (if (r.found == 0) "No apps found." else "${r.found} apps found" + (if (r.added > 0) ", ${r.added} new" else "") + ".") + (if (r.viaTunnel > 0) " ${r.viaTunnel} open through your secure SSH connection, because this computer cannot reach them directly." else "") +
                    (if (r.silent.isNotEmpty()) " Not answering right now: ${r.silent.joinToString(", ")}." else "") + (if (r.found == 0 || r.note.contains("access") || r.note.contains("not running")) " ${r.note}" else "")
                refreshStatus()
            } catch (e: TimeoutCancellationException) { failed = true; summary = "The server took too long to answer. Try again." }
            catch (e: CancellationException) { summary = "Search stopped. The apps found so far are kept."; throw e }
            catch (e: Exception) { failed = true; summary = "Searching for apps did not work: ${friendly(e)}" }
            finally { scanning = false }
        }
    }

    /** Containers: draait hij? Overige apps: antwoordt de poort? Elke app apart, dus één trage app houdt niets op. */
    suspend fun refreshStatus() = coroutineScope {
        val containers = conn.monitor.docker?.takeIf { it.available }?.containers?.associateBy { it.name }
        val r = apps.filter { !it.hidden }.map { a -> async {
            val c = containers?.get(a.container)
            if (c != null && !c.running) a.id to false
            else if (a.tunnel.isNotBlank()) a.id to (c?.running ?: (conn.monitor.online == true))
            else a.id to (runCatching { val u = URI(a.url); WebProbe.reachable(u.host, if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80, 3000) }.getOrDefault(false))
        } }.awaitAll()
        online = r.toMap()
    }
    suspend fun resolve(a: AppEntry): String = AppLauncher.resolve(a, conn.profile, conn.backend)
    fun open(a: AppEntry, toasts: Toasts) = scope.launch {
        change(a.id) { it.copy(lastOpened = System.currentTimeMillis()) }
        try { val url = resolve(a); if (!openUrl(url)) toasts.show("Could not open a browser. The address is $url", true) } catch (e: CancellationException) { throw e } catch (e: Exception) { toasts.error(e) }
    }
    companion object { const val STALE_MS = 24 * 3600_000L; private const val SCANNER = "2" }
}
