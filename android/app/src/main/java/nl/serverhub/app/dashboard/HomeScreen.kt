package nl.serverhub.app.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.appmanager.AppCard
import nl.serverhub.app.appmanager.appStatus
import nl.serverhub.app.model.*
import nl.serverhub.app.monitoring.ConnState
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.navigation.openApp
import nl.serverhub.app.ui.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(nav: NavHostController) {
    val hub = rememberHub(); val scope = rememberCoroutineScope()
    val profile by rememberActiveProfile()
    val profiles by hub.store.profiles.flow.collectAsState(initial = emptyList())
    val snap by hub.monitor.snapshot.collectAsState(); val conn by hub.monitor.conn.collectAsState(); val history by hub.monitor.history.collectAsState()
    val apps by hub.store.apps.flow.collectAsState(initial = emptyList())
    val widgets by hub.store.widgets.flow.collectAsState(initial = BuiltIn.defaultWidgets)
    val notifs by hub.store.notifHistory.flow.collectAsState(initial = emptyList())
    val settingsNow by hub.store.settings.flow.collectAsState(initial = AppSettings())
    LaunchedEffect(Unit) {
        if (hub.availableUpdate == null) runCatching {
            val i = nl.serverhub.app.update.Updater.check(hub.clients.plainHttp(), settingsNow.updateRepo, settingsNow.updateBranch, hub.secrets.get("github_token"))
            if (nl.serverhub.app.update.Updater.isNewer(i, nl.serverhub.app.BuildConfig.VERSION_CODE)) hub.availableUpdate = i
        }
    }
    var edit by remember { mutableStateOf(false) }
    var addDialog by remember { mutableStateOf(false) }
    var pickDialog by remember { mutableStateOf(false) }
    var profileMenu by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    val myApps = remember(apps, profile?.id) { apps.filter { it.profileId == profile?.id && !it.hidden }.sortedWith(compareByDescending<AppEntry> { it.favorite }.thenBy { it.order }.thenBy { it.name.lowercase() }) }
    val data = remember(snap, history, myApps, notifs, profile) { WidgetData(snap, history, myApps, notifs, profile) }
    val shown = remember(widgets) { widgets.filter { it.enabled }.sortedBy { it.order } }

    PullToRefreshBox(refreshing, onRefresh = { scope.launch { refreshing = true; hub.monitor.refreshNow(); refreshing = false } }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(Modifier.statusBarsPadding().fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${greeting()} · ServerDeck", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Box {
                            Row(Modifier.clickableNoRipple { profileMenu = true }, verticalAlignment = Alignment.CenterVertically) {
                                Text(profile?.name ?: "Geen server", style = MaterialTheme.typography.headlineMedium)
                                if (profiles.size > 1) Icon(Icons.Rounded.ArrowDropDown, null)
                            }
                            DropdownMenu(profileMenu, { profileMenu = false }) {
                                profiles.forEach { p -> DropdownMenuItem({ Text(p.name) }, onClick = {
                                    profileMenu = false; scope.launch { hub.store.settings.update { it.copy(activeProfileId = p.id) }; hub.monitor.refreshNow() }
                                }, leadingIcon = { if (p.id == profile?.id) Icon(Icons.Rounded.Check, null) }) }
                                DropdownMenuItem({ Text("Server toevoegen…") }, onClick = { profileMenu = false; nav.navigate(Routes.profile("new")) }, leadingIcon = { Icon(Icons.Rounded.Add, null) })
                            }
                        }
                    }
                    IconButton({ edit = !edit }) { Icon(if (edit) Icons.Rounded.Check else Icons.Rounded.Tune, "Dashboard aanpassen") }
                }
            }
            hub.availableUpdate?.let { u -> item { HubCard(accentBorder = true, onClick = { nav.navigate(Routes.SETTINGS) }) { Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp)); Column(Modifier.weight(1f)) { Text("Nieuwe ServerDeck-versie ${u.versionName}", style = MaterialTheme.typography.titleMedium); Text("Tik om te updaten", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Icon(Icons.Rounded.ChevronRight, null) } } } }
            if (profile == null) { item { EmptyState(Icons.Rounded.Dns, "Nog geen server", "Voeg je Debian-server toe met de verbindingswizard.", "Server toevoegen") { nav.navigate(Routes.WIZARD) } } ; return@LazyColumn }

            item { StatusCard(conn, snap, profile!!) { scope.launch { hub.monitor.refreshNow() } } }
            item {
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf(Triple("Terminal", Icons.Rounded.Terminal, Routes.SSH), Triple("Bestanden", Icons.Rounded.Folder, Routes.FILES), Triple("Server", Icons.Rounded.Dns, Routes.SERVER), Triple("Back-ups", Icons.Rounded.Backup, Routes.BACKUP), Triple("Meldingen", Icons.Rounded.Notifications, Routes.NOTIFICATIONS))) { (l, ic, r) ->
                        AssistChip({ nav.navigate(r) }, { Text(l) }, leadingIcon = { Icon(ic, null, Modifier.size(18.dp)) }, shape = androidx.compose.foundation.shape.RoundedCornerShape(50))
                    }
                }
                snap.updates?.takeIf { it.count > 0 }?.let { u -> Spacer(Modifier.height(8.dp)); AssistChip({ nav.navigate(Routes.SERVER) }, { Text("${u.count} updates op de server${if (u.security > 0) " (${u.security} beveiliging)" else ""}") }, leadingIcon = { Icon(Icons.Rounded.SystemUpdate, null, Modifier.size(18.dp)) }) }
            }

            if (edit) item {
                InfoBanner("Dashboard aanpassen: gebruik de pijlen om te verplaatsen, ↔ voor volle breedte en ✕ om te verwijderen.")
            }
            // Widgets in rijen van 2 (brede widgets nemen een hele rij)
            val rows = packRows(shown)
            items(rows, key = { r -> r.joinToString { it.key } }) { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { w ->
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            if (w.type == WidgetType.APP) AppWidget(w, data, nav, Modifier.fillMaxSize()) else WidgetCard(w.type, data, nav, { openApp(hub, nav, it) }, Modifier.fillMaxSize())
                            if (edit) EditControls(w, shown, widgets) { new -> scope.launch { hub.store.widgets.set(new) } }
                        }
                    }
                    if (row.size == 1 && !row[0].wide) Spacer(Modifier.weight(1f))
                }
            }
            if (edit) item { OutlinedButton({ addDialog = true }, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text("Widget toevoegen") } }

            // Favorieten & apps
            val favs = myApps.filter { it.favorite }
            if (favs.isNotEmpty()) item { SectionHeader("Favorieten") }
            items(favs, key = { "f" + it.id }) { a -> AppCard(a, appStatus(snap, a), { openApp(hub, nav, a) }, { scope.launch { hub.store.apps.update { l -> l.map { if (it.id == a.id) it.copy(favorite = false) else it } } } }) }
            item { SectionHeader("Applicaties", action = { TextButton({ nav.navigate(Routes.APPS) }) { Text("Alles beheren") } }) }
            if (myApps.isEmpty()) item { EmptyState(Icons.Rounded.Apps, "Nog geen apps", "Ontdek apps automatisch via Docker of voeg ze handmatig toe.", "Apps ontdekken") { nav.navigate(Routes.DISCOVER) } }
            items(myApps.filter { !it.favorite }, key = { it.id }) { a ->
                AppCard(a, appStatus(snap, a), { openApp(hub, nav, a) }, { scope.launch { hub.store.apps.update { l -> l.map { if (it.id == a.id) it.copy(favorite = true) else it } } } })
            }
        }
    }

    if (addDialog) {
        val missing = WidgetType.values().filter { t -> t != WidgetType.APP && widgets.none { it.type == t && it.enabled } }
        AlertDialog(onDismissRequest = { addDialog = false }, title = { Text("Widget toevoegen") }, text = {
            Column { if (missing.isEmpty()) Text("Alle widgets staan al op het dashboard.")
                missing.forEach { t -> TextButton({ scope.launch {
                    hub.store.widgets.update { l -> val max = (l.maxOfOrNull { it.order } ?: 0) + 1
                        if (l.any { it.type == t }) l.map { if (it.type == t) it.copy(enabled = true, order = max) else it } else l + WidgetConfig(t, true, max) } }
                    addDialog = false }) { Text(t.label) } } }
        }, confirmButton = { Row { TextButton({ addDialog = false; pickDialog = true }) { Text("Apps & containers kiezen…") }; TextButton({ addDialog = false }) { Text("Sluiten") } } })
    }
    if (pickDialog) AppWidgetPicker(myApps, snap.docker?.containers.orEmpty(), widgets, { pickDialog = false }) { new -> scope.launch { hub.store.widgets.set(new) } }
}

