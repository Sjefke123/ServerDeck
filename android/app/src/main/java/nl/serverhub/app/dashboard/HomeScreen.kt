package nl.serverhub.app.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
    var edit by remember { mutableStateOf(false) }
    var addDialog by remember { mutableStateOf(false) }
    var profileMenu by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    val myApps = apps.filter { it.profileId == profile?.id && !it.hidden }.sortedWith(compareByDescending<AppEntry> { it.favorite }.thenBy { it.order }.thenBy { it.name.lowercase() })
    val data = WidgetData(snap, history, myApps, notifs, profile)
    val shown = widgets.filter { it.enabled }.sortedBy { it.order }

    PullToRefreshBox(refreshing, onRefresh = { scope.launch { refreshing = true; hub.monitor.refreshNow(); refreshing = false } }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(Modifier.statusBarsPadding().fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("SERVER HUB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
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
            if (profile == null) { item { EmptyState(Icons.Rounded.Dns, "Nog geen server", "Voeg je Debian-server toe met de verbindingswizard.", "Server toevoegen") { nav.navigate(Routes.WIZARD) } } ; return@LazyColumn }

            item { StatusCard(conn, snap, profile!!) { scope.launch { hub.monitor.refreshNow() } } }

            if (edit) item {
                InfoBanner("Dashboard aanpassen: gebruik de pijlen om te verplaatsen, ↔ voor volle breedte en ✕ om te verwijderen.")
            }
            // Widgets in rijen van 2 (brede widgets nemen een hele rij)
            val rows = mutableListOf<List<WidgetConfig>>(); var buf = mutableListOf<WidgetConfig>()
            shown.forEach { w -> if (w.wide) { if (buf.isNotEmpty()) { rows += buf; buf = mutableListOf() }; rows += listOf(w) } else { buf += w; if (buf.size == 2) { rows += buf; buf = mutableListOf() } } }
            if (buf.isNotEmpty()) rows += buf
            items(rows, key = { r -> r.joinToString { it.type.name } }) { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { w ->
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            WidgetCard(w.type, data, nav, { openApp(hub, nav, it) }, Modifier.fillMaxSize())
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
        val missing = WidgetType.values().filter { t -> widgets.none { it.type == t && it.enabled } }
        AlertDialog(onDismissRequest = { addDialog = false }, title = { Text("Widget toevoegen") }, text = {
            Column { if (missing.isEmpty()) Text("Alle widgets staan al op het dashboard.")
                missing.forEach { t -> TextButton({ scope.launch {
                    hub.store.widgets.update { l -> val max = (l.maxOfOrNull { it.order } ?: 0) + 1
                        if (l.any { it.type == t }) l.map { if (it.type == t) it.copy(enabled = true, order = max) else it } else l + WidgetConfig(t, true, max) } }
                    addDialog = false }) { Text(t.label) } } }
        }, confirmButton = { TextButton({ addDialog = false }) { Text("Sluiten") } })
    }
}

object BuiltIn { val defaultWidgets = nl.serverhub.app.storage.HubStore.defaultWidgets() }

@Composable
private fun BoxScope.EditControls(w: WidgetConfig, shown: List<WidgetConfig>, all: List<WidgetConfig>, save: (List<WidgetConfig>) -> Unit) {
    val idx = shown.indexOfFirst { it.type == w.type }
    fun swap(a: Int, b: Int) {
        if (b !in shown.indices) return
        val x = shown[a]; val y = shown[b]
        save(all.map { when (it.type) { x.type -> it.copy(order = y.order); y.type -> it.copy(order = x.order); else -> it } })
    }
    Surface(Modifier.align(Alignment.TopEnd).padding(4.dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.95f)) {
        Row {
            IconButton({ swap(idx, idx - 1) }, Modifier.size(32.dp), enabled = idx > 0) { Icon(Icons.Rounded.ArrowUpward, "Omhoog", Modifier.size(18.dp)) }
            IconButton({ swap(idx, idx + 1) }, Modifier.size(32.dp), enabled = idx < shown.size - 1) { Icon(Icons.Rounded.ArrowDownward, "Omlaag", Modifier.size(18.dp)) }
            IconButton({ save(all.map { if (it.type == w.type) it.copy(wide = !it.wide) else it }) }, Modifier.size(32.dp)) { Icon(Icons.Rounded.UnfoldMore, "Breedte", Modifier.size(18.dp)) }
            IconButton({ save(all.map { if (it.type == w.type) it.copy(enabled = false) else it }) }, Modifier.size(32.dp)) { Icon(Icons.Rounded.Close, "Verwijderen", Modifier.size(18.dp)) }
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
