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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import nl.serverhub.app.ui.*

/** Auditlog van de server (door de SERVER HUB API bijgehouden): wie deed welke beheeractie. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuditScreen(nav: NavHostController) {
    val hub = rememberHub(); val profile by rememberActiveProfile()
    val loader = rememberLoader(profile?.id) { hub.clients.hub(profile ?: error("Geen serverprofiel"))?.audit(200) ?: error("Geen API-token") }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text("Auditlog") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Terug") } },
            actions = { IconButton({ loader.reload() }) { Icon(Icons.Rounded.Refresh, "Vernieuwen") } }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        when (val s = loader.state) {
            is Load.Loading -> LoadingBox()
            is Load.Err -> Column(Modifier.padding(16.dp)) { ErrorBanner(s.message, onRetry = { loader.reload() }) }
            is Load.Ok -> {
                if (s.value.isEmpty()) EmptyState(Icons.Rounded.History, "Nog geen acties", "Geregistreerde serveracties verschijnen hier.")
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(s.value) { e ->
                        HubCard(contentPadding = PaddingValues(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusDot(if (e.ok) Status.OK else Status.BAD); Spacer(Modifier.width(10.dp))
                                Column { Text("${e.action} · ${e.target}", style = MaterialTheme.typography.titleMedium)
                                    Text("${Fmt.time((e.time * 1000).toLong())} · ${e.client}${if (e.detail.isNotBlank()) " · ${e.detail}" else ""}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                }
            }
        }
    }
}
