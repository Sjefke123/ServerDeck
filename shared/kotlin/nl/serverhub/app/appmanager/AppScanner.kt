package nl.serverhub.app.appmanager

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import nl.serverhub.app.model.AppEntry
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.serverapi.DiscoveredApp
import nl.serverhub.app.serverapi.HubBackend
import java.net.URI

/**
 * Zoekt apps op een server: containers en luisterende poorten, elk apart getest met eigen tijdslimiet. Gevonden apps worden
 * meteen doorgegeven. Kan dit apparaat er niet rechtstreeks bij, dan wordt het via de SSH-verbinding geprobeerd.
 */
class AppScanner(private val backend: HubBackend, private val profile: ServerProfile, private val probe: suspend (String, Int, Long) -> WebProbe.Hit? = WebProbe::probe, private val reachable: suspend (String, Int) -> Boolean = { h, p -> WebProbe.reachable(h, p) }) {
    data class Progress(val done: Int, val total: Int, val found: Int)
    /** [silent] = containers die (nog) niet antwoorden. [details] = volledig verslag om door te sturen bij problemen. */
    data class Report(val found: Int, val added: Int, val viaTunnel: Int, val silent: List<String>, val note: String, val details: String) {
        /** [device] = "computer" of "phone". */
        fun summary(device: String): String = (if (found == 0) "No apps found." else "$found ${if (found == 1) "app" else "apps"} found" + (if (added > 0) ", $added new" else "") + ".") +
            (if (viaTunnel > 0) " $viaTunnel ${if (viaTunnel == 1) "opens" else "open"} through your secure SSH connection, because this $device cannot reach ${if (viaTunnel == 1) "it" else "them"} directly." else "") +
            (if (silent.isNotEmpty()) " Not answering right now: ${silent.joinToString(", ")}." else "") + (if (found == 0 || note.contains("access") || note.contains("not running")) " $note" else "")
    }

    private data class Result(val app: DiscoveredApp, val hit: WebProbe.Hit?, val direct: Boolean, val open: Boolean)

    /** [onFound] voegt toe aan de catalogus en geeft terug hoeveel er nieuw waren. */
    suspend fun scan(onProgress: (Progress) -> Unit = {}, onFound: suspend (List<AppEntry>) -> Int): Report = coroutineScope {
        val d = withTimeout(90_000) { backend.discover() }
        val groups = d.apps.groupBy { it.container.ifBlank { "port:${it.port}" } }.values.toList()
        val lock = Mutex(); val busy = Semaphore(12)
        var done = 0; var found = 0; var added = 0; var tunnels = 0; val silent = ArrayList<String>(); val lines = ArrayList<Pair<Int, String>>()
        onProgress(Progress(0, groups.size, 0))
        groups.map { ports -> launch { busy.withPermit {
            val results = ports.map { async { test(it) } }.awaitAll()
            val entries = pick(results)
            lock.withLock {
                results.forEach { r -> lines += (r.app.port ?: 0) to "${r.app.port}  ${r.app.source}  ${r.app.name}: " + when { r.hit != null && r.direct -> r.hit.url; r.hit != null -> "website, through SSH"; r.open -> "open, but not a website"; else -> "no answer" } }
                if (entries.isNotEmpty()) { added += onFound(entries); found += entries.size; tunnels += entries.count { it.tunnel.isNotBlank() } }
                if (results.all { it.hit == null } && entries.isNotEmpty()) silent += entries.first().name
                onProgress(Progress(++done, groups.size, found))
            }
        } } }.joinAll()
        Report(found, added, tunnels, silent, d.note, "Scan of ${groups.size} apps and ports\n${d.note}\n" + lines.sortedBy { it.first }.joinToString("\n") { it.second })
    }

    private suspend fun test(d: DiscoveredApp): Result {
        val host = profile.sshHost.trim(); val port = d.port ?: return Result(d, null, true, false)
        val open = !d.localOnly && reachable(host, port)
        if (open) {
            // een bekende app die nog aan het opstarten is krijgt één herkansing met meer tijd
            val hit = probe(host, port, 5000) ?: if (d.container.isNotBlank()) probe(host, port, 9000) else null
            return Result(d, hit, true, true)
        }
        val local = d.target.takeIf { it.isNotBlank() }?.let { t -> runCatching { backend.forward(t.substringBeforeLast(':'), t.substringAfterLast(':').toInt()) }.getOrNull() } ?: return Result(d, null, false, false)
        return Result(d, probe("127.0.0.1", local, 7000), false, false)
    }

