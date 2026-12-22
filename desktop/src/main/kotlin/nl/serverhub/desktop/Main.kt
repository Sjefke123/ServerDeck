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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.model.ConnectionType
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.ssh.SshState

fun main(args: Array<String>) {
    // Voor de automatische proef: download en installeer de nieuwste versie opnieuw via dezelfde weg als de knop
    if ("--reinstall" in args) kotlinx.coroutines.runBlocking {
        val s = DesktopStore(); val r = Updates.latest() ?: error("No release for this system"); Updates.installAndRestart(Updates.download(r, java.io.File(s.dir, "update")), s, r.version)
    }
    app()
}

private fun app() = application {
    val store = remember { DesktopStore() }
    val appScope = rememberCoroutineScope(); val updater = remember { AppUpdater(store, appScope) }
    LaunchedEffect(Unit) { while (true) { updater.check(silent = true); kotlinx.coroutines.delay(6 * 3600_000L) } }
    var dark by remember { mutableStateOf(store.setting("dark", "true") == "true") }
    Window(onCloseRequest = ::exitApplication, title = "ServerDeck", state = rememberWindowState(width = 1180.dp, height = 780.dp)) {
        ServerDeckTheme(dark) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Root(store, updater, dark) { dark = it; store.setSetting("dark", it.toString()) } }
        }
    }
}

@Composable
fun Root(store: DesktopStore, updater: AppUpdater, dark: Boolean, setDark: (Boolean) -> Unit) {
    var conn by remember { mutableStateOf<Conn?>(null) }
    val c = conn
    if (c == null) LoginScreen(store, updater, dark, setDark) { conn = it } else Shell(c, updater, dark, setDark) { c.close(); conn = null }
}

@Composable
fun LoginScreen(store: DesktopStore, updater: AppUpdater, dark: Boolean, setDark: (Boolean) -> Unit, onConnected: (Conn) -> Unit) {
    val scope = rememberCoroutineScope()
    var profiles by remember { mutableStateOf(store.profiles()) }
    var editing by remember { mutableStateOf<ServerProfile?>(null) }
    var name by remember { mutableStateOf("") }; var host by remember { mutableStateOf("") }; var port by remember { mutableStateOf("22") }
    var user by remember { mutableStateOf("") }; var pw by remember { mutableStateOf("") }; var keyFile by remember { mutableStateOf("") }; var rememberPw by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }; var error by remember { mutableStateOf<String?>(null) }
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
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Dark theme", Modifier.weight(1f)); Switch(dark, setDark) }
        }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(32.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (editing == null) "Connect to a server" else "Edit & connect", style = MaterialTheme.typography.headlineMedium)
            InfoBox("Enter your Tailscale address (100.x.x.x or name.ts.net) or LAN IP and your SSH login. ServerDeck scans the server itself; nothing is installed on it.")
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name (optional)") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(host, { host = it }, Modifier.weight(1f), label = { Text("Server address") }, singleLine = true)
                OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, Modifier.width(110.dp), label = { Text("SSH port") }, singleLine = true, isError = port.toIntOrNull()?.let { it !in 1..65535 } ?: true, supportingText = { if (port.toIntOrNull()?.let { it !in 1..65535 } != false) Text("1–65535") })
            }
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
    DASH("Dashboard", Icons.Rounded.Dashboard), DOCKER("Docker", Icons.Rounded.ViewInAr), SERVICES("Services", Icons.Rounded.Settings), STORAGE("Storage", Icons.Rounded.Storage),
    UPDATES("Updates", Icons.Rounded.SystemUpdate), APPS("Apps", Icons.Rounded.Apps), FILES("Files", Icons.Rounded.Folder), TERMINAL("Terminal", Icons.Rounded.Terminal),
}

@Composable
fun Shell(conn: Conn, updater: AppUpdater, dark: Boolean, setDark: (Boolean) -> Unit, onDisconnect: () -> Unit) {
    var tab by remember { mutableStateOf(Tab.DASH) }
    Row(Modifier.fillMaxSize()) {
        NavigationRail(containerColor = MaterialTheme.colorScheme.surface, header = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 8.dp)) { Text("ServerDeck", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary); Text(conn.profile.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }) {
            Tab.values().forEach { t -> NavigationRailItem(tab == t, { tab = t }, { if (t == Tab.UPDATES && updater.available != null) BadgedBox({ Badge() }) { Icon(t.icon, t.label) } else Icon(t.icon, t.label) }, label = { Text(t.label) }, modifier = Modifier.padding(vertical = 2.dp)) }
            Spacer(Modifier.weight(1f))
            IconButton({ setDark(!dark) }) { Icon(if (dark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode, "Theme") }
            IconButton(onDisconnect) { Icon(Icons.Rounded.Logout, "Disconnect") }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when (tab) {
                Tab.DASH -> DashboardScreen(conn); Tab.DOCKER -> DockerScreen(conn); Tab.SERVICES -> ServicesScreen(conn); Tab.STORAGE -> StorageScreen(conn)
                Tab.UPDATES -> UpdatesScreen(conn, updater); Tab.APPS -> AppsScreen(conn); Tab.FILES -> FilesScreen(conn); Tab.TERMINAL -> TerminalScreen(conn)
            }
        }
    }
}
