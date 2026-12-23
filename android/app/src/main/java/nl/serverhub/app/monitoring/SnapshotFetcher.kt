package nl.serverhub.app.monitoring

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import nl.serverhub.app.Clients
import nl.serverhub.app.appmanager.AppHealth
import nl.serverhub.app.model.*
import nl.serverhub.app.serverapi.ApiException
import okhttp3.Request

/** Haalt een volledige snapshot op. Elke bron faalt afzonderlijk zodat één kapotte integratie de rest niet blokkeert. */
class SnapshotFetcher(private val clients: Clients) {
    suspend fun fetch(profile: ServerProfile, apps: List<AppEntry>, withSlow: Boolean = true, withUpdates: Boolean = withSlow): Snapshot = coroutineScope {
        val hub = clients.backend(profile)
        val now = System.currentTimeMillis()
        if (hub == null) return@coroutineScope Snapshot(now, false, "No login details set for this profile.")

        val sysD = async { runCatching { hub.system() } }
        val dockerD = async { if (withSlow) runCatching { hub.docker() }.getOrNull() else null }
        val svcD = async { if (withSlow) runCatching { hub.services() }.getOrNull() else null }
        val backupD = async { if (withSlow) runCatching { hub.backups() }.getOrNull() else null }
        val updD = async { if (withUpdates) runCatching { hub.updates() }.getOrNull() else null }
        val rebootD = async { if (withSlow) runCatching { hub.upgradeStatus().rebootRequired }.getOrDefault(false) else false }
        val monitored = apps.filter { it.monitoring && !it.hidden && it.profileId == profile.id }

        val sys = sysD.await()
        val reachable = sys.isSuccess
        val err = sys.exceptionOrNull()?.let { (it as? ApiException)?.message ?: it.message }
        val docker = dockerD.await()
        // appstatus kost één verbinding per app: alleen in de trage ronde
        val health = if (withSlow && reachable) AppHealth.check(monitored, docker?.takeIf { it.available }?.containers, true) else emptyMap()
        Snapshot(
            time = now, serverReachable = reachable, error = err, system = sys.getOrNull(),
            docker = docker, reboot = rebootD.await(), services = svcD.await(), backup = backupD.await(), updates = updD.await(),
            appHealth = health, appNames = monitored.associate { it.id to it.name },
        )
    }
}
