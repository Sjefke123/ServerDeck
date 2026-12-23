package nl.serverhub.app.server

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import nl.serverhub.app.monitoring.HistoryMath
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.problems
import nl.serverhub.app.ui.*
import nl.serverhub.ui.*

private class Tile(val title: String, val icon: ImageVector, val route: String, val sub: String, val alert: Color? = null)

/** Overzicht van alles wat je op de server kunt doen, met meteen de stand van zaken. */
@Composable
fun ServerScreen(nav: NavHostController) {
    val hub = rememberHub(); val snap by hub.monitor.snapshot.collectAsState(); val conn by hub.monitor.conn.collectAsState(); val profile by rememberActiveProfile(); val s = snap.system; val d = snap.docker
    val bad = snap.services.orEmpty().count { it.active == "failed" }; val stuck = snap.problems(conn).count { it.page == PageId.DOCKER }
    val tiles = listOf(
        Tile("Docker", PageId.DOCKER.icon, Routes.page(PageId.DOCKER), if (d == null) "Containers and images" else if (!d.available) "Not available" else "${d.containers.count { it.running }} of ${d.containers.size} running", if (stuck > 0) deck.warn else null),
        Tile("Services", PageId.SERVICES.icon, Routes.page(PageId.SERVICES), if (bad > 0) "$bad failed" else snap.services?.let { l -> "${l.count { it.active == "active" }} running" } ?: "Start, stop, restart", if (bad > 0) deck.bad else null),
        Tile("Updates", PageId.UPDATES.icon, Routes.page(PageId.UPDATES), snap.updates?.let { if (it.count == 0) "Up to date" else "${it.count} waiting" } ?: "Keep your server up to date", if ((snap.updates?.security ?: 0) > 0) deck.warn else null),
        Tile("Storage", PageId.STORAGE.icon, Routes.page(PageId.STORAGE), s?.disks?.maxByOrNull { it.percent }?.let { "Fullest disk ${Fmt.percent(it.percent)}" } ?: "Disks and folders", if ((s?.disks?.maxOfOrNull { it.percent } ?: 0.0) >= 90) deck.bad else null),
        Tile("Files", PageId.FILES.icon, Routes.FILES, "Browse, edit, up- and download"), Tile("Terminal", PageId.TERMINAL.icon, Routes.SSH, "Type commands"),
        Tile("System", PageId.SYSTEM.icon, Routes.page(PageId.SYSTEM), "Programs, ports, firewall"), Tile("Backups", PageId.BACKUPS.icon, Routes.page(PageId.BACKUPS), when (snap.backup?.status?.state) { "ok" -> "Last one went well"; "failed" -> "Last one failed"; "running" -> "Busy now"; else -> "Make and restore copies" }, if (snap.backup?.status?.state == "failed") deck.bad else null),
        Tile("Logs", PageId.LOGS.icon, Routes.page(PageId.LOGS), "Follow live, find errors"), Tile("History", Icons.Rounded.ShowChart, Routes.HISTORY, "The last 24 hours"),
    )
    BoxWithConstraints(Modifier.fillMaxSize()) { val cols = columnsFor(maxWidth - sidePadding * 2, 156.dp, 10.dp)
        Page("Server", profile?.name) { grid(tiles, cols, { it.title }, 10.dp) { t -> Panel(Modifier.fillMaxWidth().heightIn(min = 116.dp), onClick = { nav.navigate(t.route) }, padding = PaddingValues(15.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(t.icon, null, Modifier.size(24.dp), tint = deck.accent); Spacer(Modifier.weight(1f)); if (t.alert != null) Dot(t.alert, 9.dp) }
            Spacer(Modifier.height(14.dp)); Text(t.title, style = MaterialTheme.typography.titleMedium); Text(t.sub, color = t.alert ?: deck.muted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        } } }
    }
}

@Composable
fun HistoryScreen(back: () -> Unit) {
    val hub = rememberHub(); val profile by rememberActiveProfile(); val all by hub.store.metrics.flow.collectAsState(initial = emptyMap()); val live by hub.monitor.live.collectAsState(); val conns by hub.store.connHistory.flow.collectAsState(initial = emptyList())
    val list = all[profile?.id].orEmpty()
    CompositionLocalProvider(LocalBack provides back) { Page("History", "Measured while ServerDeck is open and in the background") {
        HistoryMath.uptimePercent(list)?.let { u -> item { Panel(Modifier.fillMaxWidth()) { Small("Available in the last 24 hours"); Text("${String.format(java.util.Locale.US, if (u >= 99.95) "%.0f" else "%.1f", u)}%", style = MaterialTheme.typography.headlineLarge, color = if (u >= 99) deck.ok else if (u >= 95) deck.warn else deck.bad) } } }
        items(3, { it }) { i -> ChartCard(live, list, i) {} }
        val mine = conns.filter { it.profileId == profile?.id }.reversed().take(30)
        if (mine.isNotEmpty()) { item { Section("Connection") }; item { Panel(Modifier.fillMaxWidth()) { mine.forEach { c -> Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) { Dot(if (c.ok) deck.ok else deck.bad); Spacer(Modifier.width(10.dp)); Text(if (c.ok) "Connected" else c.detail, Modifier.weight(1f), maxLines = 2); Small(Fmt.date(c.time)) } } } } }
    } }
}
