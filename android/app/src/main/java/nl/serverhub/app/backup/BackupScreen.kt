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
    val loader = rememberLoader(profile?.id) { hub.clients.hub(profile ?: error("No server profile"))?.backups() ?: error("No API token") }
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
            .onSuccess { msg = "Configuration exported." }.onFailure { msg = "Export failed: ${it.message}" }
    }
    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) } }.onSuccess { importText = it; importPass = "" }.onFailure { msg = "Reading failed: ${it.message}" }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text("Backups") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Back") } },
            actions = { IconButton({ loader.reload() }) { Icon(Icons.Rounded.Refresh, "Refresh") } }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            msg?.let { InfoBanner(it) }
            GoogleSyncCard()
            SectionHeader("Server backups")
            when (val s = loader.state) {
                is Load.Loading -> LoadingBox()
                is Load.Err -> ErrorBanner(s.message, onRetry = { loader.reload() })
                is Load.Ok -> {
                    val o = s.value
                    HubCard {
                        val st = when (o.status.state) { "ok" -> Status.OK; "failed" -> Status.BAD; "running" -> Status.WARN; else -> Status.UNKNOWN }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(st, size = 14); Spacer(Modifier.width(10.dp))
                            Text(when (o.status.state) { "ok" -> "Last backup succeeded"; "failed" -> "Last backup FAILED"; "running" -> "Backup in progress"; "never" -> "Never run"; else -> "Status unknown" }, style = MaterialTheme.typography.titleMedium)
                        }
                        if (o.status.message.isNotBlank()) Text(o.status.message, style = MaterialTheme.typography.bodyMedium)
                        if (o.status.lastRun > 0) KeyValueRow("Last attempt", Fmt.time((o.status.lastRun * 1000).toLong()))
                        if (o.status.lastOk > 0) KeyValueRow("Last success", Fmt.time((o.status.lastOk * 1000).toLong()))
                        KeyValueRow("Folder", o.dir.ifBlank { "not configured" })
                        Spacer(Modifier.height(8.dp))
                        if (o.canRun) Button({ confirmRun = true }, enabled = o.status.state != "running") { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Start backup now") }
                        else Text("Starting is not configured: set a backup command in the server profile to link your existing backup script. ServerDeck never deletes backups.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    SectionHeader("Backup history (${o.items.size})")
                    if (o.items.isEmpty()) Text(if (o.dir.isBlank()) "No backup folder set (`backup.dir`)." else "No files in ${o.dir}.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    o.items.forEach { b ->
                        HubCard(contentPadding = PaddingValues(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Archive, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) { Text(b.name, style = MaterialTheme.typography.bodyLarge); Text("${Fmt.bytes(b.size)} · ${Fmt.time((b.mtime * 1000).toLong())}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                    Text("Restore: server backups are not restored from the app (too risky without your restore procedure). Use the restore script that belongs to your backup tool; download a backup via Files if you want to keep it locally.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            SectionHeader("Daily schedule (on the server)")
            BackupScheduleCard()

            SectionHeader("ServerDeck configuration")
            HubCard {
                Text("Export profiles, apps, widgets and settings. Choose a password to also include tokens/passwords/SSH keys, encrypted.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ exportAsk = true }) { Icon(Icons.Rounded.Upload, null); Spacer(Modifier.width(6.dp)); Text("Export") }
                    OutlinedButton({ openDoc.launch(arrayOf("*/*")) }) { Icon(Icons.Rounded.Download, null); Spacer(Modifier.width(6.dp)); Text("Import") }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmRun) ConfirmDialog("Start backup?", "The configured backup command is run on the server. ServerDeck does not delete any existing backups.", "Start", false, {
        scope.launch { msg = try { hub.clients.hub(profile!!)!!.runBackup().message.ifBlank { "Backup started." } } catch (e: Exception) { "Start failed: ${e.message}" }; loader.reload(true) }
    }, { confirmRun = false })

    if (exportAsk) {
        var pass by remember { mutableStateOf("") }; var pass2 by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { exportAsk = false }, title = { Text("Export configuration") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Empty password = export WITHOUT secrets (readable JSON). With password = including secrets, AES-256-GCM.")
                HubTextField(pass, { pass = it }, "Password (optional)", password = true)
                if (pass.isNotEmpty()) HubTextField(pass2, { pass2 = it }, "Repeat password", password = true, isError = pass != pass2)
            }
        }, confirmButton = { Row { 
            TextButton({
                if (pass.isNotEmpty() && pass != pass2) return@TextButton
                scope.launch {
                    val txt = HubConfigBackup.encode(HubConfigBackup.collect(hub.store, hub.secrets, includeSecrets = pass.isNotEmpty()), pass.takeIf { it.isNotEmpty() }?.toCharArray())
                    exportAsk = false
                    ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_SUBJECT, "ServerDeck configuration").putExtra(android.content.Intent.EXTRA_TEXT, txt), "Email or share"))
                }
            }) { Text("Email") }
            TextButton({
            if (pass.isNotEmpty() && pass != pass2) return@TextButton
            scope.launch {
                val snap = HubConfigBackup.collect(hub.store, hub.secrets, includeSecrets = pass.isNotEmpty())
                pendingExport = HubConfigBackup.encode(snap, pass.takeIf { it.isNotEmpty() }?.toCharArray())
                exportAsk = false
                createDoc.launch("haven-config-${java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())}${if (pass.isNotEmpty()) ".shub" else ".json"}")
            }
        }) { Text("File") } } }, dismissButton = { TextButton({ exportAsk = false }) { Text("Cancel") } })
    }

    importText?.let { txt ->
        val enc = HubConfigBackup.isEncrypted(txt)
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest = { importText = null }, title = { Text("Import configuration") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (enc) "Encrypted backup. Enter the password." else "Readable backup (without secrets).")
                if (enc) HubTextField(importPass, { importPass = it }, "Password", password = true)
                err?.let { ErrorBanner(it) }
            }
        }, confirmButton = { TextButton({
            try { importConfirm = HubConfigBackup.decode(txt, importPass.toCharArray()); importText = null } catch (e: Exception) { err = e.message }
        }) { Text("Check") } }, dismissButton = { TextButton({ importText = null }) { Text("Cancel") } })
    }
    importConfirm?.let { snap ->
        ConfirmDialog("Import and replace current configuration?", "${snap.profiles.size} server(s), ${snap.apps.size} app(s), ${snap.secrets.size} secret(s). This replaces the current local ServerDeck configuration.", "Import", true, {
            scope.launch { HubConfigBackup.apply(snap, hub.store, hub.secrets); hub.clients.invalidate(); msg = "Configuration restored." }
        }, { importConfirm = null })
    }
}

