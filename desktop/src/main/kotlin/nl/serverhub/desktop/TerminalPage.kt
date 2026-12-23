package nl.serverhub.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.serverhub.app.ssh.*

private val PALETTE = intArrayOf(0x1C2220, 0xF87171, 0x34D399, 0xFBBF24, 0x60A5FA, 0xC084FC, 0x22D3EE, 0xD5DDD9, 0x6B7772, 0xFCA5A5, 0x6EE7B7, 0xFDE047, 0x93C5FD, 0xD8B4FE, 0x67E8F9, 0xFFFFFF)
private fun lvl(x: Int) = if (x == 0) 0 else 55 + 40 * x
private fun xterm(i: Int): Color { if (i < 16) return Color(0xFF000000.toInt() or PALETTE[i]); if (i < 232) { val k = i - 16; return Color(lvl(k / 36), lvl((k / 6) % 6), lvl(k % 6)) }; val g = 8 + (i - 232) * 10; return Color(g, g, g) }
private fun colorOf(c: Int, def: Color): Color { if (c == -1) return def; if ((c and 0x01000000) != 0) return Color(0xFF000000.toInt() or (c and 0xFFFFFF)); return xterm(c.coerceIn(0, 255)) }

/** Selectie in regel/kolom van scrollback + scherm. */
data class TermSel(val row: Int, val col: Int, val endRow: Int, val endCol: Int) {
    private val forward get() = endRow > row || (endRow == row && endCol >= col)
    val r1 get() = if (forward) row else endRow; val c1 get() = if (forward) col else endCol; val r2 get() = if (forward) endRow else row; val c2 get() = if (forward) endCol else col
    /** Geselecteerde kolommen (van, tot-en-met) in regel [r], of null. */
    fun range(r: Int, cols: Int): IntRange? = if (r < r1 || r > r2) null else (if (r == r1) c1 else 0)..(if (r == r2) c2 else cols - 1)
}
fun selectedText(rows: List<Vt.Row>, s: TermSel): String = (s.r1..s.r2.coerceAtMost(rows.size - 1)).joinToString("\n") { r ->
    val row = rows[r]; val x = s.range(r, row.cp.size) ?: return@joinToString ""
    buildString { for (k in x.first.coerceAtLeast(0)..x.last.coerceAtMost(row.cp.size - 1)) if (row.cp[k] >= 0) append(String(Character.toChars(row.cp[k].coerceAtLeast(32)))) }.trimEnd()
}
/** Woord onder de muis; paden en adressen tellen als één woord. */
fun wordAt(row: Vt.Row, col: Int): IntRange {
    fun ok(i: Int): Boolean { return i in row.cp.indices && row.cp[i] > 32 && row.cp[i].toChar() !in "\"'`()[]{}<>|;," }
    if (!ok(col)) return col..col; var a = col; var b = col; while (ok(a - 1)) a--; while (ok(b + 1)) b++; return a..b }

internal fun renderRow(row: Vt.Row, cursorX: Int, defFg: Color, defBg: Color, sel: IntRange? = null, selBg: Color = Color(0xFF2F6F5A)): AnnotatedString = buildAnnotatedString {
    var i = 0; val n = row.cp.size
    while (i < n) {
        val at = row.at[i]; val f = row.fg[i]; val b = row.bg[i]; val isCur = i == cursorX; val inSel = sel != null && i in sel
        var j = i + 1
        while (j < n && row.at[j] == at && row.fg[j] == f && row.bg[j] == b && j != cursorX && !isCur && (sel != null && j in sel) == inSel) j++
        val inverse = (at and 16 != 0) != isCur
        var fg = colorOf(f, defFg); var bg = colorOf(b, Color.Unspecified)
        if (inverse) { val nf = if (b == -1) defBg else bg; val nb = fg; fg = nf; bg = nb }
        if (at and 2 != 0) fg = fg.copy(alpha = 0.6f)
        if (inSel) { bg = selBg; if (inverse) fg = defFg }
        val deco = buildList { if (at and 8 != 0) add(TextDecoration.Underline); if (at and 32 != 0) add(TextDecoration.LineThrough) }.let { if (it.isEmpty()) null else TextDecoration.combine(it) }
        pushStyle(SpanStyle(color = fg, background = bg, fontWeight = if (at and 1 != 0) FontWeight.Bold else null, fontStyle = if (at and 4 != 0) FontStyle.Italic else null, textDecoration = deco))
        for (k in i until j) if (row.cp[k] >= 0) append(String(Character.toChars(row.cp[k])))
        pop(); i = j
    }
}

