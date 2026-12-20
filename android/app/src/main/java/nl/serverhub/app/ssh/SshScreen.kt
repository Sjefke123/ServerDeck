package nl.serverhub.app.ssh

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.model.SshKey
import nl.serverhub.app.security.SecretStore
import nl.serverhub.app.ui.*

private fun colorOf(i: Int, default: Color): Color = when { i < 0 -> default; i >= 0x1000000 -> Color(0xFF000000.toInt() or (i and 0xFFFFFF)); else -> Color(0xFF000000.toInt() or AnsiTerminal.PALETTE[i.coerceIn(0, 15)]) }

private fun render(cells: List<AnsiTerminal.Cell>, default: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < cells.size) {
        val c = cells[i]; var j = i
        while (j < cells.size && cells[j].fg == c.fg && cells[j].bold == c.bold) j++
        val txt = buildString { for (k in i until j) append(cells[k].ch) }
        pushStyle(SpanStyle(color = colorOf(c.fg, default), fontWeight = if (c.bold) FontWeight.Bold else null)); append(txt); pop()
        i = j
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SshScreen(nav: NavHostController) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val ctx = LocalContext.current; val profile by rememberActiveProfile()
    val sessions by hub.ssh.sessions.collectAsState()
    var activeId by remember { mutableStateOf<String?>(null) }
    var newDialog by remember { mutableStateOf(false) }
    var keysDialog by remember { mutableStateOf(false) }
    val active = sessions.firstOrNull { it.id == activeId } ?: sessions.lastOrNull()

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        TopAppBar(title = { Text("SSH") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Terug") } },
            actions = { IconButton({ keysDialog = true }) { Icon(Icons.Rounded.Key, "SSH-sleutels") }; IconButton({ newDialog = true }) { Icon(Icons.Rounded.Add, "Nieuwe sessie") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        if (sessions.isEmpty()) {
            val t = profile?.let { hub.clients.sshTarget(it) }
            if (t != null) Column(Modifier.padding(16.dp)) { Button({ val s = hub.ssh.open(t); activeId = s.id }, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Terminal, null); Spacer(Modifier.width(8.dp)); Text("Verbinden met ${profile?.name ?: t.label}") } }
            EmptyState(Icons.Rounded.Terminal, "Geen SSH-sessies", "Met één tik verbinden gebruikt de inloggegevens van je serverprofiel. Hostkeys worden gecontroleerd; wachtwoorden en sleutels blijven versleuteld op dit toestel.", "Andere sessie…") { newDialog = true }
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                sessions.forEach { s -> FilterChip(s.id == active?.id, { activeId = s.id }, label = { Text(s.target.label) },
                    trailingIcon = { Icon(Icons.Rounded.Close, "Sluiten", Modifier.size(16.dp).clickableIcon { hub.ssh.close(s.id) }) }) }
            }
            active?.let { Terminal(it, ctx) }
        }
    }
    if (newDialog) NewSessionDialog(profile, { newDialog = false }) { t -> val s = hub.ssh.open(t); activeId = s.id; newDialog = false }
    if (keysDialog) KeysDialog { keysDialog = false }
}

private fun Modifier.clickableIcon(onClick: () -> Unit): Modifier = this.then(Modifier.clickable(onClick = onClick))

@Composable
private fun ColumnScope.Terminal(s: SshSession, ctx: Context) {
    val hub = rememberHub(); val scope = rememberCoroutineScope()
    val state by s.state.collectAsState(); val tick by s.tick.collectAsState()
    var input by remember(s.id) { mutableStateOf("") }
    var histIdx by remember(s.id) { mutableIntStateOf(-1) }
    val listState = rememberLazyListState()
    val fg = Color(0xFFE6EDE9)
    val snap = remember(tick) { s.terminal.snapshot }
    val lineCount = snap.size
    LaunchedEffect(lineCount, tick) { if (lineCount > 0) listState.scrollToItem(lineCount - 1) }

    when (val st = state) {
        is SshState.UnknownHost -> AlertDialog(onDismissRequest = {}, title = { Text("Onbekende server") }, text = {
            Column { Text("Dit is de eerste keer dat je met ${st.hostPort} verbindt. Controleer de vingerafdruk (bv. met `ssh-keygen -lf /etc/ssh/ssh_host_${st.type.removePrefix("ssh-").lowercase()}_key.pub` op de server):"); Spacer(Modifier.height(8.dp)); Text("${st.type}\n${st.fingerprint}", style = MonoStyle) }
        }, confirmButton = { TextButton({ s.connect(trustFingerprint = st.fingerprint) }) { Text("Vertrouwen en verbinden") } }, dismissButton = { TextButton({ s.disconnect() }) { Text("Annuleren") } })
        is SshState.HostKeyChanged -> AlertDialog(onDismissRequest = {}, icon = { Icon(Icons.Rounded.Warning, null, tint = MaterialTheme.colorScheme.error) }, title = { Text("WAARSCHUWING: hostkey gewijzigd") }, text = {
            Column { Text("De sleutel van ${st.hostPort} wijkt af van de eerder vertrouwde sleutel. Dit kan een aanval (man-in-the-middle) zijn, of de server is opnieuw geïnstalleerd. Verbinding is geblokkeerd."); Spacer(Modifier.height(8.dp))
                Text("Verwacht: ${st.expected}\nOntvangen: ${st.actual}", style = MonoStyle) }
        }, confirmButton = { TextButton({ s.disconnect() }) { Text("Verbreken") } }, dismissButton = { TextButton({ scope.launch { hub.ssh.forgetHost(st.hostPort); s.disconnect() } }) { Text("Oude sleutel vergeten", color = MaterialTheme.colorScheme.error) } })
        else -> {}
    }

    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        StatusDot(when (state) { is SshState.Connected -> Status.OK; is SshState.Connecting -> Status.WARN; else -> Status.BAD })
        Spacer(Modifier.width(8.dp))
        Text(when (val x = state) { is SshState.Connected -> "Verbonden met ${s.target.user}@${s.target.host}"; is SshState.Connecting -> "Verbinden…"; is SshState.Failed -> x.message; is SshState.Idle -> "Niet verbonden"; else -> "Wacht op bevestiging…" }, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 2)
        if (state is SshState.Connected) TextButton({ s.disconnect() }) { Text("Verbreken") } else TextButton({ s.connect() }) { Text("Opnieuw verbinden") }
    }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(8.dp).background(Color(0xFF050807), RoundedCornerShape(12.dp)).padding(8.dp)) {
        val cols = (maxWidth.value / 7.3f).toInt().coerceIn(20, 300)
        LaunchedEffect(cols) { s.resize(cols, 40) }
        if (snap.isEmpty()) Text(if (state is SshState.Connected) "Verbonden — wachten op de server…" else "Geen uitvoer", style = MonoStyle, color = Color(0xFF7C8A83))
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            items(snap.size) { i -> Text(render(snap[i], fg), style = MonoStyle.copy(color = fg), softWrap = true) }
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        AssistChip({ s.send(input + "\t"); input = "" }, { Text("Tab") })
        AssistChip({ s.send("\u001B") }, { Text("Esc") })
        AssistChip({ s.send("\u0003") }, { Text("Ctrl+C") })
        AssistChip({ s.send("\u0004") }, { Text("Ctrl+D") })
        AssistChip({ s.send("\u000C") }, { Text("Ctrl+L") })
        AssistChip({ if (s.history.isNotEmpty()) { histIdx = if (histIdx < 0) s.history.size - 1 else (histIdx - 1).coerceAtLeast(0); input = s.history[histIdx] } }, { Text("↑ historie") })
        AssistChip({ if (histIdx >= 0) { histIdx++; input = if (histIdx >= s.history.size) { histIdx = -1; "" } else s.history[histIdx] } }, { Text("↓") })
        AssistChip({ val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager; cm.primaryClip?.getItemAt(0)?.text?.let { input += it } }, { Text("Plakken") })
        AssistChip({ val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager; cm.setPrimaryClip(ClipData.newPlainText("terminal", s.terminal.plainText().lines().takeLast(200).joinToString("\n"))); android.widget.Toast.makeText(ctx, "Laatste 200 regels gekopieerd", android.widget.Toast.LENGTH_SHORT).show() }, { Text("Kopiëren") })
    }
    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(input, { input = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Opdracht…") }, textStyle = MonoStyle.copy(color = MaterialTheme.colorScheme.onSurface),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, autoCorrectEnabled = false, capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None),
            keyboardActions = KeyboardActions(onSend = { s.sendLine(input); input = ""; histIdx = -1 }), enabled = state is SshState.Connected)
        Spacer(Modifier.width(6.dp))
        FilledIconButton({ s.sendLine(input); input = ""; histIdx = -1 }, enabled = state is SshState.Connected) { Icon(Icons.Rounded.Send, "Verstuur") }
    }
}

