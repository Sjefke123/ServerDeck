package nl.serverhub.app.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import androidx.activity.compose.rememberLauncherForActivityResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.appmanager.Dropdown
import nl.serverhub.app.model.*
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.security.SecretStore
import nl.serverhub.app.serverapi.*
import nl.serverhub.app.ui.*

private sealed interface TestState {
    data object Idle : TestState; data object Running : TestState
    data class Ok(val text: String) : TestState
    data class Fail(val text: String, val tls: Boolean = false) : TestState
}

/** Verbindingswizard + profieleditor in één. wizard=true: eerste opstart (met uitleg). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileEditScreen(nav: NavHostController, id: String, wizard: Boolean) {
    val hub = rememberHub(); val scope = rememberCoroutineScope()
    val profiles by hub.store.profiles.flow.collectAsState(initial = null)
    val existing = profiles?.firstOrNull { it.id == id }
    if (profiles == null || (id != "new" && existing == null)) { LoadingBox(); return }

    var name by remember { mutableStateOf(existing?.name ?: "") }
    var type by remember { mutableStateOf(existing?.connectionType ?: ConnectionType.LAN) }
    val split = remember(existing) { existing?.apiUrl?.let(ProfileUtil::splitApiUrl) }
    var host by remember { mutableStateOf(split?.first ?: "") }
    var port by remember { mutableStateOf(split?.second ?: "") }
    var https by remember { mutableStateOf(split?.third ?: true) }
    var token by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf(existing?.pinnedCertSha256) }
    var backend by remember { mutableStateOf(existing?.backend ?: Backend.SSH) }
    var sshPw by remember { mutableStateOf("") }
    var sshKeyId by remember { mutableStateOf(existing?.sshKeyId ?: "") }
    var backupDir by remember { mutableStateOf(existing?.backupDir ?: "") }
    var backupCmd by remember { mutableStateOf(existing?.backupCommand ?: "") }
    var fileRoots by remember { mutableStateOf(existing?.fileRoots ?: "") }
    val keys by hub.store.sshKeys.flow.collectAsState(initial = emptyList())
    var homeUrl by remember { mutableStateOf(existing?.homeUrl ?: "") }
    var sshHost by remember { mutableStateOf(existing?.sshHost ?: "") }
    var sshPort by remember { mutableStateOf((existing?.sshPort ?: 22).toString()) }
    var sshUser by remember { mutableStateOf(existing?.sshUser ?: "") }
    var test by remember { mutableStateOf<TestState>(TestState.Idle) }
    var fingerprintOffer by remember { mutableStateOf<String?>(null) }
    var sshFingerprint by remember { mutableStateOf<nl.serverhub.app.ssh.SshState.UnknownHost?>(null) }
    var advanced by remember { mutableStateOf(!wizard) }
    var error by remember { mutableStateOf<String?>(null) }

    val apiUrl = ProfileUtil.buildApiUrl(host, port, https)
    val scan = rememberLauncherForActivityResult(ScanContract()) { r ->
        val txt = r.contents ?: return@rememberLauncherForActivityResult
        val p = ProfileUtil.parsePairing(txt)
        if (p == null) { error = "This QR code is not a ServerDeck pairing code."; return@rememberLauncherForActivityResult }
        name = name.ifBlank { p.name }; ProfileUtil.splitApiUrl(p.url).let { host = it.first; port = it.second; https = it.third }; token = p.token; pin = p.pin ?: pin; error = null; test = TestState.Idle
    }

    fun runSshTest(trust: String? = null) {
        val pw = sshPw.ifBlank { existing?.let { hub.secrets.get(SecretStore.sshPassword(it.id)) } }
        if (sshHost.isBlank() || sshUser.isBlank()) { test = TestState.Fail("Enter IP/host and username."); return }
        if (sshKeyId.isBlank() && pw.isNullOrEmpty()) { test = TestState.Fail("Enter the password (or choose an SSH key)."); return }
        val tmp = ServerProfile(id = existing?.id ?: "tmp", name = name, backend = Backend.SSH, sshHost = sshHost.trim(), sshPort = sshPort.toIntOrNull() ?: 22, sshUser = sshUser.trim(), sshKeyId = sshKeyId)
        val target = nl.serverhub.app.ssh.SshTarget(tmp.sshHost, tmp.sshPort, tmp.sshUser, if (sshKeyId.isBlank()) pw else null,
            sshKeyId.takeIf { it.isNotBlank() }?.let { hub.secrets.get(SecretStore.sshPrivateKey(it)) }, sshKeyId.takeIf { it.isNotBlank() }?.let { hub.secrets.get(SecretStore.sshPassphrase(it)) }, "test")
        test = TestState.Running
        scope.launch {
            val exec = nl.serverhub.app.ssh.SshExec({ target }, { hub.store.knownHosts.get() }, { kh -> hub.store.knownHosts.update { l -> l.filterNot { it.hostPort == kh.hostPort && it.type == kh.type } + kh } })
            test = try {
                when (val st = exec.connect(trust)) {
                    is nl.serverhub.app.ssh.SshState.Connected -> {
                        val b = nl.serverhub.app.ssh.SshBackend(tmp, exec, pw, hub.store)
                        val sys = b.system(); val d = runCatching { b.docker() }.getOrNull()
                        TestState.Ok("Logged in! ${sys.hostname} · ${sys.os} · ${sys.cpuCount} cores · RAM ${Fmt.bytes(sys.mem.total)} · " + (if (d?.available == true) "Docker: ${d.containers.size} containers (${d.containers.count { it.state == "running" }} running)" else "Docker: ${d?.error ?: "niet beschikbaar"}"))
                    }
                    is nl.serverhub.app.ssh.SshState.UnknownHost -> { sshFingerprint = st; TestState.Idle }
                    is nl.serverhub.app.ssh.SshState.HostKeyChanged -> TestState.Fail("WARNING: this server's host key has changed (expected ${st.expected}, received ${st.actual}). Connection blocked.")
                    is nl.serverhub.app.ssh.SshState.Failed -> TestState.Fail(st.message)
                    else -> TestState.Fail("Unknown status")
                }
            } catch (e: Exception) { TestState.Fail(e.message ?: "Scan failed") }
            exec.close()
        }
    }

    fun runTest() {
        if (backend == Backend.SSH) { runSshTest(); return }
        val url = apiUrl; val tk = token.ifBlank { existing?.let { hub.secrets.get(SecretStore.hubToken(it.id)) } ?: "" }
        if (url == null) { test = TestState.Fail("Enter a valid server address."); return }
        if (tk.isBlank()) { test = TestState.Fail("Enter the API token."); return }
        test = TestState.Running
        scope.launch {
            val api = HubApi(url, tk, Tls.client(pin, 10))
            test = try {
                val h = api.health()
                val s = api.system()
                TestState.Ok("Connected to ${s.hostname.ifBlank { "server" }} (server API ${h.version}). ${s.os}")
            } catch (e: ApiException) {
                val tls = e.message?.startsWith("TLS error") == true
                TestState.Fail(e.message ?: "Unknown error", tls)
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        if (wizard) Column(Modifier.padding(16.dp, 24.dp, 16.dp, 0.dp)) {
            Text("Welcome to ServerDeck", style = MaterialTheme.typography.headlineLarge)
            Text("Connect your Debian server. You need its address and login details.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else TopAppBar(title = { Text(if (existing == null) "Add server" else "Edit server") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (backend == Backend.SSH) InfoBanner("Enter your Tailscale address (100.x.x.x or name.ts.net) and your SSH login. The app then scans everything automatically: system, containers and websites/apps, and adds them. Nothing is installed on the server. Tailscale must be on on this phone.")
            if (backend == Backend.API) OutlinedButton({ scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Scan the pairing QR of your server").setBeepEnabled(false).setOrientationLocked(false)) }, Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.QrCodeScanner, null); Spacer(Modifier.width(8.dp)); Text("QR-code scannen")
            }
            HubTextField(name, { name = it }, "Server name", placeholder = "E.g. Home server")
            Dropdown("Connection type", type.label, ConnectionType.values().map { it.label }) { type = ConnectionType.values()[it] }
            if (backend == Backend.SSH) {
                HubTextField(sshHost, { sshHost = it }, "Tailscale IP or name of the server", placeholder = "100.x.x.x or server.tailnet.ts.net", keyboard = KeyboardType.Uri)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(0.35f)) { HubTextField(sshPort, { sshPort = it.filter(Char::isDigit) }, "SSH port", keyboard = KeyboardType.Number) }
                    Box(Modifier.weight(0.65f)) { HubTextField(sshUser, { sshUser = it }, "Username") }
                }
                if (keys.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) { PillChip("Password", sshKeyId.isBlank()) { sshKeyId = "" }; Spacer(Modifier.width(8.dp)); keys.forEach { k -> PillChip("Key: ${k.name}", sshKeyId == k.id) { sshKeyId = k.id }; Spacer(Modifier.width(6.dp)) } }
                if (sshKeyId.isBlank()) HubTextField(sshPw, { sshPw = it }, "Password", password = true, supporting = if (existing != null) "Leave empty to keep the existing password. Also used for sudo (reboot, services, Docker)." else "Stored encrypted in the Android Keystore and also used for sudo.")
            }
            if (backend == Backend.API) HubTextField(host, { host = it }, "Server address", placeholder = when (type) { ConnectionType.LAN -> "local IP or hostname"; ConnectionType.TAILSCALE -> "Tailscale IP or MagicDNS name"; ConnectionType.DOMAIN -> "your.domain.com" }, keyboard = KeyboardType.Uri)
            if (backend == Backend.API) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { HubTextField(port, { port = it.filter(Char::isDigit) }, "API port", keyboard = KeyboardType.Number, placeholder = "e.g. 8443") }
                Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("HTTPS", style = MaterialTheme.typography.labelSmall); Switch(https, { https = it }) }
            }
            if (backend == Backend.API && apiUrl != null) Text("API address: $apiUrl", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (backend == Backend.API && apiUrl != null && ProfileUtil.isCleartext(apiUrl) && type == ConnectionType.DOMAIN) ErrorBanner("A public domain without HTTPS sends your token unencrypted over the internet. Use HTTPS.")
            else if (backend == Backend.API && apiUrl != null && ProfileUtil.isCleartext(apiUrl)) InfoBanner("Unencrypted (http): only safe on your own LAN or via Tailscale (which encrypts itself).")
            if (backend == Backend.API) HubTextField(token, { token = it }, "API-token", password = true, supporting = if (existing != null) "Leave empty to keep the existing token" else "Printed in the output of install.sh / `serverhub-pair`")
            if (backend == Backend.API) pin?.let { InfoBanner("Trusted certificate (SHA-256): ${it.take(23)}…"); TextButton({ pin = null }) { Text("Revoke fingerprint trust") } }

            Button(::runTest, Modifier.fillMaxWidth(), enabled = test !is TestState.Running) {
                if (test is TestState.Running) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.NetworkCheck, null)
                Spacer(Modifier.width(8.dp)); Text(if (backend == Backend.SSH) "Log in and scan server" else "Test connection")
            }
            when (val t = test) {
                is TestState.Ok -> InfoBanner(t.text)
                is TestState.Fail -> {
                    ErrorBanner(t.text)
                    if (t.tls && apiUrl != null) OutlinedButton({
                        scope.launch { fingerprintOffer = withContext(Dispatchers.IO) { Tls.fetchLeafFingerprint(apiUrl) } ?: "" }
                    }, Modifier.fillMaxWidth()) { Text("Self-signed certificate? View fingerprint") }
                }
                else -> {}
            }

            TextButton({ advanced = !advanced }) { Text(if (advanced) "Fewer options" else "More options: homepage, backups, folders") }
            if (advanced) {
                SectionHeader("Server homepage")
                HubTextField(homeUrl, { homeUrl = it }, "Start page URL (optional)", keyboard = KeyboardType.Uri)
                if (backend == Backend.API) { SectionHeader("SSH (for the terminal)")
                HubTextField(sshHost, { sshHost = it }, "SSH host (empty = same as server address)")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(0.4f)) { HubTextField(sshPort, { sshPort = it.filter(Char::isDigit) }, "Port", keyboard = KeyboardType.Number) }
                    Box(Modifier.weight(0.6f)) { HubTextField(sshUser, { sshUser = it }, "User") }
                } }
                SectionHeader("Files & backups (SSH mode)")
                HubTextField(fileRoots, { fileRoots = it }, "Extra folders for file management", placeholder = "/srv/data, /mnt/media", supporting = "By default only your home folder. Comma-separated absolute paths.")
                HubTextField(backupDir, { backupDir = it }, "Backup folder (to browse)", placeholder = "/mnt/backups")
                HubTextField(backupCmd, { backupCmd = it }, "Backup command (optional)", placeholder = "path to your own backup script", supporting = "Only runs when you press 'Start backup'.")
            }
            error?.let { ErrorBanner(it) }
            val ok = test is TestState.Ok
            Button({
                val url = apiUrl
                when {
                    name.isBlank() -> error = "Give the server a name."
                    backend == Backend.SSH && (sshHost.isBlank() || sshUser.isBlank()) -> error = "Enter IP/host and username."
                    backend == Backend.SSH && existing == null && sshKeyId.isBlank() && sshPw.isBlank() -> error = "Enter the password or choose an SSH key."
                    backend == Backend.API && url == null -> error = "Invalid server address or port."
                    backend == Backend.API && existing == null && token.isBlank() -> error = "Enter the API token."
                    else -> scope.launch {
                        val p = (existing ?: ServerProfile(name = name)).copy(
                            name = name.trim(), backend = backend, sshKeyId = sshKeyId, fileRoots = fileRoots.trim(), backupDir = backupDir.trim(), backupCommand = backupCmd.trim(), apiUrl = if (backend == Backend.API) (url ?: "") else "", connectionType = type, homeUrl = homeUrl.trim(), pinnedCertSha256 = pin,
                            sshHost = sshHost.trim(), sshPort = sshPort.toIntOrNull() ?: 22, sshUser = sshUser.trim(),
                            )
                        if (sshPw.isNotEmpty()) hub.secrets.put(SecretStore.sshPassword(p.id), sshPw)
                        if (token.isNotBlank()) hub.secrets.put(SecretStore.hubToken(p.id), token.trim())
                        hub.store.profiles.update { l -> if (l.any { it.id == p.id }) l.map { if (it.id == p.id) p else it } else l + p }
                        hub.store.settings.update { it.copy(activeProfileId = if (it.activeProfileId.isBlank() || existing == null) p.id else it.activeProfileId, onboardingDone = true) }
                        hub.clients.invalidate()
                        hub.monitor.refreshNow()
                        if (p.backend == Backend.SSH) hub.appScope.launch { runCatching { nl.serverhub.app.appmanager.AutoDiscovery.run(hub, p) } }
                        if (wizard) nav.navigate(Routes.HOME) { popUpTo(Routes.WIZARD) { inclusive = true } } else nav.popBackStack()
                    }
                }
            }, Modifier.fillMaxWidth()) { Text(if (ok) "Save and start" else "Save (without successful test)") }
            if (wizard) TextButton({ scope.launch { hub.store.settings.update { it.copy(onboardingDone = true) }; nav.navigate(Routes.HOME) { popUpTo(Routes.WIZARD) { inclusive = true } } } }) { Text("Set up later") }
            Spacer(Modifier.height(24.dp))
        }
    }

    fingerprintOffer?.let { fp ->
        AlertDialog(onDismissRequest = { fingerprintOffer = null }, title = { Text("Trust certificate?") }, text = {
            if (fp.isEmpty()) Text("Could not fetch the certificate.") else Column {
                Text("The server presents a certificate that is not signed by a known authority. Compare this SHA-256 fingerprint with the output on your server. Only if they match exactly do you trust this specific certificate.")
                Spacer(Modifier.height(8.dp)); Text(fp, style = MonoStyle)
            }
        }, confirmButton = { if (fp.isNotEmpty()) TextButton({ pin = fp; fingerprintOffer = null; runTest() }) { Text("Matches — trust") } },
            dismissButton = { TextButton({ fingerprintOffer = null }) { Text("Cancel") } })
    }

    sshFingerprint?.let { u ->
        AlertDialog(onDismissRequest = { sshFingerprint = null }, title = { Text("First connection: trust this server?") }, text = {
            Column { Text("This is the first time you connect to ${u.hostPort}. Check the server's fingerprint (on the server: `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub`). Only trust on an exact match."); Spacer(Modifier.height(8.dp)); Text("${u.type}\n${u.fingerprint}", style = MonoStyle) }
        }, confirmButton = { TextButton({ val fp = u.fingerprint; sshFingerprint = null; runSshTest(fp) }) { Text("Matches — trust") } },
            dismissButton = { TextButton({ sshFingerprint = null }) { Text("Cancel") } })
    }
}
