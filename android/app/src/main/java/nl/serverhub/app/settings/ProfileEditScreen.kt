package nl.serverhub.app.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.model.*
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.security.SecretStore
import nl.serverhub.app.serverapi.ApiException
import nl.serverhub.app.serverapi.HubApi
import nl.serverhub.app.serverapi.Tls
import nl.serverhub.app.ssh.*
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*

/** Server toevoegen of aanpassen. wizard = eerste keer: dan mag je het ook overslaan. */
@Composable
fun ProfileEditScreen(nav: NavHostController, id: String, wizard: Boolean) {
    val hub = rememberHub(); val profiles by hub.store.profiles.flow.collectAsState(initial = null); val all = profiles ?: return Loading()
    val old = remember(id) { all.firstOrNull { it.id == id } }
    CompositionLocalProvider(LocalBack provides if (wizard) null else ({ nav.popBackStack(); Unit })) { if (id != "new" && old == null) Empty(Icons.Rounded.Dns, "This server is gone", "It was removed from ServerDeck.") else ServerForm(nav, old, wizard) }
}

@Composable
private fun ServerForm(nav: NavHostController, old: ServerProfile?, wizard: Boolean) {
    val hub = rememberHub(); val host = LocalHost.current; val scope = rememberCoroutineScope(); val profile = remember { old ?: ServerProfile(name = "") }; val keys by hub.store.sshKeys.flow.collectAsState(initial = emptyList())
    var api by remember { mutableStateOf(profile.backend == Backend.API) }; var name by remember { mutableStateOf(profile.name) }; var address by remember { mutableStateOf(profile.sshHost) }; var port by remember { mutableStateOf(profile.sshPort.toString()) }; var user by remember { mutableStateOf(profile.sshUser) }
    val savedPw = remember { old != null && hub.secrets.get(SecretStore.sshPassword(old.id)) != null }; var pw by remember { mutableStateOf("") }; var keyId by remember { mutableStateOf(profile.sshKeyId) }; var useKey by remember { mutableStateOf(profile.sshKeyId.isNotBlank()) }
    var homeUrl by remember { mutableStateOf(profile.homeUrl) }; var roots by remember { mutableStateOf(profile.fileRoots) }; var more by remember { mutableStateOf(false) }; var trusted by remember { mutableStateOf<List<String>>(emptyList()) }
    // server-API (alleen voor wie dat ooit zo heeft ingesteld, of een koppelcode scant)
    val split = remember { ProfileUtil.splitApiUrl(profile.apiUrl) }; var apiHost by remember { mutableStateOf(split.first) }; var apiPort by remember { mutableStateOf(split.second) }; var https by remember { mutableStateOf(profile.apiUrl.isBlank() || split.third) }; var token by remember { mutableStateOf("") }; var pin by remember { mutableStateOf(profile.pinnedCertSha256) }; var offer by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }; var tried by remember { mutableStateOf(false) }; var error by remember { mutableStateOf<String?>(null) }; var tls by remember { mutableStateOf(false) }; var trust by remember { mutableStateOf<SshState.UnknownHost?>(null) }; var changed by remember { mutableStateOf<SshState.HostKeyChanged?>(null) }
    var finding by remember { mutableStateOf(false) }; var found by remember { mutableStateOf<List<LanSearch.Found>?>(null) }; var keysOpen by remember { mutableStateOf(false) }; var skipTest by remember { mutableStateOf(false) }
    val portOk = port.toIntOrNull() in 1..65535; val apiUrl = ProfileUtil.buildApiUrl(apiHost, apiPort, https)
    val haveLogin = if (useKey) keys.any { it.id == keyId } else pw.isNotEmpty() || savedPw

    val scan = rememberLauncherForActivityResult(ScanContract()) { r ->
        val t = r.contents ?: return@rememberLauncherForActivityResult; val s = ProfileShare.parse(t); val p = ProfileUtil.parsePairing(t); error = null
        when {
            s != null -> { api = false; name = s.name; address = s.host; port = s.port.toString(); user = s.user; trusted = s.keys; useKey = false; s.password?.let { pw = it }; host.toasts.show(if (s.password == null) "Only the password is left to fill in." else "Everything is filled in. Tap Connect.") }
            p != null -> { api = true; name = name.ifBlank { p.name }; ProfileUtil.splitApiUrl(p.url).let { apiHost = it.first; apiPort = it.second; https = it.third }; token = p.token; pin = p.pin ?: pin }
            else -> error = "This is not a ServerDeck code. On your computer: Servers, then the menu of your server, then Show QR code."
        }
    }

    val focus = androidx.compose.ui.platform.LocalFocusManager.current; var accepted by remember { mutableStateOf<String?>(null) }
    fun built(): ServerProfile { val h = address.trim().removePrefix("ssh://").substringAfter('@').trimEnd('/'); val n = name.trim().ifBlank { if (api) apiHost.trim() else h }
        return profile.copy(name = n, backend = if (api) Backend.API else Backend.SSH, apiUrl = if (api) apiUrl.orEmpty() else profile.apiUrl, pinnedCertSha256 = pin, sshHost = h, sshPort = port.toIntOrNull() ?: 22, sshUser = user.trim(), sshKeyId = if (useKey) keyId else "", homeUrl = homeUrl.trim(), fileRoots = roots.trim()) }

    suspend fun save(p: ServerProfile) {
        if (pw.isNotEmpty() && !useKey) hub.secrets.put(SecretStore.sshPassword(p.id), pw); if (token.isNotBlank()) hub.secrets.put(SecretStore.hubToken(p.id), token.trim())
        hub.store.profiles.update { l -> if (l.any { it.id == p.id }) l.map { if (it.id == p.id) p else it } else l + p }
        hub.store.settings.update { it.copy(activeProfileId = if (old == null || it.activeProfileId.isBlank()) p.id else it.activeProfileId, onboardingDone = true) }
        hub.clients.invalidate(); hub.appScope.launch { hub.monitor.refreshNow(); if (old == null || old.sshHost != p.sshHost) hub.scan.start(p) }
        if (wizard) nav.navigate(Routes.HOME) { popUpTo(Routes.WIZARD) { inclusive = true } } else nav.popBackStack()
    }

    /** Eerst echt inloggen, dan pas bewaren: een tikfout merk je zo meteen en niet later. */
    fun connect(accept: String? = null) {
        focus.clearFocus(); if (accept != null) accepted = accept   // na een tikfout in het wachtwoord niet nog eens naar dezelfde sleutel vragen
        tried = true; error = null; tls = false; skipTest = false; if (busy) return
        if (api) { if (apiUrl == null || (token.isBlank() && old == null)) return } else if (address.isBlank() || user.isBlank() || !portOk || !haveLogin) return
        busy = true
        scope.launch {
            val p = built()
            try {
                if (api) { HubApi(p.apiUrl, token.ifBlank { hub.secrets.get(SecretStore.hubToken(p.id)).orEmpty() }, Tls.client(pin, 10)).let { it.health(); it.system() }; save(p); return@launch }
                val secret = if (useKey) null else pw.ifEmpty { hub.secrets.get(SecretStore.sshPassword(p.id)) }; val hp = "${p.sshHost}:${p.sshPort}"
                if (trusted.isNotEmpty()) { val l = trusted.mapNotNull { k -> k.split(' ').takeIf { it.size == 2 }?.let { KnownHost(hp, it[0], it[1]) } }; hub.store.knownHosts.update { o -> if (o.any { it.hostPort == hp }) o else o + l } }   // uit de QR-code
                val target = SshTarget(p.sshHost, p.sshPort, p.sshUser, secret, if (useKey) hub.secrets.get(SecretStore.sshPrivateKey(keyId)) else null, if (useKey) hub.secrets.get(SecretStore.sshPassphrase(keyId)) else null, "test")
                val exec = SshExec({ target }, { hub.store.knownHosts.get() }, { kh -> hub.store.knownHosts.update { l -> l.filterNot { it.hostPort == kh.hostPort && it.type == kh.type } + kh } })
                try { when (val st = exec.connect(accepted)) { is SshState.Connected -> save(p); is SshState.UnknownHost -> trust = st; is SshState.HostKeyChanged -> changed = st; is SshState.Failed -> { error = st.message; skipTest = true }; else -> error = "The connection could not be made." } } finally { withContext(Dispatchers.IO) { exec.close() } }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = friendly(e); tls = e is ApiException && e.message?.startsWith("TLS error") == true; skipTest = true } finally { busy = false }
        }
    }

    BackHandler(busy) {}
    Page(if (old == null) (if (wizard) "Connect your server" else "Add a server") else "Edit ${old.name}", if (old == null) "Nothing is installed on it" else null, { if (wizard) GhostButton("Later") { scope.launch { hub.store.settings.update { it.copy(onboardingDone = true) }; nav.navigate(Routes.HOME) { popUpTo(Routes.WIZARD) { inclusive = true } } } } else if (old == null) IconBtn(Icons.Rounded.QrCodeScanner, "Scan QR code", tint = deck.accent) { scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Point at the code on your computer").setBeepEnabled(false).setOrientationLocked(false)) } }) {
        if (wizard) item("scan") { Panel(Modifier.fillMaxWidth(), onClick = { scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Point at the code on your computer").setBeepEnabled(false).setOrientationLocked(false)) }) { Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.QrCodeScanner, null, Modifier.size(26.dp), tint = deck.accent); Spacer(Modifier.width(14.dp)); Column(Modifier.weight(1f)) { Title("Already on your computer?"); Small("Open ServerDeck there and scan the QR code from the menu of your server.") } } } }
        item("form") { Panel(Modifier.fillMaxWidth()) { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (api) ApiFields(apiHost, { apiHost = it }, apiPort, { apiPort = it }, https, { https = it }, token, { token = it }, apiUrl, tried, old != null, pin) { pin = null }
            else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Field("Address", address, { address = it }, Modifier.weight(1f), "100.x.y.z or 192.168.x.y", error = if (tried && address.isBlank()) "Enter the address" else null, keyboard = KeyboardType.Uri); Field("SSH port", port, { port = it.filter(Char::isDigit).take(5) }, Modifier.width(92.dp), error = if (!portOk) "1–65535" else null, keyboard = KeyboardType.Number) }
                Small("The Tailscale address (100.x.y.z or name.ts.net) works everywhere, as long as Tailscale is on. A home address (192.168.x.y) only works on your own Wi-Fi.")
                GhostButton(if (finding) "Searching your network…" else "Find servers on my Wi-Fi", Icons.Rounded.Radar, busy = finding) { finding = true; found = null; scope.launch { found = runCatching { LanSearch.findSsh(withContext(Dispatchers.IO) { LanSearch.localCandidates() }) }.getOrDefault(emptyList()); finding = false } }
                found?.let { l -> if (l.isEmpty()) Small("No server found. A Tailscale server is not on your Wi-Fi: enter its address yourself.") else Column { l.forEach { f -> RowItem(onClick = { address = f.address; port = "22"; found = null }) { Icon(Icons.Rounded.Dns, null, Modifier.size(18.dp), tint = deck.accent); Spacer(Modifier.width(11.dp)); Text(f.address, Modifier.weight(1f)); Small(f.banner, maxLines = 1) } } } }
                Field("User name", user, { user = it }, placeholder = "The name you log in with on the server", error = if (tried && user.isBlank()) "Enter your user name" else null, keyboard = KeyboardType.Ascii)
                Segments(listOf("Password", "SSH key"), if (useKey) 1 else 0) { useKey = it == 1; if (useKey && keys.none { k -> k.id == keyId }) keyId = keys.firstOrNull()?.id.orEmpty() }
                if (useKey) Column { keys.forEach { k -> CheckRow(k.name, keyId == k.id) { keyId = k.id } }; if (tried && !haveLogin) Small("Choose or make a key", color = deck.bad); GhostButton(if (keys.isEmpty()) "Make or add a key" else "Manage keys", Icons.Rounded.Key) { keysOpen = true } }
                else Field("Password", pw, { pw = it }, secret = true, error = if (tried && !haveLogin) "Enter your password" else null, hint = if (savedPw) "Leave empty to keep the saved password." else "Stored encrypted on this phone. Also used for actions that need administrator rights.", onEnter = { connect() })
            }
            Field("Name (optional)", name, { name = it }, placeholder = "For example Home server")
        } } }
        // bij de knop: bovenaan zou de uitleg buiten beeld staan
        error?.let { item("error") { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { ErrorBox(it); if (tls && apiUrl != null) GhostButton("Look at the certificate of this server") { scope.launch { offer = withContext(Dispatchers.IO) { Tls.fetchLeafFingerprint(apiUrl) }.orEmpty() } }; if (skipTest) GhostButton("Save anyway") { busy = true; scope.launch { save(built()) } } } } }
        item("go") { PrimaryButton(if (busy) "Connecting…" else if (old == null) "Connect" else "Save", Icons.Rounded.Login, busy = busy, modifier = Modifier.fillMaxWidth()) { connect() } }
        item("more") { GhostButton(if (more) "Fewer options" else "More options", if (more) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore) { more = !more } }
        if (more) item("extra") { Panel(Modifier.fillMaxWidth()) { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Field("Start page of your server", homeUrl, { homeUrl = it }, placeholder = "https://", hint = "Filled in for you when you open a new tab.", keyboard = KeyboardType.Uri)
            if (!api) Field("Extra folders in Files", roots, { roots = it }, placeholder = "/srv/data, /mnt/media", hint = "Separate them with a comma. Your home folder and disks are always there.", mono = true)
            else { Text("Terminal", style = MaterialTheme.typography.titleSmall); Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Field("SSH address", address, { address = it }, Modifier.weight(1f), keyboard = KeyboardType.Uri); Field("Port", port, { port = it.filter(Char::isDigit).take(5) }, Modifier.width(92.dp), keyboard = KeyboardType.Number) }; Field("User name", user, { user = it }); Field("Password", pw, { pw = it }, secret = true, hint = if (savedPw) "Leave empty to keep the saved password." else null) }
        } } }
    }

    if (keysOpen) KeysDialog { keysOpen = false; if (keys.none { it.id == keyId }) keyId = keys.lastOrNull()?.id.orEmpty() }
    trust?.let { t -> DeckDialog("Is this your server?", { trust = null }, buttons = { OutlineButton("Cancel") { trust = null }; PrimaryButton("Yes, connect") { trust = null; connect(t.fingerprint) } }) {
        Muted("You connect to ${t.hostPort} for the first time. ServerDeck remembers this key and warns you if the server ever shows another one."); Code("${SshAlgorithms.keyName(t.type)}  ${t.fingerprint}", maxLines = 3); Small("To be completely sure, run this on the server and compare:"); Code(SshAlgorithms.checkCommand(t.type), maxLines = 3) } }
    changed?.let { c -> DeckDialog("Stop: this server looks different", { changed = null }, buttons = { OutlineButton("I reinstalled the server") { changed = null; scope.launch { hub.ssh.forgetHost("${address.trim()}:$port"); connect() } }; PrimaryButton("Do not connect") { changed = null } }) {
        ErrorBox("The key of this server is not the one ServerDeck remembers."); Muted("That happens after reinstalling the server, but also when somebody pretends to be your server. If you did not reinstall it, do not continue."); Small("Remembered: ${c.expected}"); Small("Now: ${c.actual}") } }
    offer?.let { fp -> DeckDialog("Trust this certificate?", { offer = null }, buttons = { OutlineButton("Cancel") { offer = null }; if (fp.isNotEmpty()) PrimaryButton("It is the same: trust it") { pin = fp; offer = null; connect() } }) { if (fp.isEmpty()) ErrorBox("The certificate cannot be read.") else { Muted("This server signed its own certificate. Compare this fingerprint with the one shown on your server. Only trust it if they are exactly the same."); Code(fp, maxLines = 4) } } }
}

