package nl.serverhub.app.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.HubHost
import nl.serverhub.app.appmanager.AppIcon
import nl.serverhub.app.model.*
import nl.serverhub.app.monitoring.ConnState
import nl.serverhub.app.monitoring.Snapshot
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.navigation.openApp
import nl.serverhub.app.problems
import nl.serverhub.app.serverapi.ContainerInfo
import nl.serverhub.app.storage.HubStore
import nl.serverhub.app.ui.rememberActiveProfile
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(nav: NavHostController, host: HubHost) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val profile by rememberActiveProfile(); val snap by hub.monitor.snapshot.collectAsState(); val conn by hub.monitor.conn.collectAsState()
    val apps by hub.store.apps.flow.collectAsState(initial = emptyList()); val widgets by hub.store.widgets.flow.collectAsState(initial = null); val notifs by hub.store.notifHistory.flow.collectAsState(initial = emptyList()); val live by hub.monitor.live.collectAsState(); val metrics by hub.store.metrics.flow.collectAsState(initial = emptyMap()); val scan by hub.scan.state.collectAsState()
    var edit by remember { mutableStateOf(false) }; var add by remember { mutableStateOf(false) }; var pick by remember { mutableStateOf(false) }; var refreshing by remember { mutableStateOf(false) }
    val mine = remember(apps, profile?.id) { apps.filter { it.profileId == profile?.id && !it.hidden }.sortedWith(compareByDescending<AppEntry> { it.favorite }.thenByDescending { it.lastOpened }.thenBy { it.order }) }
    val all = widgets.orEmpty(); val ids = mine.map { it.id }.toSet()
    // widgets van apps van een andere server horen hier niet
    val shown = remember(all, ids) { all.filter { it.enabled && (it.appId == null || it.appId in ids) }.sortedBy { it.order } }
    val data = WidgetData(snap, mine, notifs, live, metrics[profile?.id].orEmpty()); val unread = notifs.count { !it.read }
    PullToRefreshBox(refreshing, { scope.launch { refreshing = true; hub.monitor.refreshNow(); refreshing = false } }) { BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth - sidePadding * 2; val cols = if (w >= 700.dp) 3 else 2; val icons = ((w + 4.dp) / 82.dp).toInt().coerceIn(4, 10)
        ScrollList(padding = PaddingValues(start = sidePadding, end = sidePadding, top = 8.dp, bottom = 24.dp)) {
            item("head") { Header(nav, snap, unread, edit) { edit = !edit } }
            hub.availableUpdate?.let { u -> item("update") { InfoBox("Version ${u.versionName} of ServerDeck is ready.") { GhostButton("Update") { nav.navigate(Routes.SETTINGS) } } } }
            val p = profile
            if (p == null) { item("none") { if (conn == ConnState.NO_PROFILE) Empty(Icons.Rounded.Dns, "No server yet", "Add your server. You only need its address and your login.") { PrimaryButton("Add server", Icons.Rounded.Add) { nav.navigate(Routes.profile("new")) } } else Loading() }; return@ScrollList }
            item("status") { StatusCard(conn, snap, p) { scope.launch { hub.monitor.refreshNow() } } }
            val problems = snap.problems(conn).filter { it.page != PageId.DASH }
            if (problems.isNotEmpty()) item("problems") { ProblemsCard(problems) { host.go(it) } }
            item("quick") { Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(PageId.TERMINAL, PageId.FILES, PageId.DOCKER, PageId.UPDATES, PageId.LOGS, PageId.BACKUPS).forEach { q -> FilterPill(q.label, false, q.icon) { host.go(q) } } } }
            item("apps") { DashCard("Apps", Icons.Rounded.Apps, "All apps", { nav.navigate(Routes.APPS) { launchSingleTop = true } }) {
                if (mine.isEmpty()) { if (scan.running) { Muted("Looking for apps on your server… ${scan.progress.done} of ${scan.progress.total}"); Spacer(Modifier.height(10.dp)); LinearProgressIndicator(Modifier.fillMaxWidth(), color = deck.accent, trackColor = deck.line) } else { Muted(scan.summary ?: "No apps found yet."); Spacer(Modifier.height(10.dp)); OutlineButton("Search server", Icons.Rounded.Radar) { hub.scan.start(p) } } }
                else mine.take(icons * 2).chunked(icons).forEach { row -> Row { row.forEach { a -> AppShortcut(a, snap.appHealth[a.id], Modifier.weight(1f)) { openApp(hub, nav, a, host.toasts) } }; repeat(icons - row.size) { Spacer(Modifier.weight(1f)) } } }
            } }
            if (edit) item("hint") { InfoBox("Arrows move a block, ↔ makes it wider, ✕ removes it.") }
            val rows = packRows(shown, cols)
            items(rows.size, { i -> rows[i].joinToString { it.key } }) { i -> val row = rows[i]
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { x -> Column(Modifier.weight(1f).fillMaxHeight()) { if (edit) EditControls(x, shown, all) { n -> scope.launch { hub.store.widgets.set(n) } }; Box(Modifier.weight(1f).fillMaxWidth(), propagateMinConstraints = true) { if (x.type == WidgetType.APP) AppWidget(x, data, host) { openApp(hub, nav, it, host.toasts) } else WidgetCard(x.type, data, nav, host) { openApp(hub, nav, it, host.toasts) } } } }
                    if (!row[0].wide) repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            item("edit") { if (edit) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { OutlineButton("Add block", Icons.Rounded.Add) { add = true }; OutlineButton("Choose apps") { pick = true }; PrimaryButton("Done") { edit = false } } else GhostButton("Customize this page", Icons.Rounded.Tune) { edit = true } }
        }
    } }
    if (add) { val missing = WidgetType.entries.filter { t -> t != WidgetType.APP && all.none { it.type == t && it.enabled } }; DeckDialog("Add a block", { add = false }, buttons = { PrimaryButton("Close") { add = false } }) { if (missing.isEmpty()) Muted("Everything is already on this page."); Column { missing.forEach { t -> RowItem(onClick = { add = false; scope.launch { hub.store.widgets.update { l -> val max = (l.maxOfOrNull { it.order } ?: 0) + 1; if (l.any { it.type == t }) l.map { if (it.type == t) it.copy(enabled = true, order = max) else it } else l + WidgetConfig(t, true, max, wide = t == WidgetType.CHART) } } }) { Icon(Icons.Rounded.Add, null, tint = deck.accent); Spacer(Modifier.width(12.dp)); Text(t.label) } } } } }
    if (pick) AppPicker(mine, snap.docker?.containers.orEmpty(), all, { pick = false }) { n -> scope.launch { hub.store.widgets.set(n) } }
}

