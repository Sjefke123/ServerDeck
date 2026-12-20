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
    var ampUrl by remember { mutableStateOf(existing?.ampUrl ?: "") }
    var ampUser by remember { mutableStateOf(existing?.ampUser ?: "") }
    var ampPw by remember { mutableStateOf("") }
    var immichUrl by remember { mutableStateOf(existing?.immichUrl ?: "") }
    var immichKey by remember { mutableStateOf("") }
    var n8nUrl by remember { mutableStateOf(existing?.n8nUrl ?: "") }
    var n8nKey by remember { mutableStateOf("") }
    var test by remember { mutableStateOf<TestState>(TestState.Idle) }
    var fingerprintOffer by remember { mutableStateOf<String?>(null) }
    var sshFingerprint by remember { mutableStateOf<nl.serverhub.app.ssh.SshState.UnknownHost?>(null) }
    var advanced by remember { mutableStateOf(!wizard) }
    var error by remember { mutableStateOf<String?>(null) }

    val apiUrl = ProfileUtil.buildApiUrl(host, port, https)
    val scan = rememberLauncherForActivityResult(ScanContract()) { r ->
        val txt = r.contents ?: return@rememberLauncherForActivityResult
        val p = ProfileUtil.parsePairing(txt)
        if (p == null) { error = "Deze QR-code is geen SERVER HUB-koppelcode."; return@rememberLauncherForActivityResult }
        name = name.ifBlank { p.name }; ProfileUtil.splitApiUrl(p.url).let { host = it.first; port = it.second; https = it.third }; token = p.token; pin = p.pin ?: pin; error = null; test = TestState.Idle
    }

    fun runSshTest(trust: String? = null) {
        val pw = sshPw.ifBlank { existing?.let { hub.secrets.get(SecretStore.sshPassword(it.id)) } }
        if (sshHost.isBlank() || sshUser.isBlank()) { test = TestState.Fail("Vul IP/host en gebruikersnaam in."); return }
        if (sshKeyId.isBlank() && pw.isNullOrEmpty()) { test = TestState.Fail("Vul het wachtwoord in (of kies een SSH-sleutel)."); return }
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
                        TestState.Ok("Ingelogd! ${sys.hostname} · ${sys.os} · ${sys.cpuCount} cores · RAM ${Fmt.bytes(sys.mem.total)} · " + (if (d?.available == true) "Docker: ${d.containers.size} containers (${d.containers.count { it.state == "running" }} actief)" else "Docker: ${d?.error ?: "niet beschikbaar"}"))
                    }
                    is nl.serverhub.app.ssh.SshState.UnknownHost -> { sshFingerprint = st; TestState.Idle }
                    is nl.serverhub.app.ssh.SshState.HostKeyChanged -> TestState.Fail("WAARSCHUWING: de hostkey van deze server is gewijzigd (verwacht ${st.expected}, ontvangen ${st.actual}). Verbinding geblokkeerd.")
                    is nl.serverhub.app.ssh.SshState.Failed -> TestState.Fail(st.message)
                    else -> TestState.Fail("Onbekende status")
                }
            } catch (e: Exception) { TestState.Fail(e.message ?: "Scan mislukt") }
            exec.close()
        }
    }

    fun runTest() {
        if (backend == Backend.SSH) { runSshTest(); return }
        val url = apiUrl; val tk = token.ifBlank { existing?.let { hub.secrets.get(SecretStore.hubToken(it.id)) } ?: "" }
        if (url == null) { test = TestState.Fail("Vul een geldig serveradres in."); return }
        if (tk.isBlank()) { test = TestState.Fail("Vul het API-token in (zie de installatie-uitvoer op de server)."); return }
        test = TestState.Running
        scope.launch {
            val api = HubApi(url, tk, Tls.client(pin, 10))
            test = try {
                val h = api.health()
                val s = api.system()
                TestState.Ok("Verbonden met ${s.hostname.ifBlank { "server" }} (SERVER HUB API ${h.version}). ${s.os}")
            } catch (e: ApiException) {
                val tls = e.message?.startsWith("TLS-fout") == true
                TestState.Fail(e.message ?: "Onbekende fout", tls)
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        if (wizard) Column(Modifier.padding(16.dp, 24.dp, 16.dp, 0.dp)) {
            Text("Welkom bij SERVER HUB", style = MaterialTheme.typography.headlineLarge)
            Text("Koppel je Debian-server. Je hebt het adres en het API-token nodig dat het installatiescript op de server toont (of scan de QR-code).", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else TopAppBar(title = { Text(if (existing == null) "Server toevoegen" else "Server bewerken") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Terug") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (backend == Backend.SSH) InfoBanner("Vul je Tailscale-adres (100.x.x.x of naam.ts.net) en je SSH-login in. De app scant dan automatisch alles: systeem, containers en websites/apps, en voegt ze toe. Er wordt niets op de server geïnstalleerd. Tailscale moet op deze telefoon aan staan.")
            if (backend == Backend.API) OutlinedButton({ scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Scan de koppel-QR van je server").setBeepEnabled(false).setOrientationLocked(false)) }, Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.QrCodeScanner, null); Spacer(Modifier.width(8.dp)); Text("QR-code scannen")
            }
            HubTextField(name, { name = it }, "Naam van de server", placeholder = "Bijv. Thuisserver")
            Dropdown("Verbindingstype", type.label, ConnectionType.values().map { it.label }) { type = ConnectionType.values()[it] }
            if (backend == Backend.SSH) {
                HubTextField(sshHost, { sshHost = it }, "Tailscale-IP of -naam van de server", placeholder = "100.x.x.x of server.tailnet.ts.net", keyboard = KeyboardType.Uri)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(0.35f)) { HubTextField(sshPort, { sshPort = it.filter(Char::isDigit) }, "SSH-poort", keyboard = KeyboardType.Number) }
                    Box(Modifier.weight(0.65f)) { HubTextField(sshUser, { sshUser = it }, "Gebruikersnaam") }
                }
                if (keys.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) { PillChip("Wachtwoord", sshKeyId.isBlank()) { sshKeyId = "" }; Spacer(Modifier.width(8.dp)); keys.forEach { k -> PillChip("Sleutel: ${k.name}", sshKeyId == k.id) { sshKeyId = k.id }; Spacer(Modifier.width(6.dp)) } }
                if (sshKeyId.isBlank()) HubTextField(sshPw, { sshPw = it }, "Wachtwoord", password = true, supporting = if (existing != null) "Leeg laten = bestaand wachtwoord behouden. Wordt ook voor sudo gebruikt (herstarten, services, Docker)." else "Wordt versleuteld in de Android Keystore bewaard en ook voor sudo gebruikt.")
            }
            if (backend == Backend.API) HubTextField(host, { host = it }, "Serveradres", placeholder = when (type) { ConnectionType.LAN -> "lokaal IP of hostnaam"; ConnectionType.TAILSCALE -> "Tailscale-IP of MagicDNS-naam"; ConnectionType.DOMAIN -> "jouw.domein.nl" }, keyboard = KeyboardType.Uri)
            if (backend == Backend.API) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { HubTextField(port, { port = it.filter(Char::isDigit) }, "API-poort", keyboard = KeyboardType.Number, placeholder = "bijv. 8443") }
                Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("HTTPS", style = MaterialTheme.typography.labelSmall); Switch(https, { https = it }) }
            }
            if (backend == Backend.API && apiUrl != null) Text("API-adres: $apiUrl", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (backend == Backend.API && apiUrl != null && ProfileUtil.isCleartext(apiUrl) && type == ConnectionType.DOMAIN) ErrorBanner("Een publiek domein zonder HTTPS stuurt je token onversleuteld over internet. Gebruik HTTPS.")
            else if (backend == Backend.API && apiUrl != null && ProfileUtil.isCleartext(apiUrl)) InfoBanner("Onversleuteld (http): alleen veilig op je eigen LAN of via Tailscale (die versleutelt zelf).")
            if (backend == Backend.API) HubTextField(token, { token = it }, "API-token", password = true, supporting = if (existing != null) "Leeg laten = bestaand token behouden" else "Staat in de uitvoer van install.sh / `serverhub-pair`")
            if (backend == Backend.API) pin?.let { InfoBanner("Vertrouwd certificaat (SHA-256): ${it.take(23)}…"); TextButton({ pin = null }) { Text("Vingerafdruk-vertrouwen intrekken") } }

            Button(::runTest, Modifier.fillMaxWidth(), enabled = test !is TestState.Running) {
                if (test is TestState.Running) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.NetworkCheck, null)
                Spacer(Modifier.width(8.dp)); Text(if (backend == Backend.SSH) "Inloggen en server scannen" else "Verbinding testen")
            }
            when (val t = test) {
                is TestState.Ok -> InfoBanner(t.text)
                is TestState.Fail -> {
                    ErrorBanner(t.text)
                    if (t.tls && apiUrl != null) OutlinedButton({
                        scope.launch { fingerprintOffer = withContext(Dispatchers.IO) { Tls.fetchLeafFingerprint(apiUrl) } ?: "" }
                    }, Modifier.fillMaxWidth()) { Text("Zelfondertekend certificaat? Vingerafdruk bekijken") }
                }
                else -> {}
            }

            TextButton({ advanced = !advanced }) { Text(if (advanced) "Minder opties" else "Meer opties: homepage, SSH, AMP, Immich, n8n") }
            if (advanced) {
                SectionHeader("Serverhomepage")
                HubTextField(homeUrl, { homeUrl = it }, "Startpagina-URL (optioneel)", keyboard = KeyboardType.Uri)
                if (backend == Backend.API) { SectionHeader("SSH (voor de terminal)")
                HubTextField(sshHost, { sshHost = it }, "SSH-host (leeg = zelfde als serveradres)")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(0.4f)) { HubTextField(sshPort, { sshPort = it.filter(Char::isDigit) }, "Poort", keyboard = KeyboardType.Number) }
                    Box(Modifier.weight(0.6f)) { HubTextField(sshUser, { sshUser = it }, "Gebruiker") }
                } }
                SectionHeader("Bestanden & back-ups (SSH-modus)")
                HubTextField(fileRoots, { fileRoots = it }, "Extra mappen voor bestandsbeheer", placeholder = "/srv/data, /mnt/media", supporting = "Standaard alleen je thuismap. Komma-gescheiden absolute paden.")
                HubTextField(backupDir, { backupDir = it }, "Back-upmap (om te bekijken)", placeholder = "/mnt/backups")
                HubTextField(backupCmd, { backupCmd = it }, "Back-upopdracht (optioneel)", placeholder = "pad naar je eigen back-upscript", supporting = "Wordt alleen uitgevoerd als jij op 'Back-up starten' drukt.")
                SectionHeader("AMP")
                HubTextField(ampUrl, { ampUrl = it }, "AMP-URL", placeholder = "http://host:poort (zoals je AMP al gebruikt)", keyboard = KeyboardType.Uri)
                HubTextField(ampUser, { ampUser = it }, "AMP-gebruiker (aanbevolen: aparte gebruiker met beperkte rechten)")
                HubTextField(ampPw, { ampPw = it }, "AMP-wachtwoord", password = true, supporting = if (existing != null) "Leeg = behouden" else null)
                SectionHeader("Immich")
                HubTextField(immichUrl, { immichUrl = it }, "Immich-URL", keyboard = KeyboardType.Uri)
                HubTextField(immichKey, { immichKey = it }, "Immich API-sleutel (Account → API-sleutels)", password = true, supporting = if (existing != null) "Leeg = behouden" else null)
                SectionHeader("n8n")
                HubTextField(n8nUrl, { n8nUrl = it }, "n8n-URL", keyboard = KeyboardType.Uri)
                HubTextField(n8nKey, { n8nKey = it }, "n8n API-sleutel (Settings → n8n API)", password = true, supporting = if (existing != null) "Leeg = behouden" else null)
            }
            error?.let { ErrorBanner(it) }
            val ok = test is TestState.Ok
            Button({
                val url = apiUrl
                when {
                    name.isBlank() -> error = "Geef de server een naam."
                    backend == Backend.SSH && (sshHost.isBlank() || sshUser.isBlank()) -> error = "Vul IP/host en gebruikersnaam in."
                    backend == Backend.SSH && existing == null && sshKeyId.isBlank() && sshPw.isBlank() -> error = "Vul het wachtwoord in of kies een SSH-sleutel."
                    backend == Backend.API && url == null -> error = "Ongeldig serveradres of poort."
                    backend == Backend.API && existing == null && token.isBlank() -> error = "Vul het API-token in."
                    else -> scope.launch {
                        val p = (existing ?: ServerProfile(name = name)).copy(
                            name = name.trim(), backend = backend, sshKeyId = sshKeyId, fileRoots = fileRoots.trim(), backupDir = backupDir.trim(), backupCommand = backupCmd.trim(), apiUrl = if (backend == Backend.API) (url ?: "") else "", connectionType = type, homeUrl = homeUrl.trim(), pinnedCertSha256 = pin,
                            sshHost = sshHost.trim(), sshPort = sshPort.toIntOrNull() ?: 22, sshUser = sshUser.trim(),
                            ampUrl = ampUrl.trim(), ampUser = ampUser.trim(), immichUrl = immichUrl.trim(), n8nUrl = n8nUrl.trim())
                        if (sshPw.isNotEmpty()) hub.secrets.put(SecretStore.sshPassword(p.id), sshPw)
                        if (token.isNotBlank()) hub.secrets.put(SecretStore.hubToken(p.id), token.trim())
                        if (ampPw.isNotEmpty()) hub.secrets.put(SecretStore.ampPassword(p.id), ampPw)
                        if (immichKey.isNotEmpty()) hub.secrets.put(SecretStore.immichKey(p.id), immichKey.trim())
                        if (n8nKey.isNotEmpty()) hub.secrets.put(SecretStore.n8nKey(p.id), n8nKey.trim())
                        hub.store.profiles.update { l -> if (l.any { it.id == p.id }) l.map { if (it.id == p.id) p else it } else l + p }
                        hub.store.settings.update { it.copy(activeProfileId = if (it.activeProfileId.isBlank() || existing == null) p.id else it.activeProfileId, onboardingDone = true) }
                        hub.clients.invalidate()
                        hub.monitor.refreshNow()
                        if (p.backend == Backend.SSH) hub.appScope.launch { runCatching { nl.serverhub.app.appmanager.AutoDiscovery.run(hub, p) } }
                        if (wizard) nav.navigate(Routes.HOME) { popUpTo(Routes.WIZARD) { inclusive = true } } else nav.popBackStack()
                    }
                }
            }, Modifier.fillMaxWidth()) { Text(if (ok) "Opslaan en starten" else "Opslaan (zonder succesvolle test)") }
            if (wizard) TextButton({ scope.launch { hub.store.settings.update { it.copy(onboardingDone = true) }; nav.navigate(Routes.HOME) { popUpTo(Routes.WIZARD) { inclusive = true } } } }) { Text("Later instellen") }
            Spacer(Modifier.height(24.dp))
        }
    }

    fingerprintOffer?.let { fp ->
        AlertDialog(onDismissRequest = { fingerprintOffer = null }, title = { Text("Certificaat vertrouwen?") }, text = {
            if (fp.isEmpty()) Text("Kon het certificaat niet ophalen.") else Column {
                Text("De server presenteert een certificaat dat niet door een bekende autoriteit is ondertekend. Vergelijk deze SHA-256-vingerafdruk met de uitvoer van `serverhub-pair` / install.sh op je server. Alleen als ze exact overeenkomen vertrouw je dit specifieke certificaat.")
                Spacer(Modifier.height(8.dp)); Text(fp, style = MonoStyle)
            }
        }, confirmButton = { if (fp.isNotEmpty()) TextButton({ pin = fp; fingerprintOffer = null; runTest() }) { Text("Komt overeen — vertrouwen") } },
            dismissButton = { TextButton({ fingerprintOffer = null }) { Text("Annuleren") } })
    }

    sshFingerprint?.let { u ->
        AlertDialog(onDismissRequest = { sshFingerprint = null }, title = { Text("Eerste verbinding: server vertrouwen?") }, text = {
            Column { Text("Dit is de eerste keer dat je met ${u.hostPort} verbindt. Controleer de vingerafdruk van de server (op de server: `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub`). Alleen bij een exacte match vertrouwen."); Spacer(Modifier.height(8.dp)); Text("${u.type}\n${u.fingerprint}", style = MonoStyle) }
        }, confirmButton = { TextButton({ val fp = u.fingerprint; sshFingerprint = null; runSshTest(fp) }) { Text("Komt overeen — vertrouwen") } },
            dismissButton = { TextButton({ sshFingerprint = null }) { Text("Annuleren") } })
    }
}