@Composable
private fun ApiFields(host: String, onHost: (String) -> Unit, port: String, onPort: (String) -> Unit, https: Boolean, onHttps: (Boolean) -> Unit, token: String, onToken: (String) -> Unit, url: String?, tried: Boolean, edit: Boolean, pin: String?, onUnpin: () -> Unit) {
    InfoBox("This server uses the ServerDeck API service.")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Field("Address", host, onHost, Modifier.weight(1f), error = if (tried && url == null) "Enter a valid address" else null, keyboard = KeyboardType.Uri); Field("Port", port, { onPort(it.filter(Char::isDigit).take(5)) }, Modifier.width(92.dp), "8443", keyboard = KeyboardType.Number) }
    SwitchRow("Encrypted (https)", https, onChange = onHttps)
    if (url != null && ProfileUtil.isCleartext(url)) WarnBox("Without encryption anybody on the same network can read along. Only use this at home or through Tailscale.")
    Field("API token", token, onToken, secret = true, error = if (tried && !edit && token.isBlank()) "Enter the token" else null, hint = if (edit) "Leave empty to keep the saved token." else null)
    if (pin != null) Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.VerifiedUser, null, Modifier.size(18.dp), tint = deck.ok); Spacer(Modifier.width(10.dp)); Small("Trusted certificate ${pin.take(17)}…", Modifier.weight(1f)); GhostButton("Forget", danger = true, onClick = onUnpin) }
}
