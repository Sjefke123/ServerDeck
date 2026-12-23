package nl.serverhub.app.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import nl.serverhub.app.HubHost
import nl.serverhub.app.appmanager.AppIcon
import nl.serverhub.app.appmanager.KnownApps
import nl.serverhub.app.model.AppEntry
import nl.serverhub.app.model.NotifRecord
import nl.serverhub.app.model.WidgetConfig
import nl.serverhub.app.model.WidgetType
import nl.serverhub.app.monitoring.Snapshot
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.serverapi.ContainerInfo
import nl.serverhub.app.serverapi.LogSource
import nl.serverhub.app.serverapi.MetricSample
import nl.serverhub.app.ssh.SshParsers
import nl.serverhub.app.ui.rememberActiveProfile
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*

data class WidgetData(val snap: Snapshot, val apps: List<AppEntry>, val notifs: List<NotifRecord>, val live: List<MetricSample>, val history: List<MetricSample>)

@Composable private fun NoData() = Muted("No data yet")
@Composable
private fun Block(title: String, icon: ImageVector, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = Panel(Modifier.fillMaxWidth(), onClick = onClick, padding = PaddingValues(15.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) { Icon(icon, null, Modifier.size(17.dp), tint = deck.accent); Spacer(Modifier.width(8.dp)); Text(title, Modifier.weight(1f), color = deck.muted, style = MaterialTheme.typography.labelLarge, maxLines = 1); if (onClick != null) Icon(Icons.Rounded.ChevronRight, null, Modifier.size(17.dp), tint = deck.faint) }; Spacer(Modifier.height(9.dp)); content()
}

@Composable
fun WidgetCard(type: WidgetType, d: WidgetData, nav: NavHostController, host: HubHost, open: (AppEntry) -> Unit) {
    val s = d.snap.system; val up = d.live.filter { it.up }.takeLast(60)
    when (type) {
        WidgetType.CHART -> { var kind by remember { mutableStateOf(0) }; ChartCard(d.live, d.history, kind) { kind = it } }
        WidgetType.CPU -> Block("Processor", Icons.Rounded.Memory, { host.go(PageId.SYSTEM) }) { if (s == null) NoData() else { Text(Fmt.percent(s.cpuPercent), style = MaterialTheme.typography.headlineSmall); Small("${s.cpuCount} cores · load ${s.load.firstOrNull() ?: "–"}", maxLines = 1); Spacer(Modifier.height(8.dp)); Sparkline(up.map { it.cpu }, 100.0, levelColor(s.cpuPercent)) } }
        WidgetType.RAM -> Block("Memory", Icons.Rounded.DeveloperBoard, { host.go(PageId.SYSTEM) }) { if (s == null) NoData() else { Text(Fmt.percent(s.mem.percent), style = MaterialTheme.typography.headlineSmall); Small("${Fmt.bytes(s.mem.used)} of ${Fmt.bytes(s.mem.total)}", maxLines = 1); Spacer(Modifier.height(8.dp)); Sparkline(up.map { it.ram }, 100.0, levelColor(s.mem.percent)) } }
        WidgetType.STORAGE -> Block("Storage", Icons.Rounded.Storage, { host.go(PageId.STORAGE) }) { if (s == null || s.disks.isEmpty()) NoData() else s.disks.sortedByDescending { it.percent }.take(3).forEach { k -> Row { Text(k.mount, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis); Small(Fmt.percent(k.percent)) }; Spacer(Modifier.height(4.dp)); Bar(k.percent, height = 6.dp); Spacer(Modifier.height(9.dp)) } }
        WidgetType.NETWORK -> Block("Network", Icons.Rounded.SwapVert, { host.go(PageId.SYSTEM) }) { if (s == null) NoData() else { Text("↓ ${Fmt.rate(s.net.rxRate)}", style = MaterialTheme.typography.titleMedium, maxLines = 1); Text("↑ ${Fmt.rate(s.net.txRate)}", color = deck.muted, maxLines = 1); Spacer(Modifier.height(8.dp)); Sparkline(up.map { it.rx + it.tx }) } }
        WidgetType.UPTIME -> Block("Running for", Icons.Rounded.Schedule, { nav.navigate(Routes.HISTORY) }) { if (s == null) NoData() else { Text(Fmt.uptime(s.uptimeS), style = MaterialTheme.typography.titleLarge); Small(s.os.ifBlank { s.hostname }, maxLines = 2) } }
        WidgetType.DOCKER -> Block("Docker", Icons.Rounded.ViewInAr, { host.go(PageId.DOCKER) }) { val k = d.snap.docker; if (k == null) NoData() else if (!k.available) Small("Not available", maxLines = 2) else { val on = k.containers.count { it.running }; Text("$on running", style = MaterialTheme.typography.titleLarge); Small(if (k.containers.size > on) "${k.containers.size - on} stopped" else "none stopped") } }
        WidgetType.BACKUPS -> Block("Backups", Icons.Rounded.Backup, { host.go(PageId.BACKUPS) }) { val b = d.snap.backup; if (b == null) NoData() else { Text(when (b.status.state) { "ok" -> "Went well"; "failed" -> "Failed"; "running" -> "Busy…"; "never" -> "None yet"; else -> "Not set up" }, style = MaterialTheme.typography.titleLarge, color = if (b.status.state == "failed") deck.bad else deck.text); Small(if (b.status.lastOk > 0) "Last one ${Fmt.ago((b.status.lastOk * 1000).toLong())}" else "Tap to set up") } }
        WidgetType.NOTIFICATIONS -> Block("Notifications", Icons.Rounded.Notifications, { nav.navigate(Routes.NOTIFICATIONS) }) { val n = d.notifs.count { !it.read }; Text(if (n == 0) "Nothing new" else "$n new", style = MaterialTheme.typography.titleLarge); d.notifs.lastOrNull()?.let { Small(it.title, maxLines = 2) } }
        WidgetType.RECENT -> Block("Recently opened", Icons.Rounded.History) { val r = d.apps.filter { it.lastOpened > 0 }.sortedByDescending { it.lastOpened }.take(3); if (r.isEmpty()) Small("Nothing opened yet"); r.forEach { a -> Row(Modifier.fillMaxWidth().clickable { open(a) }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) { AppIcon(a, 26.dp); Spacer(Modifier.width(9.dp)); Text(a.name, maxLines = 1, overflow = TextOverflow.Ellipsis) } } }
        WidgetType.APP -> {}
    }
}

object AppMatch {
    /** De container achter een app: op naam, anders op de poort die hij publiceert. Geen gokwerk. */
    fun container(app: AppEntry, containers: List<ContainerInfo>): ContainerInfo? {
        if (app.container.isNotBlank()) return containers.firstOrNull { it.name == app.container }
        val port = app.port ?: runCatching { java.net.URI(app.url).port }.getOrDefault(-1).takeIf { it > 0 } ?: return null
        return containers.firstOrNull { port in SshParsers.hostPorts(it.ports) }
    }
}

/** Blok voor één app of container: status, openen en (bij een container) starten, stoppen en herstarten. */
@Composable
fun AppWidget(w: WidgetConfig, d: WidgetData, host: HubHost, open: (AppEntry) -> Unit) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val profile by rememberActiveProfile(); val list = d.snap.docker?.containers.orEmpty(); val app = w.appId?.let { id -> d.apps.firstOrNull { it.id == id } }; val c = if (w.container != null) list.firstOrNull { it.name == w.container } else app?.let { AppMatch.container(it, list) }
    var stop by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; val name = app?.name ?: c?.let { KnownApps.containerName(it.name, it.image, it.project, it.service) } ?: w.container ?: "App"
    fun act(a: String, done: String) { val id = c?.id ?: return; busy = true; scope.act(host.toasts, done, { busy = false }) { hub.clients.hub(profile!!)!!.dockerAction(id, a); hub.monitor.refreshNow(); null } }
    val (color, text) = when { c != null && !c.running -> deck.faint to "Stopped"; c?.health == "unhealthy" -> deck.warn to "Problem"; app != null && d.snap.appHealth[app.id] == false -> deck.bad to "Not answering"; c?.running == true || (app != null && d.snap.appHealth[app.id] == true) -> deck.ok to "Online"; app == null && c == null -> deck.faint to "Not found"; else -> deck.faint to "Checking…" }
    Panel(Modifier.fillMaxWidth(), onClick = if (app != null) ({ open(app) }) else null, padding = PaddingValues(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (app != null) AppIcon(app, 36.dp) else ImageIcon(c?.image.orEmpty(), name, 36.dp); Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) { Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); Row(verticalAlignment = Alignment.CenterVertically) { Dot(color, 7.dp); Spacer(Modifier.width(5.dp)); Small(text, maxLines = 1) } }
            if (busy) CircularProgressIndicator(Modifier.padding(end = 10.dp).size(16.dp), strokeWidth = 2.dp) else if (c != null) MenuBtn { close ->
                if (c.running) { MenuRow("Restart", Icons.Rounded.RestartAlt) { close(); act("restart", "$name restarted") }; MenuRow("Stop", Icons.Rounded.Stop) { close(); stop = true } } else MenuRow("Start", Icons.Rounded.PlayArrow) { close(); act("start", "$name started") }
                MenuRow("Show log", Icons.Rounded.ReceiptLong) { close(); host.go(PageId.LOGS, PageIntent.ShowLog(LogSource.Container(c.id, c.name))) }
            }
        }
    }
    if (stop) ConfirmDialog("Stop $name?", "The app is not available until you start it again.", "Stop", true, onYes = { act("stop", "$name stopped") }, onDismiss = { stop = false })
}