@Composable
private fun AppShortcut(a: AppEntry, up: Boolean?, modifier: Modifier, onClick: () -> Unit) = Column(modifier.clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Open ${a.name}", onClick = onClick).padding(vertical = 9.dp, horizontal = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Box { AppIcon(a, 48.dp); if (up == false) Dot(deck.bad, 11.dp, Modifier.align(Alignment.TopEnd).offset(3.dp, (-3).dp)) }
    Spacer(Modifier.height(7.dp)); Text(a.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Header(nav: NavHostController, snap: Snapshot, unread: Int, edit: Boolean, onEdit: () -> Unit) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val profile by rememberActiveProfile(); val profiles by hub.store.profiles.flow.collectAsState(initial = emptyList()); var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Choose a server") { open = true }.padding(vertical = 4.dp, horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) { OsIcon(snap.system?.os.orEmpty(), 38.dp); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f, fill = false)) { Text(profile?.name ?: "ServerDeck", style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); Small(profile?.sshHost?.ifBlank { null } ?: profile?.address() ?: "Your servers", maxLines = 1) }; Icon(Icons.Rounded.UnfoldMore, null, Modifier.padding(start = 6.dp).size(18.dp), tint = deck.faint) }
            DeckMenu(open, { open = false }) { profiles.forEach { p -> MenuRow(p.name, checked = p.id == profile?.id) { open = false; scope.launch { hub.store.settings.update { it.copy(activeProfileId = p.id) }; hub.monitor.refreshNow() } } }; if (profiles.isNotEmpty()) HorizontalDivider(color = deck.line); MenuRow("Add a server", Icons.Rounded.Add) { open = false; nav.navigate(Routes.profile("new")) }; MenuRow("Manage servers", Icons.Rounded.Dns) { open = false; nav.navigate(Routes.PROFILES) } }
        }
        Box { IconBtn(if (unread > 0) Icons.Rounded.NotificationsActive else Icons.Rounded.Notifications, "Notifications") { nav.navigate(Routes.NOTIFICATIONS) }; if (unread > 0) Dot(deck.bad, 9.dp, Modifier.align(Alignment.TopEnd).offset((-7).dp, 7.dp)) }
        if (edit) IconBtn(Icons.Rounded.Check, "Done", tint = deck.accent, onClick = onEdit)
    }
}

