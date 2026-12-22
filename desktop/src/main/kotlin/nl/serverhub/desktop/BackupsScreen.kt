package nl.serverhub.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BackupsScreen(conn: Conn, onRestored: () -> Unit) {
    val scope = rememberCoroutineScope(); val points = remember { RestorePoints(conn.store.dir) }
    var list by remember { mutableStateOf(points.list()) }; var msg by remember { mutableStateOf<String?>(null) }; var restore by remember { mutableStateOf<RestorePoint?>(null) }
    var dir by remember { mutableStateOf(conn.profile.backupDir) }; var cmd by remember { mutableStateOf(conn.profile.backupCommand) }; var run by remember { mutableStateOf(false) }
    val server = rememberLoader(conn, conn.backupVersion) { conn.backend.backups() }
    fun io(done: String, block: () -> Unit) = scope.launch { msg = try { withContext(Dispatchers.IO) { block() }; done } catch (e: Exception) { "Failed: ${e.message}" }; list = points.list() }
    Page("Backups") {
        msg?.let { InfoBox(it) }
        Section("Server backup")
        Panel(Modifier.fillMaxWidth()) {
            Text("ServerDeck runs your own backup command on the server and shows the files in your backup folder. It never deletes server backups.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(dir, { dir = it }, Modifier.fillMaxWidth(), label = { Text("Backup folder on the server (e.g. /mnt/backups)") }, singleLine = true)
            OutlinedTextField(cmd, { cmd = it }, Modifier.fillMaxWidth(), label = { Text("Backup command (your script, optional)") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ conn.updateProfile(conn.profile.copy(backupDir = dir.trim(), backupCommand = cmd.trim())); msg = "Saved" }) { Text("Save") }
                Button({ run = true }, enabled = conn.profile.backupCommand.isNotBlank()) { Text("Run backup now") }
                IconButton({ server.reload() }) { Icon(Icons.Rounded.Refresh, "Refresh") }
            }
            server.Show { o ->
                Row(verticalAlignment = Alignment.CenterVertically) { Dot(when (o.status.state) { "ok" -> Ok; "failed" -> Bad; else -> Warn }); Spacer(Modifier.width(8.dp)); Text(when (o.status.state) { "ok" -> "Last backup succeeded"; "failed" -> "Last backup FAILED"; "running" -> "Backup running…"; "never" -> "Never run"; else -> "Status unknown" }) }
                o.items.take(30).forEach { Text("${it.name} · ${Fmt.bytes(it.size)} · ${Fmt.ago((it.mtime * 1000).toLong())}", style = MaterialTheme.typography.bodySmall) }
            }
        }
        Section("ServerDeck restore points")
        Panel(Modifier.fillMaxWidth()) {
            Text("Your servers, apps and settings. Made automatically once a day and before an update; the last 10 of each kind are kept.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row { Button({ io("Restore point made") { points.create("manual") ?: error("There is nothing to back up yet") } }) { Text("Make restore point") } }
            list.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${Fmt.ago(p.time)} · ${p.reason} · ${Fmt.bytes(p.size)}", Modifier.weight(1f))
                    TextButton({ io("Backup is intact") { points.read(p.file) } }) { Text("Check") }
                    TextButton({ pickFile("Export backup", save = true, name = p.file.name)?.let { f -> io("Exported. The file contains your (encrypted) passwords and their key: keep it private.") { p.file.copyTo(f, overwrite = true) } } }) { Text("Export") }
                    TextButton({ restore = p }) { Text("Restore") }
                }
            }
            OutlinedButton({ pickFile("Restore from file")?.let { restore = RestorePoint(it, it.lastModified(), "file", it.length()) } }) { Text("Restore from file…") }
        }
    }
    if (run) ConfirmDialog("Run backup?", "Runs on the server: ${conn.profile.backupCommand}", "Run", false, { scope.launch { msg = try { conn.backend.runBackup().message } catch (e: Exception) { "Failed: ${e.message}" }; server.reload(true) } }, { run = false })
    restore?.let { p -> ConfirmDialog("Restore this backup?", "Your current servers, apps and settings are replaced. The current state is saved first. ServerDeck disconnects afterwards.", "Restore", true,
        { scope.launch { try { withContext(Dispatchers.IO) { points.restore(p.file) }; onRestored() } catch (e: Exception) { msg = "Not restored: ${e.message}" } } }, { restore = null }) }
}
