package nl.serverhub.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import nl.serverhub.app.serverapi.*

@Composable
fun SystemPage(conn: Conn) {
    var tab by remember { mutableStateOf(0) }
    val tabs: @Composable ColumnScope.() -> Unit = { Row(Modifier.padding(bottom = 14.dp)) { Segments(listOf("Programs", "Ports", "Connections", "Firewall", "Timers", "Information"), tab) { tab = it } } }
    when (tab) { 0 -> Processes(conn, tabs); 1 -> Ports(conn, tabs); 2 -> Connections(conn, tabs); 3 -> Firewall(conn, tabs); 4 -> Timers(conn, tabs); else -> Information(conn, tabs) }
}

@Composable
private fun Processes(conn: Conn, tabs: @Composable ColumnScope.() -> Unit) {
    val app = LocalApp.current; val scope = rememberCoroutineScope(); val l = rememberLoader(conn) { conn.backend.processes(150) }; var sort by remember { mutableStateOf(0) }; var query by remember { mutableStateOf("") }; var kill by remember { mutableStateOf<ProcInfo?>(null) }; val cores = conn.monitor.system?.cpuCount?.coerceAtLeast(1) ?: 1
    LaunchedEffect(conn) { while (true) { delay(4000); if (app.windowVisible) l.reload(true) } }
    Page("System", "Programs that are running now", { SearchBox(query, { query = it }, placeholder = "Search programs"); Segments(listOf("Processor", "Memory", "Name"), sort) { sort = it } }, header = tabs, gap = 0.dp) { show(l) { list ->
        val shown = list.filter { query.isBlank() || "${it.name} ${it.user} ${it.pid}".contains(query.trim(), true) }.let { x -> when (sort) { 0 -> x.sortedByDescending { it.cpu }; 1 -> x.sortedByDescending { it.mem }; else -> x.sortedBy { it.name.lowercase() } } }
        items(shown.size, { shown[it].pid }) { i -> val p = shown[i]; RowItem {
            Column(Modifier.weight(1f)) { Text(p.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis); Small("${p.user} · number ${p.pid}") }
            Box(Modifier.width(110.dp)) { Bar(p.cpu / cores, height = 5.dp) }; Text(Fmt.percent(p.cpu / cores), Modifier.width(58.dp), textAlign = TextAlign.End); Spacer(Modifier.width(18.dp))
            Box(Modifier.width(90.dp)) { Bar(p.mem, height = 5.dp, color = deck.info) }; Text("${p.mem}%", Modifier.width(62.dp), textAlign = TextAlign.End); Spacer(Modifier.width(10.dp)); IconBtn(Icons.Rounded.Close, "Stop this program", enabled = p.pid > 1) { kill = p }
        } }
    } }
    kill?.let { p -> var force by remember { mutableStateOf(false) }; DeckDialog("Stop ${p.name}?", { kill = null }, buttons = { OutlineButton("Cancel") { kill = null }; DangerButton(if (force) "Force stop" else "Stop") { kill = null; scope.act(app.toasts, "${p.name} was asked to stop", { l.reload(true) }) { conn.backend.killProcess(p.pid, force).message } } }) {
        Muted("This program belongs to ${p.user}. Stopping a system program can disturb your server.${if (p.user != conn.profile.sshUser) " Administrator rights are used, because it belongs to another user." else ""}"); CheckRow("Force it", force, hint = "Only if it does not react. Unsaved work in the program is lost.") { force = it } } }
}

@Composable
private fun Ports(conn: Conn, tabs: @Composable ColumnScope.() -> Unit) {
    var query by remember { mutableStateOf("") }; val l = rememberLoader(conn) { conn.backend.ports() }
    Page("System", "Where your server listens for connections", { SearchBox(query, { query = it }, placeholder = "Search ports"); IconBtn(Icons.Rounded.Refresh, "Refresh") { l.reload() } }, header = tabs, gap = 0.dp) { show(l) { list ->
        val shown = list.groupBy { Triple(it.port, it.proto, it.process) }.values.toList().filter { g -> query.isBlank() || "${g[0].port} ${g[0].process} ${g[0].address}".contains(query.trim(), true) }
        items(shown.size, { val p = shown[it][0]; "${p.port}${p.proto}${p.process}${p.address}" }) { i -> val g = shown[i]; val p = g[0]; val local = g.all { it.localOnly }
            RowItem { Text("${p.port}", Modifier.width(76.dp), fontFamily = Mono, fontWeight = FontWeight.Bold); Box(Modifier.width(64.dp)) { Small(p.proto.uppercase()) }; Column(Modifier.weight(1f)) { Text(p.process.ifBlank { "Unknown program" }, color = if (p.process.isBlank()) deck.faint else deck.text); Small(g.map { it.address }.distinct().joinToString(", ")) }; if (local) Chip("This server only") else Chip("Reachable from outside", deck.warn, Icons.Rounded.Public) } }
        item { Small("“Reachable from outside” means the server accepts connections from other devices; your router or firewall can still block them.", Modifier.padding(top = 10.dp)) }
    } }
}

