package nl.serverhub.app.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.monitoring.ConnState
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.security.SecretStore
import nl.serverhub.app.ui.rememberActiveProfile
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*

@Composable
fun ProfilesScreen(nav: NavHostController, back: () -> Unit) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val profiles by hub.store.profiles.flow.collectAsState(initial = null); val active by rememberActiveProfile(); val history by hub.store.connHistory.flow.collectAsState(initial = emptyList()); val snap by hub.monitor.snapshot.collectAsState(); val conn by hub.monitor.conn.collectAsState()
    var remove by remember { mutableStateOf<ServerProfile?>(null) }; val list = profiles ?: return Loading()
    CompositionLocalProvider(LocalBack provides back) { Page("Servers", null, { IconBtn(Icons.Rounded.Add, "Add server", tint = deck.accent) { nav.navigate(Routes.profile("new")) } }) {
        if (list.isEmpty()) item("none") { Empty(Icons.Rounded.Dns, "No servers yet", "Add your first server. You only need its address and your login.") { PrimaryButton("Add server", Icons.Rounded.Add) { nav.navigate(Routes.profile("new")) } } }
        items(list.size, { list[it].id }) { i -> val p = list[i]; val on = p.id == active?.id; val s = snap.system?.takeIf { on && !snap.fromCache }
            Panel(Modifier.fillMaxWidth(), accent = on, onClick = { if (on) nav.navigate(Routes.profile(p.id)) else scope.launch { hub.store.settings.update { it.copy(activeProfileId = p.id) }; hub.monitor.refreshNow() } }, padding = PaddingValues(start = 18.dp, end = 8.dp, top = 16.dp, bottom = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { OsIcon(s?.os.orEmpty(), 42.dp); Spacer(Modifier.width(14.dp)); Column(Modifier.weight(1f)) { Title(p.name); Small(if (p.sshUser.isBlank()) p.address() else "${p.sshUser}@${p.sshHost}", maxLines = 1) }
                    MenuBtn { close -> MenuRow("Edit", Icons.Rounded.Edit) { close(); nav.navigate(Routes.profile(p.id)) }; MenuRow("Remove", Icons.Rounded.DeleteOutline, danger = true) { close(); remove = p } } }
                Spacer(Modifier.height(12.dp)); Row(verticalAlignment = Alignment.CenterVertically) { val last = history.lastOrNull { it.profileId == p.id }
                    if (on) { Dot(when (conn) { ConnState.ONLINE -> deck.ok; ConnState.OFFLINE -> deck.bad; else -> deck.faint }); Spacer(Modifier.width(8.dp)); Small(when (conn) { ConnState.ONLINE -> "Online" + (s?.let { " · up ${Fmt.uptime(it.uptimeS)}" } ?: ""); ConnState.OFFLINE -> "Offline"; else -> "Connecting…" }) }
                    else { Small(last?.let { "${if (it.ok) "Last connected" else "Last tried"} ${Fmt.ago(it.time)}" } ?: "Not used yet", color = deck.faint) }; Spacer(Modifier.weight(1f)); if (!on) Small("Tap to switch", Modifier.padding(end = 10.dp), color = deck.accentText) }
            } }
        if (history.isNotEmpty()) { item("h") { Section("Connections") }; item("history") { Panel(Modifier.fillMaxWidth(), padding = PaddingValues(8.dp)) { history.takeLast(20).reversed().forEach { e -> RowItem { Dot(if (e.ok) deck.ok else deck.bad); Spacer(Modifier.width(13.dp)); Column(Modifier.weight(1f)) { Text((if (e.ok) "Connected" else "Connection lost") + (list.firstOrNull { it.id == e.profileId }?.takeIf { list.size > 1 }?.let { " · ${it.name}" } ?: "")); if (!e.ok) Small(e.detail, maxLines = 2) }; Spacer(Modifier.width(10.dp)); Small(Fmt.ago(e.time), color = deck.faint) } } } } }
    } }
    remove?.let { p -> ConfirmDialog("Remove ${p.name}?", "The saved login, apps and history of this server are removed from this phone. Nothing changes on the server itself.", "Remove", true, onYes = { hub.appScope.launch {
        hub.ssh.closeFor(p.sshHost, p.sshPort, p.sshUser)
        val apps = hub.store.apps.get().filter { it.profileId == p.id }.map { it.id }.toSet()
        hub.secrets.remove(SecretStore.hubToken(p.id)); hub.secrets.remove(SecretStore.sshPassword(p.id)); apps.forEach { hub.secrets.remove(SecretStore.appBasicPassword(it)); nl.serverhub.app.appmanager.AppIconStore.remove(hub, it) }
        if (hub.store.profiles.get().none { it.id != p.id && it.sshHost == p.sshHost && it.sshPort == p.sshPort }) hub.ssh.forgetHost("${p.sshHost}:${p.sshPort}")
        hub.store.profiles.update { l -> l.filter { it.id != p.id } }; hub.store.apps.update { l -> l.filter { it.profileId != p.id } }; hub.store.widgets.update { l -> l.filterNot { it.appId in apps } }
        hub.store.metrics.update { it - p.id }; hub.store.statusCache.update { it - p.id }; hub.store.connHistory.update { l -> l.filterNot { it.profileId == p.id } }; hub.store.trustedCerts.update { m -> m.filterKeys { !it.startsWith("${p.id}|") } }; hub.store.alertState.update { m -> m.filterKeys { !it.startsWith("${p.id}|") } }
        hub.store.settings.update { s -> if (s.activeProfileId == p.id) s.copy(activeProfileId = "") else s }; hub.clients.invalidate(); hub.monitor.refreshNow()
    } }, onDismiss = { remove = null }) }
}
