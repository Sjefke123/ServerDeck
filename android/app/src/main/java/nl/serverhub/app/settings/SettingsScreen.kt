package nl.serverhub.app.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.model.*
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.notifications.MonitorWorker
import nl.serverhub.app.security.BiometricGate
import nl.serverhub.app.ui.*

private val ACCENTS = listOf("00FF88", "00E5FF", "7C4DFF", "FF4081", "FFD600", "FF6D00", "FFFFFF")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(nav: NavHostController) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val ctx = LocalContext.current
    val s by hub.store.settings.flow.collectAsState(initial = AppSettings())
    var msg by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<String?>(null) }
    fun set(f: (AppSettings) -> AppSettings) { scope.launch { hub.store.settings.update(f) } }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text("Instellingen") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Terug") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            msg?.let { InfoBanner(it) }

            SectionHeader("Servers")
            HubCard(onClick = { nav.navigate(Routes.PROFILES) }) { LinkRow(Icons.Rounded.Dns, "Serverprofielen", "Adres, API, verbindingstype, SSH, AMP, Immich, n8n") }

            SectionHeader("Uiterlijk")
            HubCard {
                Text("Thema", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScrollSafe(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { ThemeMode.values().forEach { m -> PillChip(m.label, s.themeMode == m) { set { it.copy(themeMode = m, accentHex = ThemePresets.all[m]?.accent ?: it.accentHex) } } } }
                Spacer(Modifier.height(12.dp)); Text("Accentkleur", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                    ACCENTS.forEach { hex ->
                        Box(Modifier.size(36.dp).clip(CircleShape).background(parseAccent(hex)).clickable { set { it.copy(accentHex = hex) } }, contentAlignment = Alignment.Center) {
                            if (s.accentHex.equals(hex, true)) Icon(Icons.Rounded.Check, null, tint = Color.Black)
                        }
                    }
                }
                var custom by remember(s.accentHex) { mutableStateOf(s.accentHex) }
                HubTextField(custom, { custom = it.filter { c -> c.isLetterOrDigit() }.take(6).uppercase(); if (custom.length == 6 && custom.all { c -> c in "0123456789ABCDEF" }) set { x -> x.copy(accentHex = custom) } }, "Eigen kleur (hex, 6 tekens)")
                SwitchRow("Animaties", s.animations) { v -> set { it.copy(animations = v) } }
            }

            SectionHeader("Beveiliging")
            HubCard {
                SwitchRow("Biometrische vergrendeling", s.biometricLock, "Vingerafdruk/gezicht/schermvergrendeling bij openen en na 30 s op de achtergrond") { v ->
                    val act = ctx as? FragmentActivity
                    if (v && act != null) {
                        if (!BiometricGate.available(act)) msg = "Stel eerst een schermvergrendeling of biometrie in op dit toestel."
                        else BiometricGate.prompt(act, "Bevestig om vergrendeling te activeren") { ok, err -> if (ok) set { it.copy(biometricLock = true) } else msg = err }
                    } else set { it.copy(biometricLock = false) }
                }
                Text("Geheimen (tokens, wachtwoorden, SSH-sleutels) staan versleuteld in de Android Keystore-beveiligde opslag. Certificaten worden gecontroleerd; er is geen SSL-bypass.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionHeader("Dashboard & monitoring")
            HubCard {
                HubCard(onClick = { nav.navigate(Routes.WIDGETS) }, contentPadding = PaddingValues(12.dp)) { LinkRow(Icons.Rounded.Widgets, "Widgets beheren", "Aan/uit, volgorde, breedte") }
                Spacer(Modifier.height(10.dp))
                Text("Verversinterval (app open): ${s.monitorIntervalSec} s", style = MaterialTheme.typography.labelLarge)
                Slider(s.monitorIntervalSec.toFloat(), { v -> set { it.copy(monitorIntervalSec = v.toInt().coerceAtLeast(5)) } }, valueRange = 5f..120f, steps = 22)
                Text("Achtergrondcontrole: ${if (s.backgroundCheckMinutes <= 0) "uit" else "elke ${s.backgroundCheckMinutes} min"} (Android-minimum 15 min)", style = MaterialTheme.typography.labelLarge)
                Slider(s.backgroundCheckMinutes.toFloat(), { v -> val m = v.toInt(); set { it.copy(backgroundCheckMinutes = m) }; MonitorWorker.schedule(ctx, m) }, valueRange = 0f..120f, steps = 7)
                SwitchRow("Offline modus (laatst bekende gegevens tonen)", s.offlineCache) { v -> set { it.copy(offlineCache = v) } }
                Dropdown2("Startpagina", s.startPage, mapOf("home" to "Home", "apps" to "Apps", "server" to "Server")) { k -> set { it.copy(startPage = k) } }
            }

            SectionHeader("Browser")
            HubCard {
                SwitchRow("JavaScript toestaan", s.browserJavaScript, "Uitzetten breekt vrijwel alle moderne webapps") { v -> set { it.copy(browserJavaScript = v) } }
                SwitchRow("Cookies van derden", s.browserThirdPartyCookies) { v -> set { it.copy(browserThirdPartyCookies = v) } }
                val af = remember { androidx.compose.runtime.mutableStateOf(nl.serverhub.app.browser.AutofillStatus.read(ctx)) }
                androidx.compose.runtime.DisposableEffect(Unit) {
                    val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) af.value = nl.serverhub.app.browser.AutofillStatus.read(ctx) }
                    val lo = (ctx as androidx.lifecycle.LifecycleOwner).lifecycle; lo.addObserver(obs); onDispose { lo.removeObserver(obs) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) { StatusDot(if (af.value.enabledForApp && af.value.servicePackage != null) Status.OK else Status.WARN); Spacer(Modifier.width(8.dp)); Text("Autofill: ${af.value.serviceName}", style = MaterialTheme.typography.titleMedium) }
                Text(af.value.advice(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                af.value.webView?.let { Text("WebView: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text("Browser-extensies (zoals de Proton Pass-extensie) bestaan niet in de ingebouwde Android-browser. Wil je een extensie? Open de pagina via het menu in Firefox voor Android.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton({ runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, android.net.Uri.parse("package:")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { msg = "Open Android-instellingen → Wachtwoorden en autofill." } }, Modifier.fillMaxWidth()) { Text("Wachtwoordmanager kiezen (Proton Pass, Bitwarden…)") }
                Text("Inloggegevens van je wachtwoordmanager worden in de ingebouwde browser automatisch aangeboden en kunnen worden opgeslagen. Kies hierboven Proton Pass als autofill-service.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Wijzigingen gelden voor nieuw geopende tabs.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionHeader("Meldingen")
            HubCard(onClick = { nav.navigate(Routes.NOTIFICATIONS) }) { LinkRow(Icons.Rounded.Notifications, "Categorieën & drempelwaarden", "Per categorie aan/uit en prioriteit") }

            SectionHeader("Cache, sessies & privacy")
            HubCard {
                OutlinedButton({ hub.tabs.clearCacheOnly(); msg = "Browsercache gewist." }, Modifier.fillMaxWidth()) { Text("Browsercache wissen") }
                OutlinedButton({ confirm = "sessions" }, Modifier.fillMaxWidth()) { Text("Alle sessies (cookies, logins) wissen") }
                OutlinedButton({ scope.launch { hub.store.browserHistory.set(emptyList()); msg = "Browsergeschiedenis gewist." } }, Modifier.fillMaxWidth()) { Text("Browsergeschiedenis wissen") }
                OutlinedButton({ scope.launch { hub.store.notifHistory.set(emptyList()); hub.store.errorLog.set(emptyList()); hub.store.connHistory.set(emptyList()); msg = "Meldings-, fout- en verbindingsgeschiedenis gewist." } }, Modifier.fillMaxWidth()) { Text("Logs & meldingsgeschiedenis wissen") }
                Text("ServerDeck stuurt geen gegevens naar derden: geen analytics, geen cloud, alleen verbindingen naar jouw eigen server.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionHeader("Back-up & herstel")
            HubCard(onClick = { nav.navigate(Routes.BACKUP) }) { LinkRow(Icons.Rounded.Backup, "Configuratie exporteren/importeren", "Inclusief optioneel versleutelde geheimen") }

            SectionHeader("App-update")
            nl.serverhub.app.update.UpdateSection(s) { f -> set(f) }

            SectionHeader("Gevaarlijk")
            HubCard {
                OutlinedButton({ confirm = "reset" }, Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Alle ServerDeck-gegevens op dit toestel wissen") }
                Text("Wist alleen lokale app-gegevens. Je server wordt niet gewijzigd.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(24.dp))
            Text("ServerDeck ${nl.serverhub.app.BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
        }
    }
    when (confirm) {
        "sessions" -> ConfirmDialog("Sessies wissen?", "Je wordt uitgelogd bij alle webapps in de ingebouwde browser.", "Wissen", true, { hub.tabs.clearCacheAndSessions(); msg = "Sessies gewist." }, { confirm = null })
        "reset" -> ConfirmDialog("Alles wissen?", "Profielen, apps, instellingen en opgeslagen geheimen op dit toestel worden verwijderd.", "Alles wissen", true, {
            scope.launch {
                hub.tabs.closeAll(); hub.tabs.clearCacheAndSessions(); hub.secrets.clearAll()
                hub.store.profiles.set(emptyList()); hub.store.apps.set(emptyList())
                hub.store.settings.set(AppSettings()); hub.store.sshKeys.set(emptyList()); hub.store.knownHosts.set(emptyList()); hub.store.notifHistory.set(emptyList())
                hub.store.errorLog.set(emptyList()); hub.store.connHistory.set(emptyList()); hub.store.browserHistory.set(emptyList()); hub.store.alertState.set(emptyMap()); hub.store.statusCache.set(emptyMap())
                hub.clients.invalidate(); nav.navigate(Routes.WIZARD) { popUpTo(0) }
            }
        }, { confirm = null })
    }
}

@Composable fun LinkRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium); Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Icon(Icons.Rounded.ChevronRight, null)
    }
}

@Composable fun SwitchRow(label: String, checked: Boolean, sub: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(label); if (sub != null) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Switch(checked, onChange)
    }
}

@Composable private fun Modifier.horizontalScrollSafe(): Modifier = this.then(Modifier.horizontalScroll(rememberScrollState()))

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun Dropdown2(label: String, value: String, options: Map<String, String>, onPick: (String) -> Unit) {
    nl.serverhub.app.appmanager.Dropdown(label, options[value] ?: value, options.values.toList()) { onPick(options.keys.toList()[it]) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WidgetSettingsScreen(nav: NavHostController) {
    val hub = rememberHub(); val scope = rememberCoroutineScope()
    val widgets by hub.store.widgets.flow.collectAsState(initial = emptyList())
    val apps by hub.store.apps.flow.collectAsState(initial = emptyList())
    val sorted = widgets.sortedBy { it.order }
    fun save(l: List<WidgetConfig>) { scope.launch { hub.store.widgets.set(l) } }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text("Widgets") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Terug") } },
            actions = { TextButton({ save(nl.serverhub.app.storage.HubStore.defaultWidgets()) }) { Text("Standaard") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            sorted.forEachIndexed { i, w ->
                HubCard(contentPadding = PaddingValues(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(w.enabled, { v -> save(widgets.map { if (it.key == w.key) it.copy(enabled = v) else it }) })
                        Spacer(Modifier.width(10.dp)); Text(widgetLabel(w, apps), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        FilterChip(w.wide, { save(widgets.map { if (it.key == w.key) it.copy(wide = !it.wide) else it }) }, label = { Text("Breed") })
                        IconButton({ if (i > 0) { val o = sorted[i - 1]; save(widgets.map { when (it.key) { w.key -> it.copy(order = o.order); o.key -> it.copy(order = w.order); else -> it } }) } }, enabled = i > 0) { Icon(Icons.Rounded.ArrowUpward, "Omhoog") }
                        IconButton({ if (i < sorted.size - 1) { val o = sorted[i + 1]; save(widgets.map { when (it.key) { w.key -> it.copy(order = o.order); o.key -> it.copy(order = w.order); else -> it } }) } }, enabled = i < sorted.size - 1) { Icon(Icons.Rounded.ArrowDownward, "Omlaag") }
                    }
                }
            }
        }
    }
}

private fun widgetLabel(w: WidgetConfig, apps: List<AppEntry>): String = if (w.type == WidgetType.APP) (w.appId?.let { id -> apps.firstOrNull { it.id == id }?.name } ?: w.container ?: "App") else w.type.label