@Composable
private fun Connections(conn: Conn, tabs: @Composable ColumnScope.() -> Unit) {
    val app = LocalApp.current; val l = rememberLoader(conn) { conn.backend.connections() }; LaunchedEffect(conn) { while (true) { delay(5000); if (app.windowVisible) l.reload(true) } }
    Page("System", l.state.orNull?.let { "${it.size} active connections" }, header = tabs, gap = 0.dp) { show(l) { list -> if (list.isEmpty()) item { Empty(Icons.Rounded.Hub, "No connections", "Nobody is connected right now.") }
        items(list.size) { i -> val c = list[i]; RowItem { Code(c.peer, Modifier.weight(1f)); Icon(Icons.Rounded.ArrowForward, null, Modifier.size(16.dp), tint = deck.faint); Spacer(Modifier.width(14.dp)); Code(c.local, Modifier.weight(1f), deck.muted); Small(c.process.ifBlank { "–" }, Modifier.width(150.dp)) } } } }
}

@Composable
private fun Firewall(conn: Conn, tabs: @Composable ColumnScope.() -> Unit) {
    val l = rememberLoader(conn) { conn.backend.firewall() }
    Page("System", "The firewall decides which connections are let in", { IconBtn(Icons.Rounded.Refresh, "Refresh") { l.reload() } }, header = tabs) { show(l) { f ->
        item { Panel(Modifier.fillMaxWidth()) { Row(verticalAlignment = Alignment.CenterVertically) { val c = when (f.active) { true -> deck.ok; false -> deck.warn; null -> deck.faint }; Icon(if (f.active == true) Icons.Rounded.GppGood else Icons.Rounded.GppMaybe, null, Modifier.size(30.dp), tint = c); Spacer(Modifier.width(14.dp)); Column { Title(if (f.tool.isBlank()) (if (f.active == null) "Status unknown" else "No firewall found") else "${f.tool} is ${if (f.active == true) "on" else "off"}"); Small(f.note.ifBlank { "ServerDeck only shows the rules; it does not change them." }) } } } }
        if (f.rules.isNotEmpty()) item { Panel(Modifier.fillMaxWidth()) { f.rules.forEach { Code(it, maxLines = 2) } } }
    } }
}

@Composable
private fun Timers(conn: Conn, tabs: @Composable ColumnScope.() -> Unit) {
    val l = rememberLoader(conn) { conn.backend.timers() }
    Page("System", "Tasks your server starts by itself", header = tabs, gap = 0.dp) { show(l) { list -> if (list.isEmpty()) item { Empty(Icons.Rounded.Schedule, "No timers", "This server has no systemd timers.") }
        items(list.size) { i -> val t = list[i]; RowItem { Icon(Icons.Rounded.Schedule, null, Modifier.size(18.dp), tint = deck.accent); Spacer(Modifier.width(13.dp)); Column(Modifier.weight(1f)) { Text(t.name, fontWeight = FontWeight.Medium); Small("Starts ${t.runs}") }; Column(horizontalAlignment = Alignment.End) { Text(if (t.next.isBlank()) "Not planned" else "Next: ${t.next}", color = deck.muted); Small(if (t.last.isBlank()) "Has not run yet" else "Last run ${t.last}") } } } } }
}

@Composable
private fun Information(conn: Conn, tabs: @Composable ColumnScope.() -> Unit) {
    val l = rememberLoader(conn) { conn.backend.systemDetails() }; val s = conn.monitor.system
    Page("System", "About this server", header = tabs) { show(l) { d ->
        item { Panel(Modifier.fillMaxWidth()) { Title("System"); Spacer(Modifier.height(8.dp)); KV("Name", s?.hostname.orEmpty()); KV("Operating system", s?.os.orEmpty()); KV("Kernel", s?.kernel.orEmpty()); KV("Architecture", d.arch); KV("Started", d.bootTime); KV("Time zone", d.timezone); if (d.packages > 0) KV("Installed packages", "${d.packages}") } }
        item { Panel(Modifier.fillMaxWidth()) { Title("Hardware"); Spacer(Modifier.height(8.dp)); KV("Processor", d.cpuModel); KV("Cores", "${s?.cpuCount ?: "–"}"); KV("Memory", s?.let { Fmt.bytes(it.mem.total) }.orEmpty()); KV("Swap", s?.let { if (it.swap.total > 0) "${Fmt.bytes(it.swap.used)} of ${Fmt.bytes(it.swap.total)}" else "None" }.orEmpty()); if (d.machine.isNotBlank()) KV("Machine", d.machine); if (d.virtualization.isNotBlank()) KV("Virtualization", d.virtualization); KV("Temperature", s?.temperatureC?.let { "${it.toInt()} °C" } ?: "Not available") } }
        item { Panel(Modifier.fillMaxWidth()) { Title("Network and users"); Spacer(Modifier.height(8.dp)); KV("Addresses", d.addresses.joinToString("\n"), true); KV("Logged in now", d.users.joinToString("\n").ifBlank { "Nobody else" }) } }
    } }
}
