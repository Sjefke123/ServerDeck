package nl.serverhub.app.appmanager

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.model.*
import nl.serverhub.app.security.SecretStore
import nl.serverhub.app.ui.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppEditScreen(nav: NavHostController, id: String) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val profile by rememberActiveProfile()
    val all by hub.store.apps.flow.collectAsState(initial = emptyList())
    val existing = all.firstOrNull { it.id == id }
    if (id != "new" && existing == null) { Box(Modifier.fillMaxSize()) { LoadingBox() }; return }
    var name by remember(existing) { mutableStateOf(existing?.name ?: "") }
    var url by remember(existing) { mutableStateOf(existing?.url ?: "") }
    var port by remember(existing) { mutableStateOf(existing?.port?.toString() ?: "") }
    var desc by remember(existing) { mutableStateOf(existing?.description ?: "") }
    var icon by remember(existing) { mutableStateOf(existing?.icon ?: "apps") }
    var category by remember(existing) { mutableStateOf(existing?.category ?: AppCategory.OTHER) }
    var mode by remember(existing) { mutableStateOf(existing?.browserMode ?: BrowserMode.INTERNAL) }
    var health by remember(existing) { mutableStateOf(existing?.healthPath ?: "") }
    var auth by remember(existing) { mutableStateOf(existing?.authMode ?: AppAuthMode.NONE) }
    var basicUser by remember(existing) { mutableStateOf(existing?.basicUser ?: "") }
    var basicPw by remember(existing) { mutableStateOf("") }
    var monitoring by remember(existing) { mutableStateOf(existing?.monitoring ?: true) }
    var favorite by remember(existing) { mutableStateOf(existing?.favorite ?: false) }
    var integration by remember(existing) { mutableStateOf(existing?.integration ?: Integration.NONE) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text(if (existing == null) "App toevoegen" else "App bewerken") },
            navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Terug") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HubTextField(name, { name = it }, "Naam")
            HubTextField(url, { url = it }, "URL", placeholder = "https://… of http://…", keyboard = KeyboardType.Uri, isError = error != null && AppCatalog.validateUrl(url) != null)
            HubTextField(port, { port = it.filter(Char::isDigit) }, "Poort (optioneel, informatief)", keyboard = KeyboardType.Number)
            HubTextField(desc, { desc = it }, "Beschrijving")
            Text("Icoon", style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(IconCatalog.all.keys.toList()) { k ->
                    Box(Modifier.size(48.dp).border(if (k == icon) 2.dp else 1.dp, if (k == icon) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)).clickable { icon = k }, contentAlignment = Alignment.Center) {
                        Icon(IconCatalog.get(k), k, tint = if (k == icon) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Dropdown("Categorie", category.label, AppCategory.values().map { it.label }) { category = AppCategory.values()[it] }
            Dropdown("Openen in", mode.label, BrowserMode.values().map { it.label }) { mode = BrowserMode.values()[it] }
            Dropdown("Integratie", integration.label, Integration.values().map { it.label }) { integration = Integration.values()[it] }
            HubTextField(health, { health = it }, "Health-check pad", placeholder = "/api/server/ping", supporting = "Leeg = alleen de root-URL controleren. Elke respons < 500 telt als bereikbaar.")
            Dropdown("Authenticatie", auth.label, AppAuthMode.values().map { it.label }) { auth = AppAuthMode.values()[it] }
            if (auth == AppAuthMode.BASIC) {
                HubTextField(basicUser, { basicUser = it }, "Gebruikersnaam")
                HubTextField(basicPw, { basicPw = it }, "Wachtwoord", password = true, supporting = if (existing != null) "Leeg laten = bestaand wachtwoord behouden" else null)
            }
            if (auth == AppAuthMode.SESSION) InfoBanner("Inloggen gebeurt in de ingebouwde browser; cookies en sessie blijven bewaard.")
            if (url.startsWith("http://")) InfoBanner("Deze URL is niet versleuteld (http). Gebruik alleen op een vertrouwd netwerk of via Tailscale/HTTPS.")
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Monitoring (health-check + meldingen)", Modifier.weight(1f)); Switch(monitoring, { monitoring = it }) }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Favoriet", Modifier.weight(1f)); Switch(favorite, { favorite = it }) }
            error?.let { ErrorBanner(it) }
            Button({
                val e = AppCatalog.validateUrl(url)
                when {
                    name.isBlank() -> error = "Geef de app een naam."
                    e != null -> error = e
                    profile == null -> error = "Voeg eerst een server toe."
                    else -> scope.launch {
                        val entry = (existing ?: AppEntry(profileId = profile!!.id, name = name, url = url, order = (all.maxOfOrNull { it.order } ?: 0) + 1)).copy(
                            name = name.trim(), url = url.trim(), port = port.toIntOrNull(), description = desc.trim(), icon = icon, category = category, browserMode = mode,
                            healthPath = health.trim(), authMode = auth, basicUser = basicUser.trim(), monitoring = monitoring, favorite = favorite, integration = integration)
                        hub.store.apps.update { l -> if (l.any { it.id == entry.id }) l.map { if (it.id == entry.id) entry else it } else l + entry }
                        if (auth == AppAuthMode.BASIC && basicPw.isNotEmpty()) hub.secrets.put(SecretStore.appBasicPassword(entry.id), basicPw)
                        if (auth != AppAuthMode.BASIC) hub.secrets.remove(SecretStore.appBasicPassword(entry.id))
                        nav.popBackStack()
                    }
                }
            }, Modifier.fillMaxWidth()) { Text("Opslaan") }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Dropdown(label: String, value: String, options: List<String>, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(open, { open = it }) {
        OutlinedTextField(value, {}, readOnly = true, label = { Text(label) }, modifier = Modifier.menuAnchor().fillMaxWidth(), shape = RoundedCornerShape(14.dp),
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) })
        ExposedDropdownMenu(open, { open = false }) { options.forEachIndexed { i, o -> DropdownMenuItem({ Text(o) }, { onPick(i); open = false }) } }
    }
}
