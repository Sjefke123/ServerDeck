package nl.serverhub.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import nl.serverhub.app.diagnostics.ErrorSink
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.window.Tray
import androidx.compose.ui.unit.Density
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.model.ConnectionType
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.ssh.SshState

fun main(args: Array<String>) {
    // gebruikt door de updater om te controleren of een nieuwe versie kan starten
    if ("--version" in args) { println(Updates.version); return }
    // Voor de automatische proef: download en installeer de nieuwste versie opnieuw via dezelfde weg als de knop
    if ("--reinstall" in args) kotlinx.coroutines.runBlocking {
        val s = DesktopStore(); val r = Updates.latest() ?: error("No release for this system"); Updates.installAndRestart(Updates.download(r, java.io.File(s.dir, "update")), s, r.version)
    }
    app()
}

private fun app() = application {
    val store = remember { DesktopStore() }
    val log = remember { AppLog(store.dir).also { l -> l.installCrashHandler(); ErrorSink.sink = { tag, m -> l.add("ERROR", tag, m) } } }
    val appScope = rememberCoroutineScope(); val updater = remember { AppUpdater(store, appScope, log) }
    LaunchedEffect(Unit) {
        updater.check(silent = true, mayAutoInstall = true)
        withContext(Dispatchers.IO) { runCatching { RestorePoints(store.dir).daily() }.onFailure { log.add("WARN", "backup", "Daily restore point failed: ${it.message}") } }
        while (true) { delay(6 * 3600_000L); updater.check(silent = true); withContext(Dispatchers.IO) { runCatching { RestorePoints(store.dir).daily() } } }
    }
    // nieuwe installaties: AMOLED + emerald; wie al servers had houdt zijn eigen thema
    var theme by remember { mutableStateOf(initialTheme(store)) }
    var compact by remember { mutableStateOf(store.setting("compact", "false") == "true") }
    var toTray by remember { mutableStateOf(store.setting("tray", "false") == "true") }
    var visible by remember { mutableStateOf(true) }
    var shortcut by remember { mutableStateOf<Shortcut?>(null) }
    val icon = painterResource("icon.png")
    val trayOk = isTraySupported
    if (trayOk) Tray(icon, tooltip = "ServerDeck", onAction = { visible = true }, menu = { Item("Open ServerDeck") { visible = true }; Item("Quit") { exitApplication() } })
    Window(onCloseRequest = { if (toTray && trayOk) visible = false else exitApplication() }, visible = visible, title = "ServerDeck", icon = icon,
        state = rememberWindowState(width = 1180.dp, height = 780.dp),
        onPreviewKeyEvent = { e -> Shortcut.of(e)?.let { shortcut = it; true } ?: false }) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density * (if (compact) 0.85f else 1f), d.fontScale)) {
            ServerDeckTheme(theme) {
                val prefs = UiPrefs(theme, { theme = it; store.setSetting("theme", it) }, compact, { compact = it; store.setSetting("compact", it.toString()) }, toTray.takeIf { trayOk }, { toTray = it; store.setSetting("tray", it.toString()) })
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Root(store, updater, log, prefs, shortcut) { shortcut = null } }
            }
        }
    }
}

fun initialTheme(store: DesktopStore): String = store.setting("theme", "").ifBlank {
    when { store.setting("dark", "") == "false" -> "light"; store.setting("dark", "") == "true" || store.profiles().isNotEmpty() -> "warm"; else -> "amoled" }
}

/** Ctrl+1..9/0 = tabblad, Ctrl+F = apps zoeken (Cmd op de Mac). */
data class Shortcut(val tab: Int?, val search: Boolean, val id: Long = System.nanoTime()) {
    companion object {
        private val DIGITS = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine, Key.Zero)
        fun of(e: androidx.compose.ui.input.key.KeyEvent): Shortcut? {
            if (e.type != KeyEventType.KeyDown || !(e.isCtrlPressed || e.isMetaPressed) || e.isAltPressed || e.isShiftPressed) return null
            val d = DIGITS.indexOf(e.key)
            return if (d >= 0) Shortcut(d, false) else null
        }
        fun search(e: androidx.compose.ui.input.key.KeyEvent) = e.type == KeyEventType.KeyDown && (e.isCtrlPressed || e.isMetaPressed) && e.key == Key.F
    }
}

class UiPrefs(val theme: String, val setTheme: (String) -> Unit, val compact: Boolean, val setCompact: (Boolean) -> Unit, val toTray: Boolean?, val setToTray: (Boolean) -> Unit)

@Composable
fun ViewMenu(p: UiPrefs) {
    var open by remember { mutableStateOf(false) }
    Box { IconButton({ open = true }) { Icon(Icons.Rounded.Palette, "Appearance") }
        DropdownMenu(open, { open = false }) {
            listOf("amoled" to "AMOLED emerald", "warm" to "Warm dark", "light" to "Light").forEach { (id, label) -> DropdownMenuItem({ Text((if (p.theme == id) "✓ " else "   ") + label) }, { p.setTheme(id); open = false }) }
            DropdownMenuItem({ Text((if (p.compact) "✓ " else "   ") + "Compact mode") }, { p.setCompact(!p.compact); open = false })
            p.toTray?.let { t -> DropdownMenuItem({ Text((if (t) "✓ " else "   ") + "Keep in system tray when closed") }, { p.setToTray(!t); open = false }) }
        } }
}

