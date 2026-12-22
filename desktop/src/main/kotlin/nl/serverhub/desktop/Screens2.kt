package nl.serverhub.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.appmanager.AppCatalog
import nl.serverhub.app.model.AppEntry
import nl.serverhub.app.serverapi.*
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

@Composable
fun UpdatesScreen(conn: Conn) {
    val scope = rememberCoroutineScope()
    val upd = rememberLoader(conn) { conn.backend.updates() }
    var up by remember { mutableStateOf(UpgradeStatus()) }; var starting by remember { mutableStateOf(false) }; var withContainers by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }; var confirm by remember { mutableStateOf<String?>(null) }; var typed by remember { mutableStateOf("") }
    LaunchedEffect(conn, starting) {
        while (true) {
            val st = runCatching { conn.backend.upgradeStatus() }.getOrNull() ?: if (up.state == "running") { delay(5000); continue } else break
            if (up.state == "running" && st.state != "running") upd.reload(true)
            up = st; if (st.state != "running") break; delay(2000)
        }
    }
    Page("Updates", { IconButton({ upd.reload() }) { Icon(Icons.Rounded.Refresh, "Refresh") } }) {
        msg?.let { InfoBox(it) }
        Panel(Modifier.fillMaxWidth()) {
            Text("Update everything", style = MaterialTheme.typography.titleMedium)
            Text("Runs `apt update` and `apt upgrade` on the server in the background (it keeps running if you close ServerDeck). Needs sudo for your user.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(withContainers, { withContainers = it }); Text("Also update Docker containers (pull new images and recreate Compose projects)") }
            Button({ confirm = "upgrade" }, enabled = !starting && up.state != "running") { Icon(Icons.Rounded.SystemUpdate, null); Spacer(Modifier.width(8.dp)); Text(if (up.state == "running") "Updating…" else "Update server") }
        }
        if (up.state != "none") Panel(Modifier.fillMaxWidth(), accent = up.state == "running") {
            Row(verticalAlignment = Alignment.CenterVertically) { Dot(when (up.state) { "ok" -> Ok; "failed" -> Bad; else -> Warn }); Spacer(Modifier.width(8.dp)); Text(when (up.state) { "running" -> "Update in progress…"; "ok" -> "Update finished"; else -> "Update failed (exit code ${up.code})" }, style = MaterialTheme.typography.titleMedium) }
            if (up.state == "running") LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
            if (up.state == "ok" && up.rebootRequired) InfoBox("A reboot is recommended to finish the update.")
            up.log.takeLast(16).forEach { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Panel(Modifier.fillMaxWidth()) {
            upd.Show { u ->
                Text(if (u.count == 0) "Everything is up to date" else "${u.count} updates available (${u.security} security)", style = MaterialTheme.typography.titleLarge, color = if (u.security > 0) Warn else MaterialTheme.colorScheme.primary)
                if (u.checkedAt > 0) Text("Package list from ${Fmt.ago((u.checkedAt * 1000).toLong())}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                u.packages.take(40).forEach { Text("• $it", fontFamily = FontFamily.Monospace) }; if (u.packages.size > 40) Text("… and ${u.packages.size - 40} more", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Panel(Modifier.fillMaxWidth()) {
            Text("Server actions", style = MaterialTheme.typography.titleMedium); Text("Recorded in the audit log.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ confirm = "reboot"; typed = "" }) { Icon(Icons.Rounded.RestartAlt, null); Spacer(Modifier.width(6.dp)); Text("Restart") }
                OutlinedButton({ confirm = "shutdown"; typed = "" }, colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Icon(Icons.Rounded.PowerSettingsNew, null); Spacer(Modifier.width(6.dp)); Text("Shut down") }
            }
        }
    }
    if (confirm == "upgrade") ConfirmDialog("Update server?", "All package updates will be installed${if (withContainers) " and Docker Compose containers recreated" else ""}. It runs on the server in the background. Services may restart briefly.", "Update", false, {
        scope.launch { starting = true; msg = try { conn.backend.upgradeServer(withContainers).message } catch (e: Exception) { "Could not start the update: ${e.message}" }; starting = false }
    }, { confirm = null })
    confirm?.takeIf { it == "reboot" || it == "shutdown" }?.let { a ->
        val word = if (a == "reboot") "REBOOT" else "SHUTDOWN"
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(if (a == "reboot") "Restart server?" else "Shut down server?") }, text = { Column { Text("All services are interrupted. Type $word to confirm."); OutlinedTextField(typed, { typed = it }, singleLine = true) } },
            confirmButton = { TextButton({ scope.launch { msg = try { conn.backend.power(a, word).message } catch (e: Exception) { "Failed: ${e.message}" } }; confirm = null }, enabled = typed == word) { Text("Execute", color = MaterialTheme.colorScheme.error) } }, dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } })
    }
}

private val http: HttpClient by lazy { HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NORMAL).build() }

