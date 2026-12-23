package nl.serverhub.desktop

import nl.serverhub.ui.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import nl.serverhub.app.monitoring.HistoryMath
import nl.serverhub.app.serverapi.*

/** Onderdelen van het dashboard die je zelf aan en uit kunt zetten. */
private enum class Card(val label: String) { PROBLEMS("Warnings"), STATS("Processor, memory, storage and network"), CHART("Chart"), APPS("Favourite apps"), PROCESSES("Busiest programs"), DOCKER("Docker"), STORAGE("Storage"), DETAILS("About this server") }

@Composable
fun DashboardPage(conn: Conn) {
    val app = LocalApp.current; val m = conn.monitor; val s = m.system
    val hidden = app.prefs.dashHidden.split(',').toSet(); fun shows(c: Card) = c.name !in hidden
    fun toggle(c: Card) { app.prefs.dashHidden = (if (shows(c)) hidden + c.name else hidden - c.name).filter { it.isNotBlank() }.joinToString(",") }
    val procs = rememberLoader(conn) { conn.backend.processes(8) }; val conns = rememberLoader(conn) { conn.backend.connections().size }; val details = rememberLoader(conn) { conn.backend.systemDetails() }
    LaunchedEffect(conn) { while (true) { delay(6000); if (app.windowVisible) { procs.reload(true); conns.reload(true) } } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth - 56.dp; val wide = w > 860.dp
        Page(conn.profile.name, s?.let { listOf(it.os, it.hostname, "up ${Fmt.uptime(it.uptimeS)}").filter { x -> x.isNotBlank() }.joinToString("  ·  ") }, {
            Chip(when (m.online) { true -> "Online"; false -> "Offline"; null -> "Connecting" }, when (m.online) { true -> deck.ok; false -> deck.bad; null -> deck.faint }, when (m.online) { true -> Icons.Rounded.CheckCircle; false -> Icons.Rounded.CloudOff; null -> Icons.Rounded.Sync })
            IconBtn(Icons.Rounded.Refresh, "Refresh") { m.refresh(true) }
            MenuBtn(Icons.Rounded.Tune, "Choose what you see") { Card.entries.forEach { c -> MenuRow(c.label, checked = shows(c)) { toggle(c) } } }
        }) {
            if (s == null) { if (m.online != false) item { Loading("Reading your server…") }; return@Page }
            val problems = m.problems.filter { it.page != PageId.DASH }
            if (shows(Card.PROBLEMS) || shows(Card.STATS)) item("top") { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (shows(Card.PROBLEMS) && problems.isNotEmpty()) ProblemsCard(problems) { app.go(it) }
                if (!shows(Card.STATS)) return@Column
                val live = m.live.filter { it.up }.takeLast(60); val disk = s.disks.maxByOrNull { it.percent }
                val tiles = listOf(
                    Stat(Icons.Rounded.Memory, "Processor", Fmt.percent(s.cpuPercent), "${s.cpuCount} cores · load ${s.load.firstOrNull()?.let { "%.2f".format(java.util.Locale.US, it) } ?: "–"}" + (s.temperatureC?.let { " · ${it.toInt()} °C" } ?: ""), live.map { it.cpu }, 100.0, s.cpuPercent, PageId.SYSTEM),
                    Stat(Icons.Rounded.DeveloperBoard, "Memory", Fmt.percent(s.mem.percent), "${Fmt.bytes(s.mem.used)} of ${Fmt.bytes(s.mem.total)}", live.map { it.ram }, 100.0, s.mem.percent, PageId.SYSTEM),
                    Stat(Icons.Rounded.Storage, "Fullest disk", disk?.let { Fmt.percent(it.percent) } ?: "–", disk?.let { "${it.mount} · ${Fmt.bytes((it.total - it.used).coerceAtLeast(0))} free" }.orEmpty(), null, 100.0, disk?.percent ?: 0.0, PageId.STORAGE),
                    Stat(Icons.Rounded.SwapVert, "Network", "↓ ${Fmt.rate(s.net.rxRate)}", "↑ ${Fmt.rate(s.net.txRate)}" + (conns.state.orNull?.let { " · $it connections" } ?: ""), live.map { it.rx + it.tx }, null, null, PageId.SYSTEM))
                val cols = columnsFor(w, 230.dp).coerceAtMost(4).let { if (it == 3) 2 else it }
                tiles.chunked(cols).forEach { row -> Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) { row.forEach { t -> Box(Modifier.weight(1f).fillMaxHeight(), propagateMinConstraints = true) { StatTile(t) { app.go(t.page) } } } } }
            } }
            if (shows(Card.CHART)) item("chart") { ChartCard(m.live, m.history, app.prefs.dashChart.toIntOrNull() ?: 0) { app.prefs.dashChart = "$it" } }
            val favs = conn.apps.apps.filter { !it.hidden }.sortedWith(compareBy({ !it.favorite }, { -it.lastOpened })).take(12)
            val cards = buildList<@Composable () -> Unit> {
                if (shows(Card.APPS)) add { DashCard("Apps", Icons.Rounded.Apps, "All apps", { app.go(PageId.APPS) }) {
                    if (favs.isEmpty()) Muted(if (conn.apps.scanning) "Looking for apps on your server…" else "No apps found yet.") else AppStrip(conn, favs) } }
                if (shows(Card.PROCESSES)) add { DashCard("Busiest programs", Icons.Rounded.Speed, "All", { app.go(PageId.SYSTEM) }) { procs.Show { l -> l.take(7).forEach { p ->
                    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Text(p.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis); Box(Modifier.width(76.dp)) { Bar(p.cpu / s.cpuCount.coerceAtLeast(1), color = deck.accent, height = 5.dp) }; Text(Fmt.percent(p.cpu / s.cpuCount.coerceAtLeast(1)), Modifier.width(48.dp), color = deck.muted, textAlign = androidx.compose.ui.text.style.TextAlign.End, style = MaterialTheme.typography.bodySmall); Text(Fmt.percent(p.mem) + " mem", Modifier.width(66.dp), color = deck.faint, textAlign = androidx.compose.ui.text.style.TextAlign.End, style = MaterialTheme.typography.bodySmall) }
                } } } }
                if (shows(Card.DOCKER) && m.docker?.available == true) add { val c = m.docker!!.containers; val up = c.count { it.running }; DashCard("Docker", Icons.Rounded.ViewInAr, "Manage", { app.go(PageId.DOCKER) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("$up", style = MaterialTheme.typography.headlineLarge); Spacer(Modifier.width(10.dp)); Column { Text("containers running", fontWeight = FontWeight.Medium); Small(if (c.size > up) "${c.size - up} stopped" else "none stopped") } }
                    Spacer(Modifier.height(10.dp)); c.groupBy { it.project.ifBlank { "Other" } }.toList().sortedByDescending { it.second.size }.take(5).forEach { (p, l) -> Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) { Dot(if (l.all { it.running }) deck.ok else if (l.any { it.running }) deck.warn else deck.faint); Spacer(Modifier.width(9.dp)); Text(p, Modifier.weight(1f), maxLines = 1); Small("${l.count { it.running }}/${l.size}") } } } }
                if (shows(Card.STORAGE)) add { DashCard("Storage", Icons.Rounded.Storage, "Details", { app.go(PageId.STORAGE) }) { s.disks.sortedByDescending { it.percent }.take(6).forEach { d -> Column(Modifier.padding(vertical = 5.dp)) { Row { Text(d.mount, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis); Small("${Fmt.bytes(d.used)} of ${Fmt.bytes(d.total)}") }; Spacer(Modifier.height(5.dp)); Bar(d.percent) } } } }
                if (shows(Card.DETAILS)) add { DashCard("About this server", Icons.Rounded.Info, null, {}) {
                    val x = details.state.orNull
                    KV("System", s.os); KV("Kernel", s.kernel); if (x != null) { KV("Processor", x.cpuModel); if (x.machine.isNotBlank()) KV("Hardware", x.machine); if (x.virtualization.isNotBlank()) KV("Virtual machine", x.virtualization); if (x.addresses.isNotEmpty()) KV("Addresses", x.addresses.take(3).joinToString(", ")); if (x.bootTime.isNotBlank()) KV("Started", x.bootTime); if (x.packages > 0) KV("Packages", "${x.packages} installed") }
                    KV("Services running", "${s.servicesRunning}") } }
            }
            if (wide) items2(cards) else cards.forEachIndexed { i, c -> item("card$i") { c() } }
        }
    }
}

/** Twee kolommen naast elkaar. */
private fun androidx.compose.foundation.lazy.LazyListScope.items2(cards: List<@Composable () -> Unit>) = item("columns") {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { listOf(0, 1).forEach { side -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { cards.filterIndexed { i, _ -> i % 2 == side }.forEach { it() } } } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppStrip(conn: Conn, apps: List<nl.serverhub.app.model.AppEntry>) { val app = LocalApp.current
    BoxWithConstraints { val n = ((maxWidth + 4.dp) / 88.dp).toInt().coerceIn(2, 8)
        Column { apps.chunked(n).take(2).forEach { row -> Row { row.forEach { a -> Tip(if (conn.apps.online[a.id] == false) "${a.name} is not answering" else "Open ${a.name}") { RowItem(Modifier.width(84.dp), onClick = { conn.apps.open(a, app.toasts) }) { Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { Box { AppIcon(a, conn, 42.dp); if (conn.apps.online[a.id] == false) Dot(deck.bad, 10.dp, Modifier.align(Alignment.TopEnd).offset(3.dp, (-3).dp)) }; Spacer(Modifier.height(6.dp)); Text(a.name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) } } } } } } } }
}