@Composable
fun Root(store: DesktopStore, updater: AppUpdater, log: AppLog, prefs: UiPrefs, shortcut: Shortcut?, consumed: () -> Unit) {
    var conn by remember { mutableStateOf<Conn?>(null) }
    val c = conn
    if (c == null) LoginScreen(store, updater, prefs) { conn = it } else Shell(c, updater, log, prefs, shortcut, consumed) { c.close(); conn = null }
}

@Composable
fun LoginScreen(store: DesktopStore, updater: AppUpdater, prefs: UiPrefs, onConnected: (Conn) -> Unit) {
    val scope = rememberCoroutineScope()
    var profiles by remember { mutableStateOf(store.profiles()) }
    var editing by remember { mutableStateOf<ServerProfile?>(null) }
    var name by remember { mutableStateOf("") }; var host by remember { mutableStateOf("") }; var port by remember { mutableStateOf("22") }
    var user by remember { mutableStateOf("") }; var pw by remember { mutableStateOf("") }; var keyFile by remember { mutableStateOf("") }; var rememberPw by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }; var error by remember { mutableStateOf<String?>(null) }
    var finding by remember { mutableStateOf(false) }; var found by remember { mutableStateOf<List<Net.Found>?>(null) }
    var trust by remember { mutableStateOf<SshState.UnknownHost?>(null) }
    var pendingConn by remember { mutableStateOf<Conn?>(null) }

    fun fill(p: ServerProfile?) {
        editing = p; name = p?.name ?: ""; host = p?.sshHost ?: ""; port = (p?.sshPort ?: 22).toString(); user = p?.sshUser ?: ""; keyFile = p?.sshKeyId ?: ""
        pw = p?.let { store.secretGet("pw:${it.id}") } ?: ""; rememberPw = p?.let { store.secretGet("pw:${it.id}") != null } ?: false; error = null
    }
    fun connect(trustFp: String? = null) {
        val prof = (editing ?: ServerProfile(name = name)).copy(name = name.ifBlank { host }, sshHost = host.trim(), sshPort = port.toIntOrNull() ?: 22, sshUser = user.trim(), sshKeyId = keyFile.trim(), connectionType = ConnectionType.TAILSCALE)
        val cn = pendingConn?.takeIf { trustFp != null } ?: Conn(prof, pw.ifEmpty { null }, store)
        busy = true; error = null
        scope.launch {
            val st = try { withContext(kotlinx.coroutines.Dispatchers.IO) { cn.exec.connect(trustFp) } } catch (e: Exception) { SshState.Failed(e.message ?: "Error") }
            busy = false
            when (st) {
                is SshState.Connected -> { store.saveProfile(prof); store.secretPut("pw:${prof.id}", if (rememberPw && pw.isNotEmpty()) pw else null); profiles = store.profiles(); onConnected(cn) }
                is SshState.UnknownHost -> { pendingConn = cn; trust = st }
                is SshState.HostKeyChanged -> error = "WARNING: the host key of ${st.hostPort} has changed (expected ${st.expected}, received ${st.actual}). Connection blocked."
                is SshState.Failed -> error = st.message
                else -> error = "Unexpected state"
            }
        }
    }

    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(300.dp).fillMaxHeight().padding(20.dp)) {
            Text("ServerDeck", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
            Text("Your server, safely within reach.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Servers", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); TextButton({ fill(null) }) { Icon(Icons.Rounded.Add, null); Text("New") } }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(profiles, key = { it.id }) { p ->
                    Panel(Modifier.fillMaxWidth(), accent = editing?.id == p.id, onClick = { fill(p) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(p.name, style = MaterialTheme.typography.titleMedium); Text("${p.sshUser}@${p.sshHost}", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            IconButton({ store.deleteProfile(p.id); profiles = store.profiles(); if (editing?.id == p.id) fill(null) }) { Icon(Icons.Rounded.Delete, "Delete") } }
                    }
                }
            }
            AppUpdatePanel(updater); Spacer(Modifier.height(8.dp))
            GooglePanel(store) { profiles = store.profiles(); fill(null) }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Appearance", Modifier.weight(1f)); ViewMenu(prefs) }
        }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(32.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (editing == null) "Connect to a server" else "Edit & connect", style = MaterialTheme.typography.headlineMedium)
            InfoBox("Enter your Tailscale address (100.x.x.x or name.ts.net) or LAN IP and your SSH login. ServerDeck scans the server itself; nothing is installed on it.")
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name (optional)") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(host, { host = it }, Modifier.weight(1f), label = { Text("Server address") }, singleLine = true)
                OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, Modifier.width(110.dp), label = { Text("SSH port") }, singleLine = true, isError = port.toIntOrNull()?.let { it !in 1..65535 } ?: true, supportingText = { if (port.toIntOrNull()?.let { it !in 1..65535 } != false) Text("1–65535") })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ finding = true; found = null; scope.launch { found = runCatching { Net.findSsh(Net.localCandidates()) }.getOrDefault(emptyList()); finding = false } }, enabled = !finding) { Icon(Icons.Rounded.Radar, null); Spacer(Modifier.width(6.dp)); Text(if (finding) "Searching your network…" else "Find servers on my network") }
                found?.let { if (it.isEmpty()) Text("No SSH server found on this network.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            found?.takeIf { it.isNotEmpty() }?.forEach { f -> OutlinedButton({ host = f.address; port = "22"; found = null }, Modifier.fillMaxWidth()) { Text("${f.address}  ·  ${f.banner}") } }
            OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("Username") }, singleLine = true)
            OutlinedTextField(pw, { pw = it }, Modifier.fillMaxWidth(), label = { Text(if (keyFile.isBlank()) "Password" else "Key passphrase (if any)") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(keyFile, { keyFile = it }, Modifier.weight(1f), label = { Text("Private key file (optional)") }, singleLine = true)
                OutlinedButton({ pickFile("Choose private key")?.let { keyFile = it.path } }) { Text("Browse…") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(rememberPw, { rememberPw = it }); Text("Remember password (stored encrypted in ~/.serverdeck)") }
            error?.let { ErrorBox(it) }
            Button({ connect() }, enabled = !busy && host.isNotBlank() && user.isNotBlank() && (port.toIntOrNull() in 1..65535) && (pw.isNotEmpty() || keyFile.isNotBlank())) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.Login, null); Spacer(Modifier.width(8.dp)); Text("Connect")
            }
        }
    }
    trust?.let { u ->
        AlertDialog(onDismissRequest = { trust = null }, title = { Text("First connection: trust this server?") }, text = {
            Column { Text("This is the first time you connect to ${u.hostPort}. Compare this fingerprint with the one on your server (`ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub`). Only trust it if they match exactly."); Spacer(Modifier.height(8.dp)); Text("${u.type}\n${u.fingerprint}", fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace) }
        }, confirmButton = { TextButton({ val fp = u.fingerprint; trust = null; connect(fp) }) { Text("Matches — trust") } }, dismissButton = { TextButton({ trust = null }) { Text("Cancel") } })
    }
}

