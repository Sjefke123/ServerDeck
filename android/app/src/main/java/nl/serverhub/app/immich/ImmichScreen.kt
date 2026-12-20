package nl.serverhub.app.immich

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import nl.serverhub.app.model.*
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.navigation.openApp
import nl.serverhub.app.ui.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImmichScreen(nav: NavHostController) {
    val hub = rememberHub(); val profile by rememberActiveProfile()
    val client = profile?.let { hub.clients.immich(it) }
    val loader = rememberLoader(profile?.id, client) { client?.info() ?: error("Immich niet geconfigureerd") }
    val apps by hub.store.apps.flow.collectAsState(initial = emptyList())
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text("Immich") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Terug") } },
            actions = { IconButton({ loader.reload() }) { Icon(Icons.Rounded.Refresh, "Vernieuwen") } }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        if (profile == null || profile!!.immichUrl.isBlank()) { EmptyState(Icons.Rounded.PhotoLibrary, "Immich niet ingesteld", "Vul de Immich-URL (en optioneel een API-sleutel) in je serverprofiel in. SERVER HUB gebruikt je bestaande Immich; er wordt niets geïnstalleerd.", "Profiel bewerken") { nav.navigate(Routes.profile(profile?.id ?: "new")) }; return@Column }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Button({
                val a = apps.firstOrNull { it.profileId == profile!!.id && it.integration == Integration.IMMICH } ?: AppEntry(profileId = profile!!.id, name = "Immich", url = profile!!.immichUrl, icon = "photo", integration = Integration.IMMICH, category = AppCategory.PHOTOS)
                openApp(hub, nav, a)
            }, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.PhotoLibrary, null); Spacer(Modifier.width(8.dp)); Text("Immich openen (foto's, video's, uploads, inloggen)") }
            when (val s = loader.state) {
                is Load.Loading -> LoadingBox(); is Load.Err -> ErrorBanner(s.message, onRetry = { loader.reload() })
                is Load.Ok -> { val i = s.value
                    HubCard { Row(verticalAlignment = Alignment.CenterVertically) { StatusDot(if (i.reachable) Status.OK else Status.BAD, size = 14); Spacer(Modifier.width(10.dp)); Text(if (i.reachable) "Bereikbaar" else "Niet bereikbaar", style = MaterialTheme.typography.titleMedium) }
                        i.version?.let { KeyValueRow("Versie", it) }; i.photos?.let { KeyValueRow("Foto's", "$it") }; i.videos?.let { KeyValueRow("Video's", "$it") }; i.usageBytes?.let { KeyValueRow("Bibliotheek", Fmt.bytes(it)) }
                        if (i.diskSize != null && i.diskUse != null) { KeyValueRow("Schijf", "${Fmt.bytes(i.diskUse)} / ${Fmt.bytes(i.diskSize)}"); LinearProgressIndicator(progress = { ((i.diskPercent ?: 0.0) / 100).toFloat() }, Modifier.fillMaxWidth().padding(top = 6.dp)) } }
                    if (i.note.isNotBlank()) InfoBanner(i.note) }
            }
            InfoBanner("Foto's bekijken, video's afspelen en uploaden gebeuren in de officiële Immich-webinterface in de ingebouwde browser (cookies/sessie blijven bewaard). Uploaden werkt via de bestandskiezer. Automatische achtergrond-back-up van je camerarol vereist de officiële Immich-app.")
        }
    }
}
