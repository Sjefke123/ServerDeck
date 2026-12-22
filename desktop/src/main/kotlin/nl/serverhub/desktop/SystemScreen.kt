package nl.serverhub.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.serverhub.app.serverapi.*

@Composable
fun Tabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { labels.forEachIndexed { i, l -> FilterChip(selected == i, { onSelect(i) }, label = { Text(l) }) } }
}

@Composable
private fun Mono(text: String, modifier: Modifier = Modifier) = Text(text, modifier, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
fun SystemScreen(conn: Conn) {
    var tab by remember { mutableStateOf(0) }; val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<String?>(null) }; var kill by remember { mutableStateOf<Pair<ProcInfo, Boolean>?>(null) }; var filter by remember { mutableStateOf("") }
    Page("System") {
        Tabs(listOf("Processes", "Ports", "Connections", "Firewall"), tab) { tab = it; msg = null; filter = "" }
        msg?.let { InfoBox(it) }
        if (tab < 3) OutlinedTextField(filter, { filter = it }, Modifier.width(320.dp), placeholder = { Text("Filter…") }, singleLine = true)
        fun match(s: String) = filter.isBlank() || s.contains(filter, true)
        when (tab) {
            0 -> {
                val l = rememberLoader(conn, "proc") { conn.backend.processes(40) }
                // alleen verversen zolang dit tabblad zichtbaar is
                LaunchedEffect(l) { while (true) { delay(5000); l.reload(true) } }
                l.Show { list -> Panel(Modifier.fillMaxWidth()) {
                    list.filter { match("${it.name} ${it.user} ${it.pid}") }.forEach { p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Mono("%-7d %-14s %5.1f%% cpu %5.1f%% mem  %s".format(p.pid, p.user.take(14), p.cpu, p.mem, p.name), Modifier.weight(1f))
                            TextButton({ kill = p to false }) { Text("Stop") }; TextButton({ kill = p to true }) { Text("Force", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                } }
            }
            1 -> rememberLoader(conn, "ports") { conn.backend.ports() }.Show { list -> Panel(Modifier.fillMaxWidth()) {
                Text("Listening ports. Process names of other users need administrator rights and may be empty.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                list.filter { match("${it.port} ${it.process} ${it.address}") }.forEach { p -> Mono("%-6d %-4s %-28s %s%s".format(p.port, p.proto, p.address, p.process, if (p.localOnly) "  (this server only)" else "")) }
            } }
            2 -> rememberLoader(conn, "conns") { conn.backend.connections() }.Show { list -> Panel(Modifier.fillMaxWidth()) {
                Text("${list.size} active TCP connections", style = MaterialTheme.typography.titleMedium)
                list.filter { match("${it.local} ${it.peer} ${it.process}") }.take(300).forEach { Mono("%-30s ← %-30s %s".format(it.local, it.peer, it.process)) }
            } }
            else -> rememberLoader(conn, "fw") { conn.backend.firewall() }.Show { f -> Panel(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) { Dot(when (f.active) { true -> Ok; false -> Bad; null -> Warn }); Spacer(Modifier.width(8.dp)); Text(if (f.tool.isBlank()) "Firewall status unknown" else "${f.tool}: ${if (f.active == true) "active" else "not active"}", style = MaterialTheme.typography.titleMedium) }
                if (f.note.isNotBlank()) Text(f.note)
                f.rules.forEach { Mono(it) }
                Text("Read-only. Reading it needs administrator rights on the server.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            } }
        }
    }
    kill?.let { (p, force) -> ConfirmDialog("${if (force) "Force stop" else "Stop"} ${p.name} (pid ${p.pid})?", "The process is owned by ${p.user}. Stopping system processes can break your server. Administrator rights are used if it belongs to another user.", if (force) "Force stop" else "Stop", true,
        { scope.launch { msg = try { conn.backend.killProcess(p.pid, force); "Signal sent to ${p.name}" } catch (e: Exception) { "Failed: ${e.message}" } } }, { kill = null }) }
}

@Composable
fun LogsScreen(conn: Conn, appLog: AppLog) {
    var source by remember { mutableStateOf(0) }; var level by remember { mutableStateOf(0) }; var query by remember { mutableStateOf("") }; var live by remember { mutableStateOf(false) }
    var lines by remember { mutableStateOf<List<String>>(emptyList()) }; var msg by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(conn, source, level, live, tick) {
        do {
            busy = lines.isEmpty()
            try { lines = if (source == 0) conn.backend.journal(500, listOf(7, 4, 3)[level]).lines else appLog.lines().filter { l -> level == 0 || LogFilter.matches(l, level) }; msg = null }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { msg = e.message; live = false }
            busy = false
            if (live) delay(3000)
        } while (live)
    }
    val shown = lines.filter { query.isBlank() || it.contains(query, true) }
    Page("Logs", {
        IconButton({ tick++ }) { Icon(Icons.Rounded.Refresh, "Refresh") }
        IconButton({ pickFile("Export log", save = true, name = if (source == 0) "${conn.profile.name}-journal.log" else "serverdeck.log")?.let { f -> msg = runCatching { f.writeText(shown.joinToString("\n")); "Saved ${f.name}" }.getOrElse { "Could not save: ${it.message}" } } }) { Icon(Icons.Rounded.Download, "Export") }
    }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tabs(listOf("Server journal", "ServerDeck"), source) { source = it; lines = emptyList(); live = false }
            Spacer(Modifier.width(12.dp))
            Tabs(listOf("All", "Warnings", "Errors"), level) { level = it; lines = emptyList() }
            Spacer(Modifier.weight(1f)); Text("Live"); Switch(live, { live = it })
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search…") }, singleLine = true)
        msg?.let { InfoBox(it) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Panel(Modifier.fillMaxWidth()) {
            Text("${shown.size} lines · newest first", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            shown.takeLast(400).asReversed().forEach { l -> Text(l, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = when { LogFilter.matches(l, 2) -> Bad; LogFilter.matches(l, 1) -> Warn; else -> MaterialTheme.colorScheme.onSurface }) }
        }
    }
}

/** Herkent waarschuwingen (1) en fouten (2) in een logregel. */
object LogFilter {
    private val ERROR = Regex("(?i)\\b(error|failed|failure|fatal|crash|panic|denied)\\b")
    private val WARNING = Regex("(?i)\\b(warn|warning)\\b")
    fun matches(line: String, level: Int) = ERROR.containsMatchIn(line) || (level == 1 && WARNING.containsMatchIn(line))
}