private enum class Tab(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    DASH("Dashboard", Icons.Rounded.Dashboard), APPS("Apps", Icons.Rounded.Apps), DOCKER("Docker", Icons.Rounded.ViewInAr), SYSTEM("System", Icons.Rounded.Memory), SERVICES("Services", Icons.Rounded.Settings),
    STORAGE("Storage", Icons.Rounded.Storage), FILES("Files", Icons.Rounded.Folder), TERMINAL("Terminal", Icons.Rounded.Terminal), UPDATES("Updates", Icons.Rounded.SystemUpdate), LOGS("Logs", Icons.Rounded.Article),
    BACKUPS("Backups", Icons.Rounded.Backup),
}

@Composable
fun Shell(conn: Conn, updater: AppUpdater, log: AppLog, prefs: UiPrefs, shortcut: Shortcut?, consumed: () -> Unit, onDisconnect: () -> Unit) {
    var tab by remember { mutableStateOf(Tab.DASH) }; var focusSearch by remember { mutableIntStateOf(0) }
    LaunchedEffect(shortcut) { shortcut?.let { s -> s.tab?.let { i -> Tab.values().getOrNull(i)?.let { tab = it } }; consumed() } }
    Row(Modifier.fillMaxSize().onPreviewKeyEvent { e -> if (tab != Tab.TERMINAL && Shortcut.search(e)) { tab = Tab.APPS; focusSearch++; true } else false }) {
        Column(Modifier.width(96.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 8.dp)) { Text("ServerDeck", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary); Text(conn.profile.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                Tab.values().forEach { t -> NavigationRailItem(tab == t, { tab = t }, { if (t == Tab.UPDATES && updater.available != null) BadgedBox({ Badge() }) { Icon(t.icon, t.label) } else Icon(t.icon, t.label) }, label = { Text(t.label) }) }
            }
            ViewMenu(prefs)
            IconButton(onDisconnect) { Icon(Icons.Rounded.Logout, "Disconnect") }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when (tab) {
                Tab.DASH -> DashboardScreen(conn); Tab.DOCKER -> DockerScreen(conn); Tab.SYSTEM -> SystemScreen(conn); Tab.SERVICES -> ServicesScreen(conn); Tab.STORAGE -> StorageScreen(conn)
                Tab.UPDATES -> UpdatesScreen(conn, updater); Tab.APPS -> AppsScreen(conn, focusSearch); Tab.FILES -> FilesScreen(conn); Tab.TERMINAL -> TerminalScreen(conn)
                Tab.LOGS -> LogsScreen(conn, log); Tab.BACKUPS -> BackupsScreen(conn, onDisconnect)
            }
        }
    }
}
