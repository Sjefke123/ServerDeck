package nl.serverhub.desktop

import nl.serverhub.ui.*
import nl.serverhub.app.ssh.LanSearch
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import nl.serverhub.app.model.ConnectionType
import nl.serverhub.app.model.ProfileShare
import nl.serverhub.app.model.ServerProfile

@Composable
fun ServersPage(app: AppState) {
    var remove by remember { mutableStateOf<ServerProfile?>(null) }; var qr by remember { mutableStateOf<ServerProfile?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cols = columnsFor(maxWidth - 56.dp, 320.dp)
        Page("Servers", if (app.profiles.isEmpty()) null else "${app.conns.size} of ${app.profiles.size} connected", { PrimaryButton("Add server", Icons.Rounded.Add) { app.editing = null; app.screen = Screen.CONNECT } }) {
            if (app.profiles.isEmpty()) item { Empty(Icons.Rounded.Dns, "No servers yet", "Add your first server. You only need its address and your SSH login.") { PrimaryButton("Add server", Icons.Rounded.Add) { app.screen = Screen.CONNECT } } }
            grid(app.profiles, cols, { it.id }) { p -> ServerCard(app, p, { remove = p }, { qr = p }) }
        }
    }
    remove?.let { p -> ConfirmDialog("Remove ${p.name}?", "The saved login, apps and history of this server are removed from this computer. Nothing changes on the server itself.", "Remove", true, onYes = { app.delete(p) }, onDismiss = { remove = null }) }
    qr?.let { QrDialog(app, it) { qr = null } }
}

@Composable
private fun ServerCard(app: AppState, p: ServerProfile, onRemove: () -> Unit, onQr: () -> Unit) {
    val c = app.conns[p.id]; val s = c?.monitor?.system; val busy = p.id in app.connecting
    Panel(accent = app.activeId == p.id, onClick = { app.select(p.id) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OsIcon(s?.os.orEmpty(), 42.dp); Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) { Text(p.name, style = MaterialTheme.typography.titleLarge, maxLines = 1); Small("${p.sshUser}@${p.sshHost}", maxLines = 1) }
            MenuBtn { close ->
                MenuRow("Edit", Icons.Rounded.Edit) { close(); app.editing = p; app.screen = Screen.CONNECT }
                MenuRow("Show QR code for phone", Icons.Rounded.QrCode2) { close(); onQr() }
                if (c != null) MenuRow("Disconnect", Icons.Rounded.LinkOff) { close(); app.disconnect(p.id) }
                MenuRow("Remove", Icons.Rounded.DeleteOutline, danger = true) { close(); onRemove() }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (c != null && s != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) { Ring(s.cpuPercent, 68.dp, "CPU"); Ring(s.mem.percent, 68.dp, "RAM"); Ring(s.disks.maxOfOrNull { it.percent } ?: 0.0, 68.dp, "Disk") }
            Spacer(Modifier.height(14.dp)); val n = c.monitor.problems.count { it.severe }
            Row(verticalAlignment = Alignment.CenterVertically) { Dot(statusColor(c)); Spacer(Modifier.width(8.dp)); Small(if (c.monitor.online == false) "Offline" else if (n > 0) "$n ${if (n == 1) "problem" else "problems"}" else "Online · up ${Fmt.uptime(s.uptimeS)}") }
        } else {
            app.failures[p.id]?.let { Small(it, color = deck.bad, maxLines = 4); Spacer(Modifier.height(10.dp)) } ?: Muted(if (busy) "Connecting…" else "Not connected")
            Spacer(Modifier.height(12.dp)); OutlineButton(if (busy) "Connecting…" else "Connect", Icons.Rounded.PowerSettingsNew, busy = busy) { app.open(p) }
        }
    }
}

