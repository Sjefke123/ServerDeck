package nl.serverhub.app.ssh

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.security.SecretStore
import nl.serverhub.app.ui.rememberActiveProfile
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*
import kotlin.math.roundToInt

@Composable
fun SshScreen(back: () -> Unit) {
    val hub = rememberHub(); val host = LocalHost.current; val profile by rememberActiveProfile(); val sessions by hub.ssh.sessions.collectAsState(); val clip = LocalClipboardManager.current; val scope = rememberCoroutineScope()
    var activeId by remember { mutableStateOf(hub.ssh.active) }; var other by remember { mutableStateOf(false) }; var keys by remember { mutableStateOf(false) }; var input by remember { mutableStateOf<TerminalInput?>(null) }
    val active = sessions.firstOrNull { it.id == activeId } ?: sessions.lastOrNull(); val target = profile?.let { hub.clients.sshTarget(it) }
    fun choose(id: String) { activeId = id; hub.ssh.active = id }
    fun open() { val t = target; if (t != null) choose(hub.ssh.open(t).id) else other = true }
    fun zoom(d: Int) { scope.launch { hub.store.settings.update { it.copy(terminalFontSize = (it.terminalFontSize + d).coerceIn(7, 28)) } } }
    // direct verbinden: daar tik je op "Terminal" voor
    LaunchedEffect(target != null) { if (hub.ssh.sessions.value.isEmpty() && target != null) open() }
    Column(Modifier.fillMaxSize().background(deck.terminal)) {
        Row(Modifier.fillMaxWidth().background(deck.sidebar).height(48.dp).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Icons.Rounded.ArrowBack, "Back", size = 48.dp) { input?.hideKeyboard(); back() }
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { sessions.forEach { s -> key(s.id) { SessionTab(s, hub.ssh.titles[s.id] ?: s.target.label, s.id == active?.id, { choose(s.id) }) { hub.ssh.close(s.id) } } } }
            IconBtn(Icons.Rounded.Add, "New terminal") { open() }
            MenuBtn(Icons.Rounded.MoreVert) { close ->
                if (active != null) { MenuRow("Copy everything", Icons.Rounded.ContentCopy) { close(); copyText(clip, active.vt.plainText().trimEnd()); host.toasts.show("Copied") }; MenuRow("Larger text", Icons.Rounded.ZoomIn) { zoom(1) }; MenuRow("Smaller text", Icons.Rounded.ZoomOut) { zoom(-1) }; MenuRow("Connect again", Icons.Rounded.Refresh) { close(); active.connect() }; HorizontalDivider(color = deck.line) }
                MenuRow("Use another login", Icons.Rounded.Dns) { close(); other = true }; MenuRow("SSH keys", Icons.Rounded.Key) { close(); keys = true }
            }
        }
        if (active == null) Box(Modifier.weight(1f).background(MaterialTheme.colorScheme.background)) { Empty(Icons.Rounded.Terminal, "No terminal open", "In a terminal you type commands on your server.") { PrimaryButton(if (target != null) "Connect to ${profile?.name}" else "Connect", Icons.Rounded.Terminal) { open() } } }
        else key(active.id) { Terminal(active) { input = it } }
    }
    if (other) OtherLogin(profile, { other = false }) { t -> choose(hub.ssh.open(t, t.label).id); other = false }
    if (keys) KeysDialog { keys = false }
}

