package nl.serverhub.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.serverhub.app.serverapi.*
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** Bestandskiezer van het besturingssysteem. */
fun pickFile(title: String, save: Boolean = false, name: String = ""): File? {
    val d = FileDialog(null as Frame?, title, if (save) FileDialog.SAVE else FileDialog.LOAD); if (name.isNotBlank()) d.file = name
    d.isVisible = true
    return d.file?.let { File(d.directory, it) }
}

@Composable
fun Page(title: String, actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) { Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium); actions() }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

object Warnings {
    fun of(s: SystemInfo): List<String> = buildList {
        if (s.cpuPercent >= 90) add("CPU usage is ${s.cpuPercent.toInt()}%")
        if (s.mem.percent >= 90) add("Memory is ${s.mem.percent.toInt()}% full")
        s.disks.filter { it.percent >= 90 }.forEach { add("Disk ${it.mount} is ${it.percent.toInt()}% full") }
        s.temperatureC?.takeIf { it >= 80 }?.let { add("Temperature is ${it.toInt()} °C") }
    }
}

@Composable
fun DashboardScreen(conn: Conn) {
    var sys by remember { mutableStateOf<SystemInfo?>(null) }; var err by remember { mutableStateOf<String?>(null) }
    val hist = remember { mutableStateListOf<SystemInfo>() }
    LaunchedEffect(conn) {
        while (true) {
            try { val s = conn.backend.system(); sys = s; hist.add(s); if (hist.size > 120) hist.removeAt(0); err = null } catch (e: Exception) { err = e.message }
            delay(5000)
        }
    }
    val upd = rememberLoader(conn) { conn.backend.updates() }
    var extra by remember { mutableStateOf<List<String>>(emptyList()) }; var customize by remember { mutableStateOf(false) }
    var charts by remember { mutableStateOf(conn.store.setting("dash.charts", "true") == "true") }; var disks by remember { mutableStateOf(conn.store.setting("dash.disks", "true") == "true") }
    // diensten, containers en back-up: minder vaak, dat kost meer
    LaunchedEffect(conn) {
        while (true) {
            val w = ArrayList<String>()
            runCatching { conn.backend.services().filter { it.active == "failed" }.forEach { w += "Service failed: ${it.name}" } }
            runCatching { conn.backend.docker().containers.filter { it.state == "restarting" || it.state == "dead" }.forEach { w += "Container ${it.state}: ${it.name}" } }
            runCatching { if (conn.profile.backupDir.isNotBlank() && conn.backend.backups().status.state == "failed") w += "The last server backup failed" }
            runCatching { if (conn.backend.upgradeStatus().rebootRequired) w += "The server needs a reboot to finish updates" }
            extra = w; delay(60_000)
        }
    }
    Page("Dashboard", { Box { IconButton({ customize = true }) { Icon(Icons.Rounded.Tune, "Customize") }
        DropdownMenu(customize, { customize = false }) {
            DropdownMenuItem({ Text((if (charts) "✓ " else "") + "Charts") }, { charts = !charts; conn.store.setSetting("dash.charts", charts.toString()) })
            DropdownMenuItem({ Text((if (disks) "✓ " else "") + "Storage") }, { disks = !disks; conn.store.setSetting("dash.disks", disks.toString()) })
        } } }) {
        err?.let { ErrorBox(it) }
        val warnings = (sys?.let { Warnings.of(it) } ?: emptyList()) + extra
        if (warnings.isNotEmpty()) Panel(Modifier.fillMaxWidth(), accent = true) { Text("Warnings", style = MaterialTheme.typography.titleMedium); warnings.forEach { Row(verticalAlignment = Alignment.CenterVertically) { Dot(Warn, 8); Spacer(Modifier.width(8.dp)); Text(it) } } }
        val s = sys
        if (s == null && err == null) Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        if (s != null) {
            Panel(Modifier.fillMaxWidth(), accent = true) {
                Row(verticalAlignment = Alignment.CenterVertically) { Dot(Ok, 14); Spacer(Modifier.width(10.dp)); Column { Text("Online", style = MaterialTheme.typography.titleLarge); Text("${s.hostname} · ${s.os}", color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) { Gauge(s.cpuPercent, "CPU", 110); Gauge(s.mem.percent, "RAM", 110); Gauge(s.disks.maxOfOrNull { it.percent } ?: 0.0, "Disk", 110) }
                Spacer(Modifier.height(12.dp))
                KV("Uptime", Fmt.uptime(s.uptimeS)); KV("Kernel", s.kernel); KV("CPU cores", "${s.cpuCount}  ·  load ${s.load.joinToString(" ") { "%.2f".format(it) }}")
                KV("Memory", "${Fmt.bytes(s.mem.used)} / ${Fmt.bytes(s.mem.total)}"); s.temperatureC?.let { KV("Temperature", "%.0f °C".format(it)) }
                KV("Network", "↓ ${Fmt.rate(s.net.rxRate)}   ↑ ${Fmt.rate(s.net.txRate)}"); KV("Active services", "${s.servicesRunning}")
                if (s.dockerTotal != null) KV("Docker", "${s.dockerRunning} / ${s.dockerTotal} running")
            }
            if (charts) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Panel(Modifier.weight(1f)) { Text("CPU", style = MaterialTheme.typography.titleMedium); if (hist.size < 2) Text("Collecting…", color = MaterialTheme.colorScheme.onSurfaceVariant); LineChart(hist.map { it.cpuPercent }, max = 100.0) }
                Panel(Modifier.weight(1f)) { Text("RAM", style = MaterialTheme.typography.titleMedium); LineChart(hist.map { it.mem.percent }, max = 100.0) }
                Panel(Modifier.weight(1f)) { Text("Network", style = MaterialTheme.typography.titleMedium); LineChart(hist.map { it.net.rxRate + it.net.txRate }) }
            }
            if (disks) Panel(Modifier.fillMaxWidth()) { Text("Storage", style = MaterialTheme.typography.titleMedium); s.disks.forEach { d -> Text("${d.mount}  ·  ${Fmt.bytes(d.used)} / ${Fmt.bytes(d.total)}", Modifier.padding(top = 6.dp)); Bar(d.percent) } }
            (upd.state as? Load.Ok)?.value?.takeIf { it.count > 0 }?.let { u -> InfoBox("${u.count} package updates available on the server (${u.security} security) — see the Updates tab.") }
        }
    }
}

@Composable
fun DockerScreen(conn: Conn) {
    var tab by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.padding(start = 24.dp, top = 12.dp)) { Tabs(listOf("Containers", "Images", "Volumes", "Networks", "Statistics"), tab) { tab = it } }
        Box(Modifier.weight(1f)) { if (tab == 0) ContainersScreen(conn) else DockerResources(conn, tab) }
    }
}