/** Probeert http/https op host:poort en geeft (url, titel) terug als er een website antwoordt. */
private suspend fun probe(host: String, port: Int): Pair<String, String?>? = withContext(Dispatchers.IO) {
    for (scheme in listOf("http", "https")) {
        val url = "$scheme://$host:$port"
        try {
            val r = http.send(HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(4)).GET().build(), HttpResponse.BodyHandlers.ofInputStream())
            val ct = r.headers().firstValue("content-type").orElse(""); val body = r.body().use { String(it.readNBytes(65536)) }
            if (r.statusCode() == 400 && scheme == "http" && body.contains("https", true)) continue   // http op een https-poort
            if (ct.contains("html", true) || ct.contains("json", true) || body.contains("<html", true) || r.statusCode() in listOf(401, 403)) return@withContext url to Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(body)?.groupValues?.get(1)?.trim()?.take(60)
        } catch (_: javax.net.ssl.SSLException) {
            // Eigen (zelfondertekend) certificaat, zoals Proxmox: het is wel een https-site. We lezen er niets van; de browser waarschuwt zelf.
            if (scheme == "https") return@withContext url to null
        } catch (_: Exception) {}
    }
    null
}

@Composable
fun AppsScreen(conn: Conn) {
    val scope = rememberCoroutineScope(); val pid = conn.profile.id
    var apps by remember { mutableStateOf(AppCatalog.recategorize(conn.store.apps(pid))) }
    var scanning by remember { mutableStateOf(false) }; var msg by remember { mutableStateOf<String?>(null) }; var addDialog by remember { mutableStateOf(false) }; var query by remember { mutableStateOf("") }; var showHidden by remember { mutableStateOf(false) }
    fun save(l: List<AppEntry>) { apps = l; conn.store.saveApps(pid, l) }
    suspend fun scan() {
        scanning = true; msg = null
        try {
            val found = conn.backend.discover().apps.filter { it.port != null }
            val probed = coroutineScope { found.map { d -> async { probe(conn.profile.sshHost, d.port!!)?.let { d to it } } }.awaitAll().filterNotNull() }
            val entries = probed.map { (d, p) -> AppCatalog.fromDiscovered(d.copy(url = p.first, name = if (d.name.startsWith("Port ") || d.source == "port") (p.second ?: d.name) else d.name), pid) }
            val (merged, added) = AppCatalog.merge(apps, entries); save(AppCatalog.recategorize(merged)); msg = "${found.size} ports/containers found, ${probed.size} are websites, $added new."
        } catch (e: Exception) { msg = "Scan failed: ${e.message}" }
        scanning = false
    }
    LaunchedEffect(conn) { if (apps.isEmpty()) scan() }
    val shown = apps.filter { it.hidden == showHidden && (query.isBlank() || it.name.contains(query, true) || it.description.contains(query, true)) }.sortedWith(compareBy({ it.category.ordinal }, { it.name.lowercase() }))
    Page("Apps", { OutlinedTextField(query, { query = it }, Modifier.width(240.dp), placeholder = { Text("Search…") }, singleLine = true); Spacer(Modifier.width(8.dp)); if (showHidden || apps.any { it.hidden }) TextButton({ showHidden = !showHidden }) { Text(if (showHidden) "Back" else "Hidden (${apps.count { it.hidden }})") }; IconButton({ addDialog = true }) { Icon(Icons.Rounded.Add, "Add") }; IconButton({ scope.launch { scan() } }, enabled = !scanning) { Icon(Icons.Rounded.Radar, "Scan") } }) {
        if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth()); msg?.let { InfoBox(it) }
        if (shown.isEmpty() && !scanning) InfoBox("No apps yet. Tap the radar icon to scan your server for websites and containers, or add one with +.")
        shown.groupBy { it.category }.forEach { (cat, list) ->
            Section(cat.label)
            list.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { a -> Panel(Modifier.weight(1f), onClick = { runCatching { java.awt.Desktop.getDesktop().browse(URI(a.url)) }.onFailure { msg = "Could not open a browser. Address: ${a.url}" } }) {
                        Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(a.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(AppCatalog.subtitle(a), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            IconButton({ save(apps.map { if (it.id == a.id) it.copy(hidden = !a.hidden) else it }) }) { Icon(if (a.hidden) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff, if (a.hidden) "Show" else "Hide") } }
                    } }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    if (addDialog) {
        var n by remember { mutableStateOf("") }; var u by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { addDialog = false }, title = { Text("Add app") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedTextField(n, { n = it }, label = { Text("Name") }, singleLine = true); OutlinedTextField(u, { u = it }, label = { Text("URL (http:// or https://)") }, singleLine = true) } },
            confirmButton = { TextButton({ if (AppCatalog.validateUrl(u) == null && n.isNotBlank()) { save(AppCatalog.recategorize(apps + AppEntry(profileId = pid, name = n.trim(), url = u.trim()))); addDialog = false } }) { Text("Add") } }, dismissButton = { TextButton({ addDialog = false }) { Text("Cancel") } })
    }
}