@Composable
private fun SessionTab(s: SshSession, title: String, on: Boolean, onClick: () -> Unit, onClose: () -> Unit) {
    val st by s.state.collectAsState(); val shape = RoundedCornerShape(10.dp)
    Row(Modifier.height(36.dp).clip(shape).background(if (on) deck.cardHover else Color.Transparent).clickable(onClick = onClick).padding(start = 11.dp, end = if (on) 0.dp else 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(when (st) { is SshState.Connected -> deck.ok; is SshState.Connecting -> deck.warn; else -> deck.bad }, 7.dp); Spacer(Modifier.width(8.dp)); Text(title, color = if (on) deck.text else deck.muted, style = MaterialTheme.typography.labelLarge, maxLines = 1); if (on) IconBtn(Icons.Rounded.Close, "Close this terminal", size = 36.dp, onClick = onClose)
    }
}

@Composable
private fun ColumnScope.Terminal(s: SshSession, onInput: (TerminalInput?) -> Unit) {
    val hub = rememberHub(); val host = LocalHost.current; val scope = rememberCoroutineScope(); val state by s.state.collectAsState(); val tick by s.tick.collectAsState(); val snap = remember(tick) { s.vt.snapshot() }; val settings by hub.store.settings.flow.collectAsState(initial = null)
    val saved = (settings?.terminalFontSize ?: 12).toFloat(); var size by remember(saved) { mutableFloatStateOf(saved) }; val defBg = deck.terminal; val density = LocalDensity.current; val clip = LocalClipboardManager.current; val uri = LocalUriHandler.current; val haptic = LocalHapticFeedback.current; val hardKeys = LocalConfiguration.current.keyboard == android.content.res.Configuration.KEYBOARD_QWERTY
    val style = remember(size) { TextStyle(fontFamily = monoFont, fontSize = size.sp, lineHeight = (size * 1.32f).sp, color = TERMINAL_TEXT, platformStyle = plainTextStyle) }; val measurer = rememberTextMeasurer(); val cell = remember(size, density) { measurer.measure("MMMMMMMMMM", style).size.let { it.width / 10f to it.height.toFloat() } }
    val list = rememberLazyListState(); var follow by remember { mutableStateOf(true) }; var sel by remember { mutableStateOf<TermSel?>(null) }; var area by remember { mutableStateOf(0 to 0) }; var ctrl by remember { mutableStateOf(false) }; var alt by remember { mutableStateOf(false) }; var view by remember { mutableStateOf<TerminalInput?>(null) }
    val rows = remember(snap) { snap.scrollback + snap.screen }; val total = rows.size; val rowsNow by rememberUpdatedState(rows); val altNow by rememberUpdatedState(snap.alt); val cellNow by rememberUpdatedState(cell); val connected = state is SshState.Connected
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress to list.canScrollForward }.collect { (moving, more) -> if (moving) follow = !more else if (!more) follow = true } }
    LaunchedEffect(snap.version, area) { if (!snap.alt && follow && total > 0) list.scrollToItem(total - 1) }
    LaunchedEffect(area, cell) { if (area.first > 0) s.resize((area.first / cell.first).toInt().coerceIn(20, 500), (area.second / cell.second).toInt().coerceIn(4, 300)) }
    LaunchedEffect(connected) { if (connected) { delay(250); if (hardKeys) view?.requestFocus() else view?.showKeyboard() } }
    DisposableEffect(Unit) { onDispose { view?.hideKeyboard(); onInput(null) } }
    BackHandler(sel != null) { sel = null }
    fun send(x: String) { s.send(x); follow = true; sel = null }
    fun type(t: String) { val c = t.singleOrNull(); if (ctrl && c != null) { ctrl = false; Keys.ctrl(c)?.let { send(it) } } else if (alt) { alt = false; send("\u001B$t") } else send(t.replace("\r\n", "\r").replace('\n', '\r')) }
    fun copy() { sel?.let { copyText(clip, selectedText(rowsNow, it)); host.toasts.show("Copied"); sel = null } }
    fun paste() { clip.getText()?.text?.let { send(Keys.paste(it.replace("\r\n", "\n").replace('\n', '\r'), s.vt.bracketedPaste)) } }
    fun at(x: Float, y: Float): Pair<Int, Int> { val (w, h) = cellNow; val r = if (altNow) rowsNow.size - s.rows + (y / h).toInt() else list.firstVisibleItemIndex + ((y + list.firstVisibleItemScrollOffset) / h).toInt(); return r.coerceIn(0, (rowsNow.size - 1).coerceAtLeast(0)) to (x / w).toInt().coerceIn(0, s.cols - 1) }

    StateNotice(s, state)
    Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp).onSizeChanged { area = it.width to it.height }
        // twee vingers: tekst groter of kleiner
        .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); var changed = false
            do { val e = awaitPointerEvent(PointerEventPass.Initial); if (e.changes.count { it.pressed } >= 2) { val z = e.calculateZoom(); if (z != 1f) { size = (size * z).coerceIn(7f, 28f); changed = true }; e.changes.forEach { it.consume() } } } while (e.changes.any { it.pressed })
            if (changed) { val n = size.roundToInt(); size = n.toFloat(); scope.launch { hub.store.settings.update { it.copy(terminalFontSize = n) } } } } }
        .pointerInput(Unit) { detectTapGestures { if (sel != null) sel = null else view?.showKeyboard() } }
        // lang indrukken selecteert een woord, slepen maakt de selectie groter
        .pointerInput(Unit) { var from = 0 to 0; detectDragGesturesAfterLongPress(onDragStart = { p -> val (r, c) = at(p.x, p.y); val row = rowsNow.getOrNull(r) ?: return@detectDragGesturesAfterLongPress; val w = wordAt(row, c); haptic.performHapticFeedback(HapticFeedbackType.LongPress); from = r to w.first; sel = TermSel(r, w.first, r, w.last) }) { ch, _ -> val (r, c) = at(ch.position.x, ch.position.y); if (r != from.first || c != from.second) sel = TermSel(from.first, from.second, r, c); ch.consume() } }
        // in volledig-schermprogramma's (less, vim, htop) wordt vegen pijltjes omhoog of omlaag
        .then(if (!snap.alt) Modifier else Modifier.pointerInput(Unit) { var rest = 0f; detectVerticalDragGestures { ch, dy -> rest += dy; val h = cellNow.second; while (rest > h) { s.send(Keys.arrow('A', s.vt.appCursorKeys)); rest -= h }; while (rest < -h) { s.send(Keys.arrow('B', s.vt.appCursorKeys)); rest += h }; ch.consume() } })) {
        val rowH = with(density) { cell.second.toDp() }; val first = snap.scrollback.size; fun cursor(i: Int) = if (snap.cursor && i - first == snap.cy) snap.cx else -1
        @Composable fun Line(i: Int) = BasicText(remember(rows[i], cursor(i), sel) { renderRow(rows[i], cursor(i), TERMINAL_TEXT, defBg, sel?.range(i, rows[i].cp.size)) }, Modifier.fillMaxWidth().height(rowH), style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
        if (snap.alt) Column(Modifier.fillMaxSize()) { snap.screen.indices.forEach { Line(first + it) } } else LazyColumn(Modifier.fillMaxSize(), list) { items(total) { Line(it) } }
        // boven op de tekst: anders ziet een schermlezer het invoerveld niet
        AndroidView({ c -> TerminalInput(c).also { v -> v.onText = ::type; v.onKey = ::send; v.onCopy = ::copy; v.onPaste = ::paste; v.appCursorKeys = { s.vt.appCursorKeys }; view = v; onInput(v) } }, Modifier.size(1.dp))
        if (connected && s.vt.isBlank()) Small("Connected. Waiting for the server…", color = deck.faint)
        if (!follow && !snap.alt && sel == null) Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(RoundedCornerShape(50)).background(deck.cardHover).border(1.dp, deck.line, RoundedCornerShape(50))) { IconBtn(Icons.Rounded.KeyboardArrowDown, "To the end", tint = deck.text, size = 44.dp) { follow = true; scope.launch { list.scrollToItem((total - 1).coerceAtLeast(0)) } } }
        sel?.let { x -> val link = remember(x) { Regex("https?://[^\\s\"'<>]+").find(selectedText(rows, x))?.value }
            Row(Modifier.align(Alignment.TopCenter).clip(RoundedCornerShape(12.dp)).background(deck.cardHover).border(1.dp, deck.line, RoundedCornerShape(12.dp)).padding(horizontal = 4.dp)) { GhostButton("Copy", Icons.Rounded.ContentCopy) { copy() }; if (link != null) GhostButton("Open link", Icons.Rounded.OpenInNew) { sel = null; runCatching { uri.openUri(link) } }; GhostButton("Whole screen") { sel = if (snap.alt) TermSel(first, 0, total - 1, s.cols - 1) else TermSel(list.firstVisibleItemIndex, 0, total - 1, s.cols - 1) }; IconBtn(Icons.Rounded.Close, "Stop selecting") { sel = null } } }
    }
    KeyRows(connected, ctrl, alt, { ctrl = !ctrl; view?.requestFocus() }, { alt = !alt; view?.requestFocus() }, ::paste) { k -> val app = s.vt.appCursorKeys
        when (k) { "↑" -> send(arrow('A', ctrl, alt, app)); "↓" -> send(arrow('B', ctrl, alt, app)); "→" -> send(arrow('C', ctrl, alt, app)); "←" -> send(arrow('D', ctrl, alt, app)); "Home" -> send(Keys.home(app)); "End" -> send(Keys.end(app)); "PgUp" -> send(Keys.PGUP); "PgDn" -> send(Keys.PGDN); "Esc" -> send(Keys.ESC); "Tab" -> send(Keys.TAB); "⇧Tab" -> send(Keys.SHIFT_TAB); "^C" -> send("\u0003"); else -> type(k) }
        if (k in setOf("↑", "↓", "→", "←")) { ctrl = false; alt = false } }
}
private fun arrow(c: Char, ctrl: Boolean, alt: Boolean, app: Boolean) = if (ctrl || alt) "\u001B[1;${1 + (if (alt) 2 else 0) + (if (ctrl) 4 else 0)}$c" else Keys.arrow(c, app)