@Composable
private fun DockerResources(conn: Conn, tab: Int) {
    val scope = rememberCoroutineScope(); var msg by remember { mutableStateOf<String?>(null) }; var remove by remember { mutableStateOf<ImageInfo?>(null) }
    val l = rememberLoader(conn, tab) {
        when (tab) { 1 -> conn.backend.dockerImages(); 2 -> conn.backend.dockerVolumes(); 3 -> conn.backend.dockerNetworks(); else -> conn.backend.dockerStats() }
    }
    LaunchedEffect(l) { if (tab == 4) while (true) { delay(5000); l.reload(true) } }
    Page("Docker", { IconButton({ l.reload() }) { Icon(Icons.Rounded.Refresh, "Refresh") } }) {
        msg?.let { InfoBox(it) }
        l.Show { list ->
            if (list.isEmpty()) InfoBox("Nothing to show. Docker may not be installed, or there is nothing of this kind.")
            list.forEach { x -> Panel(Modifier.fillMaxWidth()) {
                when (x) {
                    is ImageInfo -> Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("${x.repository}:${x.tag}", style = MaterialTheme.typography.titleMedium); Text("${x.size} · ${x.created}", color = MaterialTheme.colorScheme.onSurfaceVariant) }; TextButton({ remove = x }) { Text("Remove", color = MaterialTheme.colorScheme.error) } }
                    is VolumeInfo -> { Text(x.name, style = MaterialTheme.typography.titleMedium); Text("${x.driver} · ${x.mountpoint}", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    is NetworkInfo -> { Text(x.name, style = MaterialTheme.typography.titleMedium); Text("${x.driver} · ${x.scope}", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    is ContainerStats -> { Text(x.name, style = MaterialTheme.typography.titleMedium); KV("CPU", x.cpu); KV("Memory", "${x.mem} (${x.memPercent})"); KV("Network", x.net); KV("Disk", x.block) }
                }
            } }
        }
    }
    remove?.let { i -> ConfirmDialog("Remove image ${i.repository}:${i.tag}?", "Docker refuses if a container still uses it. It can be downloaded again later.", "Remove", true,
        { scope.launch { msg = try { conn.backend.dockerRemoveImage(i.id); "Removed" } catch (e: Exception) { "Not removed: ${e.message}" }; l.reload(true) } }, { remove = null }) }
}

@Composable
private fun ContainersScreen(conn: Conn) {
    val scope = rememberCoroutineScope()
    val l = rememberLoader(conn) { conn.backend.docker() }
    var msg by remember { mutableStateOf<String?>(null) }; var logs by remember { mutableStateOf<Pair<String, List<String>>?>(null) }; var confirm by remember { mutableStateOf<Pair<ContainerInfo, String>?>(null) }
    Page("Docker", { IconButton({ l.reload() }) { Icon(Icons.Rounded.Refresh, "Refresh") } }) {
        msg?.let { InfoBox(it) }
        l.Show { d ->
            if (!d.available) InfoBox("Docker not available: ${d.error.ifBlank { "not installed or no access" }}")
            val byProject = d.containers.groupBy { it.project }
            (byProject.filterKeys { it.isNotBlank() }.toSortedMap().map { it.key to it.value } + (byProject[""]?.let { listOf("" to it) } ?: emptyList())).forEach { (proj, list) ->
                if (proj.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(8.dp)); Text("$proj · ${list.size} containers", style = MaterialTheme.typography.titleMedium) }
                list.forEach { c ->
                    Panel(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Dot(if (c.state == "running") Ok else if (c.state == "restarting") Warn else Bad); Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) { Text(c.name, style = MaterialTheme.typography.titleMedium); Text("${c.image} · ${c.status}", color = MaterialTheme.colorScheme.onSurfaceVariant); if (c.ports.isNotBlank()) Text(c.ports, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall) }
                            TextButton({ confirm = c to "start" }, enabled = c.state != "running") { Text("Start") }; TextButton({ confirm = c to "stop" }, enabled = c.state == "running") { Text("Stop") }; TextButton({ confirm = c to "restart" }) { Text("Restart") }
                            TextButton({ scope.launch { logs = c.name to (runCatching { conn.backend.dockerLogs(c.id, 300).lines }.getOrElse { listOf("Error: ${it.message}") }) } }) { Text("Logs") }
                        }
                    }
                }
            }
        }
    }
    confirm?.let { (c, a) -> ConfirmDialog("${a.replaceFirstChar { it.uppercase() }} ${c.name}?", "Executed on the server over SSH and recorded in the audit log.", "Execute", a == "stop", { scope.launch { msg = try { conn.backend.dockerAction(c.id, a); "${c.name}: $a done" } catch (e: Exception) { "Failed: ${e.message}" }; l.reload(true) } }, { confirm = null }) }
    logs?.let { (n, ls) -> LogDialog("Logs: $n", ls) { logs = null } }
}

