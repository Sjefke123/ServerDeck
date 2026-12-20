package nl.serverhub.app.server

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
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
import nl.serverhub.app.dashboard.WidgetCard
import nl.serverhub.app.dashboard.WidgetData
import nl.serverhub.app.model.WidgetType
import nl.serverhub.app.serverapi.*
import nl.serverhub.app.ui.*

@Composable
fun ServerScreen(nav: NavHostController) {
    val profile by rememberActiveProfile()
    var tab by remember { mutableIntStateOf(0) }
    val titles = listOf("Monitoring", "Services", "Docker", "Systeem")
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text("Serverbeheer", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp, 8.dp))
        if (profile == null) { EmptyState(Icons.Rounded.Dns, "Geen server", "Voeg eerst een server toe."); return@Column }
        ScrollableTabRow(tab, containerColor = androidx.compose.ui.graphics.Color.Transparent, edgePadding = 8.dp) { titles.forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) } }
        when (tab) { 0 -> MonitoringTab(nav); 1 -> ServicesTab(); 2 -> DockerTab(); 3 -> SystemTab() }
    }
}

@Composable
private fun MonitoringTab(nav: NavHostController) {
    val hub = rememberHub(); val snap by hub.monitor.snapshot.collectAsState(); val history by hub.monitor.history.collectAsState(); val profile by rememberActiveProfile()
    val apps by hub.store.apps.flow.collectAsState(initial = emptyList()); val notifs by hub.store.notifHistory.flow.collectAsState(initial = emptyList())
    val procs = rememberLoader(profile?.id) { hub.clients.hub(profile!!)!!.processes(15) }
    val data = WidgetData(snap, history, apps, notifs, profile)
    val sys = snap.system
    LaunchedEffect(snap.time / 30_000) { procs.reload(true) }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!snap.serverReachable) item { ErrorBanner(snap.error ?: "Server niet bereikbaar") }
        item { WidgetCard(WidgetType.CPU, data, nav, {}) }
        item { WidgetCard(WidgetType.RAM, data, nav, {}) }
        item { WidgetCard(WidgetType.STORAGE, data, nav, {}) }
        item { WidgetCard(WidgetType.NETWORK, data, nav, {}) }
        if (sys != null) item {
            HubCard { Text("Systeeminformatie", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(6.dp))
                KeyValueRow("Hostnaam", sys.hostname); KeyValueRow("Besturingssysteem", sys.os); KeyValueRow("Kernel", sys.kernel); KeyValueRow("CPU-kernen", "${sys.cpuCount}")
                KeyValueRow("Uptime", Fmt.uptime(sys.uptimeS)); KeyValueRow("Temperatuur", sys.temperatureC?.let { "${"%.0f".format(it)} °C" } ?: "niet beschikbaar")
                KeyValueRow("Actieve services", "${sys.servicesRunning}"); KeyValueRow("Swap", if (sys.swap.total > 0) "${Fmt.bytes(sys.swap.used)} / ${Fmt.bytes(sys.swap.total)}" else "geen") }
        }
        item {
            HubCard { Text("Top processen", style = MaterialTheme.typography.titleMedium)
                when (val s = procs.state) {
                    is Load.Loading -> LoadingBox(); is Load.Err -> ErrorBanner(s.message)
                    is Load.Ok -> s.value.forEach { p -> Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(p.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis); Text("%.1f%% CPU".format(p.cpu), Modifier.width(84.dp), style = MaterialTheme.typography.labelSmall); Text("%.1f%% RAM".format(p.mem), Modifier.width(84.dp), style = MaterialTheme.typography.labelSmall) } }
                } }
        }
    }
}

