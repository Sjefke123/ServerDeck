package nl.serverhub.desktop

import nl.serverhub.ui.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.serverhub.app.appmanager.AppCatalog
import nl.serverhub.app.appmanager.WebProbe
import nl.serverhub.app.model.AppCategory
import nl.serverhub.app.model.AppEntry
import nl.serverhub.app.serverapi.LogSource
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** Bestandskiezer van het besturingssysteem. */
fun pickFile(title: String, save: Boolean = false, name: String = ""): File? = pickFiles(title, save, name, false).firstOrNull()
fun pickFiles(title: String, save: Boolean = false, name: String = "", multiple: Boolean = true): List<File> {
    val d = FileDialog(null as Frame?, title, if (save) FileDialog.SAVE else FileDialog.LOAD); d.isMultipleMode = multiple && !save; if (name.isNotBlank()) d.file = name
    d.isVisible = true
    return d.files.toList().ifEmpty { listOfNotNull(d.file?.let { File(d.directory, it) }) }
}

fun categoryIcon(c: AppCategory) = when (c) {
    AppCategory.PHOTOS -> Icons.Rounded.PhotoLibrary; AppCategory.GAMING -> Icons.Rounded.SportsEsports; AppCategory.AI -> Icons.Rounded.AutoAwesome; AppCategory.AUTOMATION -> Icons.Rounded.Bolt; AppCategory.DEVELOPMENT -> Icons.Rounded.Code
    AppCategory.SERVER -> Icons.Rounded.Dns; AppCategory.FILES -> Icons.Rounded.Folder; AppCategory.MONITORING -> Icons.Rounded.MonitorHeart; AppCategory.MEDIA -> Icons.Rounded.PlayCircle; AppCategory.SECURITY -> Icons.Rounded.Shield; AppCategory.NETWORK -> Icons.Rounded.Hub; AppCategory.PRODUCTIVITY -> Icons.Rounded.EditNote; AppCategory.OTHER -> Icons.Rounded.Widgets
}