fun greeting(): String = when (java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) { in 5..11 -> "Goedemorgen"; in 12..17 -> "Goedemiddag"; in 18..22 -> "Goedenavond"; else -> "Goedenacht" }

object BuiltIn { val defaultWidgets = nl.serverhub.app.storage.HubStore.defaultWidgets() }

@Composable
private fun BoxScope.EditControls(w: WidgetConfig, shown: List<WidgetConfig>, all: List<WidgetConfig>, save: (List<WidgetConfig>) -> Unit) {
    val idx = shown.indexOfFirst { it.key == w.key }
    fun swap(a: Int, b: Int) {
        if (b !in shown.indices) return
        val x = shown[a]; val y = shown[b]
        save(all.map { when (it.key) { x.key -> it.copy(order = y.order); y.key -> it.copy(order = x.order); else -> it } })
    }
    Surface(Modifier.align(Alignment.TopEnd).padding(4.dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.95f)) {
        Row {
            IconButton({ swap(idx, idx - 1) }, Modifier.size(32.dp), enabled = idx > 0) { Icon(Icons.Rounded.ArrowUpward, "Omhoog", Modifier.size(18.dp)) }
            IconButton({ swap(idx, idx + 1) }, Modifier.size(32.dp), enabled = idx < shown.size - 1) { Icon(Icons.Rounded.ArrowDownward, "Omlaag", Modifier.size(18.dp)) }
            IconButton({ save(all.map { if (it.key == w.key) it.copy(wide = !it.wide) else it }) }, Modifier.size(32.dp)) { Icon(Icons.Rounded.UnfoldMore, "Breedte", Modifier.size(18.dp)) }
            IconButton({ save(all.map { if (it.key == w.key) it.copy(enabled = false) else it }) }, Modifier.size(32.dp)) { Icon(Icons.Rounded.Close, "Verwijderen", Modifier.size(18.dp)) }
        }
    }
}