    /** Eén kaart per app: publiceert een container meerdere poorten, dan telt een extra poort alleen mee als er echt iets anders op staat. */
    private fun pick(results: List<Result>): List<AppEntry> {
        val web = results.filter { it.hit != null }.sortedWith(compareBy({ !it.direct }, { it.hit!!.title == null }, { it.app.port }))
        if (web.isEmpty()) return results.firstOrNull { !it.open && it.app.container.isNotBlank() && it.app.brand.isNotBlank() }?.let { listOf(entry(it, null)) } ?: emptyList()
        val first = web.first()
        val extra = web.drop(1).filter { r -> r.hit!!.title != null && r.hit.title != first.hit!!.title }.distinctBy { it.hit!!.title }
        return listOf(entry(first, null)) + extra.map { entry(it, "${it.app.name} (${it.hit!!.title ?: it.app.port})") }
    }

    private fun entry(r: Result, name: String?): AppEntry {
        val d = r.app; val scheme = r.hit?.url?.substringBefore("://") ?: d.url.substringBefore("://")
        // een poort zonder herkend programma heet zoals de website zichzelf noemt
        val title = r.hit?.title?.let { t -> KnownApps.fromTitle(t)?.name?.ifBlank { null } ?: t.split(" | ", " - ", " – ", " · ").first().trim().ifBlank { t } }
        val n = name ?: if (d.source == "port" && d.name.startsWith("Port ")) title ?: d.name else d.name
        val known = if (d.brand.isBlank()) KnownApps.fromTitle(n) else null
        val fixed = if (known == null) d else d.copy(brand = known.brand, category = d.category.ifBlank { known.category.name }, description = d.description.ifBlank { known.description })
        val url = "$scheme://${WebProbe.hostForUrl(profile.sshHost.trim())}:${d.port}"
        return AppCatalog.fromDiscovered(fixed.copy(name = n, url = url), profile.id).copy(tunnel = if (d.localOnly || (!r.direct && r.hit != null)) d.target else "")
    }
}

/** Is een app nu bereikbaar? Elke app apart, dus één trage app houdt niets op. */
object AppHealth {
    suspend fun check(apps: List<AppEntry>, containers: List<nl.serverhub.app.serverapi.ContainerInfo>?, serverOnline: Boolean): Map<String, Boolean> = coroutineScope {
        val byName = containers?.associateBy { it.name }
        apps.map { a -> async {
            val c = byName?.get(a.container)
            a.id to when { c != null && !c.running -> false; a.tunnel.isNotBlank() -> c?.running ?: serverOnline; a.healthPath.isNotBlank() -> WebProbe.answers(a.healthUrl()); else -> AppLauncher.hostPort(a.url)?.let { (h, p) -> WebProbe.reachable(h, p, 3000) } ?: false }
        } }.awaitAll().toMap()
    }
}

/**
 * Bepaalt het adres waarmee een app nu echt te openen is. [isolate]: elke app een eigen naam (immich.localhost), zodat apps die via
 * SSH lopen elkaars inlogcookies niet overschrijven; browsers sturen *.localhost altijd naar dit apparaat zelf.
 */
object AppLauncher {
    internal fun hostPort(url: String): Pair<String, Int>? = runCatching { val u = URI(url); u.host!! to (if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80) }.getOrNull()
    private fun rest(url: String) = runCatching { val u = URI(url); u.rawPath.orEmpty() + (u.rawQuery?.let { "?$it" } ?: "") + (u.rawFragment?.let { "#$it" } ?: "") }.getOrDefault("")

    private fun slug(name: String) = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifBlank { "app" }
    private suspend fun through(app: AppEntry, target: String, backend: HubBackend, isolate: Boolean): String {
        val local = backend.forward(target.substringBeforeLast(':'), target.substringAfterLast(':').toInt())
        return "${app.url.substringBefore("://")}://${if (isolate) slug(app.name) + ".localhost" else "127.0.0.1"}:$local${rest(app.url)}"
    }

    /** Rechtstreeks als dat kan. Anders via SSH, ook als een app die normaal bereikbaar is nu geblokkeerd wordt. */
    suspend fun resolve(app: AppEntry, profile: ServerProfile, backend: HubBackend?, isolate: Boolean = false): String {
        if (backend == null) return app.url
        if (app.tunnel.isNotBlank()) return through(app, app.tunnel, backend, isolate)
        val (host, port) = hostPort(app.url) ?: return app.url
        if (!host.equals(profile.sshHost.trim(), true) || WebProbe.reachable(host, port, 2000)) return app.url
        return runCatching { val url = through(app, "127.0.0.1:$port", backend, isolate); if (WebProbe.probe("127.0.0.1", URI(url).port, 4000) != null) url else app.url }.getOrDefault(app.url)
    }
}