@Composable
fun AppsPage(conn: Conn) {
    val app = LocalApp.current; val model = conn.apps; val apps = model.apps; val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }; var category by remember { mutableStateOf<AppCategory?>(null) }; var fav by remember { mutableStateOf(false) }; var hidden by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<AppEntry?>(null) }; var remove by remember { mutableStateOf<AppEntry?>(null) }; var test by remember { mutableStateOf<Pair<AppEntry, List<String>>?>(null) }; var report by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(app.searchApps) { if (app.searchApps > 0) focus.requestFocus() }
    // status meten zolang deze pagina open is
    LaunchedEffect(conn, apps.size) { model.scanOnce(); while (true) { delay(30_000); if (app.windowVisible) model.refreshStatus() } }
    val shown = apps.filter { it.hidden == hidden && (!fav || it.favorite) && (category == null || it.category == category) && (query.isBlank() || "${it.name} ${it.description} ${it.url} ${it.group}".contains(query.trim(), true)) }.sortedWith(compareBy({ !it.favorite }, { it.category.ordinal }, { it.name.lowercase() }))
    val visible = apps.filter { !it.hidden }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cols = columnsFor(maxWidth - 56.dp, 270.dp)
        Page("Apps", when { model.scanning -> "Searching… ${model.progress.done} of ${model.progress.total} checked"; visible.isEmpty() -> null; else -> "${visible.size} apps · ${visible.count { model.online[it.id] == true }} online" }, {
            SearchBox(query, { query = it }, Modifier.width(230.dp), "Search apps", focus) { shown.firstOrNull()?.let { model.open(it, app.toasts) } }
            OutlineButton("Add", Icons.Rounded.Add) { edit = AppEntry(profileId = conn.profile.id, name = "", url = "http://${conn.profile.sshHost}:") }
            if (model.scanning) OutlineButton("Stop", Icons.Rounded.Close) { model.cancel() } else PrimaryButton("Search server", Icons.Rounded.Radar) { model.scan() }
        }, header = {
            if (model.scanning) { LinearProgressIndicator(progress = { if (model.progress.total == 0) 0f else model.progress.done.toFloat() / model.progress.total }, Modifier.fillMaxWidth().height(3.dp), color = deck.accent, trackColor = deck.line, drawStopIndicator = {}); Spacer(Modifier.height(12.dp)) }
            if (visible.isNotEmpty() || hidden) Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterPill("All", category == null && !fav && !hidden, count = visible.size) { category = null; fav = false; hidden = false }
                if (apps.any { it.favorite }) FilterPill("Favourites", fav, Icons.Rounded.Star) { fav = !fav; category = null; hidden = false }
                visible.groupingBy { it.category }.eachCount().toSortedMap().forEach { (c, n) -> FilterPill(c.label, category == c, categoryIcon(c), n) { category = if (category == c) null else c; fav = false; hidden = false } }
                if (hidden || apps.any { it.hidden }) FilterPill("Hidden", hidden, Icons.Rounded.VisibilityOff, apps.count { it.hidden }) { hidden = !hidden; category = null; fav = false }
            }
        }) {
            model.summary?.takeIf { !model.scanning }?.let { t -> item("summary") { val action: @Composable RowScope.() -> Unit = { if (model.details.isNotBlank()) GhostButton("Details") { report = true } }; if (model.failed) WarnBox(t, action) else InfoBox(t, action) } }
            if (shown.isEmpty() && !model.scanning) item { if (apps.isEmpty()) Empty(Icons.Rounded.Apps, "No apps yet", "ServerDeck looks for containers and websites on your server and adds them here.") { PrimaryButton("Search server", Icons.Rounded.Radar) { model.scan() } } else Empty(Icons.Rounded.SearchOff, "Nothing found", "No app matches this search or filter.") }
            val (first, rest) = shown.partition { it.favorite && !fav }
            fun cards(l: List<AppEntry>) = grid(l, cols, { it.id }) { a -> AppCard(conn, a, { edit = a }, { remove = a }, { test = a to listOf("Testing…"); scope.launch { val r = if (a.tunnel.isNotBlank()) runCatching { val u = java.net.URI(model.resolve(a)); listOf("✓ This app is opened through your SSH connection") + WebProbe.diagnose("${u.scheme}://127.0.0.1:${u.port}").drop(1) }.getOrElse { listOf("✗ ${friendly(it)}") } else WebProbe.diagnose(a.url); if (test?.first?.id == a.id) test = a to r } }) }
            if (first.isNotEmpty()) { item("s:fav") { Section("Favourites") }; cards(first); if (rest.isNotEmpty()) item("s:rest") { Section("Other apps") } }
            cards(rest)
            if (model.lastScan > 0 && !model.scanning) item("last") { Small("Last searched ${Fmt.ago(model.lastScan)}", color = deck.faint) }
        }
    }
    test?.let { (a, l) -> DeckDialog("Connection test: ${a.name}", { test = null }, buttons = { if (a.container.isNotBlank()) OutlineButton("Show log", Icons.Rounded.ReceiptLong) { test = null; app.go(PageId.LOGS, PageIntent.ShowLog(LogSource.Container(a.container))) }; PrimaryButton("Close") { test = null } }) {
        l.forEach { t -> Row(verticalAlignment = Alignment.CenterVertically) { val ok = t.startsWith("✓"); val bad = t.startsWith("✗"); if (ok || bad) { Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel, null, Modifier.size(18.dp), tint = if (ok) deck.ok else deck.bad); Spacer(Modifier.width(10.dp)) } else { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)) }; Text(t.trimStart('✓', '✗', ' ')) } }
    } }
    if (report) { val clip = LocalClipboardManager.current; DeckDialog("What was found", { report = false }, 640.dp, buttons = { OutlineButton("Copy", Icons.Rounded.ContentCopy) { copyText(clip, model.details); app.toasts.show("Copied") }; PrimaryButton("Close") { report = false } }) { Box { Code(model.details, maxLines = 400) } } }
    edit?.let { e -> AppEditor(conn, e) { edit = null } }
    remove?.let { a -> ConfirmDialog("Remove ${a.name} from this list?", "The app itself keeps running on your server. It comes back the next time you search, unless you hide it instead.", "Remove", true, onYes = { model.remove(a.id); app.icons.clear(a.id) }, onDismiss = { remove = null }) }
}

