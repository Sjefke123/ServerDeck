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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.dashboard.WidgetCard
import nl.serverhub.app.dashboard.WidgetData
import nl.serverhub.app.model.WidgetType
import nl.serverhub.app.monitoring.HistoryMath
import nl.serverhub.app.serverapi.*
import nl.serverhub.app.ui.*

@Composable
fun ServerScreen(nav: NavHostController) {
    val profile by rememberActiveProfile()
    var tab by remember { mutableIntStateOf(0) }
    val titles = listOf("Monitoring", "Historie", "Opslag", "Versies", "Services", "Docker", "Systeem")
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text("Serverbeheer", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp, 8.dp))
        if (profile == null) { EmptyState(Icons.Rounded.Dns, "Geen server", "Voeg eerst een server toe."); return@Column }
        ScrollableTabRow(tab, containerColor = androidx.compose.ui.graphics.Color.Transparent, edgePadding = 8.dp) { titles.forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) } }
        when (tab) { 0 -> MonitoringTab(nav); 1 -> HistoryTab(); 2 -> StorageTab(); 3 -> VersionsTab(); 4 -> ServicesTab(); 5 -> DockerTab(); 6 -> SystemTab() }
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
    var upgrading by remember { mutableStateOf(false) }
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
                    Text("Installeren doe je bewust op de server (`apt upgrade`); ServerDeck voert geen automatische upgrades uit.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        HubCard {
            Text("Alles bijwerken", style = MaterialTheme.typography.titleMedium)
            Text("Voert `apt update` en `apt upgrade` uit op de server (kan enkele minuten duren). Bevestiging vereist; staat in het auditlog.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Button({ confirm = "upgrade"; typed = "" }, enabled = !upgrading) { if (upgrading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.SystemUpdate, null); Spacer(Modifier.width(6.dp)); Text(if (upgrading) "Bezig met updaten…" else "Server updaten") }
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
    if (confirm == "upgrade") ConfirmDialog("Server updaten?", "Alle beschikbare pakketupdates worden geïnstalleerd (apt upgrade). Diensten kunnen kort herstarten. Doorgaan?", "Updaten", false, {
        scope.launch { upgrading = true; msg = try { "Klaar:\n" + hub.clients.backend(profile!!)!!.upgradeServer().message } catch (e: Exception) { "Updaten mislukt: ${e.message}" }; upgrading = false; updates.reload(true) }
    }, { confirm = null })
    confirm?.takeIf { it != "upgrade" }?.let { action ->
        val word = if (action == "reboot") "REBOOT" else "SHUTDOWN"
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(if (action == "reboot") "Server herstarten?" else "Server afsluiten?") }, text = {
            Column { Text("Alle diensten op de server worden onderbroken. Typ $word om te bevestigen."); Spacer(Modifier.height(8.dp)); HubTextField(typed, { typed = it }, word) }
        }, confirmButton = { TextButton({
            scope.launch { msg = try { hub.clients.hub(profile!!)!!.power(action, word).message.ifBlank { "Opdracht verstuurd" } } catch (e: Exception) { "Mislukt: ${e.message}" } }; confirm = null
        }, enabled = typed == word) { Text("Uitvoeren", color = MaterialTheme.colorScheme.error) } }, dismissButton = { TextButton({ confirm = null }) { Text("Annuleren") } })
    }
}

