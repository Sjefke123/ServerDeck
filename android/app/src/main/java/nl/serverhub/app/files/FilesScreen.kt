package nl.serverhub.app.files

import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.navigation.NavHostController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.serverapi.FileEntry
import nl.serverhub.app.serverapi.FileRoot
import nl.serverhub.app.ui.*
import java.io.File

private data class Clip(val move: Boolean, val root: String, val path: String, val name: String)

/** Bestandsbeheer via de server-API; beperkt tot mappen die op de server expliciet zijn geconfigureerd. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesScreen(nav: NavHostController) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val ctx = LocalContext.current; val profile by rememberActiveProfile()
    val snap by hub.monitor.snapshot.collectAsState()
    val api = profile?.let { hub.clients.hub(it) }
    val roots = rememberLoader(profile?.id) { api?.fileRoots() ?: error("Geen API-verbinding") }
    var root by remember { mutableStateOf<FileRoot?>(null) }
    var path by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var clip by remember { mutableStateOf<Clip?>(null) }
    var menuFor by remember { mutableStateOf<FileEntry?>(null) }
    var dialog by remember { mutableStateOf<Pair<String, FileEntry?>?>(null) }
    var saveTarget by remember { mutableStateOf<FileEntry?>(null) }
    var gallery by remember { mutableStateOf(false) }
    val listing = rememberLoader(root?.name, path, query, searching) {
        val r = root ?: return@rememberLoader null
        if (searching && query.isNotBlank()) api!!.search(r.name, path, query).let { nl.serverhub.app.serverapi.FileListing(r.name, path, it) } else api!!.list(r.name, path)
    }

    BackHandler(root != null) { if (searching) { searching = false; query = "" } else if (path.isNotEmpty()) path = path.substringBeforeLast('/', "") else root = null }

    fun act(label: String, block: suspend () -> Unit) { scope.launch { busy = true; msg = try { block(); label } catch (e: Exception) { "Mislukt: ${e.message}" }; busy = false; listing.reload(true) } }

    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty() || root == null) return@rememberLauncherForActivityResult
        act("${uris.size} bestand(en) geüpload") {
            withContext(Dispatchers.IO) {
                uris.forEach { u ->
                    val name = ctx.contentResolver.query(u, null, null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow(android.provider.OpenableColumns.DISPLAY_NAME)) else null } ?: "upload.bin"
                    val tmp = File(ctx.cacheDir, "up_${System.nanoTime()}")
                    try { ctx.contentResolver.openInputStream(u)!!.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }; api!!.upload(root!!.name, path, name, tmp) } finally { tmp.delete() }
                }
            }
        }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val f = saveTarget; saveTarget = null
        if (uri == null || f == null) return@rememberLauncherForActivityResult
        act("Gedownload: ${f.name}") {
            withContext(Dispatchers.IO) {
                val tmp = File(ctx.cacheDir, "dl_${System.nanoTime()}")
                try { api!!.download(root!!.name, f.path, tmp); ctx.contentResolver.openOutputStream(uri)!!.use { o -> tmp.inputStream().use { it.copyTo(o) } } } finally { tmp.delete() }
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text(if (root == null) "Bestanden" else "${root!!.name}${if (path.isNotEmpty()) "/$path" else ""}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton({ if (root != null) { if (path.isNotEmpty()) path = path.substringBeforeLast('/', "") else root = null } else nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Terug") } },
            actions = { if (root != null) {
                IconButton({ gallery = !gallery }) { Icon(if (gallery) Icons.Rounded.FolderOpen else Icons.Rounded.PhotoLibrary, "Galerij") }
                IconButton({ searching = !searching; if (!searching) query = "" }) { Icon(Icons.Rounded.Search, "Zoeken") }
                IconButton({ dialog = "mkdir" to null }) { Icon(Icons.Rounded.CreateNewFolder, "Nieuwe map") }
                IconButton({ uploadPicker.launch(arrayOf("*/*")) }) { Icon(Icons.Rounded.UploadFile, "Uploaden") }
            } }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        msg?.let { Box(Modifier.padding(16.dp, 4.dp)) { InfoBanner(it) } }
        if (api == null) { EmptyState(Icons.Rounded.Folder, "Geen verbinding", "Voeg een server met API-token toe."); return@Column }
        if (root == null) {
            when (val s = roots.state) {
                is Load.Loading -> LoadingBox(); is Load.Err -> Column(Modifier.padding(16.dp)) { ErrorBanner(s.message, onRetry = { roots.reload() }) }
                is Load.Ok -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { InfoBanner("Je thuismap en alle aangekoppelde schijven. Extra mappen voeg je toe in het serverprofiel. Rechten van je SSH-gebruiker blijven gelden.") }
                    if (s.value.isEmpty()) item { EmptyState(Icons.Rounded.FolderOff, "Geen mappen toegestaan", "Configureer [files] roots op de server.") }
                    items(s.value, key = { it.name }) { r -> HubCard(onClick = { root = r; path = "" }) { Row(verticalAlignment = Alignment.CenterVertically) { Icon(if (r.percent >= 0) Icons.Rounded.Storage else Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { Text(if (r.name == r.path) r.name else "${r.name}  (${r.path})", style = MaterialTheme.typography.titleMedium); if (r.info.isNotBlank()) Text(r.info, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (r.percent >= 0) LinearProgressIndicator(progress = { (r.percent / 100).toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 6.dp).height(5.dp), color = if (r.percent >= 90) Palette.bad else if (r.percent >= 75) Palette.warn else MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest) } } } }
                    snap.system?.disks?.let { d -> item { SectionHeader("Opslag op de server") }; items(d) { dk -> HubCard(contentPadding = PaddingValues(12.dp)) { Text("${dk.mount} · ${Fmt.bytes(dk.used)} / ${Fmt.bytes(dk.total)}"); LinearProgressIndicator(progress = { (dk.percent / 100).toFloat() }, Modifier.fillMaxWidth().padding(top = 6.dp)) } } }
                }
            }
        } else {
            if (searching) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), placeholder = { Text("Zoek in deze map (recursief)…") }, singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) })
            clip?.let { c -> Surface(Modifier.fillMaxWidth().padding(16.dp, 4.dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)) {
                Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${if (c.move) "Verplaatsen" else "Kopiëren"}: ${c.name}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton({ act(if (c.move) "Verplaatst" else "Gekopieerd") { if (c.move) api.move(c.root, c.path, path) else api.copy(c.root, c.path, path); clip = null } }) { Text("Plak hier") }
                    IconButton({ clip = null }) { Icon(Icons.Rounded.Close, "Annuleren") }
                }
            } }
            when (val s = listing.state) {
                is Load.Loading -> LoadingBox()
                is Load.Err -> Column(Modifier.padding(16.dp)) { ErrorBanner(s.message, onRetry = { listing.reload() }) }
                is Load.Ok -> { val l = s.value
                    if (gallery) { GalleryView(api, root!!.name, l?.entries?.filter { !it.isDir && isImage(it.name) }?.sortedBy { it.name.lowercase() } ?: emptyList()); return@Column }
                    if (l == null || l.entries.isEmpty()) EmptyState(Icons.Rounded.FolderOpen, if (searching) "Geen resultaten" else "Lege map", "")
                    LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(l?.entries?.sortedWith(compareByDescending<FileEntry> { it.isDir }.thenBy { it.name.lowercase() }) ?: emptyList(), key = { it.path }) { e ->
                            HubCard(contentPadding = PaddingValues(10.dp), onClick = {
                                if (e.isDir) { path = e.path; searching = false; query = "" } else act("") {
                                    val tmp = File(ctx.cacheDir, "open").apply { mkdirs() }.let { File(it, e.name) }
                                    withContext(Dispatchers.IO) { api.download(root!!.name, e.path, tmp) }
                                    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", tmp)
                                    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(tmp.extension.lowercase()) ?: "*/*"
                                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), e.name))
                                }
                            }) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(if (e.isDir) Icons.Rounded.Folder else Icons.Rounded.InsertDriveFile, null, tint = if (e.isDir) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) { Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(if (e.isDir) "Map" else Fmt.bytes(e.size) + " · " + Fmt.time((e.mtime * 1000).toLong()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    Box {
                                        IconButton({ menuFor = e }) { Icon(Icons.Rounded.MoreVert, "Opties") }
                                        DropdownMenu(menuFor?.path == e.path, { menuFor = null }) {
                                            if (!e.isDir) DropdownMenuItem({ Text("Downloaden") }, { menuFor = null; saveTarget = e; saver.launch(e.name) }, leadingIcon = { Icon(Icons.Rounded.Download, null) })
                                            DropdownMenuItem({ Text("Hernoemen") }, { menuFor = null; dialog = "rename" to e }, leadingIcon = { Icon(Icons.Rounded.Edit, null) })
                                            DropdownMenuItem({ Text("Kopiëren") }, { menuFor = null; clip = Clip(false, root!!.name, e.path, e.name) }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) })
                                            DropdownMenuItem({ Text("Verplaatsen") }, { menuFor = null; clip = Clip(true, root!!.name, e.path, e.name) }, leadingIcon = { Icon(Icons.Rounded.DriveFileMove, null) })
                                            DropdownMenuItem({ Text("Verwijderen") }, { menuFor = null; dialog = "delete" to e }, leadingIcon = { Icon(Icons.Rounded.Delete, null) })
                                        }
                                    }
                                }
                            }
                        }
                    } }
            }
        }
    }
    dialog?.let { (kind, e) ->
        when (kind) {
            "mkdir" -> InputDialog("Nieuwe map", "Naam", "", "Maken", { n -> act("Map gemaakt") { api!!.mkdir(root!!.name, if (path.isEmpty()) n else "$path/$n") } }, { dialog = null })
            "rename" -> InputDialog("Hernoemen", "Nieuwe naam", e!!.name, "Hernoemen", { n -> act("Hernoemd") { api!!.rename(root!!.name, e.path, n) } }, { dialog = null })
            "delete" -> ConfirmDialog("Verwijderen?", "\"${e!!.name}\" wordt definitief van de server verwijderd${if (e.isDir) " (inclusief inhoud)" else ""}. Dit staat in het auditlog.", "Verwijderen", true, { act("Verwijderd") { api!!.delete(root!!.name, e.path) } }, { dialog = null })
        }
    }
}
