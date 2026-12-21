package nl.serverhub.app.appmanager

import kotlinx.coroutines.*
import nl.serverhub.app.HubApp
import nl.serverhub.app.model.*
import nl.serverhub.app.serverapi.DiscoveredApp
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
        val probed: List<Pair<DiscoveredApp, Probe>> = coroutineScope {
            found.filter { it.port != null }.map { d -> async { probe(hub, profile, host, d.port!!)?.let { d to it } } }.awaitAll().filterNotNull()
        }
        val entries = probed.filter { (_, p) -> p.url !in settings.ignoredUrls }.map { (d, p) ->
            val generic = d.name.startsWith("Port ") || d.source == "port"
            AppCatalog.fromDiscovered(d.copy(url = p.url, name = if (generic) (p.title ?: d.name) else d.name), profile.id)
        }
        var added = 0
        var newOnes = emptyList<AppEntry>()
        hub.store.apps.update { cur -> val (m, n) = AppCatalog.merge(cur, entries); added = n; newOnes = m.filter { a -> cur.none { it.id == a.id } }; m }
        hub.store.apps.update { AppCatalog.recategorize(it) }
        if (newOnes.isNotEmpty()) hub.store.widgets.update { w -> var o = (w.maxOfOrNull { it.order } ?: 0); w + newOnes.map { WidgetConfig(WidgetType.APP, true, ++o, false, appId = it.id) } }
        hub.store.log("INFO", "discovery", "${found.size} found, ${probed.size} websites, $added new")
        return added
    }
}