@Composable
fun FilesScreen(conn: Conn) {
    val scope = rememberCoroutineScope()
    val roots = rememberLoader(conn) { conn.backend.fileRoots() }
    var root by remember { mutableStateOf<FileRoot?>(null) }; var path by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }; var dialog by remember { mutableStateOf<Pair<String, FileEntry?>?>(null) }; var tick by remember { mutableIntStateOf(0) }
    val listing = rememberLoader(root?.name, path, tick) { root?.let { conn.backend.list(it.name, path) } }
    var overwrite by remember { mutableStateOf<java.io.File?>(null) }
    fun upload(f: java.io.File) { val r = root ?: return; val p = path; scope.launch { msg = try { withContext(Dispatchers.IO) { conn.backend.upload(r.name, p, f.name, f) }; "Uploaded ${f.name}" } catch (e: Exception) { "Upload failed: ${e.message}" }; tick++ } }
    overwrite?.let { f -> ConfirmDialog("Replace file?", "\"${f.name}\" already exists in this folder on the server and will be overwritten.", "Replace", true, { upload(f) }, { overwrite = null }) }
    Page(if (root == null) "Files" else "${root!!.name}${if (path.isNotEmpty()) "/$path" else ""}", {
        if (root != null) {
            IconButton({ if (path.isNotEmpty()) path = path.substringBeforeLast('/', "") else root = null }) { Icon(Icons.Rounded.ArrowBack, "Up") }
            IconButton({ dialog = "mkdir" to null }) { Icon(Icons.Rounded.CreateNewFolder, "New folder") }
            IconButton({ pickFile("Upload file")?.let { f -> if ((listing.state as? Load.Ok)?.value?.entries?.any { it.name == f.name } == true) overwrite = f else upload(f) } }) { Icon(Icons.Rounded.UploadFile, "Upload") }
        }
    }) {
        msg?.let { InfoBox(it) }
        if (root == null) roots.Show { rs -> rs.forEach { r -> Panel(Modifier.fillMaxWidth(), onClick = { root = r; path = "" }) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(if (r.percent >= 0) Icons.Rounded.Storage else Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) { Text(if (r.name == r.path) r.name else "${r.name}  (${r.path})", style = MaterialTheme.typography.titleMedium); if (r.info.isNotBlank()) Text(r.info, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall); if (r.percent >= 0) Bar(r.percent, Modifier.padding(top = 6.dp)) } } } } }
        else listing.Show { l ->
            val entries = l?.entries?.sortedWith(compareByDescending<FileEntry> { it.isDir }.thenBy { it.name.lowercase() }) ?: emptyList()
            if (entries.isEmpty()) InfoBox("Empty folder")
            entries.forEach { e -> Panel(Modifier.fillMaxWidth(), onClick = { if (e.isDir) path = e.path }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (e.isDir) Icons.Rounded.Folder else Icons.Rounded.InsertDriveFile, null, tint = if (e.isDir) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) { Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(if (e.isDir) "Folder" else Fmt.bytes(e.size), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall) }
                    if (!e.isDir) IconButton({ pickFile("Save as", save = true, name = e.name)?.let { f -> scope.launch { msg = try { withContext(Dispatchers.IO) { conn.backend.download(root!!.name, e.path, f) }; "Saved ${f.name}" } catch (x: Exception) { "Download failed: ${x.message}" } } } }) { Icon(Icons.Rounded.Download, "Download") }
                    IconButton({ dialog = "rename" to e }) { Icon(Icons.Rounded.Edit, "Rename") }; IconButton({ dialog = "delete" to e }) { Icon(Icons.Rounded.Delete, "Delete") }
                }
            } }
        }
    }
    dialog?.let { (kind, e) ->
        var text by remember(kind, e) { mutableStateOf(if (kind == "rename") e!!.name else "") }
        fun run(label: String, block: suspend () -> Unit) { scope.launch { msg = try { block(); label } catch (x: Exception) { "Failed: ${x.message}" }; tick++ } }
        when (kind) {
            "delete" -> ConfirmDialog("Delete?", "\"${e!!.name}\" will be permanently deleted from the server.", "Delete", true, { run("Deleted") { conn.backend.delete(root!!.name, e.path) } }, { dialog = null })
            else -> AlertDialog(onDismissRequest = { dialog = null }, title = { Text(if (kind == "mkdir") "New folder" else "Rename") }, text = { OutlinedTextField(text, { text = it }, singleLine = true) },
                confirmButton = { TextButton({ val t = text.trim(); dialog = null; if (t.isNotEmpty()) { if (kind == "mkdir") run("Folder created") { conn.backend.mkdir(root!!.name, if (path.isEmpty()) t else "$path/$t") } else run("Renamed") { conn.backend.rename(root!!.name, e!!.path, t) } } }) { Text("OK") } }, dismissButton = { TextButton({ dialog = null }) { Text("Cancel") } })
        }
    }
}
