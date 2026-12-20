package nl.serverhub.app.amp

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.serverhub.app.model.*
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.ui.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AmpScreen(nav: NavHostController) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val profile by rememberActiveProfile()
    val client = profile?.let { hub.clients.amp(it) }
    var selected by remember { mutableStateOf<AmpInstance?>(null) }
    val loader = rememberLoader(profile?.id, client) { client?.instances() ?: error("AMP niet geconfigureerd") }
    var msg by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Pair<AmpInstance, String>?>(null) }
    val apps by hub.store.apps.flow.collectAsState(initial = emptyList())

    selected?.let { inst -> InstanceDetail(inst, client!!, { selected = null }); return }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text("AMP & Minecraft") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Terug") } },
            actions = { IconButton({ loader.reload() }) { Icon(Icons.Rounded.Refresh, "Vernieuwen") } }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        if (profile == null || profile!!.ampUrl.isBlank() || client == null) {
            EmptyState(Icons.Rounded.SportsEsports, "AMP niet ingesteld", "Vul de AMP-URL, gebruiker en wachtwoord in je serverprofiel in. Je bestaande AMP-installatie wordt niet gewijzigd.", "Profiel bewerken") { nav.navigate(Routes.profile(profile?.id ?: "new")) }
            return@Column
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            msg?.let { InfoBanner(it) }
            val dash = apps.firstOrNull { it.profileId == profile!!.id && it.integration == Integration.AMP }
            OutlinedButton({ val a = dash ?: AppEntry(profileId = profile!!.id, name = "AMP", url = profile!!.ampUrl, icon = "game"); nl.serverhub.app.navigation.openApp(hub, nav, a) }, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.OpenInBrowser, null); Spacer(Modifier.width(8.dp)); Text("AMP-dashboard openen") }
        }
        when (val s = loader.state) {
            is Load.Loading -> LoadingBox()
            is Load.Err -> Column(Modifier.padding(16.dp)) { ErrorBanner(s.message, onRetry = { loader.reload() }) }
            is Load.Ok -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (s.value.isEmpty()) item { EmptyState(Icons.Rounded.Dns, "Geen instances", "AMP meldt geen instances.") }
                items(s.value, key = { it.instanceId }) { i ->
                    HubCard(onClick = { selected = i }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(if (i.running) Status.OK else Status.BAD, size = 12); Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(i.friendlyName, style = MaterialTheme.typography.titleMedium)
                                Text("${i.module} · ${if (i.running) "actief" else "gestopt"}${i.users?.let { " · $it${i.maxUsers?.let { m -> "/$m" } ?: ""} spelers" } ?: ""}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Rounded.ChevronRight, null)
                        }
                        Row { if (!i.running) TextButton({ confirm = i to "start" }) { Text("Start") } else { TextButton({ confirm = i to "stop" }) { Text("Stop") }; TextButton({ confirm = i to "restart" }) { Text("Herstart") } } }
                    }
                }
            }
        }
    }
    confirm?.let { (i, a) ->
        ConfirmDialog("${a.replaceFirstChar { it.uppercase() }} ${i.friendlyName}?", if (a == "start") "De instance wordt gestart via AMP." else "Spelers kunnen worden losgekoppeld.", "Uitvoeren", a == "stop", {
            scope.launch { msg = try { when (a) { "start" -> client!!.start(i.name); "stop" -> client!!.stop(i.name); else -> client!!.restart(i.name) }; "$a verstuurd naar AMP" } catch (e: Exception) { "Mislukt: ${e.message}" }; delay(1500); loader.reload(true) }
        }, { confirm = null })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InstanceDetail(inst: AmpInstance, client: AmpClient, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var lines by remember { mutableStateOf(listOf<AmpConsoleLine>()) }
    var status by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var cmd by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(inst.name) {
        while (true) {
            try {
                val u = client.updates(inst.name)
                if (u.lines.isNotEmpty()) lines = (lines + u.lines).takeLast(500)
                status = u.state; err = null
            } catch (e: Exception) { err = e.message }
            delay(2000)
        }
    }
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) listState.scrollToItem(lines.size - 1) }
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        TopAppBar(title = { Text(inst.friendlyName) }, navigationIcon = { IconButton(onBack) { Icon(Icons.Rounded.ArrowBack, "Terug") } }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        Column(Modifier.padding(horizontal = 16.dp)) {
            HubCard(contentPadding = PaddingValues(12.dp)) {
                KeyValueRow("Module", inst.module); KeyValueRow("Instance", inst.name); KeyValueRow("Status", status ?: if (inst.running) "actief" else "gestopt")
                inst.cpuPercent?.let { KeyValueRow("CPU", "%.1f%%".format(it)) }; inst.users?.let { KeyValueRow("Spelers", "$it${inst.maxUsers?.let { m -> "/$m" } ?: ""}") }
            }
            err?.let { Spacer(Modifier.height(6.dp)); ErrorBanner(it) }
            SectionHeader("Console")
        }
        androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp).fillMaxWidth(), state = listState) {
            items(lines.size) { i -> Text("${lines[i].time.takeLast(12)} [${lines[i].source}] ${lines[i].text}", style = MonoStyle) }
        }
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { HubTextField(cmd, { cmd = it }, "Console-opdracht") }
            Spacer(Modifier.width(8.dp))
            FilledIconButton({ val c = cmd.trim(); if (c.isNotEmpty()) { cmd = ""; scope.launch { try { client.sendConsole(inst.name, c) } catch (e: Exception) { err = e.message } } } }) { Icon(Icons.Rounded.Send, "Verstuur") }
        }
    }
}
