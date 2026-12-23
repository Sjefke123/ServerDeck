package nl.serverhub.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.serverhub.app.serverapi.*

private data class BackupState(val plan: BackupPlan?, val overview: BackupOverview, val hour: Int?, val cronError: String?)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackupsPage(conn: ServerLink) {
    val app = LocalHost.current; val phone = isPhone; val scope = rememberCoroutineScope(); val b = conn.backend; val saver = rememberFileSaver(app)
    val l = rememberLoader(conn, conn.backend) { var err: String? = null; val h = try { b.backupSchedule() } catch (e: ApiException) { err = e.message; null }; BackupState(b.backupPlan(), b.backups(), h, err) }
    var edit by remember { mutableStateOf(false) }; var own by remember { mutableStateOf(false) }; var restore by remember { mutableStateOf<BackupItem?>(null) }; var off by remember { mutableStateOf(false) }; val busy = remember { mutableStateMapOf<String, String>() }
    val st = l.state.orNull; val running = st?.overview?.status?.state == "running"
    LaunchedEffect(running) { while (running) { delay(4000); l.reload(true) } }
    fun work(key: String, what: String, done: String? = null, block: suspend () -> String?) { busy[key] = what; scope.act(app.toasts, done, { busy.remove(key); l.reload(true); conn.refresh(true) }, block) }
    Page("Backups", "Copies of your server, so nothing is lost when something breaks", { IconBtn(Icons.Rounded.Refresh, "Refresh") { l.reload() } }) { show(l) { s ->
        val p = s.plan; val custom = conn.profile.backupCommand.isNotBlank() || conn.profile.backupDir.isNotBlank()
        if (p == null && !custom) item { Panel(Modifier.fillMaxWidth()) { Empty(Icons.Rounded.Backup, "No backup yet", "Choose which folders to keep safe and where. ServerDeck then makes a checked copy every day and removes its own oldest ones.") { FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) { PrimaryButton("Set up a backup", Icons.Rounded.Add) { edit = true }; OutlineButton("Use my own command") { own = true } } } } }
        else {
            item("status") { val x = s.overview.status; Panel(Modifier.fillMaxWidth(), accent = x.state == "running") {
                val (icon, color, title) = when (x.state) { "ok" -> Triple(Icons.Rounded.CheckCircle, deck.ok, "The last backup went well"); "failed" -> Triple(Icons.Rounded.ErrorOutline, deck.bad, "The last backup FAILED"); "running" -> Triple(Icons.Rounded.Sync, deck.info, "Making a backup…"); "never" -> Triple(Icons.Rounded.HourglassEmpty, deck.faint, "No backup has been made yet"); else -> Triple(Icons.Rounded.HelpOutline, deck.faint, "The result of the last backup is not known") }
                WithActions({ PrimaryButton("Back up now", Icons.Rounded.Backup, enabled = s.overview.canRun && !running && "run" !in busy, busy = running || "run" in busy) { work("run", "") { b.runBackup().message } } }) { Icon(icon, null, Modifier.size(34.dp), tint = color); Spacer(Modifier.width(16.dp)); Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleLarge); Muted(listOfNotNull(x.lastRun.takeIf { it > 0 }?.let { Fmt.date((it * 1000).toLong()) }, x.message.ifBlank { null }, if (s.hour != null) "Every day at ${"%02d".format(s.hour)}:00 (server time)" else "Not planned").joinToString(" · ")) } }
                s.cronError?.let { Spacer(Modifier.height(12.dp)); WarnBox(it) }
                Spacer(Modifier.height(14.dp))
                if (p != null) { KV("Folders", p.folders.joinToString("\n")); KV("Saved in", p.dest); KV("Keeps", "the last ${p.keep} backups made by ServerDeck"); if (p.pauseContainers) KV("Docker", "paused during the backup"); Spacer(Modifier.height(12.dp)); Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { OutlineButton("Change", Icons.Rounded.Edit) { edit = true }; GhostButton("Turn off", danger = true) { off = true } } }
                else { KV("Your command", conn.profile.backupCommand); KV("Backup folder", conn.profile.backupDir); Small("ServerDeck only starts your command and shows the folder. It never deletes these backups."); Spacer(Modifier.height(12.dp)); Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { OutlineButton("Change", Icons.Rounded.Edit) { own = true }; OutlineButton("Use the built-in backup") { edit = true } } }
            } }
            item { Section(if (s.overview.items.isEmpty()) "Backups" else "Backups (${s.overview.items.size}, ${Fmt.bytes(s.overview.items.sumOf { it.size })})") }
            if (s.overview.items.isEmpty()) item { Muted("There are no backups in this folder yet.") } else item("files") { Panel(Modifier.fillMaxWidth(), padding = PaddingValues(8.dp)) { s.overview.items.forEach { f -> RowItem {
                Icon(Icons.Rounded.Inventory2, null, Modifier.size(20.dp), tint = deck.accent); Spacer(Modifier.width(13.dp)); Column(Modifier.weight(1f)) { Text(Fmt.date((f.mtime * 1000).toLong()), fontWeight = FontWeight.Medium); Small(f.name, maxLines = 1) }; Text(Fmt.bytes(f.size)); Spacer(Modifier.width(14.dp))
                val w = busy[f.name]; if (w != null) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Small(w) } else {
                    val can = f.name.endsWith(".tar.gz") || f.name.endsWith(".tgz"); fun check() = work(f.name, "Checking…") { b.verifyBackup(f.name).message }
                    if (!phone) { GhostButton("Check") { check() }; if (can) GhostButton("Restore") { restore = f } }
                    MenuBtn { close -> if (phone) { MenuRow("Check", Icons.Rounded.FactCheck) { close(); check() }; if (can) MenuRow("Restore", Icons.Rounded.SettingsBackupRestore) { close(); restore = f } }; MenuRow("Download to this computer", Icons.Rounded.Download) { close(); saver.save(f.name, { on -> if (on) busy[f.name] = "Downloading…" else busy.remove(f.name) }) { t -> b.downloadBackup(f.name, t) } } }
                } } } } }
        }
        item { Section("ServerDeck itself") }; item { Panel(Modifier.fillMaxWidth()) { WithActions({ OutlineButton(if (phone) "Export or import" else "Restore points") { app.openRestore() } }) { Icon(Icons.Rounded.SettingsBackupRestore, null, Modifier.size(24.dp), tint = deck.accent); Spacer(Modifier.width(14.dp)); Column(Modifier.weight(1f)) { Title("Your servers, apps and settings"); Small(if (phone) "Save your ServerDeck setup in a protected file, or in your Google account." else "ServerDeck saves a restore point every day and before every update.") } } } }
    } }
    if (edit) PlanEditor(conn, st?.plan, st?.hour, { edit = false }) { edit = false; l.reload(true); conn.refresh(true) }
    if (own) { var cmd by remember { mutableStateOf(conn.profile.backupCommand) }; var dir by remember { mutableStateOf(conn.profile.backupDir) }; DeckDialog("Your own backup command", { own = false }, buttons = { OutlineButton("Cancel") { own = false }; PrimaryButton("Save") { own = false; conn.updateProfile(conn.profile.copy(backupCommand = cmd.trim(), backupDir = dir.trim())) } }) { Muted("For a backup script you already have on your server."); Field("Command", cmd, { cmd = it.replace("\n", " ") }, placeholder = "/home/me/backup.sh", mono = true); Field("Folder with the backups", dir, { dir = it }, placeholder = "/mnt/backups", mono = true) } }
    if (off) ConfirmDialog("Turn the backup off?", "No new backups are made. The backups you already have stay where they are.", "Turn off", true, onYes = { work("off", "") { b.removeBackupPlan().message } }, onDismiss = { off = false })
    restore?.let { f -> var original by remember { mutableStateOf(false) }; var dir by remember { mutableStateOf("/home/${conn.profile.sshUser}/restored-${f.name.substringAfterLast('-').removeSuffix(".tar.gz").ifBlank { "backup" }}".replace("/home/root", "/root")) }; var sure by remember { mutableStateOf(false) }
        if (sure) ConfirmDialog("Overwrite the current files?", "Everything in this backup is put back in its original place. Files that changed since ${Fmt.date((f.mtime * 1000).toLong())} are replaced by the old version. Stop your apps first if their data is in the backup.", "Restore over current files", true, "RESTORE", { restore = null; work(f.name, "Restoring…") { b.restoreBackup(f.name, "/").message } }, { sure = false })
        else DeckDialog("Restore backup of ${Fmt.date((f.mtime * 1000).toLong())}", { restore = null }, buttons = { OutlineButton("Cancel") { restore = null }; PrimaryButton(if (original) "Continue" else "Restore") { if (original) sure = true else { restore = null; work(f.name, "Restoring…") { b.restoreBackup(f.name, dir.trim()).message } } } }) {
            CheckRow("Put the files in a new folder", !original, hint = "Safe: nothing is overwritten. You can then copy back what you need.") { original = false }; if (!original) Field("Folder on the server", dir, { dir = it }, mono = true)
            CheckRow("Put everything back in its original place", original, hint = "Overwrites the current files. For when your server is damaged.") { original = true }
        } }
}

