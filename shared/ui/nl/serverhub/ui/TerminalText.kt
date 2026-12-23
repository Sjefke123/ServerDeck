package nl.serverhub.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import nl.serverhub.app.ssh.Vt

/** Tekstkleur van het terminalscherm. */
val TERMINAL_TEXT = Color(0xFFDDE5E1)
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

fun renderRow(row: Vt.Row, cursorX: Int, defFg: Color, defBg: Color, sel: IntRange? = null, selBg: Color = Color(0xFF2F6F5A)): AnnotatedString = buildAnnotatedString {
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