@Composable
fun ServicesScreen(conn: Conn) {
    val scope = rememberCoroutineScope()
    val l = rememberLoader(conn) { conn.backend.services() }
    var msg by remember { mutableStateOf<String?>(null) }; var logs by remember { mutableStateOf<Pair<String, List<String>>?>(null) }; var confirm by remember { mutableStateOf<Pair<ServiceInfo, String>?>(null) }
    Page("Services", { IconButton({ l.reload() }) { Icon(Icons.Rounded.Refresh, "Refresh") } }) {
        msg?.let { InfoBox(it) }
        l.Show { list -> list.forEach { sv ->
            Panel(Modifier.fillMaxWidth()) { Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(when (sv.active) { "active" -> Ok; "failed" -> Bad; else -> Warn }); Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) { Text(sv.name, style = MaterialTheme.typography.titleMedium); Text("${sv.active}/${sv.sub} · ${sv.enabled}${if (sv.description.isNotBlank()) " · " + sv.description else ""}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall) }
                TextButton({ confirm = sv to "start" }) { Text("Start") }; TextButton({ confirm = sv to "stop" }) { Text("Stop") }; TextButton({ confirm = sv to "restart" }) { Text("Restart") }
                TextButton({ scope.launch { logs = sv.name to (runCatching { conn.backend.serviceLogs(sv.name, 300).lines }.getOrElse { listOf("Error: ${it.message}") }) } }) { Text("Logs") }
            } }
        } }
    }
    confirm?.let { (sv, a) -> ConfirmDialog("${a.replaceFirstChar { it.uppercase() }} ${sv.name}?", "Needs sudo on the server; recorded in the audit log.", "Execute", a == "stop", { scope.launch { msg = try { conn.backend.serviceAction(sv.name, a); "${sv.name}: $a done" } catch (e: Exception) { "Failed: ${e.message}" }; l.reload(true) } }, { confirm = null }) }
    logs?.let { (n, ls) -> LogDialog("Logs: $n", ls) { logs = null } }
}

