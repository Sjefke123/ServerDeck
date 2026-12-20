package nl.serverhub.app.dashboard

import androidx.compose.foundation.layout.*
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
import nl.serverhub.app.model.*
import nl.serverhub.app.monitoring.Snapshot
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.serverapi.SystemInfo
import nl.serverhub.app.ui.*

data class WidgetData(
    val snap: Snapshot, val history: List<SystemInfo>, val apps: List<AppEntry>, val notifs: List<NotifRecord>, val profile: ServerProfile?,
)

@Composable
fun WidgetCard(type: WidgetType, d: WidgetData, nav: NavHostController, onOpenApp: (AppEntry) -> Unit, modifier: Modifier = Modifier) {
    val s = d.snap; val sys = s.system
    HubCard(modifier) {
        when (type) {
            WidgetType.CPU -> {
                Title("CPU", Icons.Rounded.Speed)
                if (sys == null) NA() else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RingGauge(sys.cpuPercent, "CPU", size = 76)
                        Spacer(Modifier.width(12.dp))
                        Column { Text("${sys.cpuCount} kernen", style = MaterialTheme.typography.bodyMedium); if (sys.load.size >= 3) Text("Load ${sys.load.joinToString(" ") { "%.2f".format(it) }}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    Spacer(Modifier.height(6.dp)); LineChart(d.history.map { it.cpuPercent }, max = 100.0)
                }
            }
            WidgetType.RAM -> {
                Title("RAM", Icons.Rounded.Memory)
                if (sys == null) NA() else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RingGauge(sys.mem.percent, "RAM", size = 76)
                        Spacer(Modifier.width(12.dp))
                        Column { Text("${Fmt.bytes(sys.mem.used)} / ${Fmt.bytes(sys.mem.total)}", style = MaterialTheme.typography.bodyMedium); if (sys.swap.total > 0) Text("Swap ${sys.swap.percent.toInt()}%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    Spacer(Modifier.height(6.dp)); LineChart(d.history.map { it.mem.percent }, max = 100.0)
                }
            }
            WidgetType.STORAGE -> {
                Title("Opslag", Icons.Rounded.Storage)
                if (sys == null || sys.disks.isEmpty()) NA() else sys.disks.take(4).forEach { dk ->
                    Text("${dk.mount}  ·  ${Fmt.bytes(dk.used)} / ${Fmt.bytes(dk.total)}", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(progress = { (dk.percent / 100).toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(vertical = 4.dp).height(6.dp),
                        color = if (dk.percent >= 90) Palette.bad else if (dk.percent >= 75) Palette.warn else MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
                }
            }
            WidgetType.NETWORK -> {
                Title("Netwerk", Icons.Rounded.SwapVert)
                if (sys == null) NA() else {
                    KeyValueRow("↓ Download", Fmt.rate(sys.net.rxRate)); KeyValueRow("↑ Upload", Fmt.rate(sys.net.txRate))
                    KeyValueRow("Totaal ↓", Fmt.bytes(sys.net.rxBytes)); KeyValueRow("Totaal ↑", Fmt.bytes(sys.net.txBytes))
                    LineChart(d.history.map { it.net.rxRate + it.net.txRate })
                }
            }
            WidgetType.UPTIME -> {
                Title("Uptime", Icons.Rounded.Schedule)
                if (sys == null) NA() else {
                    Text(Fmt.uptime(sys.uptimeS), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                    Text(sys.os.ifBlank { sys.hostname }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    sys.temperatureC?.let { Text("🌡 ${"%.0f".format(it)} °C", style = MaterialTheme.typography.bodyMedium) }
                }
            }
            WidgetType.DOCKER -> {
                Title("Docker", Icons.Rounded.ViewInAr, onClick = { nav.navigate(Routes.SERVER) })
                val dk = s.docker
                if (dk == null) NA() else if (!dk.available) Text("Niet beschikbaar: ${dk.error.ifBlank { "Docker niet gevonden" }}", style = MaterialTheme.typography.bodyMedium)
                else {
                    val run = dk.containers.count { it.state == "running" }
                    Text("$run / ${dk.containers.size}", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                    Text("containers actief", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    dk.containers.filter { it.state != "running" }.take(3).forEach { Text("⏹ ${it.name}", style = MaterialTheme.typography.bodyMedium, color = Palette.warn) }
                }
            }
            WidgetType.MINECRAFT -> {
                Title("Minecraft", Icons.Rounded.SportsEsports, onClick = { nav.navigate(Routes.AMP) })
                val mc = s.amp?.filter { it.isMinecraft }
                if (d.profile?.ampUrl.isNullOrBlank()) NA("AMP niet ingesteld") else if (mc == null) NA(s.ampError ?: "Laden…")
                else if (mc.isEmpty()) Text("Geen Minecraft-instance gevonden", style = MaterialTheme.typography.bodyMedium)
                else mc.take(3).forEach { i ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(if (i.running) Status.OK else Status.BAD); Spacer(Modifier.width(8.dp))
                        Column { Text(i.friendlyName, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(if (i.running) "Online · ${i.users ?: 0}${i.maxUsers?.let { "/$it" } ?: ""} spelers" else "Offline", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
            WidgetType.AMP -> {
                Title("AMP", Icons.Rounded.Dns, onClick = { nav.navigate(Routes.AMP) })
                if (d.profile?.ampUrl.isNullOrBlank()) NA("AMP niet ingesteld") else s.amp?.let { l ->
                    Text("${l.count { it.running }} / ${l.size}", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                    Text("instances actief", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } ?: NA(s.ampError ?: "Laden…")
            }
            WidgetType.IMMICH -> {
                Title("Immich", Icons.Rounded.PhotoLibrary, onClick = { nav.navigate(Routes.IMMICH) })
                val im = s.immich
                if (d.profile?.immichUrl.isNullOrBlank()) NA("Immich niet ingesteld") else if (im == null) NA("Laden…") else {
                    Row(verticalAlignment = Alignment.CenterVertically) { StatusDot(if (im.reachable) Status.OK else Status.BAD); Spacer(Modifier.width(8.dp)); Text(if (im.reachable) "Bereikbaar" else "Niet bereikbaar", fontWeight = FontWeight.Medium) }
                    if (im.photos != null) Text("${im.photos} foto's · ${im.videos ?: 0} video's", style = MaterialTheme.typography.bodyMedium)
                    im.version?.let { Text("v$it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            WidgetType.N8N -> {
                Title("n8n", Icons.Rounded.AccountTree, onClick = { nav.navigate(Routes.N8N) })
                if (d.profile?.n8nUrl.isNullOrBlank()) NA("n8n niet ingesteld") else s.n8nWorkflows?.let { w ->
                    Text("${w.count { it.active }} / ${w.size}", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                    Text("workflows actief", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val failed = s.n8nExecutions?.count { it.status == "error" || it.status == "crashed" } ?: 0
                    if (failed > 0) Text("$failed mislukte uitvoeringen", color = Palette.warn, style = MaterialTheme.typography.bodyMedium)
                } ?: NA("Geen API-sleutel of niet bereikbaar")
            }
            WidgetType.BACKUPS -> {
                Title("Back-ups", Icons.Rounded.Backup, onClick = { nav.navigate(Routes.BACKUP) })
                val b = s.backup
                if (b == null) NA() else {
                    val st = when (b.status.state) { "ok" -> Status.OK; "failed" -> Status.BAD; "running" -> Status.WARN; else -> Status.UNKNOWN }
                    Row(verticalAlignment = Alignment.CenterVertically) { StatusDot(st); Spacer(Modifier.width(8.dp)); Text(when (b.status.state) { "ok" -> "Laatste back-up geslaagd"; "failed" -> "Laatste back-up mislukt"; "running" -> "Bezig…"; "never" -> "Nog geen back-up"; else -> "Status onbekend" }, fontWeight = FontWeight.Medium) }
                    if (b.status.lastOk > 0) Text("Laatste succes: ${Fmt.ago((b.status.lastOk * 1000).toLong())}", style = MaterialTheme.typography.bodyMedium)
                    Text("${b.items.size} bestanden", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            WidgetType.NOTIFICATIONS -> {
                Title("Notificaties", Icons.Rounded.Notifications, onClick = { nav.navigate(Routes.NOTIFICATIONS) })
                val unread = d.notifs.count { !it.read }
                Text("$unread ongelezen", style = MaterialTheme.typography.titleMedium, color = if (unread > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                d.notifs.takeLast(3).reversed().forEach { Text("• ${it.title}", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (d.notifs.isEmpty()) Text("Geen meldingen", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            WidgetType.RECENT -> {
                Title("Recent geopend", Icons.Rounded.History)
                val recent = d.apps.filter { it.lastOpened > 0 }.sortedByDescending { it.lastOpened }.take(4)
                if (recent.isEmpty()) Text("Nog niets geopend", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                recent.forEach { a ->
                    TextButton({ onOpenApp(a) }, contentPadding = PaddingValues(0.dp)) {
                        Icon(IconCatalog.get(a.icon), null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                        Text(a.name, Modifier.weight(1f, false), maxLines = 1, overflow = TextOverflow.Ellipsis); Spacer(Modifier.width(6.dp))
                        Text(Fmt.ago(a.lastOpened), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable private fun Title(t: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: (() -> Unit)? = null) {
    Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(8.dp))
        Text(t, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (onClick != null) IconButton(onClick, Modifier.size(24.dp)) { Icon(Icons.Rounded.ChevronRight, "Openen") }
    }
}

@Composable private fun NA(text: String = "Geen gegevens (server offline of niet beschikbaar)") {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
