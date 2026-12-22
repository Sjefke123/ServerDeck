package nl.serverhub.app.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.model.*
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.security.SecretStore
import nl.serverhub.app.ui.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfilesScreen(nav: NavHostController) {
    val hub = rememberHub(); val scope = rememberCoroutineScope()
    val profiles by hub.store.profiles.flow.collectAsState(initial = emptyList())
    val settings by hub.store.settings.flow.collectAsState(initial = AppSettings())
    val history by hub.store.connHistory.flow.collectAsState(initial = emptyList())
    var delete by remember { mutableStateOf<ServerProfile?>(null) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text("Server profiles") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Back") } },
            actions = { IconButton({ nav.navigate(Routes.profile("new")) }) { Icon(Icons.Rounded.Add, "Add") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent))
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (profiles.isEmpty()) item { EmptyState(Icons.Rounded.Dns, "No servers", "Add your first server.", "Add server") { nav.navigate(Routes.WIZARD) } }
            items(profiles, key = { it.id }) { p ->
                val active = p.id == (settings.activeProfileId.ifBlank { profiles.firstOrNull()?.id })
                HubCard(accentBorder = active, onClick = { nav.navigate(Routes.profile(p.id)) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.titleMedium)
                            Text("${p.connectionType.label} · ${p.address()}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            history.lastOrNull { it.profileId == p.id }?.let { Text("${if (it.ok) "Verbonden" else "Mislukt"} · ${Fmt.ago(it.time)}", style = MaterialTheme.typography.labelSmall, color = if (it.ok) Palette.ok else Palette.bad) }
                        }
                        if (active) Text("ACTIVE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        else TextButton({ scope.launch { hub.store.settings.update { it.copy(activeProfileId = p.id) }; hub.monitor.refreshNow() } }) { Text("Activate") }
                        IconButton({ delete = p }) { Icon(Icons.Rounded.Delete, "Delete") }
                    }
                }
            }
            item { SectionHeader("Connection history") }
            if (history.isEmpty()) item { Text("No events yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(history.takeLast(20).reversed()) { e ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(if (e.ok) Status.OK else Status.BAD); Spacer(Modifier.width(10.dp))
                    Column { Text(if (e.ok) "Connected" else "Connection lost", style = MaterialTheme.typography.bodyMedium); Text("${Fmt.time(e.time)} · ${e.detail}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
    delete?.let { p ->
        ConfirmDialog("Delete profile?", "\"${p.name}\", its apps in the catalog and saved secrets are removed from ServerDeck. The server itself is not touched.", "Delete", true, {
            scope.launch {
                hub.secrets.remove(SecretStore.hubToken(p.id)); hub.secrets.remove(SecretStore.sshPassword(p.id))
                if (hub.store.profiles.get().none { it.id != p.id && it.sshHost == p.sshHost && it.sshPort == p.sshPort }) hub.ssh.forgetHost("${p.sshHost}:${p.sshPort}")
                hub.store.profiles.update { l -> l.filter { it.id != p.id } }; hub.store.apps.update { l -> l.filter { it.profileId != p.id } }
                hub.store.settings.update { s -> if (s.activeProfileId == p.id) s.copy(activeProfileId = "") else s }
                hub.clients.invalidate()
            }
        }, { delete = null })
    }
}