@Composable
private fun PlanEditor(conn: ServerLink, old: BackupPlan?, oldHour: Int?, onClose: () -> Unit, onSaved: () -> Unit) {
    val app = LocalHost.current; val scope = rememberCoroutineScope(); val b = conn.backend; val found = rememberLoader(conn) { b.backupSuggestions() }
    val folders = remember { mutableStateListOf<String>().apply { addAll(old?.folders.orEmpty()) } }; var dest by remember { mutableStateOf(old?.dest ?: "/var/backups/serverdeck") }; var keep by remember { mutableStateOf((old?.keep ?: 7).toString()) }; var hour by remember { mutableStateOf(if (old == null) "3" else oldHour?.toString().orEmpty()) }; var daily by remember { mutableStateOf(old == null || oldHour != null) }; var admin by remember { mutableStateOf(old?.admin ?: true) }; var pause by remember { mutableStateOf(old?.pauseContainers ?: false) }; var extra by remember { mutableStateOf("") }; var exclude by remember { mutableStateOf(old?.exclude.orEmpty().joinToString(", ")) }
    var err by remember { mutableStateOf<String?>(null) }; var saving by remember { mutableStateOf(false) }
    LaunchedEffect(found.state) { if (old == null && folders.isEmpty()) found.state.orNull?.map { it.path }?.filter { it in setOf("/home", "/etc", "/srv", "/opt", "/root") }?.let { folders.addAll(it) } }
    fun save() {
        val list = (folders + extra.split(',').map { it.trim() }.filter { it.isNotEmpty() }).distinct(); val h = hour.toIntOrNull()
        err = when { list.isEmpty() -> "Choose at least one folder."; daily && h !in 0..23 -> "Enter an hour from 0 to 23."; keep.toIntOrNull() !in 1..365 -> "Keep between 1 and 365 backups."; else -> null }; if (err != null) return
        saving = true; scope.launch { try { b.saveBackupPlan(BackupPlan(list, dest.trim(), keep.toInt(), admin, exclude.split(',').map { it.trim() }.filter { it.isNotEmpty() }, pause)); b.setBackupSchedule(if (daily) h else null); app.toasts.show("Your backup is set up."); onSaved() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { err = friendly(e) }; saving = false }
    }
    DeckDialog(if (old == null) "Set up a backup" else "Change the backup", onClose, 620.dp, buttons = { OutlineButton("Cancel", onClick = onClose); PrimaryButton("Save", busy = saving, onClick = ::save) }) { Box { Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        err?.let { ErrorBox(it) }
        Text("What should be kept safe?", style = MaterialTheme.typography.titleMedium)
        found.Show { s -> val rows = (s.map { it.path } + folders).distinct(); Column { rows.forEach { f -> val size = s.firstOrNull { it.path == f }?.size; CheckRow(f, f in folders, hint = listOfNotNull(NAMES[f], size?.let { if (it < 0) "large" else Fmt.bytes(it) }).joinToString(" · ").ifBlank { null }) { on -> if (on) folders.add(f) else folders.remove(f) } } } }
        Field("Other folders (optional)", extra, { extra = it }, placeholder = "/mnt/data/photos, /mnt/data/documents", mono = true); Field("Skip these folders (optional)", exclude, { exclude = it }, placeholder = "/home/me/Downloads", mono = true)
        Field("Save backups in", dest, { dest = it }, hint = "Best is another disk or a network folder. A backup on the same disk does not help if that disk breaks.", mono = true)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Field("Keep how many", keep, { keep = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f)); Field("Every day at (hour)", if (daily) hour else "", { hour = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f), enabled = daily) }
        SwitchRow("Make a backup every day", daily, "Runs on the server itself, also when ServerDeck is closed.") { daily = it }
        SwitchRow("Use administrator rights", admin, "Needed for Docker volumes and the files of other users.") { admin = it }
        SwitchRow("Pause Docker apps while copying", pause, "Safer for databases. Your apps do not respond during the backup.") { pause = it }
        Small("ServerDeck only removes old backups it made itself. For this it puts one small script and one crontab line on your server; “Turn off” removes both.")
    } } }
}
private val NAMES = mapOf("/home" to "Files of all users", "/root" to "Files of the administrator", "/etc" to "Settings of your server", "/srv" to "Data of services", "/opt" to "Extra programs, often Docker projects", "/var/www" to "Websites", "/var/lib/docker/volumes" to "Data of your Docker apps")
