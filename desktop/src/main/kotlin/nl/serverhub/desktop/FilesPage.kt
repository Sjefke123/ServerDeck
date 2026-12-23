package nl.serverhub.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.serverapi.*
import java.io.File
import java.net.URI

private val IMAGES = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "ico"); private val VIDEO = setOf("mp4", "mkv", "mov", "avi", "webm"); private val AUDIO = setOf("mp3", "flac", "ogg", "wav", "m4a"); private val ARCHIVE = setOf("zip", "gz", "tgz", "tar", "xz", "7z", "rar", "bz2", "zst"); private val CODE = setOf("yml", "yaml", "json", "conf", "ini", "sh", "py", "js", "ts", "kt", "html", "css", "xml", "toml", "env", "service", "php", "sql", "lua")
private val String.ext get() = substringAfterLast('.', "").lowercase()
private fun iconOf(e: FileEntry): ImageVector = when { e.isDir -> if (e.link) Icons.Rounded.DriveFileMove else Icons.Rounded.Folder; e.name.ext in IMAGES -> Icons.Rounded.Image; e.name.ext in VIDEO -> Icons.Rounded.Movie; e.name.ext in AUDIO -> Icons.Rounded.MusicNote; e.name.ext in ARCHIVE -> Icons.Rounded.FolderZip; e.name.ext in CODE -> Icons.Rounded.Code; e.name.ext == "pdf" -> Icons.Rounded.PictureAsPdf; else -> Icons.Rounded.InsertDriveFile }