@Composable
private fun StatusCard(conn: ConnState, snap: nl.serverhub.app.monitoring.Snapshot, profile: ServerProfile, onRetry: () -> Unit) {
    val sys = snap.system
    HubCard(accentBorder = conn == ConnState.ONLINE) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(when (conn) { ConnState.ONLINE -> Status.OK; ConnState.OFFLINE -> Status.BAD; else -> Status.WARN }, size = 14)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(when (conn) { ConnState.ONLINE -> "Online"; ConnState.OFFLINE -> "Offline"; ConnState.CONNECTING -> "Verbinden…"; ConnState.NO_PROFILE -> "Geen profiel" }, style = MaterialTheme.typography.titleLarge)
                Text(sys?.hostname?.ifBlank { null } ?: profile.address(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (conn == ConnState.OFFLINE) TextButton(onRetry) { Text("Opnieuw") }
        }
        if (conn == ConnState.OFFLINE) {
            Spacer(Modifier.height(8.dp))
            ErrorBanner(snap.error ?: "Server niet bereikbaar.")
            if (snap.fromCache && sys != null) { Spacer(Modifier.height(6.dp)); InfoBanner("Offline modus: laatst bekende gegevens van ${Fmt.ago(snap.time)}.") }
        }
        if (sys != null) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                RingGauge(sys.cpuPercent, "CPU"); RingGauge(sys.mem.percent, "RAM")
                RingGauge(sys.disks.maxOfOrNull { it.percent } ?: 0.0, "Schijf")
            }
            Spacer(Modifier.height(10.dp))
            KeyValueRow("Netwerk", "↓ ${Fmt.rate(sys.net.rxRate)}   ↑ ${Fmt.rate(sys.net.txRate)}")
            KeyValueRow("Uptime", Fmt.uptime(sys.uptimeS))
            sys.temperatureC?.let { KeyValueRow("Temperatuur", "${"%.0f".format(it)} °C") }
            snap.docker?.takeIf { it.available }?.let { KeyValueRow("Docker", "${it.containers.count { c -> c.state == "running" }} / ${it.containers.size} actief") }
            KeyValueRow("Actieve services", "${sys.servicesRunning}")
        }
    }
}