@Composable
fun StorageScreen(conn: Conn) {
    val l = rememberLoader(conn) { conn.backend.storage() }
    var path by remember { mutableStateOf("/") }; var du by remember { mutableStateOf<Load<List<DirUsage>>?>(null) }; val scope = rememberCoroutineScope()
    Page("Storage", { IconButton({ l.reload() }) { Icon(Icons.Rounded.Refresh, "Refresh") } }) {
        l.Show { st ->
            val (total, used) = StorageMath.totals(st.filesystems, st.pools)
            Panel(Modifier.fillMaxWidth(), accent = true) { Text("Total", style = MaterialTheme.typography.titleMedium); Text("${Fmt.bytes(used)} of ${Fmt.bytes(total)} used", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary); Text("Free: ${Fmt.bytes((total - used).coerceAtLeast(0))}", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (st.pools.isNotEmpty()) { Section("ZFS pools"); st.pools.forEach { p -> Panel(Modifier.fillMaxWidth()) { Row { Text(p.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); Text(p.health, color = if (p.health == "ONLINE") Ok else Bad) }; Bar(p.percent, Modifier.padding(vertical = 6.dp)); Text("${Fmt.bytes(p.alloc)} / ${Fmt.bytes(p.size)} (${p.percent.toInt()}%)") } } }
            Section("Filesystems & mounts")
            st.filesystems.forEach { f -> Panel(Modifier.fillMaxWidth()) { Text(f.mount, style = MaterialTheme.typography.titleMedium); Text("${f.device} · ${f.type}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                if (f.type == "zfs") Text("${Fmt.bytes(f.used)} used · shares the free space of pool ${f.device.substringBefore('/')}", Modifier.padding(top = 4.dp)) else { Bar(f.percent, Modifier.padding(vertical = 6.dp)); Text("${Fmt.bytes(f.used)} / ${Fmt.bytes(f.total)} (${f.percent.toInt()}%) · free ${Fmt.bytes(f.total - f.used)}") } } }
            if (st.devices.isNotEmpty()) { Section("Physical disks & partitions"); Panel(Modifier.fillMaxWidth()) { st.devices.forEach { d -> Text("${"    ".repeat(d.depth)}${d.name} · ${Fmt.bytes(d.size)} · ${listOf(d.type, d.model, d.fstype, d.mountpoint).filter { it.isNotBlank() }.joinToString(" · ")}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } } }
            if (st.docker.isNotEmpty()) { Section("Docker storage"); Panel(Modifier.fillMaxWidth()) { st.docker.forEach { KV(it.type, "${it.size} (${it.count}) · reclaimable ${it.reclaimable}") } } }
        }
        Section("What takes up space?")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(path, { path = it }, Modifier.weight(1f), label = { Text("Folder") }, singleLine = true)
            Button({ du = Load.Loading; scope.launch { du = try { Load.Ok(conn.backend.dirUsage(path.trim())) } catch (e: Exception) { Load.Err(e.message ?: "Failed") } } }) { Text("Measure") }
        }
        when (val d = du) { is Load.Loading -> CircularProgressIndicator(); is Load.Err -> ErrorBox(d.message)
            is Load.Ok -> { val max = d.value.firstOrNull()?.size ?: 1L; Panel(Modifier.fillMaxWidth()) { d.value.forEach { e -> Text("${Fmt.bytes(e.size)}  ${e.path}", fontFamily = FontFamily.Monospace); Bar(e.size * 100.0 / max.coerceAtLeast(1), Modifier.padding(bottom = 6.dp)) } } }
            null -> {} }
    }
}
