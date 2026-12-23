package nl.serverhub.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import nl.serverhub.app.monitoring.AlertEvaluator
import nl.serverhub.app.monitoring.HistoryMath
import nl.serverhub.app.serverapi.*

data class Problem(val text: String, val severe: Boolean, val page: PageId)

/** Alles wat nu aandacht nodig heeft, in gewone taal. */
object Problems {
    fun of(online: Boolean?, error: String?, system: SystemInfo?, docker: DockerOverview?, services: List<ServiceInfo>?, updates: UpdatesInfo?, backup: BackupStatus?, reboot: Boolean): List<Problem> = buildList {
        if (online == false) add(Problem(error ?: "The server cannot be reached.", true, PageId.DASH))
        system?.let { s -> Warnings.of(s).forEach { add(Problem(it, true, if (it.startsWith("Disk")) PageId.STORAGE else PageId.SYSTEM)) } }
        services.orEmpty().filter { it.active == "failed" }.forEach { add(Problem("Service ${it.name} has failed", true, PageId.SERVICES)) }
        docker?.containers.orEmpty().forEach { c -> if (c.state in setOf("restarting", "dead")) add(Problem("Container ${c.name} keeps restarting", true, PageId.DOCKER)) else if (c.health == "unhealthy") add(Problem("Container ${c.name} reports a problem", true, PageId.DOCKER)) else if (c.state == "exited" && Regex("Exited \\((?!0\\)|143\\)|137\\))").containsMatchIn(c.status)) add(Problem("Container ${c.name} stopped with an error", false, PageId.DOCKER)) }
        if (backup?.state == "failed") add(Problem("The last server backup failed" + (backup.message.ifBlank { null }?.let { ": $it" } ?: ""), true, PageId.BACKUPS))
        if (reboot) add(Problem("The server needs a restart to finish updates", false, PageId.UPDATES))
        updates?.takeIf { it.security > 0 }?.let { add(Problem("${it.security} security ${if (it.security == 1) "update" else "updates"} available", false, PageId.UPDATES)) }
    }
}
object Warnings {
    fun of(s: SystemInfo): List<String> = buildList {
        AlertEvaluator.sustainedCpu(s).let { if (it >= 90) add("The processor has been ${it.toInt()}% busy for minutes") }
        if (s.mem.percent >= 92) add("Memory is ${s.mem.percent.toInt()}% full")
        s.disks.filter { it.percent >= 90 }.forEach { add("Disk ${it.mount} is ${it.percent.toInt()}% full") }
        s.temperatureC?.takeIf { it >= 85 }?.let { add("The temperature is ${it.toInt()} °C") }
    }
}

@Composable
fun DashCard(title: String, icon: ImageVector, more: String?, onMore: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Panel(Modifier.fillMaxWidth()) {
    Row(Modifier.heightIn(min = 30.dp), verticalAlignment = Alignment.CenterVertically) { Icon(icon, null, Modifier.size(18.dp), tint = deck.accent); Spacer(Modifier.width(9.dp)); Title(title, Modifier.weight(1f)); if (more != null) GhostButton(more, onClick = onMore) }
    Spacer(Modifier.height(8.dp)); content()
}

@Composable
fun ProblemsCard(l: List<Problem>, go: (PageId) -> Unit) = Panel(Modifier.fillMaxWidth(), padding = PaddingValues(10.dp)) {
    l.take(6).forEach { p -> RowItem(onClick = { go(p.page) }) { Icon(if (p.severe) Icons.Rounded.ErrorOutline else Icons.Rounded.Info, null, Modifier.size(18.dp), tint = if (p.severe) deck.bad else deck.warn); Spacer(Modifier.width(11.dp)); Text(p.text, Modifier.weight(1f)); if (!isPhone) Small(p.page.label); Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = deck.faint) } }
    if (l.size > 6) Small("and ${l.size - 6} more", Modifier.padding(start = 40.dp, bottom = 4.dp))
}