@Composable
private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.then(Modifier.clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClick = onClick))


/** Selecteerbare lijst: kies voor welke apps en containers een widget op Home komt. */
@Composable
private fun AppWidgetPicker(apps: List<AppEntry>, containers: List<nl.serverhub.app.serverapi.ContainerInfo>, current: List<WidgetConfig>, onDismiss: () -> Unit, onSave: (List<WidgetConfig>) -> Unit) {
    val appKeys = apps.map { WidgetConfig(WidgetType.APP, appId = it.id).key }
    val extra = containers.filter { c -> apps.none { AppMatch.container(it, containers)?.id == c.id } }
    val contKeys = extra.map { WidgetConfig(WidgetType.APP, container = it.name).key }
    val on = remember { mutableStateMapOf<String, Boolean>().also { m -> (appKeys + contKeys).forEach { k -> m[k] = current.any { it.key == k && it.enabled } } } }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Widgets kiezen") }, text = {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            Row { TextButton({ on.keys.forEach { on[it] = true } }) { Text("Alles") }; TextButton({ on.keys.forEach { on[it] = false } }) { Text("Niets") } }
            if (apps.isNotEmpty()) Text("Apps", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            apps.forEach { a -> val k = WidgetConfig(WidgetType.APP, appId = a.id).key; Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(on[k] == true, { on[k] = it }); Text(a.name) } }
            if (extra.isNotEmpty()) Text("Containers zonder website", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            extra.forEach { c -> val k = WidgetConfig(WidgetType.APP, container = c.name).key; Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(on[k] == true, { on[k] = it }); Text(c.name) } }
            if (apps.isEmpty() && extra.isEmpty()) Text("Nog geen apps of containers gevonden.")
        }
    }, confirmButton = { TextButton({
        var list = current; var order = (current.maxOfOrNull { it.order } ?: 0)
        (apps.map { WidgetConfig(WidgetType.APP, appId = it.id) } + extra.map { WidgetConfig(WidgetType.APP, container = it.name) }).forEach { w ->
            val want = on[w.key] == true; val ex = list.firstOrNull { it.key == w.key }
            list = if (ex != null) list.map { if (it.key == w.key) it.copy(enabled = want) else it } else if (want) list + w.copy(order = ++order) else list
        }
        onSave(list); onDismiss()
    }) { Text("Opslaan") } }, dismissButton = { TextButton(onDismiss) { Text("Annuleren") } })
}

private fun packRows(shown: List<WidgetConfig>): List<List<WidgetConfig>> {
    val rows = mutableListOf<List<WidgetConfig>>(); var buf = mutableListOf<WidgetConfig>()
    shown.forEach { w -> if (w.wide) { if (buf.isNotEmpty()) { rows += buf; buf = mutableListOf() }; rows += listOf(w) } else { buf += w; if (buf.size == 2) { rows += buf; buf = mutableListOf() } } }
    if (buf.isNotEmpty()) rows += buf
    return rows
}