private class Transfer(val name: String, val total: Long) { var done by mutableStateOf(0L); var job: Job? = null }
private data class Clip(val root: String, val paths: List<String>, val cut: Boolean)

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun FilesPage(conn: Conn) {
    val app = LocalApp.current; val window = LocalWindowInfo.current; val scope = rememberCoroutineScope(); val b = conn.backend; val roots = rememberLoader(conn) { b.fileRoots() }
    var root by remember { mutableStateOf("Home") }; var path by remember { mutableStateOf("") }; val back = remember { mutableStateListOf<Pair<String, String>>() }; var version by remember { mutableStateOf(0) }
    val sel = remember { mutableStateListOf<String>() }; var anchor by remember { mutableStateOf<Int?>(null) }; var clip by remember { mutableStateOf<Clip?>(null) }; val transfers = remember { mutableStateListOf<Transfer>() }
    var sort by remember { mutableStateOf(0) }; var desc by remember { mutableStateOf(false) }; var query by remember { mutableStateOf("") }; var hits by remember { mutableStateOf<Load<List<FileEntry>>?>(null) }
    var dialog by remember { mutableStateOf<Pair<String, FileEntry?>?>(null) }; var open by remember { mutableStateOf<FileEntry?>(null) }; var replace by remember { mutableStateOf<List<File>?>(null) }; var dropping by remember { mutableStateOf(false) }
    val listing = rememberLoader(conn, root, path) { b.list(root, path) }; val list = rememberLazyListState(); val focus = remember { FocusRequester() }
    fun go(r: String, p: String, remember: Boolean = true) { if (remember && (r != root || p != path)) back.add(root to path); root = r; path = p; sel.clear(); anchor = null; query = ""; hits = null }
    LaunchedEffect(version) { if (version > 0) listing.reload(true) }
    LaunchedEffect(root, path) { list.scrollToItem(0) }
    LaunchedEffect(app.intent, roots.state) { val i = app.intent as? AppState.Intent.OpenFolder; val r = roots.state.orNull; if (i != null && r != null) { r.filter { i.path == it.path || i.path.startsWith(it.path.trimEnd('/') + "/") }.maxByOrNull { it.path.length }?.let { go(it.name, i.path.removePrefix(it.path.trimEnd('/')).trimStart('/')) }; app.intent = null } }
    val entries = remember(listing.state, sort, desc, app.prefs.filesHidden, hits) {
        val src = hits?.orNull ?: listing.state.orNull?.entries.orEmpty().filter { app.prefs.filesHidden || !it.name.startsWith(".") }
        val c: Comparator<FileEntry> = when (sort) { 1 -> compareBy { it.size }; 2 -> compareBy { it.mtime }; else -> compareBy(nl.serverhub.app.ssh.NaturalOrder) { it.name } }
        src.sortedWith(compareByDescending<FileEntry> { it.isDir }.then(if (desc) c.reversed() else c))
    }
    fun done() { version++ }
    fun act(msg: String?, f: suspend () -> String?) = scope.act(app.toasts, msg, ::done, f)
    fun transfer(name: String, size: Long, f: suspend (Transfer) -> Unit) { val t = Transfer(name, size); transfers.add(t); t.job = scope.launch { try { f(t) } catch (e: CancellationException) { throw e } catch (e: Exception) { app.toasts.show("$name: ${friendly(e)}", true) } finally { transfers.remove(t); done() } } }
    fun upload(files: List<File>) { val r = root; val p = path; files.forEach { f -> if (f.isDirectory) app.toasts.show("${f.name} is a folder. Zip it first, or upload the files inside.", true) else transfer(f.name, f.length()) { t -> b.upload(r, p, f.name, f) { n -> t.done = n }; app.toasts.show("${f.name} uploaded") } } }
    fun offer(files: List<File>) { if (files.isEmpty()) return; val have = listing.state.orNull?.entries.orEmpty().map { it.name }.toSet(); if (files.any { it.name in have }) replace = files else upload(files) }
    fun download(e: FileEntry) { val r = root; if (e.isDir) pickFile("Save folder as archive", true, "${e.name}.tar.gz")?.let { f -> transfer(f.name, -1) { b.downloadFolder(r, e.path, f); app.toasts.show("Saved as ${f.name}") } } else pickFile("Save as", true, e.name)?.let { f -> transfer(e.name, e.size) { t -> b.download(r, e.path, f) { n -> t.done = n }; app.toasts.show("Saved as ${f.name}") } } }
    fun paste() { val c = clip ?: return; val p = path; if (c.root != root) { app.toasts.show("Copying between different disks works through Home or the disk “/”. Open both folders there.", true); return }; if (c.cut) clip = null; act(if (c.paths.size == 1) (if (c.cut) "Moved" else "Copied") else "${c.paths.size} items ${if (c.cut) "moved" else "copied"}") { c.paths.forEach { x -> if (c.cut) b.move(root, x, p) else b.copy(root, x, p) }; null } }
    fun openEntry(e: FileEntry) { if (e.isDir) go(root, e.path) else open = e }
    val selected = entries.filter { it.path in sel }
    val drop = remember { object : DragAndDropTarget { override fun onDrop(event: DragAndDropEvent): Boolean { dropping = false; val d = event.dragData(); if (d is DragData.FilesList) { offer(d.readFiles().mapNotNull { runCatching { File(URI(it)) }.getOrNull() }); return true }; return false }; override fun onEntered(event: DragAndDropEvent) { dropping = true }; override fun onExited(event: DragAndDropEvent) { dropping = false }; override fun onEnded(event: DragAndDropEvent) { dropping = false } } }
    Column(Modifier.fillMaxSize().onPreviewKeyEvent { e -> if (e.type != KeyEventType.KeyDown || open != null || dialog != null) false else { val c = if (isMac) e.isMetaPressed else e.isCtrlPressed; when { e.key == Key.F5 -> { done(); true }; e.key == Key.F2 && selected.size == 1 -> { dialog = "rename" to selected[0]; true }; e.key == Key.Delete && selected.isNotEmpty() && query.isEmpty() -> { dialog = "delete" to null; true }; c && e.key == Key.C && selected.isNotEmpty() -> { clip = Clip(root, selected.map { it.path }, false); app.toasts.show("${selected.size} copied. Go to a folder and paste."); true }; c && e.key == Key.X && selected.isNotEmpty() -> { clip = Clip(root, selected.map { it.path }, true); true }; c && e.key == Key.V && clip != null && query.isEmpty() -> { paste(); true }; e.isAltPressed && e.key == Key.DirectionLeft && back.isNotEmpty() -> { val (r, p) = back.removeAt(back.size - 1); go(r, p, false); true }; else -> false } } }) {
        PageHeader("Files", null) {
            SearchBox(query, { query = it; if (it.isBlank()) hits = null }, Modifier.width(220.dp), "Search in this folder") { if (query.isNotBlank()) { hits = Load.Loading; val q = query; scope.launch { hits = try { Load.Ok(b.search(root, path, q)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Load.Err(friendly(e)) } } } }
            if (clip != null) OutlineButton("Paste ${clip!!.paths.size}", Icons.Rounded.ContentPaste) { paste() }
            OutlineButton("New folder", Icons.Rounded.CreateNewFolder) { dialog = "mkdir" to null }; PrimaryButton("Upload", Icons.Rounded.UploadFile) { offer(pickFiles("Choose files to upload")) }
            MenuBtn { close -> MenuRow("New text file", Icons.Rounded.NoteAdd) { close(); dialog = "newfile" to null }; MenuRow("Show hidden files", checked = app.prefs.filesHidden) { app.prefs.filesHidden = !app.prefs.filesHidden }; MenuRow("Refresh", Icons.Rounded.Refresh) { close(); done() } }
        }
        Row(Modifier.weight(1f)) {
            Column(Modifier.width(210.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 6.dp)) { roots.Show { l -> l.forEach { r -> RowItem(selected = r.name == root, onClick = { go(r.name, "") }) { Icon(if (r.name == "Home") Icons.Rounded.Home else if (r.info == "extra folder") Icons.Rounded.FolderSpecial else Icons.Rounded.Storage, null, Modifier.size(18.dp), tint = if (r.name == root) deck.accent else deck.muted); Spacer(Modifier.width(10.dp)); Column(Modifier.weight(1f)) { Text(if (r.path == "/") "Whole server" else r.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis); if (r.percent >= 0) { Spacer(Modifier.height(4.dp)); Bar(r.percent, height = 4.dp) } } } } } }
            Column(Modifier.weight(1f).fillMaxHeight().padding(end = 22.dp)) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).height(38.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(Icons.Rounded.ArrowBack, "Back", back.isNotEmpty()) { val (r, p) = back.removeAt(back.size - 1); go(r, p, false) }; IconBtn(Icons.Rounded.ArrowUpward, "Up", path.isNotEmpty()) { go(root, path.substringBeforeLast('/', "")) }; Spacer(Modifier.width(6.dp))
                    GhostButton(if (root == "/") "Whole server" else root) { go(root, "") }; val parts = path.split('/').filter { it.isNotEmpty() }; parts.forEachIndexed { i, p -> Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp), tint = deck.faint); GhostButton(p) { go(root, parts.take(i + 1).joinToString("/")) } }
                }
                @Composable fun Head(t: String, i: Int, m: Modifier) = Row(m.clip(RoundedCornerShape(6.dp)).clickable { if (sort == i) desc = !desc else { sort = i; desc = i > 0 } }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) { Text(t, color = deck.faint, style = MaterialTheme.typography.labelMedium); if (sort == i) Icon(if (desc) Icons.Rounded.ArrowDropDown else Icons.Rounded.ArrowDropUp, null, Modifier.size(16.dp), tint = deck.faint) }
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 26.dp, top = 4.dp, bottom = 6.dp)) { Head("Name", 0, Modifier.weight(1f)); Head("Size", 1, Modifier.width(100.dp)); Head("Changed", 2, Modifier.width(166.dp)); Spacer(Modifier.width(34.dp)) }
                Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (dropping) deck.accentSoft else deck.card).border(1.dp, if (dropping) deck.accent else deck.line, RoundedCornerShape(14.dp)).padding(6.dp).focusRequester(focus).focusable().dragAndDropTarget({ true }, drop)) {
                    val state = hits ?: listing.state
                    when { state is Load.Loading -> Loading(); state is Load.Err -> ErrorBox(state.message) { if (hits != null) hits = null else listing.reload(false) }; entries.isEmpty() -> Empty(if (hits != null) Icons.Rounded.SearchOff else Icons.Rounded.FolderOpen, if (hits != null) "Nothing found" else "This folder is empty", if (hits != null) "No file name in this folder contains “$query”." else "Drag files here to upload them.")
                        else -> { LazyColumn(Modifier.fillMaxSize().padding(end = 10.dp), list) { items(entries.size, { entries[it].path }) { i -> val e = entries[i]; val on = e.path in sel; var last by remember { mutableStateOf(0L) }
                            fun click() { val now = System.currentTimeMillis(); if (now - last < 380 && on) { last = 0; openEntry(e) } else { last = now; val k = window.keyboardModifiers; if (k.isShiftPressed && anchor != null) { sel.clear(); (minOf(anchor!!, i)..maxOf(anchor!!, i)).forEach { sel.add(entries[it].path) } } else if (k.isCtrlPressed || k.isMetaPressed) { if (on) sel.remove(e.path) else sel.add(e.path); anchor = i } else { sel.clear(); sel.add(e.path); anchor = i } }; runCatching { focus.requestFocus() } }
                            ContextMenuArea({ if (!on) { sel.clear(); sel.add(e.path) }; listOf(ContextMenuItem("Open") { openEntry(e) }, ContextMenuItem("Download") { download(e) }, ContextMenuItem("Copy") { clip = Clip(root, sel.toList(), false) }, ContextMenuItem("Cut") { clip = Clip(root, sel.toList(), true) }, ContextMenuItem("Rename") { dialog = "rename" to e }, ContextMenuItem("Delete") { dialog = "delete" to null }) }) {
                                RowItem(selected = on, onClick = ::click) {
                                    Icon(iconOf(e), null, Modifier.size(20.dp), tint = if (e.isDir) deck.accent else deck.muted); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis); if (hits != null) Small(e.path.substringBeforeLast('/', ""), maxLines = 1) }
                                    Text(if (e.isDir) "" else Fmt.bytes(e.size), Modifier.width(100.dp), color = deck.muted); Text(Fmt.date((e.mtime * 1000).toLong()), Modifier.width(166.dp), color = deck.muted, maxLines = 1)
                                    MenuBtn { close -> MenuRow("Open", if (e.isDir) Icons.Rounded.FolderOpen else Icons.Rounded.OpenInNew) { close(); openEntry(e) }; MenuRow(if (e.isDir) "Download as .tar.gz" else "Download", Icons.Rounded.Download) { close(); download(e) }; MenuRow("Copy", Icons.Rounded.ContentCopy) { close(); clip = Clip(root, listOf(e.path), false); app.toasts.show("Copied. Go to a folder and paste.") }; MenuRow("Move", Icons.Rounded.ContentCut) { close(); clip = Clip(root, listOf(e.path), true); app.toasts.show("Go to the new folder and paste.") }; MenuRow("Rename", Icons.Rounded.Edit) { close(); dialog = "rename" to e }; MenuRow("Delete", Icons.Rounded.DeleteOutline, danger = true) { close(); sel.clear(); sel.add(e.path); dialog = "delete" to null } }
                                }
                            }
                        } }; ScrollBar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd)) }
                    }
                }
                transfers.forEach { t -> Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.SwapVert, null, Modifier.size(17.dp), tint = deck.accent); Spacer(Modifier.width(9.dp)); Text(t.name, Modifier.width(200.dp), maxLines = 1, overflow = TextOverflow.Ellipsis); Box(Modifier.weight(1f)) { if (t.total > 0) Bar(t.done * 100.0 / t.total, color = deck.accent) else LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp), color = deck.accent, trackColor = deck.line) }; Spacer(Modifier.width(12.dp)); Small(if (t.total > 0) "${Fmt.bytes(t.done)} of ${Fmt.bytes(t.total)}" else "Busy…"); IconBtn(Icons.Rounded.Close, "Cancel", size = 28.dp) { t.job?.cancel() } } }
                Row(Modifier.padding(vertical = 10.dp)) { Small(if (selected.size > 1) "${selected.size} selected · ${Fmt.bytes(selected.sumOf { it.size })}" else if (hits != null) "${entries.size} found" else { val d = entries.count { it.isDir }; val f = entries.size - d; "$d ${if (d == 1) "folder" else "folders"}, $f ${if (f == 1) "file" else "files"}" }) }
            }
        }
    }
    when (dialog?.first) {
        "delete" -> { val n = selected; if (n.isEmpty()) dialog = null else ConfirmDialog(if (n.size == 1) "Delete ${n[0].name}?" else "Delete ${n.size} items?", "This is removed from your server for good; there is no recycle bin." + if (n.any { it.isDir }) " Everything inside the folder${if (n.size > 1) "s" else ""} goes too." else "", "Delete", true, onYes = { sel.clear(); act("Deleted") { n.forEach { b.delete(root, it.path) }; null } }, onDismiss = { dialog = null }) }
        "mkdir", "rename", "newfile" -> { val kind = dialog!!.first; val e = dialog!!.second; var name by remember(kind, e) { mutableStateOf(e?.name.orEmpty()) }
            fun ok() { val t = name.trim(); if (t.isEmpty() || '/' in t) return; dialog = null; val target = if (path.isEmpty()) t else "$path/$t"
                when (kind) { "mkdir" -> act("Folder made") { b.mkdir(root, target); null }; "rename" -> if (t != e!!.name) act("Renamed") { b.rename(root, e.path, t); null }; else -> if (listing.state.orNull?.entries?.any { it.name == t } == true) app.toasts.show("A file with that name already exists.", true) else { val tmp = File.createTempFile("serverdeck", ".txt"); scope.launch { try { b.upload(root, path, t, tmp); done(); open = FileEntry(t, target) } catch (x: CancellationException) { throw x } catch (x: Exception) { app.toasts.error(x) } finally { tmp.delete() } } } } }
            DeckDialog(when (kind) { "mkdir" -> "New folder"; "rename" -> "Rename ${e!!.name}"; else -> "New text file" }, { dialog = null }, 420.dp, buttons = { OutlineButton("Cancel") { dialog = null }; PrimaryButton(if (kind == "rename") "Rename" else "Create", enabled = name.isNotBlank() && '/' !in name, onClick = ::ok) }) { Field("Name", name, { name = it }, onEnter = ::ok) } }
    }
    replace?.let { f -> val have = listing.state.orNull?.entries.orEmpty().map { it.name }.toSet(); val same = f.filter { it.name in have }; ConfirmDialog("Replace ${if (same.size == 1) same[0].name else "${same.size} files"}?", "${if (same.size == 1) "This file already exists" else "These files already exist"} in this folder on your server. The old version is overwritten.", "Replace", true, onYes = { upload(f) }, onDismiss = { replace = null }) }
    open?.let { e -> Viewer(conn, root, e, { download(e) }) { open = null; done() } }
}
/** Bekijken (afbeeldingen) en bewerken (tekst). */
@Composable
private fun Viewer(conn: Conn, root: String, e: FileEntry, onDownload: () -> Unit, onClose: () -> Unit) {
    val app = LocalApp.current; val scope = rememberCoroutineScope()
    if (e.name.ext in IMAGES && e.size < 60_000_000) {
        val img = rememberLoader(e.path) { val f = File.createTempFile("serverdeck", ".img"); try { conn.backend.download(root, e.path, f); withContext(Dispatchers.Default) { org.jetbrains.skia.Image.makeFromEncoded(f.readBytes()).toComposeImageBitmap() } } finally { f.delete() } }
        DeckDialog(e.name, onClose, 1000.dp, buttons = { img.state.orNull?.let { i: ImageBitmap -> Small("${i.width} × ${i.height} · ${Fmt.bytes(e.size)}"); Spacer(Modifier.weight(1f)) }; OutlineButton("Download", Icons.Rounded.Download, onClick = onDownload); PrimaryButton("Close", onClick = onClose) }) { Box(Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 640.dp), contentAlignment = Alignment.Center) { img.Show { Image(it, e.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } } }
        return
    }
    if (e.name.ext in VIDEO + AUDIO + ARCHIVE || e.name.ext == "pdf") { DeckDialog(e.name, onClose, buttons = { OutlineButton("Close", onClick = onClose); PrimaryButton("Download", Icons.Rounded.Download) { onDownload(); onClose() } }) { Muted("${Fmt.bytes(e.size)}. This kind of file cannot be shown here. Download it to open it on your computer.") }; return }
    var file by remember { mutableStateOf<Load<TextFile>>(Load.Loading) }; var text by remember { mutableStateOf(TextFieldValue("")) }; var saving by remember { mutableStateOf(false) }; var leave by remember { mutableStateOf(false) }
    LaunchedEffect(e.path) { file = try { Load.Ok(conn.backend.readText(root, e.path)).also { text = TextFieldValue(it.value.text, TextRange.Zero) } } catch (x: CancellationException) { throw x } catch (x: Exception) { Load.Err(friendly(x)) } }
    val f = file.orNull; val dirty = f != null && text.text != f.text
    fun save() { if (f == null || !dirty || saving) return; saving = true; val t = text.text; scope.launch { try { file = Load.Ok(conn.backend.writeText(root, e.path, f, t)); app.toasts.show("${e.name} saved") } catch (x: CancellationException) { throw x } catch (x: Exception) { app.toasts.error(x) }; saving = false } }
    DeckDialog(e.name + if (dirty) " •" else "", { if (dirty) leave = true else onClose() }, 1000.dp, buttons = { if (f != null) { Small("${text.text.count { it == '\n' } + 1} lines · ${Fmt.bytes(f.size)}" + if (f.admin) " · opened with administrator rights" else ""); Spacer(Modifier.weight(1f)) }; OutlineButton("Download", Icons.Rounded.Download, onClick = onDownload); if (f != null) PrimaryButton("Save", Icons.Rounded.Save, enabled = dirty, busy = saving) { save() } }) {
        when (val x = file) { is Load.Loading -> Loading(); is Load.Err -> ErrorBox(x.message); is Load.Ok -> { val v = rememberScrollState(); val shape = RoundedCornerShape(12.dp)
            Box(Modifier.fillMaxWidth().height(560.dp).clip(shape).background(deck.terminal).border(1.dp, deck.line, shape).onPreviewKeyEvent { k -> if (k.type == KeyEventType.KeyDown && (k.isCtrlPressed || k.isMetaPressed) && k.key == Key.S) { save(); true } else false }) {
                BasicTextField(text, { text = it }, Modifier.fillMaxSize().verticalScroll(v).padding(16.dp), textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono, fontFeatureSettings = PLAIN, color = androidx.compose.ui.graphics.Color(0xFFDDE5E1)), cursorBrush = SolidColor(deck.accent)); ScrollBar(rememberScrollbarAdapter(v), Modifier.align(Alignment.CenterEnd)) } } }
    }
    if (leave) ConfirmDialog("Close without saving?", "Your changes to ${e.name} are lost.", "Close anyway", true, onYes = onClose, onDismiss = { leave = false })
}
