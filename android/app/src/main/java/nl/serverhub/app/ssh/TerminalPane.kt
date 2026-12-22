package nl.serverhub.app.ssh

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.serverhub.app.ui.MonoStyle

/** Toets-codes zoals een echte terminal ze verstuurt. Puur, dus testbaar. */
object Keys {
    fun arrow(dir: Char, appMode: Boolean) = if (appMode) "\u001BO$dir" else "\u001B[$dir"
    fun home(appMode: Boolean) = if (appMode) "\u001BOH" else "\u001B[H"
    fun end(appMode: Boolean) = if (appMode) "\u001BOF" else "\u001B[F"
    const val PGUP = "\u001B[5~"; const val PGDN = "\u001B[6~"; const val DEL = "\u001B[3~"; const val BACKSPACE = "\u007F"; const val ENTER = "\r"; const val TAB = "\t"; const val ESC = "\u001B"
    const val SHIFT_TAB = "\u001B[Z"
    /** Ctrl+letter -> besturingsteken (Ctrl+C = 0x03). */
    fun ctrl(c: Char): String? = when (c.lowercaseChar()) { in 'a'..'z' -> (c.lowercaseChar().code - 96).toChar().toString(); '[' -> ESC; '\\' -> "\u001C"; ']' -> "\u001D"; ' ' -> "\u0000"; else -> null }
    fun paste(text: String, bracketed: Boolean) = if (bracketed) "\u001B[200~$text\u001B[201~" else text
}

private val PALETTE = intArrayOf(
    0x000000, 0xCD3131, 0x0DBC79, 0xE5E510, 0x2472C8, 0xBC3FBC, 0x11A8CD, 0xE5E5E5,
    0x666666, 0xF14C4C, 0x23D18B, 0xF5F543, 0x3B8EEA, 0xD670D6, 0x29B8DB, 0xFFFFFF,
)

private fun level(x: Int): Int = if (x == 0) 0 else 55 + 40 * x

private fun xterm(i: Int): Color {
    if (i < 16) return Color(0xFF000000.toInt() or PALETTE[i])
    if (i < 232) { val k = i - 16; return Color(level(k / 36), level((k / 6) % 6), level(k % 6)) }
    val g = 8 + (i - 232) * 10
    return Color(g, g, g)
}

private fun colorOf(c: Int, default: Color): Color {
    if (c == -1) return default
    if ((c and 0x01000000) != 0) return Color(0xFF000000.toInt() or (c and 0xFFFFFF))
    return xterm(c.coerceIn(0, 255))
}

internal fun renderRow(row: Vt.Row, cursorX: Int, defFg: Color, defBg: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    val n = row.cp.size
    while (i < n) {
        val at = row.at[i]; val f = row.fg[i]; val b = row.bg[i]; val isCur = i == cursorX
        var j = i + 1
        while (j < n && row.at[j] == at && row.fg[j] == f && row.bg[j] == b && (j == cursorX) == false && !isCur) j++
        val inverse = (at and 16 != 0) != isCur
        var fg = colorOf(f, defFg); var bg = colorOf(b, Color.Unspecified)
        if (inverse) { val nf = if (b == -1) defBg else bg; val nb = fg; fg = nf; bg = nb }
        if (at and 2 != 0) fg = fg.copy(alpha = 0.6f)
        if (at and 64 != 0) fg = if (bg == Color.Unspecified) defBg else bg
        val deco = buildList { if (at and 8 != 0) add(TextDecoration.Underline); if (at and 32 != 0) add(TextDecoration.LineThrough) }.let { if (it.isEmpty()) null else TextDecoration.combine(it) }
        pushStyle(SpanStyle(color = fg, background = bg, fontWeight = if (at and 1 != 0) FontWeight.Bold else null, fontStyle = if (at and 4 != 0) FontStyle.Italic else null, textDecoration = deco))
        for (k in i until j) if (row.cp[k] >= 0) append(String(Character.toChars(row.cp[k])))
        pop()
        i = j
    }
}