@Composable
private fun StateNotice(s: SshSession, state: SshState) {
    val hub = rememberHub(); val scope = rememberCoroutineScope()
    when (state) {
        is SshState.UnknownHost -> ConfirmDialog("Is this your server?", "You connect to ${state.hostPort} for the first time. This is its fingerprint:\n\n${state.type}\n${state.fingerprint}\n\nServerDeck remembers it and warns you if it ever changes.", "Yes, trust it", onYes = { s.connect(trustFingerprint = state.fingerprint) }, onDismiss = { if (s.state.value is SshState.UnknownHost) s.disconnect() })
        is SshState.HostKeyChanged -> Column(Modifier.padding(12.dp)) { ErrorBox("The key of ${state.hostPort} has changed. Someone may be pretending to be your server, or the server was installed again. The connection is blocked.\n\nExpected ${state.expected}\nReceived ${state.actual}"); GhostButton("My server was reinstalled: forget the old key", danger = true) { scope.launch { hub.ssh.forgetHost(state.hostPort); s.connect() } } }
        is SshState.Failed -> Box(Modifier.padding(12.dp)) { ErrorBox(state.message) { s.connect() } }
        is SshState.Idle -> Box(Modifier.padding(12.dp)) { InfoBox("Not connected.") { GhostButton("Connect") { s.connect() } } }
        is SshState.Connecting -> LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = deck.accent, trackColor = Color.Transparent)
        else -> {}
    }
}

