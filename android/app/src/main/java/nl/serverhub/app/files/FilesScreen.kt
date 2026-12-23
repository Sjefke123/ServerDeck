package nl.serverhub.app.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.HubHost
import nl.serverhub.app.HubLink
import nl.serverhub.app.serverapi.FileEntry
import nl.serverhub.app.ssh.NaturalOrder
import nl.serverhub.app.ui.InputDialog
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*
import java.io.File

private data class Clip(val root: String, val paths: List<String>, val cut: Boolean)
private enum class Order(val label: String) { NAME("Name"), SIZE("Size"), DATE("Newest first") }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FilesScreen(conn: HubLink, host: HubHost, leave: () -> Unit) {
    val hub = rememberHub(); val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val b = conn.backend; val prefs = remember { ctx.getSharedPreferences("files", 0) }
    val roots = rememberLoader(conn.profile.id) { b.fileRoots() }; var root by remember { mutableStateOf<String?>(null) }; var path by remember { mutableStateOf("") }; val sel = remember { mutableStateListOf<String>() }; var clip by remember { mutableStateOf<Clip?>(null) }
    var order by remember { mutableStateOf(Order.entries[prefs.getInt("order", 0).coerceIn(0, 2)]) }; var hidden by remember { mutableStateOf(prefs.getBoolean("hidden", false)) }; var gallery by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }; var query by remember { mutableStateOf("") }; var hits by remember { mutableStateOf<Load<List<FileEntry>>?>(null) }
    var dialog by remember { mutableStateOf<Pair<String, FileEntry?>?>(null) }; var open by remember { mutableStateOf<FileEntry?>(null) }; var photo by remember { mutableStateOf<FileEntry?>(null) }; var replace by remember { mutableStateOf<List<Pair<Uri, Pair<String, Long>>>?>(null) }; var other by remember { mutableStateOf<FileEntry?>(null) }
    val listing = rememberLoader(conn.profile.id, root, path) { root?.let { b.list(it, path) } }; val list = rememberLazyListState(); var reveal by remember { mutableStateOf<String?>(null) }
    fun go(r: String?, p: String) { root = r; path = p; sel.clear(); searching = false; query = ""; hits = null; reveal = null }
    fun up() { if (sel.isNotEmpty()) sel.clear() else if (searching) { searching = false; query = ""; hits = null } else if (path.isNotEmpty()) go(root, path.substringBeforeLast('/', "")) else if (root != null) go(null, "") else leave() }
    BackHandler(root != null) { up() }
    LaunchedEffect(root, path) { list.scrollToItem(0) }
    LaunchedEffect(host.intent, roots.state) { val i = host.intent as? PageIntent.OpenFolder; val r = roots.state.orNull; if (i != null && r != null) { r.filter { i.path == it.path || i.path.startsWith(it.path.trimEnd('/') + "/") }.maxByOrNull { it.path.length }?.let { go(it.name, i.path.removePrefix(it.path.trimEnd('/')).trimStart('/')) }; host.intent = null } }
    val entries = remember(listing.state, hits, order, hidden) {
        val src = hits?.orNull ?: listing.state.orNull?.entries.orEmpty().filter { hidden || !it.name.startsWith(".") }
        val by: Comparator<FileEntry> = when (order) { Order.NAME -> compareBy(NaturalOrder) { it.name }; Order.SIZE -> compareByDescending { it.size }; Order.DATE -> compareByDescending { it.mtime } }
        src.sortedWith(compareByDescending<FileEntry> { it.isDir }.then(by))
    }
    // iets nieuws kan boven of onder het zichtbare deel van de lijst vallen: ga ernaartoe
    LaunchedEffect(entries, reveal) { val i = entries.indexOfFirst { it.path == reveal }; if (i >= 0) { val seen = list.layoutInfo.visibleItemsInfo.any { it.key == reveal }; reveal = null; if (!seen) list.scrollToItem((i - 2).coerceAtLeast(0)) } }
    fun inside(name: String) = if (path.isEmpty()) name else "$path/$name"
    fun reload() = listing.reload(true)
    fun act(done: String?, f: suspend () -> String?) = scope.act(host.toasts, done, { reload() }, f)

    // --- op- en downloaden
    fun upload(l: List<Pair<Uri, Pair<String, Long>>>) { val r = root ?: return; val p = path; reveal = l.firstOrNull()?.let { inside(it.second.first) }; l.forEach { (u, n) -> hub.transfers.start(n.first, n.second, true, host.toasts, "${n.first} uploaded", ::reload) { t ->
        val tmp = withContext(Dispatchers.IO) { File.createTempFile("upload", null, ctx.cacheDir) }
        try { withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(u)!!.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } } }; b.upload(r, p, n.first, tmp) { x -> t.done = x } } finally { tmp.delete() } } } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> val l = uris.map { it to nameAndSize(ctx, it) }; val have = listing.state.orNull?.entries.orEmpty().map { it.name }.toSet(); if (l.any { it.second.first in have }) replace = l else upload(l) }
    var saving by remember { mutableStateOf<FileEntry?>(null) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> val e = saving; saving = null; val r = root; if (uri != null && e != null && r != null) hub.transfers.start(e.name, if (e.isDir) -1 else e.size, false, host.toasts, "${e.name} saved") { t ->
        val tmp = withContext(Dispatchers.IO) { File.createTempFile("download", null, ctx.cacheDir) }
        try { if (e.isDir) b.downloadFolder(r, e.path, tmp) else b.download(r, e.path, tmp) { x -> t.done = x }; withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri)!!.use { o -> tmp.inputStream().use { it.copyTo(o) } } } } finally { tmp.delete() } } }
    fun download(e: FileEntry) { saving = e; saver.launch(if (e.isDir) "${e.name}.tar.gz" else e.name) }
    /** Ophalen en aan een andere app geven. */
    fun hand(e: FileEntry, share: Boolean) { val r = root ?: return; hub.transfers.start(e.name, e.size, false, host.toasts, "${e.name} is ready") { t ->
        val dir = File(ctx.cacheDir, "open").apply { deleteRecursively(); mkdirs() }; val f = File(dir, e.name); b.download(r, e.path, f) { x -> t.done = x }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f); val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
        val i = if (share) Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri) else Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
        ctx.startActivity(Intent.createChooser(i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), e.name)) } }
    fun paste() { val c = clip ?: return; val p = path; if (c.root != root) { host.toasts.show("Copying between disks works through “/”. Open both folders there.", true); return }; if (c.cut) clip = null; act("${if (c.paths.size == 1) "Item" else "${c.paths.size} items"} ${if (c.cut) "moved" else "copied"}") { c.paths.forEach { x -> if (c.cut) b.move(c.root, x, p) else b.copy(c.root, x, p) }; null } }
    fun openEntry(e: FileEntry) { if (e.isDir) go(root, e.path) else when { FileKind.of(e.name) == FileKind.IMAGE && isImage(e.name) -> photo = e; FileKind.of(e.name).editable && e.size < 2_000_000 -> open = e; else -> other = e } }
    fun search() { val r = root ?: return; val q = query.trim(); if (q.isEmpty()) return; hits = Load.Loading; val p = path; scope.launch { hits = try { Load.Ok(b.search(r, p, q)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Load.Err(friendly(e)) } } }

    open?.let { e -> TextEditor(conn, host, root!!, e, { download(e) }) { open = null; reload() }; return }
    CompositionLocalProvider(LocalBack provides ::up) { Column(Modifier.fillMaxSize()) {
        if (sel.isNotEmpty()) { val l = entries.filter { it.path in sel }
            PageHeader("${sel.size} selected", Fmt.bytes(l.sumOf { it.size })) { IconBtn(Icons.Rounded.SelectAll, "Select all") { sel.clear(); sel.addAll(entries.map { it.path }) }; IconBtn(Icons.Rounded.ContentCopy, "Copy") { clip = Clip(root!!, sel.toList(), false); sel.clear() }; IconBtn(Icons.Rounded.ContentCut, "Move") { clip = Clip(root!!, sel.toList(), true); sel.clear() }; IconBtn(Icons.Rounded.DeleteOutline, "Delete", tint = deck.bad) { dialog = "delete" to null } }
        } else PageHeader(if (root == null) "Files" else path.substringAfterLast('/').ifEmpty { if (root == "/") "Whole server" else root!! }, if (root == null) conn.profile.name else null) { if (root != null) {
            IconBtn(Icons.Rounded.Search, "Search in this folder", tint = if (searching) deck.accent else deck.muted) { searching = !searching; if (!searching) { query = ""; hits = null } }; IconBtn(Icons.Rounded.UploadFile, "Upload files", tint = deck.accent) { picker.launch(arrayOf("*/*")) }
            MenuBtn(Icons.Rounded.MoreVert) { close -> MenuRow("New folder", Icons.Rounded.CreateNewFolder) { close(); dialog = "mkdir" to null }; MenuRow("New text file", Icons.Rounded.NoteAdd) { close(); dialog = "newfile" to null }; MenuRow(if (gallery) "Show as list" else "Show photos", if (gallery) Icons.Rounded.ViewList else Icons.Rounded.PhotoLibrary) { close(); gallery = !gallery }; MenuRow("Refresh", Icons.Rounded.Refresh) { close(); reload() }; HorizontalDivider(color = deck.line)
                Order.entries.forEach { o -> MenuRow("Sort: ${o.label.lowercase()}", checked = order == o) { close(); order = o; prefs.edit().putInt("order", o.ordinal).apply() } }; HorizontalDivider(color = deck.line); MenuRow("Show hidden files", checked = hidden) { close(); hidden = !hidden; prefs.edit().putBoolean("hidden", hidden).apply() } } } }
        if (root != null) Crumbs(root!!, path) { r, p -> go(r, p) }
        if (searching) SearchBox(query, { query = it; if (it.isBlank()) hits = null }, Modifier.fillMaxWidth().padding(horizontal = sidePadding, vertical = 6.dp), "File name in this folder and below", onEnter = ::search)
        clip?.let { c -> Row(Modifier.padding(horizontal = sidePadding, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(deck.accentSoft).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) { Text("${if (c.cut) "Move" else "Copy"} ${if (c.paths.size == 1) c.paths[0].substringAfterLast('/') else "${c.paths.size} items"}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis); GhostButton("Paste here", Icons.Rounded.ContentPaste, enabled = root != null) { paste() }; IconBtn(Icons.Rounded.Close, "Cancel") { clip = null } } }
        Box(Modifier.weight(1f)) { val state = hits ?: listing.state
            if (root == null) roots.Show { l -> ScrollList(gap = 10.dp) { items(l.size, { l[it].name }) { i -> val r = l[i]; Panel(Modifier.fillMaxWidth(), onClick = { go(r.name, "") }, padding = PaddingValues(15.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Icon(if (r.name == "Home") Icons.Rounded.Home else if (r.info == "extra folder") Icons.Rounded.FolderSpecial else Icons.Rounded.Storage, null, Modifier.size(24.dp), tint = deck.accent); Spacer(Modifier.width(15.dp))
                Column(Modifier.weight(1f)) { Title(if (r.name == "/") "Whole server" else r.name); if (r.info.isNotBlank()) Small(r.info, maxLines = 1); if (r.percent >= 0) { Spacer(Modifier.height(9.dp)); Bar(r.percent) } }; Spacer(Modifier.width(8.dp)); Icon(Icons.Rounded.ChevronRight, null, tint = deck.faint) } } } } }
            else if (state is Load.Loading) Loading() else if (state is Load.Err) Box(Modifier.padding(sidePadding)) { ErrorBox(state.message) { if (hits != null) search() else listing.reload(false) } }
            else if (gallery && hits == null) GalleryView(b, root!!, entries.filter { !it.isDir && isImage(it.name) })
            else if (entries.isEmpty()) Empty(if (hits != null) Icons.Rounded.SearchOff else Icons.Rounded.FolderOpen, if (hits != null) "Nothing found" else "This folder is empty", if (hits != null) "No file name here contains “$query”." else "Upload a file with the button at the top.")
            else LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = 6.dp, end = 6.dp, bottom = 24.dp)) { items(entries.size, { entries[it].path }) { i -> val e = entries[i]; val on = e.path in sel
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) deck.accentSoft else androidx.compose.ui.graphics.Color.Transparent).combinedClickable(onLongClickLabel = "Select", onLongClick = { if (on) sel.remove(e.path) else sel.add(e.path) }) { if (sel.isNotEmpty()) { if (on) sel.remove(e.path) else sel.add(e.path) } else openEntry(e) }.heightIn(min = 60.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (on) Icons.Rounded.CheckCircle else fileIcon(e), if (on) "Selected" else null, Modifier.size(25.dp), tint = if (on || e.isDir) deck.accent else deck.muted); Spacer(Modifier.width(15.dp))
                    Column(Modifier.weight(1f)) { Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis); Small(if (hits != null) "/" + e.path.substringBeforeLast('/', "") else listOfNotNull(if (e.isDir) null else Fmt.bytes(e.size), Fmt.date((e.mtime * 1000).toLong())).joinToString(" · "), maxLines = 1) }
                    if (sel.isEmpty()) MenuBtn(Icons.Rounded.MoreVert) { close ->
                        if (!e.isDir) { MenuRow("Open in another app", Icons.Rounded.OpenInNew) { close(); hand(e, false) }; MenuRow("Share", Icons.Rounded.Share) { close(); hand(e, true) } }
                        MenuRow(if (e.isDir) "Download as .tar.gz" else "Download", Icons.Rounded.Download) { close(); download(e) }; MenuRow("Rename", Icons.Rounded.Edit) { close(); dialog = "rename" to e }; MenuRow("Copy", Icons.Rounded.ContentCopy) { close(); clip = Clip(root!!, listOf(e.path), false) }; MenuRow("Move", Icons.Rounded.ContentCut) { close(); clip = Clip(root!!, listOf(e.path), true) }; MenuRow("Delete", Icons.Rounded.DeleteOutline, danger = true) { close(); dialog = "delete" to e }
                    } else Spacer(Modifier.width(14.dp))
                } } }
        }
        hub.transfers.items.forEach { t -> Row(Modifier.fillMaxWidth().background(deck.card).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) { Icon(if (t.upload) Icons.Rounded.Upload else Icons.Rounded.Download, null, Modifier.size(18.dp), tint = deck.accent); Spacer(Modifier.width(11.dp)); Column(Modifier.weight(1f)) { Small(t.name + if (t.total > 0) " · ${Fmt.bytes(t.done)} of ${Fmt.bytes(t.total)}" else "", maxLines = 1); Spacer(Modifier.height(5.dp)); if (t.total > 0) Bar(t.done * 100.0 / t.total, color = deck.accent, height = 5.dp) else LinearProgressIndicator(Modifier.fillMaxWidth().height(5.dp), color = deck.accent, trackColor = deck.line) }; IconBtn(Icons.Rounded.Close, "Stop") { t.cancel() } } }
    } }

    val d = dialog
    when (d?.first) {
        "delete" -> { val l = d.second?.let { listOf(it) } ?: entries.filter { it.path in sel }; if (l.isEmpty()) dialog = null else ConfirmDialog(if (l.size == 1) "Delete ${l[0].name}?" else "Delete ${l.size} items?", "This is removed from your server for good; there is no recycle bin." + if (l.any { it.isDir }) " Everything inside the folder${if (l.size > 1) "s" else ""} goes too." else "", "Delete", true, onYes = { val r = root!!; sel.clear(); act("Deleted") { l.forEach { b.delete(r, it.path) }; null } }, onDismiss = { dialog = null }) }
        "mkdir" -> InputDialog("New folder", "Name", "", "Create", { n -> val r = root!!; val p = path; if ('/' in n) host.toasts.show("A name cannot contain “/”.", true) else { reveal = inside(n); act("Folder made") { b.mkdir(r, if (p.isEmpty()) n else "$p/$n"); null } } }, { dialog = null })
        "newfile" -> InputDialog("New text file", "Name", "", "Create", { n -> val r = root!!; val p = path; if ('/' in n) host.toasts.show("A name cannot contain “/”.", true) else if (listing.state.orNull?.entries?.any { it.name == n } == true) host.toasts.show("A file with that name already exists.", true) else { reveal = inside(n); act(null) { val tmp = File.createTempFile("new", null, ctx.cacheDir); try { b.upload(r, p, n, tmp) } finally { tmp.delete() }; open = FileEntry(n, if (p.isEmpty()) n else "$p/$n"); null } } }, { dialog = null })
        "rename" -> { val e = d.second!!; InputDialog("Rename", "New name", e.name, "Rename", { n -> val r = root!!; if ('/' in n) host.toasts.show("A name cannot contain “/”.", true) else if (n != e.name) { reveal = inside(n); act("Renamed") { b.rename(r, e.path, n); null } } }, { dialog = null }) }
    }
    replace?.let { l -> val have = listing.state.orNull?.entries.orEmpty().map { it.name }.toSet(); val same = l.filter { it.second.first in have }; ConfirmDialog("Replace ${if (same.size == 1) same[0].second.first else "${same.size} files"}?", "${if (same.size == 1) "This file already exists" else "These files already exist"} in this folder on your server. The old version is overwritten.", "Replace", true, onYes = { upload(l) }, onDismiss = { replace = null }) }
    other?.let { e -> DeckDialog(e.name, { other = null }, buttons = { OutlineButton("Download", Icons.Rounded.Download) { other = null; download(e) }; PrimaryButton("Open in another app", Icons.Rounded.OpenInNew) { other = null; hand(e, false) } }) { Muted("${Fmt.bytes(e.size)}. ServerDeck cannot show this kind of file itself.") } }
    photo?.let { e -> val l = entries.filter { !it.isDir && isImage(it.name) }; PhotoViewer(b, root!!, l, l.indexOfFirst { it.path == e.path }.coerceAtLeast(0), { hand(it, true) }) { photo = null } }
}

