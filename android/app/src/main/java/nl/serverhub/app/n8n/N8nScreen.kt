package nl.serverhub.app.n8n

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
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.navigation.openApp
import nl.serverhub.app.ui.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun N8nScreen(nav: NavHostController) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val profile by rememberActiveProfile()
    val client = profile?.let { hub.clients.n8n(it) }
    val wf = rememberLoader(profile?.id, client) { client?.workflows() ?: error("n8n niet geconfigureerd") }
    val ex = rememberLoader(profile?.id, client) { client?.executions(30) ?: error("n8n niet geconfigureerd") }
    var tab by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Pair<N8nWorkflow, Boolean>?>(null) }
    val apps by hub.store.apps.flow.collectAsState(initial = emptyList())
    fun openN8n(path: String = "") {
        val base = profile!!.n8nUrl.trimEnd('/')
        openApp(hub, nav, apps.firstOrNull { it.profileId == profile!!.id && it.integration == Integration.N8N }?.copy(url = base + path) ?: AppEntry(profileId = profile!!.id, name = "n8n", url = base + path, icon = "flow", integration = Integration.N8N, category = AppCategory.AUTOMATION))
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text("n8n") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Terug") } },
            actions = { IconButton({ wf.reload(); ex.reload() }) { Icon(Icons.Rounded.Refresh, "Vernieuwen") } }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        if (profile == null || profile!!.n8nUrl.isBlank()) { EmptyState(Icons.Rounded.AccountTree, "n8n niet ingesteld", "Vul de n8n-URL en een API-sleutel in je serverprofiel in. Je bestaande n8n wordt gebruikt; er komt geen tweede server.", "Profiel bewerken") { nav.navigate(Routes.profile(profile?.id ?: "new")) }; return@Column }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ openN8n() }) { Icon(Icons.Rounded.OpenInBrowser, null); Spacer(Modifier.width(6.dp)); Text("n8n openen") }
        }
        TabRow(tab, containerColor = Color.Transparent) { Tab(tab == 0, { tab = 0 }, text = { Text("Workflows") }); Tab(tab == 1, { tab = 1 }, text = { Text("Uitvoeringen") }) }
        msg?.let { Box(Modifier.padding(16.dp, 8.dp)) { InfoBanner(it) } }
        if (client == null) { Column(Modifier.padding(16.dp)) { ErrorBanner("Geen n8n API-sleutel opgeslagen. Voeg die toe in het serverprofiel.") }; return@Column }
        if (tab == 0) when (val s = wf.state) {
            is Load.Loading -> LoadingBox(); is Load.Err -> Column(Modifier.padding(16.dp)) { ErrorBanner(s.message, onRetry = { wf.reload() }) }
            is Load.Ok -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.value.isEmpty()) item { EmptyState(Icons.Rounded.AccountTree, "Geen workflows", "n8n meldt geen workflows.") }
                items(s.value, key = { it.id }) { w ->
                    HubCard(contentPadding = PaddingValues(12.dp), onClick = { openN8n("/workflow/${w.id}") }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(if (w.active) Status.OK else Status.UNKNOWN); Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) { Text(w.name, style = MaterialTheme.typography.titleMedium); Text(if (w.active) "Actief" else "Inactief", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            Switch(w.active, { confirm = w to it })
                        }
                    }
                }
            }
        } else when (val s = ex.state) {
            is Load.Loading -> LoadingBox(); is Load.Err -> Column(Modifier.padding(16.dp)) { ErrorBanner(s.message, onRetry = { ex.reload() }) }
            is Load.Ok -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(s.value, key = { it.id }) { e ->
                    val failed = e.status == "error" || e.status == "crashed"
                    HubCard(contentPadding = PaddingValues(12.dp), onClick = { openN8n("/workflow/${e.workflowId}/executions/${e.id}") }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(if (failed) Status.BAD else if (e.status == "success") Status.OK else Status.WARN); Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) { Text("#${e.id} · ${e.status}", style = MaterialTheme.typography.titleMedium); Text("${e.mode ?: ""} · ${e.startedAt ?: ""}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            if (failed) TextButton({ scope.launch { msg = try { client.retry(e.id); "Uitvoering #${e.id} opnieuw gestart" } catch (x: Exception) { "Opnieuw proberen mislukt: ${x.message}" }; ex.reload(true) } }) { Text("Opnieuw") }
                        }
                    }
                }
            }
        }
    }
    confirm?.let { (w, on) ->
        ConfirmDialog(if (on) "Workflow activeren?" else "Workflow deactiveren?", "\"${w.name}\" wordt in n8n ${if (on) "ingeschakeld" else "uitgeschakeld"}.", "Bevestigen", !on, {
            scope.launch { msg = try { client!!.setActive(w.id, on); "\"${w.name}\" ${if (on) "geactiveerd" else "gedeactiveerd"}" } catch (e: Exception) { "Mislukt: ${e.message}" }; wf.reload(true) }
        }, { confirm = null })
    }
}
