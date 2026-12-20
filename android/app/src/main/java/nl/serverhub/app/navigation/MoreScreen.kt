package nl.serverhub.app.navigation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import nl.serverhub.app.ui.*

private data class Entry(val route: String, val title: String, val sub: String, val icon: ImageVector)

@Composable
fun MoreScreen(nav: NavHostController) {
    val hub = rememberHub()
    val notifs by hub.store.notifHistory.flow.collectAsState(initial = emptyList())
    val entries = listOf(
        Entry(Routes.FILES, "Bestanden", "Bestandsbeheer op de server", Icons.Rounded.Folder),
        Entry(Routes.SSH, "SSH-terminal", "Meerdere sessies, hostkey-controle", Icons.Rounded.Terminal),
        Entry(Routes.AMP, "AMP & Minecraft", "Instances, console, start/stop", Icons.Rounded.SportsEsports),
        Entry(Routes.IMMICH, "Immich", "Status en openen", Icons.Rounded.PhotoLibrary),
        Entry(Routes.N8N, "n8n", "Workflows en uitvoeringen", Icons.Rounded.AccountTree),
        Entry(Routes.BACKUP, "Back-ups", "Server-back-ups & SERVER HUB-config", Icons.Rounded.Backup),
        Entry(Routes.NOTIFICATIONS, "Notificaties", "${notifs.count { !it.read }} ongelezen · drempels & categorieën", Icons.Rounded.Notifications),
        Entry(Routes.AUDIT, "Auditlog", "Belangrijke serveracties", Icons.Rounded.History),
        Entry(Routes.SETTINGS, "Instellingen", "Thema, beveiliging, profielen, widgets", Icons.Rounded.Settings),
        Entry(Routes.DIAGNOSTICS, "Diagnostiek", "Tests, foutlogboek, export", Icons.Rounded.BugReport),
    )
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text("Meer", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp, 8.dp))
        LazyColumn(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(entries, key = { it.route }) { e ->
                HubCard(onClick = { nav.navigate(e.route) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(e.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp)); Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) { Text(e.title, style = MaterialTheme.typography.titleMedium); Text(e.sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Icon(Icons.Rounded.ChevronRight, null)
                    }
                }
            }
        }
    }
}