@Composable
private fun Crumbs(root: String, path: String, go: (String?, String) -> Unit) { val s = rememberScrollState(); LaunchedEffect(path) { s.scrollTo(s.maxValue) }
    Row(Modifier.fillMaxWidth().horizontalScroll(s).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        @Composable fun Part(t: String, last: Boolean, f: () -> Unit) = Text(t, Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !last, onClick = f).padding(horizontal = 8.dp, vertical = 9.dp), color = if (last) deck.text else deck.muted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        val parts = path.split('/').filter { it.isNotEmpty() }; Part("Files", false) { go(null, "") }; Icon(Icons.Rounded.ChevronRight, null, Modifier.size(14.dp), tint = deck.faint); Part(if (root == "/") "Whole server" else root, parts.isEmpty()) { go(root, "") }
        parts.forEachIndexed { i, p -> Icon(Icons.Rounded.ChevronRight, null, Modifier.size(14.dp), tint = deck.faint); Part(p, i == parts.size - 1) { go(root, parts.take(i + 1).joinToString("/")) } }
    } }

private fun nameAndSize(ctx: Context, u: Uri): Pair<String, Long> = runCatching { ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst()) (c.getString(0) ?: "upload") to (if (c.isNull(1)) -1L else c.getLong(1)) else null } }.getOrNull() ?: ((u.lastPathSegment?.substringAfterLast('/') ?: "upload") to -1L)
