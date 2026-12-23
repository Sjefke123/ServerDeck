package nl.serverhub.app.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*

@Composable
fun MoreScreen(nav: NavHostController) {
    val hub = rememberHub(); val notifs by hub.store.notifHistory.flow.collectAsState(initial = emptyList()); val profiles by hub.store.profiles.flow.collectAsState(initial = emptyList()); val unread = notifs.count { !it.read }
    val rows = listOf(
        listOf(Triple(Icons.Rounded.Dns, "Servers" to "${profiles.size} saved", Routes.PROFILES), Triple(Icons.Rounded.Notifications, "Notifications" to if (unread > 0) "$unread new" else "When to warn you", Routes.NOTIFICATIONS)),
        listOf(Triple(Icons.Rounded.Settings, "Settings" to "Appearance, security, updates", Routes.SETTINGS), Triple(Icons.Rounded.CloudSync, "Sync and restore" to "Google account, export and import", Routes.CONFIG)),
        listOf(Triple(Icons.Rounded.History, "What was done" to "Important actions on your servers", Routes.AUDIT), Triple(Icons.Rounded.BugReport, "Help and diagnostics" to "Test connections, report a problem", Routes.DIAGNOSTICS)))
    Page("More") { hub.availableUpdate?.let { u -> item { InfoBox("Version ${u.versionName} of ServerDeck is ready.") { GhostButton("Update") { nav.navigate(Routes.SETTINGS) } } } }
        rows.forEachIndexed { i, g -> item(i) { Panel(Modifier.fillMaxWidth(), padding = PaddingValues(6.dp)) { g.forEach { (icon, t, route) -> RowItem(onClick = { nav.navigate(route) }) { Icon(icon, null, Modifier.size(22.dp), tint = deck.accent); Spacer(Modifier.width(15.dp)); Column(Modifier.weight(1f)) { Title(t.first); Small(t.second) }; Icon(Icons.Rounded.ChevronRight, null, tint = deck.faint) } } } } }
        item { Small("ServerDeck ${nl.serverhub.app.BuildConfig.VERSION_NAME}", color = deck.faint) }
    }
}