private val KEYS = listOf(listOf("Esc", "Tab", "⇧Tab", "/", "Home", "↑", "End", "PgUp"), listOf("Ctrl", "Alt", "^C", "Paste", "←", "↓", "→", "PgDn"))
private val REPEATS = setOf("↑", "↓", "←", "→", "PgUp", "PgDn")
/** Toetsen die een telefoon niet heeft. Pijltjes herhalen zolang je ze vasthoudt. */
@Composable
private fun KeyRows(on: Boolean, ctrl: Boolean, alt: Boolean, onCtrl: () -> Unit, onAlt: () -> Unit, onPaste: () -> Unit, onKey: (String) -> Unit) = Column(Modifier.fillMaxWidth().background(deck.sidebar).padding(horizontal = 4.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val press by rememberUpdatedState(onKey); val scope = rememberCoroutineScope(); val view = LocalView.current
    KEYS.forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { row.forEach { k -> val lit = (k == "Ctrl" && ctrl) || (k == "Alt" && alt); var down by remember { mutableStateOf(false) }
        fun hit() { view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); when (k) { "Ctrl" -> onCtrl(); "Alt" -> onAlt(); "Paste" -> onPaste(); else -> press(k) } }
        Box(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(8.dp)).background(if (lit) deck.accent else if (down) deck.lineStrong else deck.cardHover).semantics { role = Role.Button; contentDescription = k }
            .pointerInput(on, k) { if (on) detectTapGestures(onPress = { down = true; val again = if (k in REPEATS) scope.launch { hit(); delay(380); while (true) { press(k); delay(55) } } else null; val up = tryAwaitRelease(); again?.cancel(); down = false; if (up && again == null) hit() }) }, contentAlignment = Alignment.Center) {
            if (k == "Paste") Icon(Icons.Rounded.ContentPaste, null, Modifier.size(17.dp), tint = if (on) deck.text else deck.faint) else Text(k, color = if (!on) deck.faint else if (lit) deck.onAccent else deck.text, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
        }
    } } }
}