@Composable
private fun StorageTab() {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val profile by rememberActiveProfile()
    val loader = rememberLoader(profile?.id) { hub.clients.backend(profile!!)!!.storage() }
    var path by remember { mutableStateOf("/") }
    var du by remember { mutableStateOf<Load<List<DirUsage>>?>(null) }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Row(verticalAlignment = Alignment.CenterVertically) { Text("Opslag", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f)); IconButton({ loader.reload() }) { Icon(Icons.Rounded.Refresh, "Vernieuwen") } } }
        when (val s = loader.state) {
            is Load.Loading -> item { LoadingBox() }
            is Load.Err -> item { ErrorBanner(s.message, onRetry = { loader.reload() }) }
            is Load.Ok -> {
                val st = s.value
                item { val total = st.filesystems.sumOf { it.total }; val used = st.filesystems.sumOf { it.used }
                    HubCard(accentBorder = true) { Text("Totaal", style = MaterialTheme.typography.titleMedium); Text("${Fmt.bytes(used)} van ${Fmt.bytes(total)} gebruikt", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                        Text("Vrij: ${Fmt.bytes(total - used)} · ${st.filesystems.size} bestandssystemen", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                item { SectionHeader("Bestandssystemen & mounts") }
                items(st.filesystems, key = { it.device + it.mount }) { f ->
                    HubCard(contentPadding = PaddingValues(12.dp)) {
                        Text(f.mount, style = MaterialTheme.typography.titleMedium)
                        Text("${f.device} · ${f.type}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LinearProgressIndicator(progress = { (f.percent / 100).toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(vertical = 6.dp).height(8.dp),
                            color = if (f.percent >= 90) Palette.bad else if (f.percent >= 75) Palette.warn else MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
                        Text("${Fmt.bytes(f.used)} / ${Fmt.bytes(f.total)} (${f.percent.toInt()}%) · vrij ${Fmt.bytes(f.total - f.used)}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (st.devices.isNotEmpty()) {
                    item { SectionHeader("Fysieke schijven & partities") }
                    items(st.devices.size) { i -> val d = st.devices[i]
                        Row(Modifier.fillMaxWidth().padding(start = (d.depth * 16).dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (d.depth == 0) Icons.Rounded.Storage else Icons.Rounded.SubdirectoryArrowRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) { Text("${d.name} · ${Fmt.bytes(d.size)}${if (d.depth == 0 && d.rotational != null) if (d.rotational == true) " · HDD" else " · SSD/NVMe" else ""}", style = MaterialTheme.typography.bodyMedium, fontWeight = if (d.depth == 0) FontWeight.SemiBold else FontWeight.Normal)
                                val sub = listOf(d.type, d.model, d.fstype, d.mountpoint).filter { it.isNotBlank() }.joinToString(" · "); if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        } }
                }
                if (st.docker.isNotEmpty()) {
                    item { SectionHeader("Docker-opslag") }
                    item { HubCard { st.docker.forEach { KeyValueRow(it.type, "${it.size} (${it.count}) · terug te winnen ${it.reclaimable}") } } }
                }
            }
        }
        item { SectionHeader("Wat neemt ruimte in? (mapgrootte)") }
        item { Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { HubTextField(path, { path = it }, "Map", placeholder = "/var/lib/docker") }; Spacer(Modifier.width(8.dp))
            Button({ du = Load.Loading; scope.launch { du = try { Load.Ok(hub.clients.backend(profile!!)!!.dirUsage(path.trim())) } catch (e: Exception) { Load.Err(e.message ?: "Mislukt") } } }) { Text("Meten") } } }
        item { when (val d = du) { null -> Text("Meet een map om de grootste submappen te zien (kan even duren).", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            is Load.Loading -> LoadingBox(); is Load.Err -> ErrorBanner(d.message)
            is Load.Ok -> if (d.value.isEmpty()) Text("Geen submappen of geen leesrechten.") else { val max = d.value.first().size.coerceAtLeast(1)
                HubCard { d.value.forEach { e -> Text("${Fmt.bytes(e.size)}  ${e.path}", style = MonoStyle); LinearProgressIndicator(progress = { e.size.toFloat() / max }, Modifier.fillMaxWidth().padding(bottom = 6.dp).height(4.dp)) } } } } }
    }
}

@Composable
private fun VersionsTab() {
    val hub = rememberHub(); val profile by rememberActiveProfile()
    val loader = rememberLoader(profile?.id) { hub.clients.backend(profile!!)!!.versions() }
    val scope = rememberCoroutineScope()
    var upd by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    upd?.let { n -> ConfirmDialog("$n bijwerken?", "De nieuwste image wordt opgehaald en de container opnieuw aangemaakt (alleen met Docker Compose automatisch). Data in volumes blijft behouden.", "Bijwerken", false, { scope.launch { busy = true; note = try { "$n: " + hub.clients.backend(profile!!)!!.updateContainer(n).message } catch (e: Exception) { "Bijwerken mislukt: ${e.message}" }; busy = false; loader.reload(true) } }, { upd = null }) }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        note?.let { n -> item { InfoBanner(n) } }
        item { Row(verticalAlignment = Alignment.CenterVertically) { Text("Versies & updates", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f)); IconButton({ loader.reload() }) { Icon(Icons.Rounded.Refresh, "Vernieuwen") } } }
        when (val s = loader.state) {
            is Load.Loading -> item { LoadingBox() }
            is Load.Err -> item { ErrorBanner(s.message, onRetry = { loader.reload() }) }
            is Load.Ok -> { val v = s.value
                item { HubCard { KeyValueRow("Besturingssysteem", v.os.ifBlank { "onbekend" }); KeyValueRow("Kernel", v.kernel); KeyValueRow("Docker", v.docker.ifBlank { "niet gevonden" }); if (v.compose.isNotBlank()) KeyValueRow("Docker Compose", v.compose) } }
                item { SectionHeader("Nieuwe versies beschikbaar (${v.upgrades.size})") }
                if (v.upgrades.isEmpty()) item { InfoBanner("Alle pakketten zijn bijgewerkt (volgens de laatste apt-lijst op de server).") }
                items(v.upgrades.sortedByDescending { it.security }, key = { it.name }) { u ->
                    HubCard(contentPadding = PaddingValues(12.dp), accentBorder = u.security) {
                        Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(u.name, style = MaterialTheme.typography.titleMedium); Text("${u.from} → ${u.to}", style = MonoStyle) }
                            if (u.security) Text("BEVEILIGING", style = MaterialTheme.typography.labelSmall, color = Palette.warn) }
                    } }
                item { SectionHeader("Containers: gebruikte versie") }
                if (v.containers.isEmpty()) item { Text("Geen containers.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(v.containers, key = { it.name }) { c ->
                    HubCard(contentPadding = PaddingValues(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { StatusDot(if (c.state == "running") Status.OK else Status.BAD); Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) { Text(c.name, style = MaterialTheme.typography.titleMedium); Text("${c.image}:${c.tag}${if (c.imageAge.isNotBlank()) " · image ${c.imageAge}" else ""}", style = MonoStyle)
                                TextButton({ upd = c.name }, contentPadding = PaddingValues(0.dp)) { Text("Bijwerken (pull + opnieuw starten)") }
                                if (c.tag == "latest") Text("Tag 'latest': controleer zelf of er een nieuwere image is (docker pull).", style = MaterialTheme.typography.labelSmall, color = Palette.warn) } } } }
                item { Text("Installeren van updates doe je bewust op de server; ServerDeck voert geen upgrades uit. Nieuwere Docker-images kunnen zonder registry-toegang niet automatisch worden gedetecteerd.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
private fun HistoryTab() {
    val hub = rememberHub(); val profile by rememberActiveProfile()
    val all by hub.store.metrics.flow.collectAsState(initial = emptyMap())
    val live by hub.monitor.history.collectAsState()
    var rangeH by remember { mutableIntStateOf(6) }
    var pos by remember { mutableFloatStateOf(1f) }
    var playing by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    val samples = remember(all, profile?.id, rangeH, live.size) { (all[profile?.id].orEmpty()).filter { it.t >= now - rangeH * 3600_000L } }
    val pts = remember(samples) { HistoryMath.downsample(samples, 120) }
    LaunchedEffect(playing) { if (playing) { if (pos >= 1f) pos = 0f; while (playing && pos < 1f) { kotlinx.coroutines.delay(60); pos = (pos + 0.01f).coerceAtMost(1f) }; playing = false } }
    val selIdx = if (pts.isEmpty()) -1 else (pos * (pts.size - 1)).toInt().coerceIn(0, pts.size - 1)
    val sel = pts.getOrNull(selIdx)
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(1, 6, 24).forEach { h -> PillChip("$h u", rangeH == h) { rangeH = h; pos = 1f } } } }
        if (samples.isEmpty()) { item { EmptyState(Icons.Rounded.Timeline, "Nog geen geschiedenis", "ServerDeck legt metingen vast zolang de app (of de achtergrondcontrole) draait. Kom straks terug.") }; return@LazyColumn }
        item {
            val up = HistoryMath.uptimePercent(samples)
            HubCard(accentBorder = true) {
                Text("Beschikbaarheid", style = MaterialTheme.typography.titleMedium)
                Text(up?.let { "%.1f%% online".format(it) } ?: "onbekend", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(8.dp)); UpDownBar(samples, now - rangeH * 3600_000L, now)
                Row(Modifier.fillMaxWidth()) { Text("${rangeH} u geleden", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f)); Text("nu", style = MaterialTheme.typography.labelSmall) }
                HistoryMath.segments(samples).filter { !it.up }.takeLast(3).forEach { Text("⛔ offline ${Fmt.time(it.from)} – ${Fmt.time(it.to)}", style = MaterialTheme.typography.labelSmall, color = Palette.bad) }
            }
        }
        item { HubCard { Text("CPU", style = MaterialTheme.typography.titleMedium); ScrubChart(pts.map { if (it.up) it.cpu else 0.0 }, 100.0, selIdx) } }
        item { HubCard { Text("RAM", style = MaterialTheme.typography.titleMedium); ScrubChart(pts.map { if (it.up) it.ram else 0.0 }, 100.0, selIdx) } }
        item { HubCard { Text("Netwerk", style = MaterialTheme.typography.titleMedium); ScrubChart(pts.map { it.rx + it.tx }, null, selIdx) } }
        item {
            HubCard(accentBorder = true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ playing = !playing }) { Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pauzeer" else "Afspelen") }
                    Slider(pos, { pos = it; playing = false }, Modifier.weight(1f))
                }
                if (sel != null) { Text(Fmt.time(sel.t), style = MaterialTheme.typography.titleMedium)
                    if (!sel.up) Text("Server was offline", color = Palette.bad) else { KeyValueRow("CPU", "%.0f%%".format(sel.cpu)); KeyValueRow("RAM", "%.0f%%".format(sel.ram)); KeyValueRow("Schijf", "%.0f%%".format(sel.disk)); KeyValueRow("Netwerk", "↓ ${Fmt.rate(sel.rx)}  ↑ ${Fmt.rate(sel.tx)}") } }
            }
        }
    }
}

@Composable
private fun UpDownBar(samples: List<nl.serverhub.app.serverapi.MetricSample>, from: Long, to: Long) {
    val seg = remember(samples) { HistoryMath.segments(samples) }
    val bg = MaterialTheme.colorScheme.surfaceContainerHighest
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(18.dp)) {
        drawRoundRect(bg, size = size, cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f, 8f))
        val span = (to - from).toFloat().coerceAtLeast(1f)
        seg.forEach { sgm -> val x1 = ((sgm.from - from) / span * size.width).coerceIn(0f, size.width); val x2 = (((sgm.to - from) / span * size.width).coerceIn(0f, size.width)).coerceAtLeast(x1 + 3f)
            drawRect(if (sgm.up) Palette.ok else Palette.bad, androidx.compose.ui.geometry.Offset(x1, 0f), androidx.compose.ui.geometry.Size((x2 - x1).coerceAtMost(size.width - x1), size.height)) }
    }
}

@Composable
private fun ScrubChart(values: List<Double>, max: Double?, marker: Int) {
    Box { LineChart(values, max = max)
        if (marker >= 0 && values.size > 1) { val c = MaterialTheme.colorScheme.primary
            androidx.compose.foundation.Canvas(Modifier.matchParentSize()) { val x = size.width * marker / (values.size - 1); drawLine(c, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), 3f) } } }
}
