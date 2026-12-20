package nl.serverhub.app.monitoring

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import nl.serverhub.app.Clients
import nl.serverhub.app.model.*
import nl.serverhub.app.serverapi.ApiException
import okhttp3.Request

/** Haalt een volledige snapshot op. Elke bron faalt afzonderlijk zodat één kapotte integratie de rest niet blokkeert. */
class SnapshotFetcher(private val clients: Clients) {
    suspend fun fetch(profile: ServerProfile, apps: List<AppEntry>, withSlow: Boolean = true): Snapshot = coroutineScope {
        val hub = clients.backend(profile)
        val now = System.currentTimeMillis()
        if (hub == null) return@coroutineScope Snapshot(now, false, "Geen inloggegevens ingesteld voor dit profiel.")

        val sysD = async { runCatching { hub.system() } }
        val dockerD = async { if (withSlow) runCatching { hub.docker() }.getOrNull() else null }
        val svcD = async { if (withSlow) runCatching { hub.services() }.getOrNull() else null }
        val backupD = async { if (withSlow) runCatching { hub.backups() }.getOrNull() else null }
        val updD = async { if (withSlow) runCatching { hub.updates() }.getOrNull() else null }
        val monitored = apps.filter { it.monitoring && !it.hidden && it.profileId == profile.id }
        val healthD = monitored.map { a -> a.id to async { checkUrl(clients, profile, a) } }
        val ampD = async { clients.amp(profile)?.let { c -> runCatching { c.instances() } } }
        val immichD = async { clients.immich(profile)?.let { c -> runCatching { c.info() } } }
        val n8nWfD = async { clients.n8n(profile)?.let { c -> runCatching { c.workflows() } } }
        val n8nExD = async { clients.n8n(profile)?.let { c -> runCatching { c.executions(20) } } }

        val sys = sysD.await()
        val reachable = sys.isSuccess
        val err = sys.exceptionOrNull()?.let { (it as? ApiException)?.message ?: it.message }
        val ampR = ampD.await()
        Snapshot(
            time = now, serverReachable = reachable, error = err, system = sys.getOrNull(),
            docker = dockerD.await(), services = svcD.await(), backup = backupD.await(), updates = updD.await(),
            appHealth = healthD.associate { it.first to it.second.await() }, appNames = monitored.associate { it.id to it.name },
            amp = ampR?.getOrNull(), ampError = ampR?.exceptionOrNull()?.message,
            immich = immichD.await()?.let { r -> r.getOrNull() ?: nl.serverhub.app.immich.ImmichInfo(false, null, null, null, null, null, null, null, r.exceptionOrNull()?.message ?: "") },
            n8nWorkflows = n8nWfD.await()?.getOrNull(), n8nExecutions = n8nExD.await()?.getOrNull(),
        )
    }

    /** Health-check: elke HTTP-respons < 500 telt als "bereikbaar" (login-redirects/401 zijn ook levend). */
    suspend fun checkUrl(clients: Clients, profile: ServerProfile, app: AppEntry): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        try {
            val http = clients.http(profile).newBuilder().followRedirects(true).callTimeout(6, java.util.concurrent.TimeUnit.SECONDS).build()
            http.newCall(Request.Builder().url(app.healthUrl()).get().build()).execute().use { it.code < 500 }
        } catch (e: Exception) { false }
    }
}
