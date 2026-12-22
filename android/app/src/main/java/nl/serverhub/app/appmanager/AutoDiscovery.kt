package nl.serverhub.app.appmanager

import kotlinx.coroutines.*
import nl.serverhub.app.HubApp
import nl.serverhub.app.model.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import nl.serverhub.app.ssh.SshParsers
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Scant de server (containers + luisterende poorten), test welke poorten echt een website zijn en voegt ze automatisch toe. */
object AutoDiscovery {
    data class Probe(val url: String, val title: String?)

    private val TITLE = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    fun extractTitle(html: String): String? = TITLE.find(html)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotBlank() }?.take(60)

    /** Probeert http en https op host:poort; geeft de eerste die als website antwoordt. */
    private suspend fun probe(hub: HubApp, profile: ServerProfile, host: String, port: Int): Probe? = withContext(Dispatchers.IO) {
        val http = hub.clients.http(profile).newBuilder().callTimeout(4, TimeUnit.SECONDS).connectTimeout(2, TimeUnit.SECONDS).followRedirects(true).build()
        for (scheme in listOf("http", "https")) {
            val url = "$scheme://$host:$port"
            try {
                http.newCall(Request.Builder().url(url).get().build()).execute().use { r ->
                    val ct = r.header("Content-Type").orEmpty()
                    val body = r.body?.source()?.let { s -> runCatching { s.request(65536); s.buffer.clone().readUtf8() }.getOrDefault("") }.orEmpty()
                    if (ct.contains("html", true) || ct.contains("json", true) || body.contains("<html", true) || r.code in listOf(401, 403)) return@withContext Probe(url, extractTitle(body))
                }
            } catch (_: Exception) {}
        }
        null
    }

    /** @return aantal nieuw toegevoegde apps */
    suspend fun run(hub: HubApp, profile: ServerProfile): Int {
        val backend = hub.clients.backend(profile) ?: return 0
        val found = backend.discover().apps
        val settings = hub.store.settings.get()
        val host = profile.sshHost.ifBlank { return 0 }
        var added = 0; var sites = 0
        val newOnes = mutableListOf<AppEntry>()
        val lock = Mutex()
        // elke gevonden website meteen opslaan (en dus tonen), niet pas als de traagste poort klaar is
        coroutineScope {
            found.filter { it.port != null && it.port !in SshParsers.NOT_WEB_PORTS }.forEach { d -> launch {
                val p = probe(hub, profile, host, d.port!!) ?: return@launch
                if (p.url in settings.ignoredUrls) return@launch
                val generic = d.name.startsWith("Port ") || d.source == "port"
                val entry = AppCatalog.fromDiscovered(d.copy(url = p.url, name = if (generic) (p.title ?: d.name) else d.name), profile.id)
                lock.withLock { sites++; hub.store.apps.update { cur -> val (m, n) = AppCatalog.merge(cur, listOf(entry)); added += n; newOnes += m.filter { a -> cur.none { it.id == a.id } }; m } }
            } }
        }
        hub.store.apps.update { AppCatalog.recategorize(it) }
        if (newOnes.isNotEmpty()) hub.store.widgets.update { w -> var o = (w.maxOfOrNull { it.order } ?: 0); w + newOnes.map { WidgetConfig(WidgetType.APP, true, ++o, false, appId = it.id) } }
        hub.store.log("INFO", "discovery", "${found.size} found, $sites websites, $added new")
        return added
    }
}
