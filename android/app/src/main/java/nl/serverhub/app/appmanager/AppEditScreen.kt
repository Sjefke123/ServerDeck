package nl.serverhub.app.appmanager

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
    var group by remember(existing) { mutableStateOf(existing?.group ?: "") }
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
    var error by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text(if (existing == null) "Add app" else "Edit app") },
            navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HubTextField(name, { name = it }, "Name")
            HubTextField(url, { url = it }, "URL", placeholder = "https://… or http://…", keyboard = KeyboardType.Uri, isError = error != null && AppCatalog.validateUrl(url) != null)
            HubTextField(port, { port = it.filter(Char::isDigit) }, "Port (optional, informational)", keyboard = KeyboardType.Number)
            HubTextField(group, { group = it }, "Group / folder", placeholder = "e.g. Immich, Media, Games",
                supporting = "Apps with the same group are shown together in one folder. Leave empty for no group.")
            val groups = all.map { it.group }.filter { it.isNotBlank() }.distinct().sorted()
            if (groups.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { groups.forEach { g -> PillChip(g, group == g) { group = if (group == g) "" else g } } }
            HubTextField(desc, { desc = it }, "Description")
            if (existing != null) {
                Text("Logo / photo", style = MaterialTheme.typography.labelLarge)
                var ver by remember { mutableIntStateOf(0) }
                val ctx2 = androidx.compose.ui.platform.LocalContext.current
                val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri -> if (uri != null && nl.serverhub.app.appmanager.AppIconStore.saveFromUri(ctx2, existing.id, uri)) ver++ }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    key(ver) { nl.serverhub.app.appmanager.AppIcon(existing, 64.dp) }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton({ pick.launch("image/*") }) { Text("Choose photo…") }
                        Row { TextButton({ nl.serverhub.app.appmanager.AppIconStore.remove(ctx2, existing.id); ver++ }) { Text("Fetch from website") } }
                    }
                }
            }
            Text("Icon", style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(IconCatalog.all.keys.toList()) { k ->
                    Box(Modifier.size(48.dp).border(if (k == icon) 2.dp else 1.dp, if (k == icon) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)).clickable { icon = k }, contentAlignment = Alignment.Center) {
                        Icon(IconCatalog.get(k), k, tint = if (k == icon) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Dropdown("Category", category.label, AppCategory.values().map { it.label }) { category = AppCategory.values()[it] }
            Dropdown("Open in", mode.label, BrowserMode.values().map { it.label }) { mode = BrowserMode.values()[it] }
            HubTextField(health, { health = it }, "Health check path", placeholder = "/api/server/ping", supporting = "Empty = only check the root URL. Any response < 500 counts as reachable.")
            Dropdown("Authentication", auth.label, AppAuthMode.values().map { it.label }) { auth = AppAuthMode.values()[it] }
            if (auth == AppAuthMode.BASIC) {
                HubTextField(basicUser, { basicUser = it }, "Username")
                HubTextField(basicPw, { basicPw = it }, "Password", password = true, supporting = if (existing != null) "Leave empty to keep the existing password" else null)
            }
            if (auth == AppAuthMode.SESSION) InfoBanner("Login happens in the built-in browser; cookies and session are kept.")
            if (url.startsWith("http://")) InfoBanner("This URL is not encrypted (http). Only use it on a trusted network or via Tailscale/HTTPS.")
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Monitoring (health check + notifications)", Modifier.weight(1f)); Switch(monitoring, { monitoring = it }) }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Favorite", Modifier.weight(1f)); Switch(favorite, { favorite = it }) }
            error?.let { ErrorBanner(it) }
            Button({
                val e = AppCatalog.validateUrl(url)
                when {
                    name.isBlank() -> error = "Give the app a name."
                    e != null -> error = e
                    profile == null -> error = "Add a server first."
                    else -> scope.launch {
                        val entry = (existing ?: AppEntry(profileId = profile!!.id, name = name, url = url, order = (all.maxOfOrNull { it.order } ?: 0) + 1)).copy(
                            name = name.trim(), group = group.trim(), url = url.trim(), port = port.toIntOrNull(), description = desc.trim(), icon = icon, category = category, browserMode = mode,
                            healthPath = health.trim(), authMode = auth, basicUser = basicUser.trim(), monitoring = monitoring, favorite = favorite)
                        hub.store.apps.update { l -> if (l.any { it.id == entry.id }) l.map { if (it.id == entry.id) entry else it } else l + entry }
                        if (auth == AppAuthMode.BASIC && basicPw.isNotEmpty()) hub.secrets.put(SecretStore.appBasicPassword(entry.id), basicPw)
                        if (auth != AppAuthMode.BASIC) hub.secrets.remove(SecretStore.appBasicPassword(entry.id))
                        nav.popBackStack()
                    }
                }
            }, Modifier.fillMaxWidth()) { Text("Save") }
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
