package nl.serverhub.app.server

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import nl.serverhub.app.serverapi.ProcInfo
import nl.serverhub.app.ui.*

@Composable
fun SystemToolsTab() {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val profile by rememberActiveProfile()
    var sub by remember { mutableIntStateOf(0) }; var msg by remember { mutableStateOf<String?>(null) }; var kill by remember { mutableStateOf<ProcInfo?>(null) }
    val loader = rememberLoader(profile?.id, sub) {
        val b = hub.clients.hub(profile!!)!!
        when (sub) { 0 -> b.ports(); 1 -> b.connections(); 2 -> listOf(b.firewall()); else -> b.processes(30) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("Ports", "Connections", "Firewall", "Processes").forEachIndexed { i, t -> PillChip(t, sub == i, { sub = i; msg = null }) } }
        msg?.let { Box(Modifier.padding(16.dp, 0.dp)) { InfoBanner(it) } }
        when (val s = loader.state) {
            is Load.Loading -> LoadingBox()
            is Load.Err -> Column(Modifier.padding(16.dp)) { ErrorBanner(s.message, onRetry = { loader.reload() }) }
            is Load.Ok -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(s.value) { x ->
                    HubCard(contentPadding = PaddingValues(12.dp)) {
                        when (x) {
                            is nl.serverhub.app.serverapi.PortInfo -> { Text("${x.port} / ${x.proto}", style = MaterialTheme.typography.titleMedium); Text("${x.address} ${x.process}" + if (x.localOnly) " · this server only" else "", style = MaterialTheme.typography.labelSmall) }
                            is nl.serverhub.app.serverapi.ConnectionInfo -> { Text(x.peer, fontFamily = FontFamily.Monospace); Text("to ${x.local} ${x.process}", style = MaterialTheme.typography.labelSmall) }
                            is nl.serverhub.app.serverapi.FirewallInfo -> {
                                Text(if (x.tool.isBlank()) "Firewall status unknown" else "${x.tool}: ${if (x.active == true) "active" else "not active"}", style = MaterialTheme.typography.titleMedium)
                                if (x.note.isNotBlank()) Text(x.note)
                                x.rules.forEach { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall) }
                            }
                            is ProcInfo -> Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text(x.name); Text("pid ${x.pid} · ${x.user} · ${"%.1f".format(x.cpu)}% CPU", style = MaterialTheme.typography.labelSmall) }
                                TextButton({ kill = x }) { Text("Stop", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }
    kill?.let { p -> ConfirmDialog("Stop ${p.name} (pid ${p.pid})?", "Owned by ${p.user}. Stopping system processes can break your server. Administrator rights are used if needed.", "Stop", true,
        { scope.launch { msg = try { hub.clients.hub(profile!!)!!.killProcess(p.pid, false); "Signal sent to ${p.name}" } catch (e: Exception) { "Failed: ${e.message}" }; loader.reload(true) } }, { kill = null }) }
}

/** Docker-networks (kind 3) en statistieken (kind 4). */
@Composable
fun DockerExtras(kind: Int) {
    val hub = rememberHub(); val profile by rememberActiveProfile()
    val loader = rememberLoader(profile?.id, kind) { val b = hub.clients.hub(profile!!)!!; if (kind == 3) b.dockerNetworks() else b.dockerStats() }
    when (val s = loader.state) {
        is Load.Loading -> LoadingBox()
        is Load.Err -> Column(Modifier.padding(16.dp)) { ErrorBanner(s.message, onRetry = { loader.reload() }) }
        is Load.Ok -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { TextButton({ loader.reload() }) { Text("Refresh") } }
            items(s.value) { x -> HubCard(contentPadding = PaddingValues(12.dp)) {
                when (x) {
                    is nl.serverhub.app.serverapi.NetworkInfo -> { Text(x.name, style = MaterialTheme.typography.titleMedium); Text("${x.driver} · ${x.scope}", style = MaterialTheme.typography.labelSmall) }
                    is nl.serverhub.app.serverapi.ContainerStats -> { Text(x.name, style = MaterialTheme.typography.titleMedium); KeyValueRow("CPU", x.cpu); KeyValueRow("Memory", x.mem); KeyValueRow("Network", x.net); KeyValueRow("Disk", x.block) }
                }
            } }
        }
    }
}