/** Het terminalscherm (met scrollback), toetsenrij en live toetsenbord-invoer. */
@Composable
fun ColumnScope.TerminalPane(s: SshSession, ctx: Context, connected: Boolean) {
    val tick by s.tick.collectAsState()
    val snap = remember(tick) { s.vt.snapshot() }
    val defFg = Color(0xFFE6E2DA); val defBg = Color(0xFF141413)
    val style = MonoStyle.copy(fontSize = 12.sp, lineHeight = 16.sp, color = defFg)
    val measurer = rememberTextMeasurer()
    val cell = remember { measurer.measure("M", style).size }
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    var ctrl by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(listState) { snapshotFlow { listState.isScrollInProgress }.collect { if (!it) follow = !listState.canScrollForward } }
    val total = snap.scrollback.size + snap.screen.size
    LaunchedEffect(snap.version) { if (!snap.alt && follow && total > 0) listState.scrollToItem(total - 1) }

    fun send(t: String) = s.send(t)
    fun key(t: String) { send(t) }

    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp).background(defBg, RoundedCornerShape(10.dp)).clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) { focus.requestFocus() }.padding(horizontal = 4.dp, vertical = 2.dp)) {
        val wPx = with(density) { maxWidth.roundToPx() }; val hPx = with(density) { maxHeight.roundToPx() }
        val cols = (wPx / cell.width.coerceAtLeast(1)).coerceIn(20, 400); val rows = (hPx / cell.height.coerceAtLeast(1)).coerceIn(5, 200)
        LaunchedEffect(cols, rows) { s.resize(cols, rows) }
        val rowH = with(density) { cell.height.toDp() }
        @Composable fun TermRow(r: Vt.Row, cx: Int) = BasicText(renderRow(r, cx, defFg, defBg), Modifier.fillMaxWidth().height(rowH), style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
        if (snap.alt) Column(Modifier.fillMaxSize()) { snap.screen.forEachIndexed { y, r -> TermRow(r, if (snap.cursor && y == snap.cy) snap.cx else -1) } }
        else LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            items(total) { i -> if (i < snap.scrollback.size) TermRow(snap.scrollback[i], -1) else { val y = i - snap.scrollback.size; TermRow(snap.screen[y], if (snap.cursor && y == snap.cy) snap.cx else -1) } }
        }
        if (snap.screen.isNotEmpty() && s.vt.isBlank()) Text(if (connected) "Connected — waiting for the server…" else "No output", style = MonoStyle, color = Color(0xFF8A8780))
    }

    // Toetsenrij
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        KeyChip("Esc") { key(Keys.ESC) }; KeyChip("Tab") { key(Keys.TAB) }
        FilterChip(ctrl, { ctrl = !ctrl }, label = { Text("Ctrl") })
        KeyChip("←") { key(Keys.arrow('D', s.vt.appCursorKeys)) }; KeyChip("↑") { key(Keys.arrow('A', s.vt.appCursorKeys)) }
        KeyChip("↓") { key(Keys.arrow('B', s.vt.appCursorKeys)) }; KeyChip("→") { key(Keys.arrow('C', s.vt.appCursorKeys)) }
        KeyChip("Enter") { key(Keys.ENTER) }; KeyChip("⇧Tab") { key(Keys.SHIFT_TAB) }
        KeyChip("Home") { key(Keys.home(s.vt.appCursorKeys)) }; KeyChip("End") { key(Keys.end(s.vt.appCursorKeys)) }
        KeyChip("PgUp") { key(Keys.PGUP) }; KeyChip("PgDn") { key(Keys.PGDN) }; KeyChip("Del") { key(Keys.DEL) }
        KeyChip("Ctrl+C") { key("\u0003") }; KeyChip("Ctrl+D") { key("\u0004") }; KeyChip("Ctrl+Z") { key("\u001A") }; KeyChip("Ctrl+L") { key("\u000C") }
        KeyChip("Paste") { val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager; cm.primaryClip?.getItemAt(0)?.text?.let { key(Keys.paste(it.toString(), s.vt.bracketedPaste)) } }
        KeyChip("Copy") { val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager; cm.setPrimaryClip(ClipData.newPlainText("terminal", s.vt.plainText().lines().takeLast(300).joinToString("\n"))); android.widget.Toast.makeText(ctx, "Copied the last 300 lines", android.widget.Toast.LENGTH_SHORT).show() }
    }

    // Live invoer: elk teken gaat direct naar de server (nodig voor vim, htop, Claude Code…)
    val sentinel = "\u200B"
    var tf by remember { mutableStateOf(TextFieldValue(sentinel, androidx.compose.ui.text.TextRange(1))) }
    var lastEnter by remember { mutableLongStateOf(0L) }
    fun enter() { val now = System.currentTimeMillis(); if (now - lastEnter > 120) { lastEnter = now; key(Keys.ENTER) } }
    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            tf, { nv ->
                val typed = nv.text.replace(sentinel, "")
                if (!nv.text.contains(sentinel)) key(Keys.BACKSPACE)
                else if (typed.isNotEmpty()) {
                    if (ctrl && typed.length == 1 && Keys.ctrl(typed[0]) != null) { key(Keys.ctrl(typed[0])!!); ctrl = false } else key(typed.replace("\n", "\r"))
                }
                tf = TextFieldValue(sentinel, androidx.compose.ui.text.TextRange(1))
            },
            Modifier.weight(1f).height(46.dp).focusRequester(focus).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 12.dp)
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val code: String? = when (e.key) {
                        Key.Enter, Key.NumPadEnter -> { enter(); return@onPreviewKeyEvent true }
                        Key.Backspace -> Keys.BACKSPACE; Key.Delete -> Keys.DEL; Key.Tab -> if (e.isShiftPressed) Keys.SHIFT_TAB else Keys.TAB; Key.Escape -> Keys.ESC
                        Key.DirectionUp -> Keys.arrow('A', s.vt.appCursorKeys); Key.DirectionDown -> Keys.arrow('B', s.vt.appCursorKeys)
                        Key.DirectionRight -> Keys.arrow('C', s.vt.appCursorKeys); Key.DirectionLeft -> Keys.arrow('D', s.vt.appCursorKeys)
                        Key.MoveHome -> Keys.home(s.vt.appCursorKeys); Key.MoveEnd -> Keys.end(s.vt.appCursorKeys); Key.PageUp -> Keys.PGUP; Key.PageDown -> Keys.PGDN
                        else -> if (e.isCtrlPressed) Keys.ctrl(e.utf16CodePoint.toChar()) else null
                    }
                    if (code != null) { key(code); true } else false
                },
            enabled = connected, singleLine = true,
            textStyle = MonoStyle.copy(color = Color.Transparent), cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.Transparent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None, keyboardType = KeyboardType.Ascii),
            keyboardActions = KeyboardActions(onSend = { enter() }),
            decorationBox = { inner -> Box { Text(if (connected) "Tap here to type — every key goes straight to the server" else "Not connected", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium); inner() } },
        )
        Spacer(Modifier.width(6.dp))
        FilledIconButton({ enter() }, enabled = connected) { Icon(Icons.Rounded.Send, "Enter") }
    }
}

@Composable private fun KeyChip(label: String, onClick: () -> Unit) { AssistChip(onClick, { Text(label) }) }
