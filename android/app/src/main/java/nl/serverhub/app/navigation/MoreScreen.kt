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
    val errors by hub.store.errorLog.flow.collectAsState(initial = emptyList())
    val entries = listOf(
        Entry(Routes.FILES, "Files", "File management on the server", Icons.Rounded.Folder),
        Entry(Routes.SSH, "SSH terminal", "Multiple sessions, host key verification", Icons.Rounded.Terminal),
        Entry(Routes.BACKUP, "Backups", "Server backups & ServerDeck config", Icons.Rounded.Backup),
        Entry(Routes.NOTIFICATIONS, "Notifications", "${notifs.count { !it.read }} unread · thresholds & categories", Icons.Rounded.Notifications),
        Entry(Routes.AUDIT, "Audit log", "Important server actions", Icons.Rounded.History),
        Entry(Routes.SETTINGS, "Settings", "Theme, security, profiles, widgets", Icons.Rounded.Settings),
        Entry(Routes.DIAGNOSTICS, "Diagnostics", if (errors.isEmpty()) "Tests, error log, report a problem" else "${errors.size} logged errors · report a problem", Icons.Rounded.BugReport),
    )
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text("More", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp, 8.dp))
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