@Composable
private fun NewSessionDialog(profile: nl.serverhub.app.model.ServerProfile?, onDismiss: () -> Unit, onConnect: (SshTarget) -> Unit) {
    val hub = rememberHub(); val scope = rememberCoroutineScope()
    val keys by hub.store.sshKeys.flow.collectAsState(initial = emptyList())
    val defaultHost = profile?.sshHost?.ifBlank { null } ?: profile?.apiUrl?.substringAfter("://")?.substringBefore(':')?.substringBefore('/') ?: ""
    var host by remember { mutableStateOf(defaultHost) }; var port by remember { mutableStateOf((profile?.sshPort ?: 22).toString()) }; var user by remember { mutableStateOf(profile?.sshUser ?: "") }
    var useKey by remember { mutableStateOf(keys.isNotEmpty()) }; var keyId by remember { mutableStateOf(keys.firstOrNull()?.id) }
    var pw by remember { mutableStateOf(profile?.let { hub.secrets.get(SecretStore.sshPassword(it.id)) } ?: "") }
    var save by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Nieuwe SSH-sessie") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HubTextField(host, { host = it }, "Host"); HubTextField(port, { port = it.filter(Char::isDigit) }, "Poort", keyboard = androidx.compose.ui.text.input.KeyboardType.Number); HubTextField(user, { user = it }, "Gebruiker")
            Row(verticalAlignment = Alignment.CenterVertically) { PillChip("Wachtwoord", !useKey) { useKey = false }; Spacer(Modifier.width(8.dp)); PillChip("SSH-sleutel", useKey) { useKey = true } }
            if (useKey) { if (keys.isEmpty()) Text("Nog geen sleutels: genereer of importeer er een via het sleutel-icoon.", style = MaterialTheme.typography.bodyMedium) else keys.forEach { k -> Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(keyId == k.id, { keyId = k.id }); Text(k.name) } } }
            else { HubTextField(pw, { pw = it }, "Wachtwoord", password = true); Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(save, { save = it }); Text("Wachtwoord veilig opslaan (Keystore)", style = MaterialTheme.typography.bodyMedium) } }
        }
    }, confirmButton = { TextButton({
        val p = port.toIntOrNull() ?: 22
        val t = if (useKey) { val k = keys.firstOrNull { it.id == keyId }; SshTarget(host.trim(), p, user.trim(), null, k?.let { hub.secrets.get(SecretStore.sshPrivateKey(it.id)) }, k?.let { hub.secrets.get(SecretStore.sshPassphrase(it.id)) }, "${user.trim()}@${host.trim()}") }
        else SshTarget(host.trim(), p, user.trim(), pw, null, null, "${user.trim()}@${host.trim()}")
        if (!useKey && save && profile != null) hub.secrets.put(SecretStore.sshPassword(profile.id), pw)
        onConnect(t)
    }, enabled = host.isNotBlank() && user.isNotBlank() && (!useKey || keyId != null) && (useKey || pw.isNotEmpty())) { Text("Verbinden") } }, dismissButton = { TextButton(onDismiss) { Text("Annuleren") } })
}