@Composable
private fun StatusCard(conn: ConnState, snap: Snapshot, p: ServerProfile, onRetry: () -> Unit) {
    val s = snap.system
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when (conn) { ConnState.ONLINE -> Chip("Online", deck.ok, Icons.Rounded.CheckCircle); ConnState.OFFLINE -> Chip("Offline", deck.bad, Icons.Rounded.CloudOff); else -> { CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp); Spacer(Modifier.width(9.dp)); Muted("Connecting to ${p.name}…") } }
            Spacer(Modifier.weight(1f)); if (conn == ConnState.ONLINE && s != null) Small("up ${Fmt.uptime(s.uptimeS)}") else if (conn == ConnState.OFFLINE) GhostButton("Try again", Icons.Rounded.Refresh, onClick = onRetry)
        }
        if (conn == ConnState.OFFLINE) { Spacer(Modifier.height(12.dp)); Text(snap.error ?: "The server cannot be reached.", color = deck.muted); if (snap.fromCache) { Spacer(Modifier.height(4.dp)); Small("Below is the last known situation, from ${Fmt.ago(snap.time)}.", color = deck.faint) } }
        if (s != null) {
            Spacer(Modifier.height(16.dp)); Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) { Ring(s.cpuPercent, 82.dp, "CPU"); Ring(s.mem.percent, 82.dp, "Memory"); Ring(s.disks.maxOfOrNull { it.percent } ?: 0.0, 82.dp, "Disk") }
            Spacer(Modifier.height(14.dp)); Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.SwapVert, null, Modifier.size(16.dp), tint = deck.faint); Spacer(Modifier.width(6.dp)); Small("↓ ${Fmt.rate(s.net.rxRate)}   ↑ ${Fmt.rate(s.net.txRate)}"); Spacer(Modifier.weight(1f)); s.temperatureC?.let { Small("${it.toInt()} °C") } }
        }
    }
}

@Composable
private fun EditControls(w: WidgetConfig, shown: List<WidgetConfig>, all: List<WidgetConfig>, save: (List<WidgetConfig>) -> Unit) {
    val i = shown.indexOfFirst { it.key == w.key }
    fun swap(b: Int) { val y = shown.getOrNull(b) ?: return; save(all.map { when (it.key) { w.key -> it.copy(order = y.order); y.key -> it.copy(order = w.order); else -> it } }) }
    Row { IconBtn(Icons.Rounded.ArrowUpward, "Move up", i > 0, size = 36.dp) { swap(i - 1) }; IconBtn(Icons.Rounded.ArrowDownward, "Move down", i < shown.size - 1, size = 36.dp) { swap(i + 1) }; IconBtn(Icons.Rounded.UnfoldMore, "Change width", size = 36.dp) { save(all.map { if (it.key == w.key) it.copy(wide = !it.wide) else it }) }; IconBtn(Icons.Rounded.Close, "Remove", tint = deck.bad, size = 36.dp) { save(all.map { if (it.key == w.key) it.copy(enabled = false) else it }) } }
}

/** Kies welke apps en containers een eigen blok krijgen. */
@Composable
private fun AppPicker(apps: List<AppEntry>, containers: List<ContainerInfo>, current: List<WidgetConfig>, onDismiss: () -> Unit, onSave: (List<WidgetConfig>) -> Unit) {
    val extra = containers.filter { c -> apps.none { AppMatch.container(it, containers)?.id == c.id } }; val options = apps.map { WidgetConfig(WidgetType.APP, appId = it.id) to it.name } + extra.map { WidgetConfig(WidgetType.APP, container = it.name) to it.name }
    val on = remember { mutableStateMapOf<String, Boolean>().also { m -> options.forEach { (w, _) -> m[w.key] = current.any { it.key == w.key && it.enabled } } } }
    DeckDialog("Which apps get a block?", onDismiss, buttons = { GhostButton("None") { on.keys.toList().forEach { on[it] = false } }; GhostButton("All") { on.keys.toList().forEach { on[it] = true } }; PrimaryButton("Save") {
        var list = current; var order = current.maxOfOrNull { it.order } ?: 0
        options.forEach { (w, _) -> val want = on[w.key] == true; list = if (list.any { it.key == w.key }) list.map { if (it.key == w.key) it.copy(enabled = want) else it } else if (want) list + w.copy(order = ++order) else list }
        onSave(list); onDismiss()
    } }) { if (options.isEmpty()) Muted("No apps or containers found yet."); Column { options.forEach { (w, n) -> CheckRow(n, on[w.key] == true) { on[w.key] = it } } } }
}

fun packRows(shown: List<WidgetConfig>, cols: Int): List<List<WidgetConfig>> {
    val rows = ArrayList<List<WidgetConfig>>(); var buf = ArrayList<WidgetConfig>()
    fun flush() { if (buf.isNotEmpty()) { rows += buf; buf = ArrayList() } }
    shown.forEach { w -> if (w.wide) { flush(); rows += listOf(w) } else { buf += w; if (buf.size == cols) flush() } }; flush(); return rows
}
object BuiltIn { val defaultWidgets = HubStore.defaultWidgets() }