val isMac = System.getProperty("os.name").orEmpty().startsWith("Mac")
/** Tekst voor een getypt teken, of null als het geen gewoon teken is (stuurtekens gaan via KeyDown). */
internal fun typedText(c: Char, ctrl: Boolean, alt: Boolean, meta: Boolean, mac: Boolean): String? = when {
    c == java.awt.event.KeyEvent.CHAR_UNDEFINED || c.code < 32 || c.code == 127 || meta -> null
    ctrl && !alt -> null                       // Ctrl+letter: al verstuurd
    alt && !ctrl && !mac && c.code < 127 -> "\u001B$c"   // Alt = Meta; op de Mac maakt Option juist gewone tekens
    else -> c.toString()                       // ook AltGr (= Ctrl+Alt op Windows)
}

@Composable
fun TerminalPage(conn: Conn) {
    val list = conn.terminals; val active = list.getOrNull(conn.activeTerminal)
    LaunchedEffect(conn) { if (list.isEmpty()) conn.openTerminal() }
    Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp)) {
        Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { list.forEachIndexed { i, t -> key(t.session.id) { TermTab(t, i == conn.activeTerminal, { conn.activeTerminal = i }) { conn.closeTerminal(t) } } }; IconBtn(Icons.Rounded.Add, "New terminal") { conn.openTerminal() } }
        }
        Spacer(Modifier.height(6.dp))
        if (active == null) Empty(Icons.Rounded.Terminal, "No terminal open", "A terminal lets you type commands on your server.") { PrimaryButton("New terminal", Icons.Rounded.Add) { conn.openTerminal() } } else key(active.session.id) { TerminalPane(active, Modifier.weight(1f)) }
    }
}
@Composable
private fun TermTab(t: Conn.Term, on: Boolean, onClick: () -> Unit, onClose: () -> Unit) {
    val st by t.session.state.collectAsState(); val src = remember { MutableInteractionSource() }; val hover by src.collectIsHoveredAsState(); val shape = RoundedCornerShape(10.dp)
    Row(Modifier.height(34.dp).clip(shape).background(if (on) deck.card else if (hover) deck.cardHover else Color.Transparent).border(1.dp, if (on) deck.lineStrong else Color.Transparent, shape).hoverable(src).clickable(src, null, onClick = onClick).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(when (st) { is SshState.Connected -> deck.ok; is SshState.Connecting -> deck.warn; else -> deck.bad }, 7.dp); Spacer(Modifier.width(9.dp)); Text(t.title, color = if (on) deck.text else deck.muted, maxLines = 1, style = MaterialTheme.typography.labelLarge); Spacer(Modifier.width(4.dp)); IconBtn(Icons.Rounded.Close, "Close", size = 24.dp, onClick = onClose)
    }
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
private fun TerminalPane(t: Conn.Term, modifier: Modifier) {
    val app = LocalApp.current; val s = t.session; val state by s.state.collectAsState(); val tick by s.tick.collectAsState(); val snap = remember(tick) { s.vt.snapshot() }
    val defFg = Color(0xFFDDE5E1); val defBg = deck.terminal; val fontSize = app.prefs.terminalSize.toFloatOrNull()?.coerceIn(9f, 30f) ?: 14f
    val style = remember(fontSize) { TextStyle(fontFamily = Mono, fontFeatureSettings = PLAIN, fontSize = fontSize.sp, lineHeight = (fontSize * 1.32f).sp, color = defFg) }; val measurer = rememberTextMeasurer(); val cell = remember(fontSize, LocalDensity.current) { measurer.measure("MMMMMMMMMM", style).size.let { it.width / 10f to it.height.toFloat() } }
    val density = LocalDensity.current; val clipboard = LocalClipboardManager.current; val list = rememberLazyListState(); val focus = remember { FocusRequester() }; var follow by remember { mutableStateOf(true) }; var sel by remember { mutableStateOf<TermSel?>(null) }; var area by remember { mutableStateOf(1 to 1) }
    val rows = remember(snap) { snap.scrollback + snap.screen }; val total = rows.size; val rowsNow by rememberUpdatedState(rows); val altNow by rememberUpdatedState(snap.alt)
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress to list.canScrollForward }.collect { (moving, more) -> if (moving) follow = !more else if (!more) follow = true } }
    LaunchedEffect(snap.version) { if (!snap.alt && follow && total > 0) list.scrollToItem(total - 1) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(area, cell) { s.resize((area.first / cell.first).toInt().coerceIn(20, 500), (area.second / cell.second).toInt().coerceIn(5, 300)) }
    // eerste opdracht (bv. "console in container") zodra de shell klaar is
    LaunchedEffect(state) { if (state is SshState.Connected && !t.sent && t.firstCommand != null) { t.sent = true; kotlinx.coroutines.delay(900); s.send(t.firstCommand + "\r") } }
    fun copy() { sel?.let { copyText(clipboard, selectedText(rowsNow, it)); sel = null } }
    fun paste() { clipboard.getText()?.text?.let { s.send(Keys.paste(it.replace("\r\n", "\n").replace('\n', '\r'), s.vt.bracketedPaste)); follow = true } }
    fun zoom(d: Int) { app.prefs.terminalSize = "${(fontSize + d).coerceIn(9f, 30f).toInt()}" }
    fun at(x: Float, y: Float): Pair<Int, Int> { val r = if (altNow) rowsNow.size - s.rows + (y / cell.second).toInt() else list.firstVisibleItemIndex + ((y + list.firstVisibleItemScrollOffset) / cell.second).toInt(); return r.coerceIn(0, (rowsNow.size - 1).coerceAtLeast(0)) to (x / cell.first).toInt().coerceIn(0, s.cols - 1) }

    when (val st = state) {
        is SshState.UnknownHost -> ConfirmDialog("Is this your server?", "${st.hostPort}\n${st.type}\n${st.fingerprint}", "Yes, trust it", false, onYes = { s.connect(trustFingerprint = st.fingerprint) }, onDismiss = { if (s.state.value is SshState.UnknownHost) s.disconnect() })
        is SshState.HostKeyChanged -> ErrorBox("WARNING: the server key has changed (expected ${st.expected}, received ${st.actual}). The connection is blocked.")
        is SshState.Failed -> { ErrorBox(st.message) { s.connect() }; Spacer(Modifier.height(8.dp)) }
        is SshState.Idle -> { InfoBox("Not connected.") { GhostButton("Connect") { s.connect() } }; Spacer(Modifier.height(8.dp)) }
        else -> {}
    }
    ContextMenuArea({ listOf(ContextMenuItem("Copy", ::copy), ContextMenuItem("Paste", ::paste), ContextMenuItem("Copy everything") { copyText(clipboard, s.vt.plainText().trimEnd()) }, ContextMenuItem("Larger text") { zoom(1) }, ContextMenuItem("Smaller text") { zoom(-1) }) }) {
        val shape = RoundedCornerShape(14.dp)
        Box(modifier.fillMaxWidth().clip(shape).background(defBg).border(1.dp, deck.line, shape).padding(12.dp).focusRequester(focus).focusable()
            .onPreviewKeyEvent { e -> handleKey(e, s, sel != null, ::copy, ::paste, ::zoom) { follow = true; sel = null } }) {
            Box(Modifier.fillMaxSize().onSizeChanged { area = it.width to it.height }
                .pointerInput(cell) { detectTapGestures(PointerMatcher.Primary, onDoubleTap = { p -> val (r, c) = at(p.x, p.y); rowsNow.getOrNull(r)?.let { val w = wordAt(it, c); sel = TermSel(r, w.first, r, w.last) } }, onPress = { focus.requestFocus() }) { sel = null } }
                .pointerInput(cell) { awaitPointerEventScope { var from: Pair<Int, Int>? = null; var moved = false
                    while (true) { val e = awaitPointerEvent(); val p = e.changes.first()
                        when (e.type) {
                            PointerEventType.Press -> if (e.buttons.isPrimaryPressed) { from = at(p.position.x, p.position.y); moved = false }
                            PointerEventType.Move -> { val f = from; if (f != null && e.buttons.isPrimaryPressed) { val to = at(p.position.x, p.position.y); if (to != f || moved) { moved = true; sel = TermSel(f.first, f.second, to.first, to.second) } } }
                            PointerEventType.Release -> from = null
                            // in volledig-schermprogramma's (less, vim) wordt scrollen pijltjes omhoog/omlaag
                            PointerEventType.Scroll -> if (altNow) { val dy = p.scrollDelta.y; repeat(3) { s.send(Keys.arrow(if (dy > 0) 'B' else 'A', s.vt.appCursorKeys)) }; p.consume() }
                            else -> {}
                        }
                    } } }) {
                val rowH = with(density) { cell.second.toDp() }
                @Composable fun Line(i: Int, cx: Int) = BasicText(renderRow(rows[i], cx, defFg, defBg, sel?.range(i, rows[i].cp.size)), Modifier.fillMaxWidth().height(rowH), style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
                val first = snap.scrollback.size; fun cursor(i: Int) = if (snap.cursor && i - first == snap.cy) snap.cx else -1
                if (snap.alt) Column(Modifier.fillMaxSize()) { snap.screen.indices.forEach { Line(first + it, cursor(first + it)) } } else LazyColumn(Modifier.fillMaxSize(), list) { items(total) { Line(it, cursor(it)) } }
            }
            if (!snap.alt) ScrollBar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd))
        }
    }
}

