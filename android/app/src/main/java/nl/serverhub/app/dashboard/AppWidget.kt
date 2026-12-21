package nl.serverhub.app.dashboard

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.model.AppEntry
import nl.serverhub.app.model.WidgetConfig
import nl.serverhub.app.navigation.openApp
import nl.serverhub.app.serverapi.ContainerInfo
import nl.serverhub.app.ssh.SshParsers
import nl.serverhub.app.ui.*

object AppMatch {
    /** Koppelt een app aan de container die zijn poort publiceert (alleen op echte poort-overeenkomst, geen gokwerk). */
    fun container(app: AppEntry, containers: List<ContainerInfo>): ContainerInfo? {
        val port = app.port ?: runCatching { java.net.URI(app.url).port }.getOrDefault(-1).takeIf { it > 0 } ?: return null
        return containers.firstOrNull { port in SshParsers.hostPorts(it.ports) }
    }
}

/** Aangepaste widget voor één app en/of container: status, openen en (bij een container) start/stop/herstart. */
@Composable
fun AppWidget(w: WidgetConfig, d: WidgetData, nav: NavHostController, modifier: Modifier = Modifier) {
    val hub = rememberHub(); val scope = rememberCoroutineScope()
    val containers = d.snap.docker?.containers.orEmpty()
    val app = w.appId?.let { id -> d.apps.firstOrNull { it.id == id } }
    val c = if (w.container != null) containers.firstOrNull { it.name == w.container } else app?.let { AppMatch.container(it, containers) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    if (app == null && c == null) { HubCard(modifier) { Text(w.container ?: "App", style = MaterialTheme.typography.titleMedium); Text("Not found (anymore).", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }; return }
    val health = app?.let { d.snap.appHealth[it.id] }
    val running = c?.state == "running"
    val status = when { c != null -> if (running) Status.OK else Status.BAD; health == true -> Status.OK; health == false -> Status.BAD; else -> Status.UNKNOWN }
    HubCard(modifier, accentBorder = app?.favorite == true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (app != null) nl.serverhub.app.appmanager.AppIcon(app, 28.dp) else Icon(IconCatalog.get("docker"), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(8.dp))
            Text(app?.name ?: c!!.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)); StatusDot(status)
        }
        Text(listOfNotNull(c?.let { if (running) "Active" else it.state.ifBlank { "Stopped" } }, if (c == null) when (health) { true -> "Reachable"; false -> "Unreachable"; null -> null } else null, c?.status?.takeIf { running }).joinToString(" · ").ifBlank { app?.url.orEmpty() },
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        msg?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (app != null) FilledTonalButton({ openApp(hub, nav, app) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Open") }
            if (c != null) {
                if (running) { IconButton({ confirm = "stop" }) { Icon(Icons.Rounded.Stop, "Stop") }; IconButton({ confirm = "restart" }) { Icon(Icons.Rounded.RestartAlt, "Restart") } }
                else IconButton({ confirm = "start" }) { Icon(Icons.Rounded.PlayArrow, "Start") }
            }
        }
    }
    confirm?.let { a -> ConfirmDialog("${a.replaceFirstChar { it.uppercase() }} ${c!!.name}?", "The container is changed on the server via SSH (recorded in the audit log).", "Execute", a == "stop", {
        scope.launch { msg = try { d.profile?.let { hub.clients.backend(it)?.dockerAction(c.id, a) }; "Executed" } catch (e: Exception) { "Failed: ${e.message}" }; hub.monitor.refreshNow() }
    }, { confirm = null }) }
}