@Composable
private fun AppCard(conn: Conn, a: AppEntry, onEdit: () -> Unit, onRemove: () -> Unit, onTest: () -> Unit) {
    val app = LocalApp.current; val scope = rememberCoroutineScope(); val clip = LocalClipboardManager.current; val on = conn.apps.online[a.id]; val c = conn.monitor.docker?.containers?.firstOrNull { it.name == a.container && a.container.isNotBlank() }
    ContextMenuArea({ listOf(ContextMenuItem("Open") { conn.apps.open(a, app.toasts) }, ContextMenuItem("Copy address") { copyText(clip, a.url) }, ContextMenuItem("Edit", onEdit)) }) {
        Panel(Modifier.fillMaxWidth(), onClick = { conn.apps.open(a, app.toasts) }, padding = PaddingValues(start = 15.dp, end = 8.dp, top = 14.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(a, conn, 46.dp); Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); Small(AppCatalog.subtitle(a), maxLines = 1); Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val (color, text) = when { c != null && !c.running -> deck.faint to "Stopped"; c?.health == "unhealthy" -> deck.warn to "Has a problem"; c?.health == "starting" -> deck.info to "Starting"; on == true -> deck.ok to "Online"; on == false -> deck.bad to "Not answering"; else -> deck.faint to "Checking…" }
                        Dot(color, 7.dp); Spacer(Modifier.width(6.dp)); Text(text, color = deck.muted, style = MaterialTheme.typography.labelSmall)
                        if (a.tunnel.isNotBlank()) { Spacer(Modifier.width(8.dp)); Tip("Opens through your secure SSH connection, because this computer cannot reach it directly") { Icon(Icons.Rounded.Lock, "Through SSH", Modifier.size(12.dp), tint = deck.faint) } }
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconBtn(if (a.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (a.favorite) "Remove from favourites" else "Add to favourites", tint = if (a.favorite) deck.warn else deck.faint, size = 30.dp) { conn.apps.change(a.id) { it.copy(favorite = !it.favorite) } }
                    MenuBtn { close ->
                        if (c != null) {
                            if (c.running) { MenuRow("Restart", Icons.Rounded.RestartAlt) { close(); scope.act(app.toasts, "${a.name} is restarting", { conn.monitor.refresh(true) }) { conn.backend.dockerAction(c.id, "restart").message } }; MenuRow("Stop", Icons.Rounded.Stop) { close(); scope.act(app.toasts, "${a.name} stopped", { conn.monitor.refresh(true) }) { conn.backend.dockerAction(c.id, "stop").message } } }
                            else MenuRow("Start", Icons.Rounded.PlayArrow) { close(); scope.act(app.toasts, "${a.name} started", { conn.monitor.refresh(true) }) { conn.backend.dockerAction(c.id, "start").message } }
                            MenuRow("Show log", Icons.Rounded.ReceiptLong) { close(); app.go(PageId.LOGS, PageIntent.ShowLog(LogSource.Container(c.id, c.name))) }; HorizontalDivider(color = deck.line)
                        }
                        MenuRow("Test connection", Icons.Rounded.NetworkCheck) { close(); onTest() }
                        MenuRow("Copy address", Icons.Rounded.ContentCopy) { close(); copyText(clip, a.url); app.toasts.show("Address copied") }
                        MenuRow("Edit", Icons.Rounded.Edit) { close(); onEdit() }
                        MenuRow(if (a.hidden) "Show again" else "Hide", if (a.hidden) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff) { close(); conn.apps.change(a.id) { it.copy(hidden = !a.hidden) } }
                        MenuRow("Remove from list", Icons.Rounded.DeleteOutline, danger = true) { close(); onRemove() }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppEditor(conn: Conn, e: AppEntry, onClose: () -> Unit) {
    val app = LocalApp.current; val isNew = conn.apps.apps.none { it.id == e.id }
    var name by remember { mutableStateOf(e.name) }; var url by remember { mutableStateOf(e.url) }; var cat by remember { mutableStateOf(e.category) }; var desc by remember { mutableStateOf(e.description) }; var tunnel by remember { mutableStateOf(e.tunnel.isNotBlank()) }; var err by remember { mutableStateOf<String?>(null) }; var pick by remember { mutableStateOf(false) }; var v by remember { mutableStateOf(0) }; var icon by remember { mutableStateOf(e.icon) }; var picking by remember { mutableStateOf(false) }; var health by remember { mutableStateOf(e.healthPath) }; var watch by remember { mutableStateOf(e.monitoring) }; var more by remember { mutableStateOf(false) }
    fun save() {
        val u = url.trim().let { if (it.isNotEmpty() && "://" !in it) "http://$it" else it }; err = if (name.isBlank()) "Enter a name." else AppCatalog.validateUrl(u); if (err != null) return
        val port = runCatching { java.net.URI(u).let { if (it.port > 0) it.port else if (it.scheme == "https") 443 else 80 } }.getOrDefault(80)
        conn.apps.put(e.copy(name = name.trim(), url = u, port = port, category = cat, icon = if (icon.startsWith("!")) icon else AppCatalog.iconFor(cat), monitoring = watch, healthPath = health.trim(), description = desc.trim(), tunnel = if (tunnel) e.tunnel.ifBlank { "127.0.0.1:$port" } else "", source = if (isNew || u != e.url || tunnel != e.tunnel.isNotBlank()) "manual" else e.source)); onClose()
    }
    DeckDialog(if (isNew) "Add an app" else "Edit ${e.name}", onClose, buttons = { OutlineButton("Cancel", onClick = onClose); PrimaryButton("Save", onClick = ::save) }) {
        err?.let { ErrorBox(it) }
        Row(verticalAlignment = Alignment.CenterVertically) { val own = remember(v) { app.icons.hasOwn(e.id) }
            key(v) { AppIcon(e.copy(name = name.ifBlank { "?" }, icon = icon), conn, 52.dp) }; Spacer(Modifier.width(14.dp)); OutlineButton("Picture…", Icons.Rounded.Image, small = true) { pickFile("Choose a picture")?.let { if (app.icons.setOwn(e.id, it)) { icon = icon.removePrefix("!"); v++ } else err = "This file is not a picture ServerDeck can read (use PNG, JPG or WebP)." } }; Spacer(Modifier.width(8.dp)); OutlineButton("Icon…", Icons.Rounded.EmojiSymbols, small = true) { picking = true }
            if (own || icon.startsWith("!")) { Spacer(Modifier.width(8.dp)); GhostButton("Use standard logo") { app.icons.clear(e.id); icon = icon.removePrefix("!"); v++ } } else if (!isNew) { Spacer(Modifier.width(8.dp)); GhostButton("Get logo again") { app.icons.clear(e.id); v++ } } }
        Field("Name", name, { name = it }, onEnter = ::save); Field("Address", url, { url = it }, placeholder = "http://192.168.1.10:8080", onEnter = ::save); Field("Description", desc, { desc = it }, onEnter = ::save)
        Column { Text("Category", style = MaterialTheme.typography.labelMedium, color = deck.muted); Spacer(Modifier.height(5.dp)); Box { OutlineButton(cat.label, categoryIcon(cat)) { pick = true }; DeckMenu(pick, { pick = false }) { AppCategory.entries.forEach { c -> MenuRow(c.label, categoryIcon(c)) { cat = c; pick = false } } } } }
        SwitchRow("Open through SSH", tunnel, "For apps this computer cannot reach directly. The connection then runs safely through your SSH login.") { tunnel = it }
        GhostButton(if (more) "Fewer options" else "More options", if (more) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore) { more = !more }
        if (more) { SwitchRow("Watch this app", watch, "Shows whether it answers.") { watch = it }; if (watch) Field("Address to check", health, { health = it }, placeholder = "/api/health", hint = "Only if the app has a special page for this. Leave empty to check the app itself.") }
    }
    if (picking) IconPicker(icon, { picking = false }) { icon = it; picking = false; if (app.icons.hasOwn(e.id)) app.icons.clear(e.id); v++ }
}