@Composable
private fun ServicesTab() {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val profile by rememberActiveProfile()
    val loader = rememberLoader(profile?.id) { hub.clients.hub(profile!!)!!.services() }
    var msg by remember { mutableStateOf<String?>(null) }
    var logs by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    var confirm by remember { mutableStateOf<Pair<ServiceInfo, String>?>(null) }
    Column(Modifier.fillMaxSize()) {
        msg?.let { Box(Modifier.padding(16.dp, 8.dp)) { InfoBanner(it) } }
        when (val s = loader.state) {
            is Load.Loading -> LoadingBox()
            is Load.Err -> Column(Modifier.padding(16.dp)) { ErrorBanner(s.message, onRetry = { loader.reload() }) }
            is Load.Ok -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text("Alleen services uit de allowlist in /etc/serverhub/config.toml zijn beheerbaar.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (s.value.isEmpty()) item { EmptyState(Icons.Rounded.Settings, "Geen services geconfigureerd", "Voeg services toe onder [services] allow = [...] in config.toml.") }
                items(s.value, key = { it.name }) { sv ->
                    HubCard(contentPadding = PaddingValues(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(when (sv.active) { "active" -> Status.OK; "failed" -> Status.BAD; else -> Status.WARN }); Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) { Text(sv.name, style = MaterialTheme.typography.titleMedium); Text("${sv.active}/${sv.sub} · ${sv.enabled}${if (sv.description.isNotBlank()) " · " + sv.description else ""}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton({ confirm = sv to "start" }) { Text("Start") }; TextButton({ confirm = sv to "stop" }) { Text("Stop") }; TextButton({ confirm = sv to "restart" }) { Text("Herstart") }
                            TextButton({ scope.launch { logs = try { sv.name to hub.clients.hub(profile!!)!!.serviceLogs(sv.name).lines } catch (e: Exception) { sv.name to listOf("Fout: ${e.message}") } } }) { Text("Logs") }
                        }
                    }
                }
            }
        }
    }
    confirm?.let { (sv, action) ->
        ConfirmDialog("${action.replaceFirstChar { it.uppercase() }} ${sv.name}?", "Deze actie wordt op de server uitgevoerd en in het auditlog vastgelegd.", "Uitvoeren", action == "stop", {
            scope.launch { msg = try { hub.clients.hub(profile!!)!!.serviceAction(sv.name, action).message.ifBlank { "Uitgevoerd" } } catch (e: Exception) { "Mislukt: ${e.message}" }; loader.reload(true) }
        }, { confirm = null })
    }
    logs?.let { (n, lines) -> LogDialog("Logs: $n", lines) { logs = null } }
}

@Composable
fun LogDialog(title: String, lines: List<String>, onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text(title) }, text = {
        SelectionContainer { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState(), reverseScrolling = true).horizontalScroll(rememberScrollState())) {
            if (lines.isEmpty()) Text("(geen logregels)") else lines.forEach { Text(it, style = MonoStyle, softWrap = false) } } }
    }, confirmButton = { TextButton(onClose) { Text("Sluiten") } })
}

