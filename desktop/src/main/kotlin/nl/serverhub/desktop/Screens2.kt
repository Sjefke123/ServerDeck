package nl.serverhub.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalClipboardManager
import nl.serverhub.app.model.AppCategory
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.appmanager.AppCatalog
import nl.serverhub.app.model.AppEntry
import nl.serverhub.app.serverapi.*

@Composable
fun UpdatesScreen(conn: Conn, updater: AppUpdater) {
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
        AppUpdatePanel(updater, details = true)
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

@Composable
fun AppsScreen(conn: Conn, focusSearch: Int = 0) {
    val model = conn.apps; val pid = conn.profile.id; val apps = model.apps; val scanning = model.scanning; val scope = rememberCoroutineScope()
    var edit by remember { mutableStateOf<AppEntry?>(null) }; var query by remember { mutableStateOf("") }; var showHidden by remember { mutableStateOf(false) }
    var category by remember { mutableStateOf<AppCategory?>(null) }; var favOnly by remember { mutableStateOf(false) }; var diagnosis by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    val search = remember { FocusRequester() }
    LaunchedEffect(focusSearch) { if (focusSearch > 0) search.requestFocus() }
    LaunchedEffect(conn) { model.scanOnce() }
    // status meten zolang dit tabblad open is
    LaunchedEffect(conn, apps.size) { while (true) { model.refreshStatus(); delay(60_000) } }
    fun change(a: AppEntry, f: (AppEntry) -> AppEntry) = model.save(model.apps.map { if (it.id == a.id) f(it) else it })
    val shown = apps.filter { it.hidden == showHidden && (!favOnly || it.favorite) && (category == null || it.category == category) && (query.isBlank() || "${it.name} ${it.description} ${it.url}".contains(query, true)) }
        .sortedWith(compareBy({ !it.favorite }, { it.category.ordinal }, { it.name.lowercase() }))
    Page("Apps", {
        OutlinedTextField(query, { query = it }, Modifier.width(240.dp).focusRequester(search), placeholder = { Text("Search… (Ctrl+F)") }, singleLine = true)
        Spacer(Modifier.width(8.dp))
        if (showHidden || apps.any { it.hidden }) TextButton({ showHidden = !showHidden }) { Text(if (showHidden) "Back" else "Hidden (${apps.count { it.hidden }})") }
        IconButton({ edit = AppEntry(profileId = pid, name = "", url = "http://${conn.profile.sshHost}:") }) { Icon(Icons.Rounded.Add, "Add") }
        if (scanning) IconButton({ model.cancel() }) { Icon(Icons.Rounded.Close, "Stop scan") } else IconButton({ model.scan() }) { Icon(Icons.Rounded.Radar, "Scan") }
    }) {
        if (scanning) { if (model.progress > 0f) LinearProgressIndicator(progress = { model.progress }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth()) }
        model.msg?.let { InfoBox(it) }
        if (model.details.isNotEmpty() && !scanning) { val clip = LocalClipboardManager.current; TextButton({ clip.setText(AnnotatedString(model.details)); model.msg = "Scan details copied. Paste them in your message." }) { Text("Copy scan details") } }
        val cats = apps.filter { !it.hidden }.map { it.category }.distinct().sortedBy { it.ordinal }
        if (cats.size > 1 || apps.any { it.favorite }) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(category == null && !favOnly, { category = null; favOnly = false }, label = { Text("All") })
            FilterChip(favOnly, { favOnly = !favOnly; category = null }, label = { Text("★ Favorites") })
            cats.forEach { c -> FilterChip(category == c, { category = c; favOnly = false }, label = { Text(c.label) }) }
        }
        if (model.lastScan > 0 && !scanning) Text("Last scan ${Fmt.ago(model.lastScan)}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        if (shown.isEmpty() && !scanning) InfoBox(if (apps.isEmpty()) "No apps yet. Tap the radar icon to scan your server for websites and containers, or add one with +." else "Nothing matches this filter.")
        shown.groupBy { if (it.favorite) "Favorites" else it.category.label }.forEach { (title, list) ->
            Section(title)
            list.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { a -> Panel(Modifier.weight(1f), onClick = { if (!openUrl(a.url)) model.msg = "Could not open a browser. Address: ${a.url}" }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Dot(when (model.online[a.id]) { true -> Ok; false -> Bad; null -> MaterialTheme.colorScheme.outline })
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) { Text(a.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(if (model.online[a.id] == false) "Offline · " + AppCatalog.subtitle(a) else AppCatalog.subtitle(a), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            IconButton({ change(a) { it.copy(favorite = !it.favorite) } }) { Icon(if (a.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorite", tint = if (a.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
                            var menu by remember { mutableStateOf(false) }
                            Box { IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem({ Text("Test connection") }, { menu = false; diagnosis = a.name to listOf("Testing…"); scope.launch { diagnosis = a.name to Net.diagnose(a.url) } })
                                    DropdownMenuItem({ Text("Edit") }, { menu = false; edit = a })
                                    DropdownMenuItem({ Text(if (a.hidden) "Show" else "Hide") }, { menu = false; change(a) { it.copy(hidden = !a.hidden) } })
                                    DropdownMenuItem({ Text("Remove") }, { menu = false; model.save(model.apps.filterNot { it.id == a.id }) })
                                } }
                        }
                    } }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    diagnosis?.let { (n, lines) -> AlertDialog(onDismissRequest = { diagnosis = null }, title = { Text("Connection test: $n") }, text = { Column { lines.forEach { Text(it) } } }, confirmButton = { TextButton({ diagnosis = null }) { Text("Close") } }) }
    edit?.let { e ->
        var n by remember(e.id) { mutableStateOf(e.name) }; var u by remember(e.id) { mutableStateOf(e.url) }; var err by remember(e.id) { mutableStateOf<String?>(null) }
        val isNew = apps.none { it.id == e.id }
        AlertDialog(onDismissRequest = { edit = null }, title = { Text(if (isNew) "Add app" else "Edit app") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedTextField(n, { n = it }, label = { Text("Name") }, singleLine = true); OutlinedTextField(u, { u = it }, label = { Text("URL (http:// or https://)") }, singleLine = true); err?.let { Text(it, color = MaterialTheme.colorScheme.error) } } },
            confirmButton = { TextButton({
                err = if (n.isBlank()) "Enter a name" else AppCatalog.validateUrl(u)
                if (err == null) { val v = e.copy(name = n.trim(), url = u.trim()); model.save(AppCatalog.recategorize(if (isNew) model.apps + v else model.apps.map { if (it.id == e.id) v else it })); edit = null }
            }) { Text("Save") } }, dismissButton = { TextButton({ edit = null }) { Text("Cancel") } })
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