@Composable
fun ConnectPage(app: AppState) {
    val old = app.editing; val scope = rememberCoroutineScope()
    key(old?.id) {
        var name by remember { mutableStateOf(old?.name.orEmpty()) }; var host by remember { mutableStateOf(old?.sshHost.orEmpty()) }; var port by remember { mutableStateOf((old?.sshPort ?: 22).toString()) }; var user by remember { mutableStateOf(old?.sshUser.orEmpty()) }
        val saved = remember { old?.let { runCatching { app.store.secretGet("pw:${it.id}") }.getOrNull() } }; val synced = remember { old?.sshKeyId?.isNotBlank() == true && runCatching { app.store.secretGet("ssh_key:${old.sshKeyId}") }.getOrNull() != null }
        var pw by remember { mutableStateOf(saved.orEmpty()) }; var useKey by remember { mutableStateOf(old?.sshKeyId?.isNotBlank() == true) }; var keyFile by remember { mutableStateOf(if (synced) "" else old?.sshKeyId.orEmpty()) }
        var keep by remember { mutableStateOf(old == null || saved != null) }; var error by remember { mutableStateOf<String?>(null) }; var tried by remember { mutableStateOf(false) }
        var finding by remember { mutableStateOf(false) }; var found by remember { mutableStateOf<List<LanSearch.Found>?>(null) }; val first = remember { FocusRequester() }
        val profile = remember { old ?: ServerProfile(name = "") }; val busy = profile.id in app.connecting; val portOk = port.toIntOrNull() in 1..65535
        LaunchedEffect(Unit) { if (old == null) first.requestFocus() }
        fun go() {
            tried = true; if (host.isBlank() || user.isBlank() || !portOk || (!useKey && pw.isEmpty()) || (useKey && keyFile.isBlank() && !synced)) return
            val file = keyPath(keyFile); if (useKey && keyFile.isNotBlank() && !java.io.File(file).canRead()) { error = "The key file $file does not exist or cannot be read."; return }
            error = null; val h = host.trim().removePrefix("ssh://").substringAfter('@')
            app.connect(profile.copy(name = name.trim().ifBlank { h }, sshHost = h, sshPort = port.toInt(), sshUser = user.trim(), sshKeyId = if (useKey) (if (synced && keyFile.isBlank()) old!!.sshKeyId else file) else "", connectionType = ConnectionType.TAILSCALE), pw, keep) { error = it }
        }
        Column(Modifier.fillMaxSize()) {
            PageHeader(if (old == null) "Add a server" else "Edit ${old.name}", "ServerDeck looks around on your server by itself. Nothing is installed on it.") { if (app.profiles.isNotEmpty()) OutlineButton("Cancel") { app.editing = null; app.screen = if (app.active != null) Screen.SERVER else Screen.SERVERS } }
            ScrollList { item { Column(Modifier.widthIn(max = 620.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Panel(Modifier.fillMaxWidth()) { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Field("Address", host, { host = it }, Modifier.weight(1f), "100.x.y.z, name.ts.net or 192.168.x.y", error = if (tried && host.isBlank()) "Enter the address of your server" else null, focus = first, onEnter = ::go)
                        Field("SSH port", port, { port = it.filter(Char::isDigit).take(5) }, Modifier.width(110.dp), error = if (!portOk) "1–65535" else null, onEnter = ::go)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) { GhostButton(if (finding) "Searching your network…" else "Find servers on my network", Icons.Rounded.Radar, busy = finding) { finding = true; found = null; scope.launch { found = runCatching { LanSearch.findSsh(LanSearch.localCandidates()) }.getOrDefault(emptyList()); finding = false } }; if (found?.isEmpty() == true) Small("No SSH server found on this network. A Tailscale server is not on your own network: enter its address yourself.") }
                    found?.forEach { f -> RowItem(onClick = { host = f.address; port = "22"; found = null }) { Icon(Icons.Rounded.Dns, null, Modifier.size(18.dp), tint = deck.accent); Spacer(Modifier.width(10.dp)); Text(f.address, Modifier.weight(1f)); Small(f.banner) } }
                    Field("User name", user, { user = it }, placeholder = "The name you log in with on the server", error = if (tried && user.isBlank()) "Enter your username" else null, onEnter = ::go)
                    Segments(listOf("Password", "SSH key"), if (useKey) 1 else 0) { useKey = it == 1 }
                    if (useKey) {
                        if (synced && keyFile.isBlank()) InfoBox("Uses the SSH key that came from your phone.") { GhostButton("Choose a file") { pickFile("Choose your private key")?.let { keyFile = it.path } } }
                        else Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Field("Private key file", keyFile, { keyFile = it }, Modifier.weight(1f), "~/.ssh/id_ed25519", error = if (tried && keyFile.isBlank()) "Choose your private key" else null); OutlineButton("Browse…") { pickFile("Choose your private key")?.let { keyFile = it.path } } }
                    }
                    Field(if (useKey) "Passphrase of the key (if it has one)" else "Password", pw, { pw = it }, secret = true, error = if (tried && !useKey && pw.isEmpty()) "Enter your password" else null, hint = if (useKey) "Actions that need administrator rights only work if this user may use sudo without a password." else "Also used for actions that need administrator rights (sudo).", onEnter = ::go)
                    CheckRow("Remember on this computer", keep, hint = "Stored encrypted. Needed to connect by itself when ServerDeck starts.") { keep = it }
                    Field("Name (optional)", name, { name = it }, placeholder = "For example Home server", onEnter = ::go)
                } }
                error?.let { ErrorBox(it) }   // bij de knop: bovenaan zou de uitleg buiten beeld kunnen staan
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { PrimaryButton(if (busy) "Connecting…" else "Connect", Icons.Rounded.Login, busy = busy, onClick = ::go); if (busy) Muted("This can take up to 10 seconds.") }
                if (app.profiles.isEmpty()) GooglePanel(app) { app.reloadProfiles(); if (app.profiles.isNotEmpty()) app.screen = Screen.SERVERS }
            } } }
        }
    }
}

