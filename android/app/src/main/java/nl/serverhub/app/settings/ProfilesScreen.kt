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
        TopAppBar(title = { Text("Serverprofielen") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Terug") } },
            actions = { IconButton({ nav.navigate(Routes.profile("new")) }) { Icon(Icons.Rounded.Add, "Toevoegen") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent))
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (profiles.isEmpty()) item { EmptyState(Icons.Rounded.Dns, "Geen servers", "Voeg je eerste server toe.", "Server toevoegen") { nav.navigate(Routes.WIZARD) } }
            items(profiles, key = { it.id }) { p ->
                val active = p.id == (settings.activeProfileId.ifBlank { profiles.firstOrNull()?.id })
                HubCard(accentBorder = active, onClick = { nav.navigate(Routes.profile(p.id)) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.titleMedium)
                            Text("${p.connectionType.label} · ${p.address()}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            history.lastOrNull { it.profileId == p.id }?.let { Text("${if (it.ok) "Verbonden" else "Mislukt"} · ${Fmt.ago(it.time)}", style = MaterialTheme.typography.labelSmall, color = if (it.ok) Palette.ok else Palette.bad) }
                        }
                        if (active) Text("ACTIEF", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        else TextButton({ scope.launch { hub.store.settings.update { it.copy(activeProfileId = p.id) }; hub.monitor.refreshNow() } }) { Text("Activeren") }
                        IconButton({ delete = p }) { Icon(Icons.Rounded.Delete, "Verwijderen") }
                    }
                }
            }
            item { SectionHeader("Verbindingsgeschiedenis") }
            if (history.isEmpty()) item { Text("Nog geen gebeurtenissen.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(history.takeLast(20).reversed()) { e ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(if (e.ok) Status.OK else Status.BAD); Spacer(Modifier.width(10.dp))
                    Column { Text(if (e.ok) "Verbonden" else "Verbinding verloren", style = MaterialTheme.typography.bodyMedium); Text("${Fmt.time(e.time)} · ${e.detail}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
    delete?.let { p ->
        ConfirmDialog("Profiel verwijderen?", "\"${p.name}\", de bijbehorende apps in de catalogus en opgeslagen geheimen worden uit SERVER HUB verwijderd. De server zelf wordt niet aangeraakt.", "Verwijderen", true, {
            scope.launch {
                hub.secrets.remove(SecretStore.hubToken(p.id)); hub.secrets.remove(SecretStore.ampPassword(p.id)); hub.secrets.remove(SecretStore.immichKey(p.id)); hub.secrets.remove(SecretStore.n8nKey(p.id)); hub.secrets.remove(SecretStore.sshPassword(p.id))
                hub.store.profiles.update { l -> l.filter { it.id != p.id } }; hub.store.apps.update { l -> l.filter { it.profileId != p.id } }
                hub.store.settings.update { s -> if (s.activeProfileId == p.id) s.copy(activeProfileId = "") else s }
                hub.clients.invalidate()
            }
        }, { delete = null })
    }
}