@Composable
private fun BackupScheduleCard() {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val profile by rememberActiveProfile()
    val current = rememberLoader(profile?.id) { hub.clients.hub(profile!!)!!.backupSchedule() }
    var hour by remember { mutableStateOf("3") }; var ask by remember { mutableStateOf<Boolean?>(null) }; var msg by remember { mutableStateOf<String?>(null) }
    HubCard {
        when (val s = current.state) {
            is Load.Loading -> LoadingBox()
            is Load.Err -> Text(s.message, style = MaterialTheme.typography.bodyMedium)
            is Load.Ok -> {
                Text(if (s.value == null) "No scheduled backup." else "Runs every day at ${s.value}:00 (server time).")
                HubTextField(hour, { hour = it.filter(Char::isDigit).take(2) }, "Hour (0-23)")
                Row { Button({ ask = true }, enabled = !profile?.backupCommand.isNullOrBlank() && hour.toIntOrNull() in 0..23) { Text("Schedule daily") }
                    if (s.value != null) TextButton({ ask = false }) { Text("Turn off") } }
            }
        }
        msg?.let { Text(it) }
    }
    ask?.let { on -> ConfirmDialog(if (on) "Schedule a daily backup?" else "Turn off the scheduled backup?", "One line is added to or removed from your user's crontab on the server. Other lines are not changed.", if (on) "Schedule" else "Turn off", !on,
        { scope.launch { msg = try { hub.clients.hub(profile!!)!!.setBackupSchedule(if (on) hour.toInt() else null); if (on) "Scheduled" else "Turned off" } catch (e: Exception) { "Failed: ${e.message}" }; current.reload(true) } }, { ask = null }) }
}
