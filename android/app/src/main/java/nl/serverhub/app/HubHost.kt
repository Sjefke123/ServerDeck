package nl.serverhub.app

import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.navigation.NavHostController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.monitoring.ConnState
import nl.serverhub.app.monitoring.Snapshot
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.serverapi.ApiException
import nl.serverhub.app.serverapi.HubBackend
import nl.serverhub.ui.*

/** Koppelt de gedeelde schermen aan de Android-app. */
class HubHost(private val hub: HubApp, scope: CoroutineScope) : DeckHost {
    var nav: NavHostController? = null
    override val toasts = Toasts(scope)
    override val visible get() = hub.foreground
    override var intent by mutableStateOf<PageIntent?>(null)
    override fun go(page: PageId, intent: PageIntent?) { this.intent = intent; nav?.navigate(Routes.page(page)) { launchSingleTop = true } }
    override fun ownLog(): List<String> = hub.recentLog
    override fun openRestore() { nav?.navigate(Routes.CONFIG) { launchSingleTop = true } }
}

class HubLink(private val hub: HubApp, override val profile: ServerProfile, private val snap: State<Snapshot>, private val host: HubHost) : ServerLink {
    /** Alleen gebruiken als [ready]. */
    override val backend: HubBackend get() = hub.clients.hub(profile) ?: throw ApiException(401, "The login of this server is not saved.")
    val ready: Boolean get() = hub.clients.hub(profile) != null
    override val system get() = snap.value.system
    override val docker get() = snap.value.docker
    override val services get() = snap.value.services
    override fun refresh(slow: Boolean, updates: Boolean) { hub.appScope.launch { hub.monitor.refreshNow(updates) } }
    override fun openTerminal(title: String?, command: String?) { hub.clients.sshTarget(profile)?.let { hub.ssh.open(it, title, command) }; host.nav?.navigate(Routes.SSH) { launchSingleTop = true } }
    override fun upgradeStarted() = nl.serverhub.app.notifications.UpgradeWatcher.schedule(hub, profile.id)
    override fun updateProfile(p: ServerProfile) { hub.appScope.launch { hub.store.profiles.update { l -> l.map { if (it.id == p.id) p else it } } } }
}

/** null = nog nooit gelukt en nog bezig. */
fun ConnState.online(): Boolean? = when (this) { ConnState.ONLINE -> true; ConnState.OFFLINE -> false; else -> null }
fun Snapshot.problems(conn: ConnState): List<Problem> = Problems.of(conn.online(), error, system.takeIf { !fromCache }, docker, services, updates, backup?.status, reboot)