@Composable
private fun KeysDialog(onDismiss: () -> Unit) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val ctx = LocalContext.current
    val keys by hub.store.sshKeys.flow.collectAsState(initial = emptyList())
    var name by remember { mutableStateOf("") }; var pem by remember { mutableStateOf("") }; var pass by remember { mutableStateOf("") }; var err by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("SSH-sleutels") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            keys.forEach { k -> Column { Text(k.name, style = MaterialTheme.typography.titleMedium); Text(k.publicKey, style = MonoStyle, maxLines = 3)
                Row { TextButton({ (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("pubkey", k.publicKey)) }) { Text("Publieke sleutel kopiëren") }; TextButton({ scope.launch { hub.ssh.deleteKey(k.id) } }) { Text("Verwijderen") } } } }
            if (keys.isEmpty()) Text("Geen sleutels. Zet de publieke sleutel in ~/.ssh/authorized_keys op je server.", style = MaterialTheme.typography.bodyMedium)
            HubTextField(name, { name = it }, "Naam voor nieuwe sleutel")
            Button({ scope.launch { try { hub.ssh.generateKey(name.trim()); name = ""; err = null } catch (e: Exception) { err = e.message } } }, enabled = name.isNotBlank() && !importing) { Text("Ed25519-sleutel genereren") }
            TextButton({ importing = !importing }) { Text(if (importing) "Import annuleren" else "Bestaande privésleutel plakken…") }
            if (importing) { HubTextField(pem, { pem = it }, "Privésleutel (PEM/OpenSSH)", singleLine = false); HubTextField(pass, { pass = it }, "Passphrase (indien versleuteld)", password = true)
                Button({ scope.launch { try { hub.ssh.importKey(name.trim(), pem, pass.ifEmpty { null }); name = ""; pem = ""; pass = ""; importing = false; err = null } catch (e: Exception) { err = e.message ?: "Ongeldige sleutel" } } }, enabled = name.isNotBlank() && pem.isNotBlank()) { Text("Importeren") } }
            err?.let { ErrorBanner(it) }
        }
    }, confirmButton = { TextButton(onDismiss) { Text("Sluiten") } })
}