data class Stat(val icon: ImageVector, val label: String, val value: String, val sub: String, val spark: List<Double>?, val max: Double?, val percent: Double?, val page: PageId)
@Composable
fun StatTile(s: Stat, onClick: () -> Unit) = Panel(onClick = onClick, padding = PaddingValues(16.dp)) {
    val c = s.percent?.let { levelColor(it) } ?: deck.accent
    Row(verticalAlignment = Alignment.CenterVertically) { Icon(s.icon, null, Modifier.size(17.dp), tint = deck.muted); Spacer(Modifier.width(8.dp)); Text(s.label, color = deck.muted, style = MaterialTheme.typography.labelLarge) }
    Spacer(Modifier.height(8.dp)); Text(s.value, style = MaterialTheme.typography.headlineMedium, color = if (c == deck.accent) deck.text else c, maxLines = 1); Small(s.sub, maxLines = 1); Spacer(Modifier.height(10.dp))
    if (s.spark != null) Sparkline(s.spark, s.max, c) else { Spacer(Modifier.height(20.dp)); Bar(s.percent ?: 0.0); Spacer(Modifier.height(7.dp)) }
}

@Composable
/** [kind] 0 = processor en geheugen, 1 = netwerk, 2 = opslag. */
fun ChartCard(live: List<MetricSample>, history: List<MetricSample>, chosen: Int, onChoose: (Int) -> Unit) {
    var range by remember { mutableStateOf(0) }; val kind = chosen.coerceIn(0, 2)
    val since = System.currentTimeMillis() - listOf(10 * 60_000L, 3600_000L, 24 * 3600_000L, 7 * 86400_000L)[range]
    val raw = if (range == 0) live.toList() else history.filter { it.t >= since }; val pts = HistoryMath.downsample(raw, 360)
    Panel(Modifier.fillMaxWidth()) {
        val up = if (range > 0) HistoryMath.uptimePercent(raw)?.let { u -> "Available ${String.format(java.util.Locale.US, if (u >= 99.95) "%.0f" else "%.1f", u)}%" } else null
        if (isPhone) Column { Segments(listOf("CPU & memory", "Network", "Storage"), kind, onSelect = onChoose); Spacer(Modifier.height(8.dp)); Row(verticalAlignment = Alignment.CenterVertically) { Segments(listOf("Live", "1 h", "24 h", "7 d"), range) { range = it }; if (up != null) { Spacer(Modifier.width(12.dp)); Small(up) } } }
        else Row(verticalAlignment = Alignment.CenterVertically) {
            Segments(listOf("Processor & memory", "Network", "Storage"), kind, onSelect = onChoose); Spacer(Modifier.weight(1f))
            if (up != null) { Small(up); Spacer(Modifier.width(12.dp)) }
            Segments(listOf("Live", "1 h", "24 h", "7 d"), range) { range = it }
        }
        Spacer(Modifier.height(16.dp))
        fun v(f: (MetricSample) -> Double) = pts.map { p -> if (p.up) f(p) else null }
        val series = when (kind) { 0 -> listOf(Series("Processor", v { it.cpu }, deck.accent), Series("Memory", v { it.ram }, deck.info)); 1 -> listOf(Series("Received", v { it.rx }, deck.accent), Series("Sent", v { it.tx }, deck.info)); else -> listOf(Series("Fullest disk", v { it.disk }, deck.accent)) }
        TimeChart(pts.map { it.t }, series, if (kind == 1) null else 100.0, if (kind == 1) Fmt::rate else Fmt::percent)
        Spacer(Modifier.height(8.dp)); Row { series.forEach { Dot(it.color, 8.dp, Modifier.padding(top = 5.dp)); Spacer(Modifier.width(7.dp)); Small(it.name); Spacer(Modifier.width(18.dp)) }; if (range > 0 && raw.size < 5) Small("History fills up while ServerDeck is running.") }
    }
}

