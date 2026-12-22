package nl.serverhub.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.serverhub.app.ssh.*

private val PALETTE = intArrayOf(0x000000, 0xCD3131, 0x0DBC79, 0xE5E510, 0x2472C8, 0xBC3FBC, 0x11A8CD, 0xE5E5E5, 0x666666, 0xF14C4C, 0x23D18B, 0xF5F543, 0x3B8EEA, 0xD670D6, 0x29B8DB, 0xFFFFFF)
private fun lvl(x: Int) = if (x == 0) 0 else 55 + 40 * x
private fun xterm(i: Int): Color { if (i < 16) return Color(0xFF000000.toInt() or PALETTE[i]); if (i < 232) { val k = i - 16; return Color(lvl(k / 36), lvl((k / 6) % 6), lvl(k % 6)) }; val g = 8 + (i - 232) * 10; return Color(g, g, g) }
private fun colorOf(c: Int, def: Color): Color { if (c == -1) return def; if ((c and 0x01000000) != 0) return Color(0xFF000000.toInt() or (c and 0xFFFFFF)); return xterm(c.coerceIn(0, 255)) }

private val isMac = System.getProperty("os.name").orEmpty().startsWith("Mac")

/** Tekst voor een getypt teken, of null als het geen gewoon teken is (stuurtekens gaan via KeyDown). */
internal fun typedText(c: Char, ctrl: Boolean, alt: Boolean, meta: Boolean, mac: Boolean): String? = when {
    c == java.awt.event.KeyEvent.CHAR_UNDEFINED || c.code < 32 || c.code == 127 || meta -> null
    ctrl && !alt -> null                       // Ctrl+letter: al verstuurd
    alt && !ctrl && !mac && c.code < 127 -> "\u001B$c"   // Alt = Meta; op de Mac maakt Option juist gewone tekens
    else -> c.toString()                       // ook AltGr (= Ctrl+Alt op Windows)
}

internal fun renderRow(row: Vt.Row, cursorX: Int, defFg: Color, defBg: Color): AnnotatedString = buildAnnotatedString {
    var i = 0; val n = row.cp.size
    while (i < n) {
        val at = row.at[i]; val f = row.fg[i]; val b = row.bg[i]; val isCur = i == cursorX
        var j = i + 1
        while (j < n && row.at[j] == at && row.fg[j] == f && row.bg[j] == b && j != cursorX && !isCur) j++
        val inverse = (at and 16 != 0) != isCur
        var fg = colorOf(f, defFg); var bg = colorOf(b, Color.Unspecified)
        if (inverse) { val nf = if (b == -1) defBg else bg; val nb = fg; fg = nf; bg = nb }
        if (at and 2 != 0) fg = fg.copy(alpha = 0.6f)
        val deco = buildList { if (at and 8 != 0) add(TextDecoration.Underline); if (at and 32 != 0) add(TextDecoration.LineThrough) }.let { if (it.isEmpty()) null else TextDecoration.combine(it) }
        pushStyle(SpanStyle(color = fg, background = bg, fontWeight = if (at and 1 != 0) FontWeight.Bold else null, fontStyle = if (at and 4 != 0) FontStyle.Italic else null, textDecoration = deco))
        for (k in i until j) if (row.cp[k] >= 0) append(String(Character.toChars(row.cp[k])))
        pop(); i = j
    }
}

@Composable
fun TerminalScreen(conn: Conn) {
    val sessions = conn.terminals
    var active by remember { mutableStateOf(0) }
    LaunchedEffect(conn) { if (sessions.isEmpty()) conn.newTerminal() }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            sessions.forEachIndexed { i, s -> FilterChip(i == active, { active = i }, label = { Text("${conn.profile.sshUser}@${conn.profile.sshHost} #${i + 1}") }, trailingIcon = { IconButton({ s.disconnect(); sessions.removeAt(i); if (i <= active) active = (active - 1).coerceAtLeast(0) }, Modifier.size(18.dp)) { Icon(Icons.Rounded.Close, "Close", Modifier.size(14.dp)) } }); Spacer(Modifier.width(6.dp)) }
            IconButton({ conn.newTerminal(); active = sessions.size - 1 }) { Icon(Icons.Rounded.Add, "New session") }
        }
        sessions.getOrNull(active)?.let { s -> key(s.id) { TerminalPane(s, conn) } }
    }
}

