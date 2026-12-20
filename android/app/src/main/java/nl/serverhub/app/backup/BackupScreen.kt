package nl.serverhub.app.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.ui.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(nav: NavHostController) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val ctx = LocalContext.current; val profile by rememberActiveProfile()
    val loader = rememberLoader(profile?.id) { hub.clients.hub(profile ?: error("Geen serverprofiel"))?.backups() ?: error("Geen API-token") }
    var msg by remember { mutableStateOf<String?>(null) }
    var confirmRun by remember { mutableStateOf(false) }
    var exportAsk by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    var importText by remember { mutableStateOf<String?>(null) }
    var importPass by remember { mutableStateOf("") }
    var importConfirm by remember { mutableStateOf<ConfigSnapshot?>(null) }

    val createDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val data = pendingExport; pendingExport = null
        if (uri == null || data == null) return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(data.toByteArray()) } }
            .onSuccess { msg = "Configuratie geëxporteerd." }.onFailure { msg = "Export mislukt: ${it.message}" }
    }
    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) } }.onSuccess { importText = it; importPass = "" }.onFailure { msg = "Lezen mislukt: ${it.message}" }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text("Back-ups") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Terug") } },
            actions = { IconButton({ loader.reload() }) { Icon(Icons.Rounded.Refresh, "Vernieuwen") } }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            msg?.let { InfoBanner(it) }
            SectionHeader("Server-back-ups")
            when (val s = loader.state) {
                is Load.Loading -> LoadingBox()
                is Load.Err -> ErrorBanner(s.message, onRetry = { loader.reload() })
                is Load.Ok -> {
                    val o = s.value
                    HubCard {
                        val st = when (o.status.state) { "ok" -> Status.OK; "failed" -> Status.BAD; "running" -> Status.WARN; else -> Status.UNKNOWN }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(st, size = 14); Spacer(Modifier.width(10.dp))
                            Text(when (o.status.state) { "ok" -> "Laatste back-up geslaagd"; "failed" -> "Laatste back-up MISLUKT"; "running" -> "Back-up bezig"; "never" -> "Nog nooit uitgevoerd"; else -> "Status onbekend" }, style = MaterialTheme.typography.titleMedium)
                        }
                        if (o.status.message.isNotBlank()) Text(o.status.message, style = MaterialTheme.typography.bodyMedium)
                        if (o.status.lastRun > 0) KeyValueRow("Laatste poging", Fmt.time((o.status.lastRun * 1000).toLong()))
                        if (o.status.lastOk > 0) KeyValueRow("Laatste succes", Fmt.time((o.status.lastOk * 1000).toLong()))
                        KeyValueRow("Map", o.dir.ifBlank { "niet geconfigureerd" })
                        Spacer(Modifier.height(8.dp))
                        if (o.canRun) Button({ confirmRun = true }, enabled = o.status.state != "running") { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Back-up nu starten") }
                        else Text("Starten is niet geconfigureerd: stel `backup.command` in /etc/serverhub/config.toml in om je bestaande back-upscript te koppelen. ServerDeck verwijdert nooit back-ups.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    SectionHeader("Back-upgeschiedenis (${o.items.size})")
                    if (o.items.isEmpty()) Text(if (o.dir.isBlank()) "Geen back-upmap ingesteld (`backup.dir`)." else "Geen bestanden in ${o.dir}.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    o.items.forEach { b ->
                        HubCard(contentPadding = PaddingValues(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Archive, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) { Text(b.name, style = MaterialTheme.typography.bodyLarge); Text("${Fmt.bytes(b.size)} · ${Fmt.time((b.mtime * 1000).toLong())}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                    Text("Herstel: server-back-ups worden niet vanuit de app teruggezet (te riskant zonder jouw restore-procedure). Gebruik het herstelscript dat bij je back-uptool hoort; download een back-up via Bestanden als je die lokaal wilt bewaren.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            SectionHeader("ServerDeck-configuratie")
            HubCard {
                Text("Exporteer profielen, apps, widgets en instellingen. Kies een wachtwoord om ook tokens/wachtwoorden/SSH-sleutels versleuteld mee te nemen.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ exportAsk = true }) { Icon(Icons.Rounded.Upload, null); Spacer(Modifier.width(6.dp)); Text("Exporteren") }
                    OutlinedButton({ openDoc.launch(arrayOf("*/*")) }) { Icon(Icons.Rounded.Download, null); Spacer(Modifier.width(6.dp)); Text("Importeren") }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmRun) ConfirmDialog("Back-up starten?", "Het geconfigureerde back-upcommando wordt op de server uitgevoerd. Er worden geen bestaande back-ups verwijderd door SERVER HUB.", "Starten", false, {
        scope.launch { msg = try { hub.clients.hub(profile!!)!!.runBackup().message.ifBlank { "Back-up gestart." } } catch (e: Exception) { "Starten mislukt: ${e.message}" }; loader.reload(true) }
    }, { confirmRun = false })

    if (exportAsk) {
        var pass by remember { mutableStateOf("") }; var pass2 by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { exportAsk = false }, title = { Text("Configuratie exporteren") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Leeg wachtwoord = export ZONDER geheimen (leesbare JSON). Met wachtwoord = inclusief geheimen, AES-256-GCM.")
                HubTextField(pass, { pass = it }, "Wachtwoord (optioneel)", password = true)
                if (pass.isNotEmpty()) HubTextField(pass2, { pass2 = it }, "Herhaal wachtwoord", password = true, isError = pass != pass2)
            }
        }, confirmButton = { Row { 
            TextButton({
                if (pass.isNotEmpty() && pass != pass2) return@TextButton
                scope.launch {
                    val txt = HubConfigBackup.encode(HubConfigBackup.collect(hub.store, hub.secrets, includeSecrets = pass.isNotEmpty()), pass.takeIf { it.isNotEmpty() }?.toCharArray())
                    exportAsk = false
                    ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_SUBJECT, "ServerDeck-configuratie").putExtra(android.content.Intent.EXTRA_TEXT, txt), "Mailen of delen"))
                }
            }) { Text("Mailen") }
            TextButton({
            if (pass.isNotEmpty() && pass != pass2) return@TextButton
            scope.launch {
                val snap = HubConfigBackup.collect(hub.store, hub.secrets, includeSecrets = pass.isNotEmpty())
                pendingExport = HubConfigBackup.encode(snap, pass.takeIf { it.isNotEmpty() }?.toCharArray())
                exportAsk = false
                createDoc.launch("haven-config-${java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())}${if (pass.isNotEmpty()) ".shub" else ".json"}")
            }
        }) { Text("Bestand") } } }, dismissButton = { TextButton({ exportAsk = false }) { Text("Annuleren") } })
    }

    importText?.let { txt ->
        val enc = HubConfigBackup.isEncrypted(txt)
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest = { importText = null }, title = { Text("Configuratie importeren") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (enc) "Versleutelde back-up. Voer het wachtwoord in." else "Leesbare back-up (zonder geheimen).")
                if (enc) HubTextField(importPass, { importPass = it }, "Wachtwoord", password = true)
                err?.let { ErrorBanner(it) }
            }
        }, confirmButton = { TextButton({
            try { importConfirm = HubConfigBackup.decode(txt, importPass.toCharArray()); importText = null } catch (e: Exception) { err = e.message }
        }) { Text("Controleren") } }, dismissButton = { TextButton({ importText = null }) { Text("Annuleren") } })
    }
    importConfirm?.let { snap ->
        ConfirmDialog("Importeren en huidige configuratie vervangen?", "${snap.profiles.size} server(s), ${snap.apps.size} app(s), ${snap.secrets.size} geheim(en). Dit vervangt de huidige lokale ServerDeck-configuratie.", "Importeren", true, {
            scope.launch { HubConfigBackup.apply(snap, hub.store, hub.secrets); hub.clients.invalidate(); msg = "Configuratie hersteld." }
        }, { importConfirm = null })
    }
}