@Composable
private fun DockerTab() {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val profile by rememberActiveProfile()
    val loader = rememberLoader(profile?.id) { hub.clients.hub(profile!!)!!.docker() }
    var sub by remember { mutableIntStateOf(0) }
    val images = rememberLoader(profile?.id) { hub.clients.hub(profile!!)!!.dockerImages() }
    val volumes = rememberLoader(profile?.id) { hub.clients.hub(profile!!)!!.dockerVolumes() }
    var msg by remember { mutableStateOf<String?>(null) }
    var logs by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    var info by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirm by remember { mutableStateOf<Pair<ContainerInfo, String>?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("Containers", "Images", "Volumes").forEachIndexed { i, t -> PillChip(t, sub == i) { sub = i } } }
        msg?.let { Box(Modifier.padding(16.dp, 0.dp)) { InfoBanner(it) } }
        when (sub) {
            0 -> when (val s = loader.state) {
                is Load.Loading -> LoadingBox(); is Load.Err -> Column(Modifier.padding(16.dp)) { ErrorBanner(s.message, onRetry = { loader.reload() }) }
                is Load.Ok -> if (!s.value.available) Column(Modifier.padding(16.dp)) { InfoBanner("Docker niet beschikbaar: ${s.value.error.ifBlank { "niet geïnstalleerd of geen toegang" }}") }
                else LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (s.value.containers.isEmpty()) item { EmptyState(Icons.Rounded.ViewInAr, "Geen containers", "Er zijn geen containers op deze host.") }
                    items(s.value.containers, key = { it.id }) { c ->
                        HubCard(contentPadding = PaddingValues(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusDot(if (c.state == "running") Status.OK else if (c.state == "restarting") Status.WARN else Status.BAD); Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) { Text(c.name, style = MaterialTheme.typography.titleMedium); Text("${c.image} · ${c.status}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis); if (c.ports.isNotBlank()) Text(c.ports, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            }
                            Row { TextButton({ confirm = c to "start" }, enabled = c.state != "running") { Text("Start") }; TextButton({ confirm = c to "stop" }, enabled = c.state == "running") { Text("Stop") }; TextButton({ confirm = c to "restart" }) { Text("Herstart") } }
                            Row { TextButton({ scope.launch { logs = c.name to (try { hub.clients.hub(profile!!)!!.dockerLogs(c.id).lines } catch (e: Exception) { listOf("Fout: ${e.message}") }) } }) { Text("Logs") }
                                TextButton({ scope.launch { info = c.name to (try { hub.clients.hub(profile!!)!!.dockerInspect(c.id).json } catch (e: Exception) { "Fout: ${e.message}" }) } }) { Text("Info") } }
                        }
                    }
                }
            }
            1 -> when (val s = images.state) { is Load.Loading -> LoadingBox(); is Load.Err -> Column(Modifier.padding(16.dp)) { ErrorBanner(s.message) }
                is Load.Ok -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { items(s.value) { i -> HubCard(contentPadding = PaddingValues(12.dp)) { Text("${i.repository}:${i.tag}", style = MaterialTheme.typography.titleMedium); Text("${i.size} · ${i.created}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } } } }
            2 -> when (val s = volumes.state) { is Load.Loading -> LoadingBox(); is Load.Err -> Column(Modifier.padding(16.dp)) { ErrorBanner(s.message) }
                is Load.Ok -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { items(s.value) { v -> HubCard(contentPadding = PaddingValues(12.dp)) { Text(v.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("${v.driver} · ${v.mountpoint}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } } } }
        }
    }
    confirm?.let { (c, action) ->
        ConfirmDialog("${action.replaceFirstChar { it.uppercase() }} ${c.name}?", "De container wordt op de server aangepast; dit wordt in het auditlog vastgelegd.", "Uitvoeren", action == "stop", {
            scope.launch { msg = try { hub.clients.hub(profile!!)!!.dockerAction(c.id, action).message.ifBlank { "Uitgevoerd" } } catch (e: Exception) { "Mislukt: ${e.message}" }; loader.reload(true); hub.monitor.refreshNow() }
        }, { confirm = null })
    }
    logs?.let { (n, l) -> LogDialog("Logs: $n", l) { logs = null } }
    info?.let { (n, j) -> LogDialog("Info: $n", j.lines()) { info = null } }
}

@Composable
private fun SystemTab() {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val profile by rememberActiveProfile()
    val updates = rememberLoader(profile?.id) { hub.clients.hub(profile!!)!!.updates() }
    var confirm by remember { mutableStateOf<String?>(null) }
    var typed by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        msg?.let { InfoBanner(it) }
        HubCard {
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Updates", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f)); IconButton({ updates.reload() }) { Icon(Icons.Rounded.Refresh, "Controleren") } }
            when (val s = updates.state) {
                is Load.Loading -> LoadingBox(); is Load.Err -> ErrorBanner(s.message)
                is Load.Ok -> { val u = s.value
                    Text(if (u.count == 0) "Alles is bijgewerkt" else "${u.count} updates beschikbaar (${u.security} beveiliging)", style = MaterialTheme.typography.titleMedium, color = if (u.security > 0) Palette.warn else MaterialTheme.colorScheme.primary)
                    if (u.checkedAt > 0) Text("Pakketlijst van ${Fmt.ago((u.checkedAt * 1000).toLong())} (apt-lijst van de server)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    u.packages.take(25).forEach { Text("• $it", style = MonoStyle) }
                    if (u.count > 25) Text("… en ${u.count - 25} meer", style = MaterialTheme.typography.labelSmall)
                    Text("Installeren doe je bewust op de server (`apt upgrade`); SERVER HUB voert geen automatische upgrades uit.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        HubCard(accentBorder = false) {
            Text("Server-acties", style = MaterialTheme.typography.titleMedium)
            Text("Vereisen bevestiging. Worden in het auditlog vastgelegd. Na afsluiten kan de server alleen fysiek/via WoL weer aan.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ confirm = "reboot"; typed = "" }) { Icon(Icons.Rounded.RestartAlt, null); Spacer(Modifier.width(6.dp)); Text("Herstarten") }
                OutlinedButton({ confirm = "shutdown"; typed = "" }, colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Icon(Icons.Rounded.PowerSettingsNew, null); Spacer(Modifier.width(6.dp)); Text("Afsluiten") }
            }
        }
    }
    confirm?.let { action ->
        val word = if (action == "reboot") "REBOOT" else "SHUTDOWN"
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(if (action == "reboot") "Server herstarten?" else "Server afsluiten?") }, text = {
            Column { Text("Alle diensten op de server worden onderbroken. Typ $word om te bevestigen."); Spacer(Modifier.height(8.dp)); HubTextField(typed, { typed = it }, word) }
        }, confirmButton = { TextButton({
            scope.launch { msg = try { hub.clients.hub(profile!!)!!.power(action, word).message.ifBlank { "Opdracht verstuurd" } } catch (e: Exception) { "Mislukt: ${e.message}" } }; confirm = null
        }, enabled = typed == word) { Text("Uitvoeren", color = MaterialTheme.colorScheme.error) } }, dismissButton = { TextButton({ confirm = null }) { Text("Annuleren") } })
    }
}
