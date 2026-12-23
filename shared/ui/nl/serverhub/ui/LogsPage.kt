package nl.serverhub.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.serverhub.app.serverapi.*

/** Herkent waarschuwingen (1) en fouten (2) in een logregel. */
object LogFilter {
    private val ERROR = Regex("(?i)\\b(error|errors|err|failed|failure|fatal|crash|crashed|panic|denied|critical|exception|traceback)\\b"); private val WARNING = Regex("(?i)\\b(warn|warning|deprecated|timeout|timed out|retrying)\\b")
    fun matches(line: String, level: Int) = ERROR.containsMatchIn(line) || (level == 1 && WARNING.containsMatchIn(line))
    /** Verwijdert kleurcodes die sommige programma's in hun log zetten. */
    fun clean(line: String) = line.replace(Regex("\u001B\\[[0-9;?]*[A-Za-z]"), "").replace("\r", "")
}

@Composable
fun LogsPage(conn: ServerLink) {
    val app = LocalHost.current; val phone = isPhone; val saver = rememberFileSaver(app)
    var source by remember { mutableStateOf<LogSource>((app.intent as? PageIntent.ShowLog)?.source ?: LogSource.Journal()) }; var level by remember { mutableStateOf(0) }; var query by remember { mutableStateOf("") }; var live by remember { mutableStateOf(true) }
    val lines = remember { mutableStateListOf<LogLine>() }; var error by remember { mutableStateOf<String?>(null) }; var own by remember { mutableStateOf(false) }; var pick by remember { mutableStateOf(false) }; var file by remember { mutableStateOf(false) }; var loading by remember { mutableStateOf(true) }; var ended by remember { mutableStateOf(false) }
    LaunchedEffect(app.intent) { (app.intent as? PageIntent.ShowLog)?.let { source = it.source; own = false; app.intent = null } }
    fun append(l: List<LogLine>) { lines.addAll(l); if (lines.size > 6000) lines.removeRange(0, lines.size - 5000) }
    LaunchedEffect(source, own, live) {
        lines.clear(); error = null; loading = true; ended = false
        try {
            if (own) { while (true) { val x = app.ownLog().map(::LogLine); lines.clear(); append(x); loading = false; if (!live) break; delay(2000) } }
            else if (live) {
                // regels bundelen, zodat een druk log het scherm niet overbelast
                val buffer = java.util.concurrent.ConcurrentLinkedQueue<LogLine>()
                coroutineScope {
                    val pump = launch { while (true) { delay(120); if (buffer.isNotEmpty()) { val x = ArrayList<LogLine>(); while (x.size < 1500) x += buffer.poll() ?: break; append(x) }; loading = false } }
                    conn.backend.follow(source).collect { buffer += LogLine(LogFilter.clean(it)) }
                    delay(300); pump.cancel(); ended = true
                }
            } else { append(when (val s = source) { is LogSource.Journal -> conn.backend.journal(2000, s.priority).lines; is LogSource.Service -> conn.backend.serviceLogs(s.name, 1000).lines; is LogSource.Container -> conn.backend.dockerLogs(s.id, 1000).lines; is LogSource.LogFile -> emptyList() }.map { LogLine(LogFilter.clean(it)) }) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = friendly(e) }
        loading = false
    }
    val shown by remember { derivedStateOf { val q = query.trim(); lines.filter { (level == 0 || it.kind >= level) && (q.isEmpty() || it.text.contains(q, true)) } } }
    val title = if (own) "ServerDeck itself" else when (val s = source) { is LogSource.Journal -> "Whole server"; is LogSource.Service -> s.name; is LogSource.Container -> s.name; is LogSource.LogFile -> s.path }
    Column(Modifier.fillMaxSize()) {
        PageHeader("Logs", null) {
            Row(verticalAlignment = Alignment.CenterVertically) { Tip(if (live) "New lines appear by themselves" else "Paused") { FilterPill(if (live) "Live" else "Paused", live, if (live) Icons.Rounded.FiberManualRecord else Icons.Rounded.Pause) { live = !live } } }
            OutlineButton("Save", Icons.Rounded.Download, enabled = shown.isNotEmpty()) { saver.save(title.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-') + ".log", {}) { f -> f.writeText(shown.joinToString("\n") { it.text }) } }
        }
        Column(Modifier.padding(horizontal = sidePadding)) {
            Row(if (phone) Modifier.horizontalScroll(rememberScrollState()) else Modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box { OutlineButton(title.takeLast(34), if (own) Icons.Rounded.Description else when (source) { is LogSource.Container -> Icons.Rounded.ViewInAr; is LogSource.Service -> Icons.Rounded.MiscellaneousServices; is LogSource.LogFile -> Icons.Rounded.Description; else -> Icons.Rounded.Dns }) { pick = true }
                    DeckMenu(pick, { pick = false }) { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()).width(300.dp)) {
                        fun go(s: LogSource) { source = s; own = false; pick = false }
                        MenuRow("Whole server", Icons.Rounded.Dns) { go(LogSource.Journal()) }; MenuRow("Only problems on the server", Icons.Rounded.ErrorOutline) { go(LogSource.Journal(4)) }; MenuRow("A file on the server…", Icons.Rounded.Description) { pick = false; file = true }; MenuRow("ServerDeck itself", Icons.Rounded.Info) { own = true; pick = false }
                        val c = conn.docker?.containers.orEmpty(); if (c.isNotEmpty()) { MenuTitle("Containers"); c.sortedBy { it.name }.forEach { x -> MenuRow(x.name, Icons.Rounded.ViewInAr) { go(LogSource.Container(x.id, x.name)) } } }
                        val s = conn.services.orEmpty().filter { it.active != "inactive" }; if (s.isNotEmpty()) { MenuTitle("Services"); s.sortedBy { it.name.lowercase() }.forEach { x -> MenuRow(x.name, Icons.Rounded.MiscellaneousServices) { go(LogSource.Service(x.name)) } } }
                    } } }
                if (phone) listOf("Everything", "Warnings", "Errors").forEachIndexed { i, t -> FilterPill(t, level == i) { level = i } } else { Segments(listOf("Everything", "Warnings", "Errors"), level) { level = it }; SearchBox(query, { query = it }, Modifier.weight(1f), "Search in this log") }
            }
            if (phone) { Spacer(Modifier.height(10.dp)); SearchBox(query, { query = it }, Modifier.fillMaxWidth(), "Search in this log") }
            Spacer(Modifier.height(12.dp)); error?.let { ErrorBox(it); Spacer(Modifier.height(12.dp)) }
        }
        LogView(shown, query, loading && lines.isEmpty(), Modifier.weight(1f).padding(start = sidePadding, end = sidePadding, bottom = 10.dp))
        Row(Modifier.padding(start = sidePadding, end = sidePadding, bottom = 14.dp)) { Small((if (shown.size == 1) "1 line" else "${shown.size} lines") + (if (shown.size != lines.size) " of ${lines.size}" else "") + if (ended) " · the log has ended" else "", Modifier.weight(1f)); val e = remember(lines.size) { lines.count { it.kind == 2 } }; if (e > 0) Small(if (e == 1) "1 possible error" else "$e possible errors", color = deck.bad) }
    }
    if (file) { var p by remember { mutableStateOf("/var/log/") }; fun go() { if (p.startsWith("/") && !p.endsWith("/")) { file = false; own = false; live = true; source = LogSource.LogFile(p.trim()) } }; DeckDialog("Follow a file on the server", { file = false }, buttons = { OutlineButton("Cancel") { file = false }; PrimaryButton("Open", onClick = ::go) }) { Field("File", p, { p = it }, placeholder = "/var/log/syslog", mono = true, onEnter = ::go) } }
}
@Composable fun MenuTitle(t: String) = Text(t.uppercase(), Modifier.padding(start = 14.dp, top = 10.dp, bottom = 4.dp), color = deck.faint, style = MaterialTheme.typography.labelSmall)

/** Een regel met zijn soort (0 = gewoon, 1 = waarschuwing, 2 = fout), één keer bepaald: bij een druk log is dat anders duizenden keren per tel werk. */
class LogLine(val text: String) { val kind = if (LogFilter.matches(text, 2)) 2 else if (LogFilter.matches(text, 1)) 1 else 0 }

/** Volgt het einde tot je zelf omhoog scrolt. */
@Composable
fun LogView(lines: List<LogLine>, query: String, loading: Boolean, modifier: Modifier) {
    val list = rememberLazyListState(); var follow by remember { mutableStateOf(true) }; val d = deck; val shape = RoundedCornerShape(14.dp)
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress to list.canScrollForward }.collect { (moving, more) -> if (moving) follow = !more else if (!more) follow = true } }
    LaunchedEffect(lines.size) { if (follow && lines.isNotEmpty()) list.scrollToItem(lines.size - 1) }
    Box(modifier.fillMaxWidth().clip(shape).background(d.terminal).border(1.dp, d.line, shape)) {
        if (loading) Loading() else if (lines.isEmpty()) Text("Nothing to show.", Modifier.padding(18.dp), color = Color(0xFF8A958F))
        SelectionContainer { LazyColumn(Modifier.fillMaxSize().padding(start = 16.dp, end = 14.dp), list, contentPadding = PaddingValues(vertical = 12.dp)) { items(lines.size) { i -> val l = lines[i]; val t = l.text
            val c = if (l.kind == 2) Color(0xFFFCA5A5) else if (l.kind == 1) Color(0xFFFCD34D) else Color(0xFFD5DDD9)
            Text(if (query.isBlank()) androidx.compose.ui.text.AnnotatedString(t) else buildAnnotatedString { append(t); var at = t.indexOf(query.trim(), ignoreCase = true); while (at >= 0) { addStyle(SpanStyle(background = d.accent.copy(alpha = 0.4f), color = Color.White), at, at + query.trim().length); at = t.indexOf(query.trim(), at + query.trim().length, true) } }, color = c, fontFamily = monoFont, style = MaterialTheme.typography.bodySmall)
        } } }
        ListScrollBar(list, Modifier.align(Alignment.CenterEnd))
        if (!follow && lines.isNotEmpty()) Box(Modifier.align(Alignment.BottomCenter).padding(14.dp)) { val s = rememberCoroutineScope(); PrimaryButton("Newest lines", Icons.Rounded.ArrowDownward, small = true) { follow = true; s.launch { list.scrollToItem(lines.size - 1) } } }
    }
}