@Composable
private fun OtherLogin(profile: ServerProfile?, onDismiss: () -> Unit, onConnect: (SshTarget) -> Unit) {
    val hub = rememberHub(); val keys by hub.store.sshKeys.flow.collectAsState(initial = emptyList())
    var host by remember { mutableStateOf(profile?.sshHost.orEmpty()) }; var port by remember { mutableStateOf("${profile?.sshPort ?: 22}") }; var user by remember { mutableStateOf("") }; var useKey by remember { mutableStateOf(false) }; var keyId by remember { mutableStateOf<String?>(null) }; var pw by remember { mutableStateOf("") }
    val ok = host.isNotBlank() && user.isNotBlank() && if (useKey) keyId != null else pw.isNotEmpty()
    fun go() { val h = host.trim(); val u = user.trim(); val k = keys.firstOrNull { it.id == keyId }.takeIf { useKey }; onConnect(SshTarget(h, port.toIntOrNull() ?: 22, u, pw.takeIf { !useKey }, k?.let { hub.secrets.get(SecretStore.sshPrivateKey(it.id)) }, k?.let { hub.secrets.get(SecretStore.sshPassphrase(it.id)) }, "$u@$h")) }
    DeckDialog("Terminal with another login", onDismiss, buttons = { OutlineButton("Cancel", onClick = onDismiss); PrimaryButton("Connect", enabled = ok, onClick = ::go) }) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Field("Address", host, { host = it }, Modifier.weight(1f)); Field("Port", port, { port = it.filter(Char::isDigit).take(5) }, Modifier.width(84.dp), keyboard = KeyboardType.Number) }
        Field("User name", user, { user = it }, placeholder = "for example root")
        if (keys.isNotEmpty()) Segments(listOf("Password", "SSH key"), if (useKey) 1 else 0) { useKey = it == 1 }
        if (useKey) Column { keys.forEach { k -> CheckRow(k.name, keyId == k.id) { keyId = k.id } } } else Field("Password", pw, { pw = it }, secret = true, hint = "Only used for this terminal; it is not saved.")
    }
}

@Composable
fun KeysDialog(onDismiss: () -> Unit) {
    val hub = rememberHub(); val host = LocalHost.current; val scope = rememberCoroutineScope(); val clip = LocalClipboardManager.current; val keys by hub.store.sshKeys.flow.collectAsState(initial = emptyList())
    var name by remember { mutableStateOf("") }; var pem by remember { mutableStateOf("") }; var pass by remember { mutableStateOf("") }; var import by remember { mutableStateOf(false) }; var error by remember { mutableStateOf<String?>(null) }; var remove by remember { mutableStateOf<String?>(null) }
    fun run(f: suspend () -> Unit) { scope.launch { error = try { f(); name = ""; pem = ""; pass = ""; import = false; null } catch (e: Exception) { friendly(e) } } }
    DeckDialog("SSH keys", onDismiss, buttons = { PrimaryButton("Close", onClick = onDismiss) }) { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Muted("With a key you log in without a password. Put the public key in the file ~/.ssh/authorized_keys on your server.")
        keys.forEach { k -> Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Title(k.name); Code(k.publicKey, color = deck.muted) }; IconBtn(Icons.Rounded.ContentCopy, "Copy public key") { copyText(clip, k.publicKey); host.toasts.show("Public key copied") }; IconBtn(Icons.Rounded.DeleteOutline, "Delete", tint = deck.bad) { remove = k.id } } }
        HorizontalDivider(color = deck.line); Field("Name of the new key", name, { name = it }, placeholder = "for example Phone")
        if (import) { Field("Private key", pem, { pem = it }, placeholder = "-----BEGIN OPENSSH PRIVATE KEY-----", mono = true, singleLine = false); Field("Password of the key, if it has one", pass, { pass = it }, secret = true) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { if (import) { OutlineButton("Cancel") { import = false }; PrimaryButton("Import", enabled = name.isNotBlank() && pem.isNotBlank()) { run { hub.ssh.importKey(name.trim(), pem, pass.ifEmpty { null }) } } } else { OutlineButton("I have a key") { import = true }; PrimaryButton("Make a key", enabled = name.isNotBlank()) { run { hub.ssh.generateKey(name.trim()) } } } }
        error?.let { ErrorBox(it) }
    } }
    remove?.let { id -> ConfirmDialog("Delete this key?", "Servers that only accept this key can no longer be reached with it.", "Delete", true, onYes = { scope.launch { hub.ssh.deleteKey(id) } }, onDismiss = { remove = null }) }
}