/** "~/.ssh/id_ed25519" zoals je het in een terminal typt. */
internal fun keyPath(typed: String, home: String = System.getProperty("user.home")): String = typed.trim().let { if (it == "~" || it.startsWith("~/") || it.startsWith("~\\")) home + it.drop(1) else it }

/** Server doorgeven aan de telefoon: scan deze code in de Android-app. */
@Composable
private fun QrDialog(app: AppState, p: ServerProfile, onClose: () -> Unit) {
    val saved = remember { runCatching { app.store.secretGet("pw:${p.id}") }.getOrNull() }; var withPw by remember { mutableStateOf(false) }
    val text = remember(withPw) { ProfileShare(name = p.name, host = p.sshHost, port = p.sshPort, user = p.sshUser, keys = app.store.knownHosts().filter { it.hostPort == "${p.sshHost}:${p.sshPort}" }.map { "${it.type} ${it.fingerprintSha256}" }, password = if (withPw && p.sshKeyId.isBlank()) saved else null).encode() }
    val img = remember(text) { qr(text) }
    DeckDialog("Open ${p.name} on your phone", onClose, 420.dp, buttons = { PrimaryButton("Done", onClick = onClose) }) {
        Muted("In the Android app choose Add server, tap the QR icon or “Already on your computer?” at the top, and scan this code.")
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Image(img, "QR code", Modifier.size(260.dp).background(Color.White, RoundedCornerShape(14.dp)).padding(14.dp), filterQuality = FilterQuality.None) }
        if (saved != null && p.sshKeyId.isBlank()) CheckRow("Include the password", withPw, hint = "Anyone who can see this code can then log in. Only turn this on to scan it yourself right away.") { withPw = it }
    }
}
fun qr(text: String): ImageBitmap {
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, mapOf(com.google.zxing.EncodeHintType.MARGIN to 0, com.google.zxing.EncodeHintType.CHARACTER_SET to "UTF-8", com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M))
    val b = java.awt.image.BufferedImage(m.width, m.height, java.awt.image.BufferedImage.TYPE_INT_RGB); for (y in 0 until m.height) for (x in 0 until m.width) b.setRGB(x, y, if (m[x, y]) 0 else 0xFFFFFF)
    return b.toComposeImageBitmap()
}
