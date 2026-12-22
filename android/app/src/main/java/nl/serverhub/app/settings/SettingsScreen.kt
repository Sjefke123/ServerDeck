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

private val ACCENTS = listOf("D97757", "C15F3C", "00FF88", "00E5FF", "7C4DFF", "FF4081", "FFD600", "FF6D00", "FFFFFF")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(nav: NavHostController) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val ctx = LocalContext.current
    val s by hub.store.settings.flow.collectAsState(initial = AppSettings())
    var msg by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<String?>(null) }
    fun set(f: (AppSettings) -> AppSettings) { scope.launch { hub.store.settings.update(f) } }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            msg?.let { InfoBanner(it) }

            SectionHeader("Servers")
            HubCard(onClick = { nav.navigate(Routes.PROFILES) }) { LinkRow(Icons.Rounded.Dns, "Server profiles", "Address, connection type, SSH, backups") }

            SectionHeader("Appearance")
            HubCard {
                Text("Theme", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScrollSafe(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { ThemeMode.values().forEach { m -> PillChip(m.label, s.themeMode == m) { set { it.copy(themeMode = m, accentHex = ThemePresets.all[m]?.accent ?: it.accentHex) } } } }
                Spacer(Modifier.height(12.dp)); Text("Accent color", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                    ACCENTS.forEach { hex ->
                        Box(Modifier.size(36.dp).clip(CircleShape).background(parseAccent(hex)).clickable { set { it.copy(accentHex = hex) } }, contentAlignment = Alignment.Center) {
                            if (s.accentHex.equals(hex, true)) Icon(Icons.Rounded.Check, null, tint = Color.Black)
                        }
                    }
                }
                var custom by remember(s.accentHex) { mutableStateOf(s.accentHex) }
                HubTextField(custom, { custom = it.filter { c -> c.isLetterOrDigit() }.take(6).uppercase(); if (custom.length == 6 && custom.all { c -> c in "0123456789ABCDEF" }) set { x -> x.copy(accentHex = custom) } }, "Custom color (hex, 6 characters)")
                SwitchRow("Animations", s.animations) { v -> set { it.copy(animations = v) } }
            }

            SectionHeader("Security")
            HubCard {
                SwitchRow("Biometric lock", s.biometricLock, "Fingerprint/face/screen lock on opening and after 30 s in the background") { v ->
                    val act = ctx as? FragmentActivity
                    if (v && act != null) {
                        if (!BiometricGate.available(act)) msg = "First set up a screen lock or biometrics on this device."
                        else BiometricGate.prompt(act, "Confirm to enable the lock") { ok, err -> if (ok) set { it.copy(biometricLock = true) } else msg = err }
                    } else set { it.copy(biometricLock = false) }
                }
                Text("Secrets (tokens, passwords, SSH keys) are stored encrypted, protected by the Android Keystore. Certificates are verified; there is no SSL bypass.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionHeader("Dashboard & monitoring")
            HubCard {
                HubCard(onClick = { nav.navigate(Routes.WIDGETS) }, contentPadding = PaddingValues(12.dp)) { LinkRow(Icons.Rounded.Widgets, "Manage widgets", "On/off, order, width") }
                Spacer(Modifier.height(10.dp))
                Text("Refresh interval (app open): ${s.monitorIntervalSec} s", style = MaterialTheme.typography.labelLarge)
                Slider(s.monitorIntervalSec.toFloat(), { v -> set { it.copy(monitorIntervalSec = v.toInt().coerceAtLeast(5)) } }, valueRange = 5f..120f, steps = 22)
                Text("Background check: ${if (s.backgroundCheckMinutes <= 0) "off" else "every ${s.backgroundCheckMinutes} min"} (Android minimum 15 min)", style = MaterialTheme.typography.labelLarge)
                Slider(s.backgroundCheckMinutes.toFloat(), { v -> val m = v.toInt(); set { it.copy(backgroundCheckMinutes = m) }; MonitorWorker.schedule(ctx, m) }, valueRange = 0f..120f, steps = 7)
                SwitchRow("Offline mode (show last known data)", s.offlineCache) { v -> set { it.copy(offlineCache = v) } }
                Dropdown2("Start page", s.startPage, mapOf("home" to "Home", "apps" to "Apps", "server" to "Server")) { k -> set { it.copy(startPage = k) } }
            }

            SectionHeader("Browser")
            HubCard {
                SwitchRow("Allow JavaScript", s.browserJavaScript, "Turning this off breaks nearly all modern web apps") { v -> set { it.copy(browserJavaScript = v) } }
                SwitchRow("Third-party cookies", s.browserThirdPartyCookies) { v -> set { it.copy(browserThirdPartyCookies = v) } }
                val af = remember { androidx.compose.runtime.mutableStateOf(nl.serverhub.app.browser.AutofillStatus.read(ctx)) }
                androidx.compose.runtime.DisposableEffect(Unit) {
                    val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) af.value = nl.serverhub.app.browser.AutofillStatus.read(ctx) }
                    val lo = (ctx as androidx.lifecycle.LifecycleOwner).lifecycle; lo.addObserver(obs); onDispose { lo.removeObserver(obs) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) { StatusDot(if (af.value.enabledForApp && af.value.servicePackage != null) Status.OK else Status.WARN); Spacer(Modifier.width(8.dp)); Text("Autofill: ${af.value.serviceName}", style = MaterialTheme.typography.titleMedium) }
                Text(af.value.advice(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                af.value.webView?.let { Text("WebView: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text("Browser extensions (such as the Proton Pass extension) do not exist in the built-in Android browser. Want an extension? Open the page in Firefox for Android via the menu.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton({ runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, android.net.Uri.parse("package:")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { msg = "Open Android settings → Passwords and autofill." } }, Modifier.fillMaxWidth()) { Text("Choose password manager (Proton Pass, Bitwarden…)") }
                Text("Credentials from your password manager are offered automatically in the built-in browser and can be saved. Choose Proton Pass as the autofill service above.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Changes apply to newly opened tabs.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionHeader("Notifications")
            HubCard(onClick = { nav.navigate(Routes.NOTIFICATIONS) }) { LinkRow(Icons.Rounded.Notifications, "Categories & thresholds", "On/off and priority per category") }

            SectionHeader("Cache, sessions & privacy")
            HubCard {
                OutlinedButton({ hub.tabs.clearCacheOnly(); msg = "Browser cache cleared." }, Modifier.fillMaxWidth()) { Text("Clear browser cache") }
                OutlinedButton({ nl.serverhub.app.appmanager.AppIconStore.clear(ctx); msg = "App icons will be fetched again." }, Modifier.fillMaxWidth()) { Text("Refresh app logos") }
                OutlinedButton({ confirm = "sessions" }, Modifier.fillMaxWidth()) { Text("Clear all sessions (cookies, logins)") }
                OutlinedButton({ scope.launch { hub.store.browserHistory.set(emptyList()); msg = "Browser history cleared." } }, Modifier.fillMaxWidth()) { Text("Clear browser history") }
                OutlinedButton({ scope.launch { hub.store.notifHistory.set(emptyList()); hub.store.errorLog.set(emptyList()); hub.store.connHistory.set(emptyList()); msg = "Notification, error and connection history cleared." } }, Modifier.fillMaxWidth()) { Text("Clear logs & notification history") }
                Text("ServerDeck sends no data to third parties: no analytics, only connections to your own server. If you sign in with Google, your encrypted settings are stored in your own Google account.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionHeader("Backup & restore")
            HubCard(onClick = { nav.navigate(Routes.BACKUP) }) { LinkRow(Icons.Rounded.Backup, "Google account & backup", "Sign in with Google, export or import") }

            SectionHeader("App update")
            nl.serverhub.app.update.UpdateSection(s) { f -> set(f) }

            SectionHeader("Danger zone")
            HubCard {
                OutlinedButton({ confirm = "reset" }, Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Erase all ServerDeck data on this device") }
                Text("Only erases local app data. Your server is not changed.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(24.dp))
            Text("ServerDeck ${nl.serverhub.app.BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
        }
    }
    when (confirm) {
        "sessions" -> ConfirmDialog("Clear sessions?", "You will be logged out of all web apps in the built-in browser.", "Erase", true, { hub.tabs.clearCacheAndSessions(); msg = "Sessions cleared." }, { confirm = null })
        "reset" -> ConfirmDialog("Erase everything?", "Profiles, apps, settings and saved secrets on this device will be deleted.", "Erase everything", true, {
            scope.launch {
                hub.tabs.closeAll(); hub.tabs.clearCacheAndSessions(); hub.google.signOut(); hub.secrets.clearAll()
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
        TopAppBar(title = { Text("Widgets") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Back") } },
            actions = { TextButton({ save(nl.serverhub.app.storage.HubStore.defaultWidgets()) }) { Text("Default") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            sorted.forEachIndexed { i, w ->
                HubCard(contentPadding = PaddingValues(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(w.enabled, { v -> save(widgets.map { if (it.key == w.key) it.copy(enabled = v) else it }) })
                        Spacer(Modifier.width(10.dp)); Text(widgetLabel(w, apps), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        FilterChip(w.wide, { save(widgets.map { if (it.key == w.key) it.copy(wide = !it.wide) else it }) }, label = { Text("Wide") })
                        IconButton({ if (i > 0) { val o = sorted[i - 1]; save(widgets.map { when (it.key) { w.key -> it.copy(order = o.order); o.key -> it.copy(order = w.order); else -> it } }) } }, enabled = i > 0) { Icon(Icons.Rounded.ArrowUpward, "Up") }
                        IconButton({ if (i < sorted.size - 1) { val o = sorted[i + 1]; save(widgets.map { when (it.key) { w.key -> it.copy(order = o.order); o.key -> it.copy(order = w.order); else -> it } }) } }, enabled = i < sorted.size - 1) { Icon(Icons.Rounded.ArrowDownward, "Down") }
                    }
                }
            }
        }
    }
}

private fun widgetLabel(w: WidgetConfig, apps: List<AppEntry>): String = if (w.type == WidgetType.APP) (w.appId?.let { id -> apps.firstOrNull { it.id == id }?.name } ?: w.container ?: "App") else w.type.label