private fun handleKey(e: KeyEvent, s: SshSession, hasSel: Boolean, copy: () -> Unit, paste: () -> Unit, zoom: (Int) -> Unit, sent: () -> Unit): Boolean {
    fun send(x: String): Boolean { s.send(x); sent(); return true }
    // Gewone tekens komen als KEY_TYPED binnen: dan kloppen Shift, AltGr (@, €, {) en dode toetsen (é) op elk toetsenbord.
    val awt = e.awtEventOrNull
    if (awt?.id == java.awt.event.KeyEvent.KEY_TYPED) return typedText(awt.keyChar, e.isCtrlPressed, e.isAltPressed, e.isMetaPressed, isMac)?.let(::send) ?: false
    if (e.type != KeyEventType.KeyDown) return false
    val cmd = if (isMac) e.isMetaPressed else e.isCtrlPressed
    if (cmd && (isMac || e.isShiftPressed) && e.key == Key.V) { paste(); return true }
    if (e.isShiftPressed && e.key == Key.Insert) { paste(); return true }
    if (cmd && (isMac || e.isShiftPressed) && e.key == Key.C) { copy(); return true }
    if (cmd && e.key == Key.C && hasSel) { copy(); return true }   // met een selectie kopieert Ctrl+C, anders stopt het een programma
    if (cmd && (e.key == Key.Equals || e.key == Key.Plus || e.key == Key.NumPadAdd)) { zoom(1); return true }
    if (cmd && (e.key == Key.Minus || e.key == Key.NumPadSubtract)) { zoom(-1); return true }
    val app = s.vt.appCursorKeys; val mod = 1 + (if (e.isShiftPressed) 1 else 0) + (if (e.isAltPressed) 2 else 0) + (if (e.isCtrlPressed) 4 else 0)
    fun arrow(c: Char) = if (mod > 1) "\u001B[1;$mod$c" else Keys.arrow(c, app)
    val seq: String? = when (e.key) {
        Key.Enter, Key.NumPadEnter -> Keys.ENTER; Key.Backspace -> if (e.isAltPressed) "\u001B\u007F" else if (e.isCtrlPressed) "\u0017" else Keys.BACKSPACE; Key.Tab -> if (e.isShiftPressed) Keys.SHIFT_TAB else Keys.TAB; Key.Escape -> Keys.ESC
        Key.DirectionUp -> arrow('A'); Key.DirectionDown -> arrow('B'); Key.DirectionRight -> arrow('C'); Key.DirectionLeft -> arrow('D')
        Key.MoveHome -> Keys.home(app); Key.MoveEnd -> Keys.end(app); Key.PageUp -> Keys.PGUP; Key.PageDown -> Keys.PGDN; Key.Delete -> Keys.DEL; Key.Insert -> "\u001B[2~"
        Key.F1 -> "\u001BOP"; Key.F2 -> "\u001BOQ"; Key.F3 -> "\u001BOR"; Key.F4 -> "\u001BOS"; Key.F5 -> "\u001B[15~"; Key.F6 -> "\u001B[17~"; Key.F7 -> "\u001B[18~"; Key.F8 -> "\u001B[19~"; Key.F9 -> "\u001B[20~"; Key.F10 -> "\u001B[21~"; Key.F11 -> "\u001B[23~"; Key.F12 -> "\u001B[24~"
        else -> null
    }
    if (seq != null) return send(seq)
    if (e.isCtrlPressed && !e.isAltPressed) {
        val c = awt?.keyCode?.takeIf { it in java.awt.event.KeyEvent.VK_A..java.awt.event.KeyEvent.VK_Z }?.let { 'a' + (it - java.awt.event.KeyEvent.VK_A) } ?: when (e.key) { Key.Spacebar -> ' '; Key.LeftBracket -> '['; Key.Backslash -> '\\'; Key.RightBracket -> ']'; else -> null }
        c?.let(Keys::ctrl)?.let { return send(it) }
    }
    return false
}