@Composable
private fun ColumnScope.TerminalPane(s: SshSession, conn: Conn) {
    val state by s.state.collectAsState(); val tick by s.tick.collectAsState()
    val snap = remember(tick) { s.vt.snapshot() }
    val defFg = Color(0xFFE6E2DA); val defBg = Color(0xFF141413)
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, lineHeight = 19.sp, color = defFg)
    val measurer = rememberTextMeasurer(); val cell = remember { measurer.measure("M", style).size }
    val density = LocalDensity.current; val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState(); val focus = remember { FocusRequester() }
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(listState) { snapshotFlow { listState.isScrollInProgress }.collect { if (!it) follow = !listState.canScrollForward } }
    val total = snap.scrollback.size + snap.screen.size
    LaunchedEffect(snap.version) { if (!snap.alt && follow && total > 0) listState.scrollToItem(total - 1) }
    LaunchedEffect(Unit) { focus.requestFocus() }

    when (val st = state) {
        is SshState.UnknownHost -> AlertDialog(onDismissRequest = {}, title = { Text("Unknown server") }, text = { Text("${st.hostPort}\n${st.type}\n${st.fingerprint}") },
            confirmButton = { TextButton({ s.connect(trustFingerprint = st.fingerprint) }) { Text("Trust and connect") } }, dismissButton = { TextButton({ s.disconnect() }) { Text("Cancel") } })
        is SshState.HostKeyChanged -> AlertDialog(onDismissRequest = {}, title = { Text("WARNING: host key changed") }, text = { Text("Expected ${st.expected}\nReceived ${st.actual}\nThe connection is blocked.") }, confirmButton = { TextButton({ s.disconnect() }) { Text("Disconnect") } })
        else -> {}
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
        Dot(when (state) { is SshState.Connected -> Ok; is SshState.Connecting -> Warn; else -> Bad })
        Spacer(Modifier.width(8.dp))
        Text(when (val x = state) { is SshState.Connected -> "Connected"; is SshState.Connecting -> "Connecting…"; is SshState.Failed -> x.message; else -> "Not connected" }, Modifier.weight(1f), maxLines = 2)
        TextButton({ clipboard.getText()?.text?.let { s.send(Keys.paste(it, s.vt.bracketedPaste)) } }) { Text("Paste") }
        TextButton({ clipboard.setText(AnnotatedString(s.vt.plainText().lines().takeLast(500).joinToString("\n"))) }) { Text("Copy output") }
        if (state is SshState.Connected) TextButton({ s.disconnect() }) { Text("Disconnect") } else TextButton({ s.connect() }) { Text("Reconnect") }
    }
    Box(Modifier.weight(1f).fillMaxWidth().background(defBg, RoundedCornerShape(10.dp)).padding(8.dp).focusRequester(focus).focusable()
        .pointerInput(Unit) { awaitPointerEventScope { while (true) { if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) focus.requestFocus() } } }
        .onSizeChanged { sz -> s.resize((sz.width / cell.width.coerceAtLeast(1)).coerceIn(20, 400), (sz.height / cell.height.coerceAtLeast(1)).coerceIn(5, 200)) }
        .onPreviewKeyEvent { e ->
            // Gewone tekens komen als KEY_TYPED binnen: dan kloppen Shift, AltGr (@, €, {) en dode toetsen (é) op elk toetsenbord.
            val awt = e.awtEventOrNull
            if (awt?.id == java.awt.event.KeyEvent.KEY_TYPED) {
                val text = typedText(awt.keyChar, e.isCtrlPressed, e.isAltPressed, e.isMetaPressed, isMac) ?: return@onPreviewKeyEvent false
                s.send(text); return@onPreviewKeyEvent true
            }
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val app = s.vt.appCursorKeys
            val seq: String? = when (e.key) {
                Key.Enter, Key.NumPadEnter -> Keys.ENTER; Key.Backspace -> Keys.BACKSPACE; Key.Tab -> if (e.isShiftPressed) Keys.SHIFT_TAB else Keys.TAB; Key.Escape -> Keys.ESC
                Key.DirectionUp -> Keys.arrow('A', app); Key.DirectionDown -> Keys.arrow('B', app); Key.DirectionRight -> Keys.arrow('C', app); Key.DirectionLeft -> Keys.arrow('D', app)
                Key.MoveHome -> Keys.home(app); Key.MoveEnd -> Keys.end(app); Key.PageUp -> Keys.PGUP; Key.PageDown -> Keys.PGDN; Key.Delete -> Keys.DEL
                else -> null
            }
            if (seq != null) { s.send(seq); return@onPreviewKeyEvent true }
            if (e.isCtrlPressed && e.isShiftPressed && e.key == Key.V) { clipboard.getText()?.text?.let { s.send(Keys.paste(it, s.vt.bracketedPaste)) }; return@onPreviewKeyEvent true }
            if (e.isCtrlPressed && e.isShiftPressed && e.key == Key.C) { clipboard.setText(AnnotatedString(s.vt.plainText().lines().takeLast(500).joinToString("\n"))); return@onPreviewKeyEvent true }
            if (e.isCtrlPressed && !e.isAltPressed) {
                val c = awt?.keyCode?.takeIf { it in java.awt.event.KeyEvent.VK_A..java.awt.event.KeyEvent.VK_Z }?.let { 'a' + (it - java.awt.event.KeyEvent.VK_A) }
                    ?: when (e.key) { Key.Spacebar -> ' '; Key.LeftBracket -> '['; Key.Backslash -> '\\'; Key.RightBracket -> ']'; else -> null }
                c?.let(Keys::ctrl)?.let { s.send(it); return@onPreviewKeyEvent true }
            }
            false
        }) {
        val rowH = with(density) { cell.height.toDp() }
        @Composable fun Row_(r: Vt.Row, cx: Int) = BasicText(renderRow(r, cx, defFg, defBg), Modifier.fillMaxWidth().height(rowH), style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
        if (snap.alt) Column(Modifier.fillMaxSize()) { snap.screen.forEachIndexed { y, r -> Row_(r, if (snap.cursor && y == snap.cy) snap.cx else -1) } }
        else LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) { items(total) { i -> if (i < snap.scrollback.size) Row_(snap.scrollback[i], -1) else { val y = i - snap.scrollback.size; Row_(snap.screen[y], if (snap.cursor && y == snap.cy) snap.cx else -1) } } }
    }
}
