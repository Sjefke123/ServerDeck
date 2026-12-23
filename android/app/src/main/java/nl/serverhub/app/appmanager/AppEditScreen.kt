package nl.serverhub.app.appmanager

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.HubHost
import nl.serverhub.app.model.*
import nl.serverhub.app.security.SecretStore
import nl.serverhub.app.ui.Choice
import nl.serverhub.app.ui.rememberActiveProfile
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*

@Composable
fun AppEditScreen(nav: NavHostController, id: String, host: HubHost) {
    val hub = rememberHub(); val profile by rememberActiveProfile(); val all by hub.store.apps.flow.collectAsState(initial = null); val list = all
    if (list == null || profile == null) { Loading(); return }
    val old = remember { list.firstOrNull { it.id == id } }
    CompositionLocalProvider(LocalBack provides { nav.popBackStack() }) { if (id != "new" && old == null) Empty(Icons.Rounded.Apps, "This app is gone", "It was removed from your list.") else Editor(nav, old ?: AppEntry(profileId = profile!!.id, name = "", url = "", order = (list.maxOfOrNull { it.order } ?: 0) + 1), old == null, host) }
}

@Composable
private fun Editor(nav: NavHostController, e: AppEntry, isNew: Boolean, host: HubHost) {
    val hub = rememberHub(); val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(e.name) }; var url by remember { mutableStateOf(e.url) }; var desc by remember { mutableStateOf(e.description) }; var group by remember { mutableStateOf(e.group) }; var cat by remember { mutableStateOf(e.category) }; var mode by remember { mutableStateOf(e.browserMode) }; var tunnel by remember { mutableStateOf(e.tunnel.isNotBlank()) }
    var auth by remember { mutableStateOf(e.authMode) }; var user by remember { mutableStateOf(e.basicUser) }; var pw by remember { mutableStateOf("") }; var watch by remember { mutableStateOf(e.monitoring) }; var error by remember { mutableStateOf<String?>(null) }; var saving by remember { mutableStateOf(false) }; var v by remember { mutableIntStateOf(0) }; var more by remember { mutableStateOf(false) }; var icon by remember { mutableStateOf(e.icon) }; var picking by remember { mutableStateOf(false) }; var health by remember { mutableStateOf(e.healthPath) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u -> if (u != null) { if (AppIconStore.saveFromUri(ctx, e.id, u)) { v++; icon = e.icon.removePrefix("!") } else host.toasts.show("This file is not a picture ServerDeck can read.", true) } }
    fun save() {
        val u = url.trim().let { if (it.isNotEmpty() && "://" !in it) "http://$it" else it }; error = if (name.isBlank()) "Enter a name." else AppCatalog.validateUrl(u); if (error != null || saving) return
        saving = true; val port = runCatching { java.net.URI(u).let { if (it.port > 0) it.port else if (it.scheme == "https") 443 else 80 } }.getOrDefault(80)
        val n = e.copy(name = name.trim(), url = u, port = port, description = desc.trim(), group = group.trim(), category = cat, icon = if (icon.startsWith("!")) icon else AppCatalog.iconFor(cat), healthPath = health.trim(), browserMode = mode, authMode = auth, basicUser = user.trim(), monitoring = watch, tunnel = if (tunnel) e.tunnel.ifBlank { "127.0.0.1:$port" } else "", source = if (isNew || u != e.url || tunnel != e.tunnel.isNotBlank()) "manual" else e.source)
        scope.launch {
            if (auth == AppAuthMode.BASIC) { if (pw.isNotEmpty()) hub.secrets.put(SecretStore.appBasicPassword(e.id), pw) } else hub.secrets.remove(SecretStore.appBasicPassword(e.id))
            hub.store.apps.update { l -> if (l.any { it.id == n.id }) l.map { if (it.id == n.id) n else it } else l + n }; nav.popBackStack()
        }
    }
    Page(if (isNew) "Add an app" else "Edit ${e.name}", null, { PrimaryButton("Save", busy = saving, onClick = ::save) }) {
        error?.let { item("error") { ErrorBox(it) } }
        item("main") { Panel(Modifier.fillMaxWidth()) { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { val own = remember(v) { AppIconStore.isOwn(ctx, e.id) }
                AppIcon(e.copy(name = name.ifBlank { "?" }, icon = icon), 58.dp, reload = v); Spacer(Modifier.width(16.dp)); OutlineButton("Picture", Icons.Rounded.Image, small = true) { pick.launch("image/*") }; Spacer(Modifier.width(8.dp)); OutlineButton("Icon", Icons.Rounded.EmojiSymbols, small = true) { picking = true }
                Spacer(Modifier.width(2.dp)); MenuBtn { close -> MenuRow("Use the standard logo", Icons.Rounded.RestartAlt, enabled = own || icon.startsWith("!")) { close(); AppIconStore.remove(ctx, e.id); icon = icon.removePrefix("!"); v++ }; if (!isNew) MenuRow("Get the logo from the app again", Icons.Rounded.Refresh, enabled = !own) { close(); AppIconStore.remove(ctx, e.id); v++ } } }
            Field("Name", name, { name = it }); Field("Address", url, { url = it }, placeholder = "http://192.168.1.10:8080", keyboard = KeyboardType.Uri); Field("Description", desc, { desc = it })
            Choice("Category", cat.label, IconCatalog.get(AppCatalog.iconFor(cat)), AppCategory.entries.map { it.label }) { cat = AppCategory.entries[it] }
            SwitchRow("Open through SSH", tunnel, "For apps your phone cannot reach directly. The connection then runs safely through your SSH login.") { tunnel = it }
            if (!tunnel && url.trim().startsWith("http://")) Small("This address is not encrypted. That is fine at home or through Tailscale, but not over the open internet.")
        } } }
        item("more") { GhostButton(if (more) "Fewer options" else "More options", if (more) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore) { more = !more } }
        if (more) item("extra") { Panel(Modifier.fillMaxWidth()) { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Choice("Open in", mode.label, Icons.Rounded.OpenInBrowser, BrowserMode.entries.map { it.label }) { mode = BrowserMode.entries[it] }; if (mode != BrowserMode.INTERNAL && tunnel) Small("Apps through SSH always open inside ServerDeck.")
            Choice("Log in", auth.label, Icons.Rounded.Key, AppAuthMode.entries.map { it.label }) { auth = AppAuthMode.entries[it] }
            if (auth == AppAuthMode.BASIC) { Field("User name", user, { user = it }); Field("Password", pw, { pw = it }, secret = true, hint = if (isNew) "Stored encrypted on this phone." else "Leave empty to keep the saved password.") }
            Field("Group", group, { group = it }, placeholder = "Optional", hint = "You can search for this word on the Apps page."); SwitchRow("Watch this app", watch, "Shows whether it answers.") { watch = it }
            if (watch) Field("Address to check", health, { health = it }, placeholder = "/api/health", hint = "Only if the app has a special page for this. Leave empty to check the app itself.", keyboard = KeyboardType.Uri)
        } } }
    }
    if (picking) IconPicker(icon, { picking = false }) { icon = it; picking = false; if (AppIconStore.isOwn(ctx, e.id)) AppIconStore.remove(ctx, e.id); v++ }
}

