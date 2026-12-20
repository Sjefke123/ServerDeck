package nl.serverhub.app.appmanager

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
import nl.serverhub.app.serverapi.DiscoveredApp
import nl.serverhub.app.ui.*

/** Ontdekt apps via de SERVER HUB API (Docker-poorten, reverse-proxyconfig, handmatig geconfigureerde apps). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(nav: NavHostController) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val profile by rememberActiveProfile()
    val existing by hub.store.apps.flow.collectAsState(initial = emptyList())
    val loader = rememberLoader(profile?.id) {
        val p = profile ?: throw IllegalStateException("Geen serverprofiel")
        val api = hub.clients.hub(p) ?: throw IllegalStateException("Geen API-token voor dit profiel")
        api.discover()
    }
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    var done by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text("Apps ontdekken") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Terug") } },
            actions = { IconButton({ loader.reload() }) { Icon(Icons.Rounded.Refresh, "Opnieuw ontdekken") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent))
        when (val s = loader.state) {
            is Load.Loading -> LoadingBox()
            is Load.Err -> Column(Modifier.padding(16.dp)) { ErrorBanner(s.message, onRetry = { loader.reload() }) }
            is Load.Ok -> {
                val found = s.value.apps
                val keyOf = { a: DiscoveredApp -> a.name + "|" + a.url }
                Column(Modifier.padding(horizontal = 16.dp)) {
                    InfoBanner("Alleen wat de server echt rapporteert: gepubliceerde Docker-poorten en apps uit de serverconfiguratie. Er worden geen poorten geraden.")
                    done?.let { Spacer(Modifier.height(8.dp)); InfoBanner(it) }
                }
                if (found.isEmpty()) EmptyState(Icons.Rounded.Radar, "Niets gevonden", "Geen containers met gepubliceerde poorten en geen apps in /etc/serverhub/config.toml. Voeg apps handmatig toe.", "Handmatig toevoegen") { nav.navigate(nl.serverhub.app.navigation.Routes.appEdit("new")) }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(found, key = { keyOf(it) }) { d ->
                        val already = existing.any { it.profileId == profile?.id && it.url.trimEnd('/').equals(d.url.trimEnd('/'), true) }
                        HubCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(selected[keyOf(d)] ?: !already, { selected[keyOf(d)] = it }, enabled = !already)
                                Column(Modifier.weight(1f)) {
                                    Text(d.name, style = MaterialTheme.typography.titleMedium)
                                    Text(d.url, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(listOf(d.source, d.image).filter { it.isNotBlank() }.joinToString(" · ") + if (already) " · al in catalogus" else "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
                if (found.isNotEmpty()) Button({
                    scope.launch {
                        val picks = found.filter { selected[keyOf(it)] ?: existing.none { e -> e.profileId == profile?.id && e.url.trimEnd('/').equals(it.url.trimEnd('/'), true) } }
                        var added = 0
                        hub.store.settings.update { s -> s.copy(ignoredUrls = s.ignoredUrls - picks.map { it.url }.toSet()) }
                        hub.store.apps.update { cur -> val (m, n) = AppCatalog.merge(cur, picks.map { AppCatalog.fromDiscovered(it, profile!!.id) }); added = n; m }
                        done = "$added app(s) toegevoegd aan de catalogus."
                    }
                }, Modifier.fillMaxWidth().padding(16.dp)) { Text("Geselecteerde apps toevoegen") }
            }
        }
    }
}
