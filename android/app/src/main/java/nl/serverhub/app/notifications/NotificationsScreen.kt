package nl.serverhub.app.notifications

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.model.*
import nl.serverhub.app.monitoring.Alert
import nl.serverhub.app.ui.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(nav: NavHostController) {
    val hub = rememberHub(); val scope = rememberCoroutineScope()
    val history by hub.store.notifHistory.flow.collectAsState(initial = emptyList())
    val rules by hub.store.notifRules.flow.collectAsState(initial = nl.serverhub.app.storage.HubStore.defaultRules())
    var tab by remember { mutableIntStateOf(0) }
    LaunchedEffect(tab) { if (tab == 0) hub.store.notifHistory.update { l -> l.map { it.copy(read = true) } } }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text("Notifications") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Back") } },
            actions = { if (tab == 0) IconButton({ scope.launch { hub.store.notifHistory.set(emptyList()) } }) { Icon(Icons.Rounded.DeleteSweep, "Clear history") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        TabRow(tab, containerColor = Color.Transparent) { Tab(tab == 0, { tab = 0 }, text = { Text("History") }); Tab(tab == 1, { tab = 1 }, text = { Text("Settings") }) }
        if (tab == 0) {
            if (history.isEmpty()) EmptyState(Icons.Rounded.NotificationsNone, "No notifications", "As soon as something goes wrong on your server it appears here and as an Android notification.")
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(history.sortedWith(compareByDescending<NotifRecord> { it.high }.thenByDescending { it.time }), key = { it.id }) { n ->
                    HubCard(contentPadding = PaddingValues(12.dp), accentBorder = n.high) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (n.high) Icons.Rounded.PriorityHigh else Icons.Rounded.Info, null, tint = if (n.high) Palette.bad else MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(n.title, style = MaterialTheme.typography.titleMedium); Text(n.text, style = MaterialTheme.typography.bodyMedium)
                                Text("${n.category.label} · ${Fmt.time(n.time)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { InfoBanner("Check: every ${"verversing"} while the app is open, and via WorkManager in the background (min. 15 min). Notifications are only sent on a status change, not repeatedly.") }
                item {
                    OutlinedButton({ scope.launch { hub.notifier.post(Alert(NotifCategory.SERVER, "Test notification", "Notifications work on this device.", false)) } }, Modifier.fillMaxWidth()) { Text("Send test notification") }
                }
                items(rules, key = { it.category.name }) { r ->
                    HubCard(contentPadding = PaddingValues(12.dp)) {
                        fun save(n: NotifRule) { scope.launch { hub.store.notifRules.update { l -> l.map { if (it.category == r.category) n else it } } } }
                        Row(verticalAlignment = Alignment.CenterVertically) { Text(r.category.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); Switch(r.enabled, { save(r.copy(enabled = it)) }) }
                        if (r.enabled) {
                            if (r.category in setOf(NotifCategory.CPU, NotifCategory.RAM, NotifCategory.DISK)) {
                                Text("Threshold: ${r.threshold}%", style = MaterialTheme.typography.labelLarge)
                                Slider(r.threshold.toFloat(), { save(r.copy(threshold = it.toInt())) }, valueRange = 50f..99f)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) { Text("High priority", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Switch(r.highPriority, { save(r.copy(highPriority = it)) }) }
                        }
                    }
                }
            }
        }
    }
}
