package nl.serverhub.app.ssh

/**
 * Terminal-emulator (xterm/VT100-subset) met een echt scherm: cursorpositionering, scrollgebied, alternatief scherm
 * (vim, htop, Claude Code…), 256/truecolor, DEC-lijntekening, brede tekens en antwoorden op terminalvragen.
 * Pure Kotlin: geen Android-afhankelijkheid, dus volledig JVM-testbaar.
 */
class Vt(cols0: Int = 80, rows0: Int = 24, private val maxScrollback: Int = 2000, private val reply: (String) -> Unit = {}) {
    /** Eén regel: code points (-1 = tweede helft van een breed teken), voorgrond, achtergrond, attributen. */
    class Row(val cp: IntArray, val fg: IntArray, val bg: IntArray, val at: IntArray) {
        fun text(): String = buildString { for (c in cp) if (c >= 0) appendCodePoint(c) }.trimEnd()
    }

    private class Screen(val cols: Int, val rows: Int) {
        val cp = IntArray(cols * rows) { 32 }; val fg = IntArray(cols * rows) { -1 }; val bg = IntArray(cols * rows) { -1 }; val at = IntArray(cols * rows)
        fun row(y: Int) = Row(cp.copyOfRange(y * cols, (y + 1) * cols), fg.copyOfRange(y * cols, (y + 1) * cols), bg.copyOfRange(y * cols, (y + 1) * cols), at.copyOfRange(y * cols, (y + 1) * cols))
    }

    var cols = cols0.coerceAtLeast(2); private set
    var rows = rows0.coerceAtLeast(2); private set
    private var main = Screen(cols, rows); private var alt = Screen(cols, rows)
    private var scr = main
    var altActive = false; private set
    private val scrollback = ArrayDeque<Row>()

    // cursor + pen
    var x = 0; private set
    var y = 0; private set
    private var pendingWrap = false
    private var pfg = -1; private var pbg = -1; private var pat = 0
    private var top = 0; private var bottom = rows - 1
    private var savedX = 0; private var savedY = 0; private var savedFg = -1; private var savedBg = -1; private var savedAt = 0
    private var g0 = 'B'; private var g1 = 'B'; private var shift = false

    // modes
    var cursorVisible = true; private set
    var appCursorKeys = false; private set
    var bracketedPaste = false; private set
    private var autowrap = true
    var title: String = ""; private set
    @Volatile var version = 0L; private set

    // parser
    private enum class St { GROUND, ESC, ESC_INT, CSI, OSC, STR }
    private var st = St.GROUND
    private val buf = StringBuilder()
    private var strEsc = false
    private var escInt = 0.toChar()

    // ---------- publieke API ----------
    @Synchronized fun feed(s: String) { var i = 0; while (i < s.length) { val cp = s.codePointAt(i); i += Character.charCount(cp); step(cp) }; version++ }

    /** Alles wat de gebruiker kan zien: scrollback (alleen hoofdscherm) gevolgd door het scherm. */
    @Synchronized fun snapshot(): Snapshot = Snapshot(if (altActive) emptyList() else scrollback.toList(), List(rows) { scr.row(it) }, x, y, cursorVisible && !pendingWrapHidden(), altActive, version)
    class Snapshot(val scrollback: List<Row>, val screen: List<Row>, val cx: Int, val cy: Int, val cursor: Boolean, val alt: Boolean, val version: Long)
    private fun pendingWrapHidden() = false

    @Synchronized fun plainText(): String = (scrollback.map { it.text() } + List(rows) { scr.row(it).text() }).joinToString("\n").trimEnd()
    @Synchronized fun isBlank(): Boolean = scrollback.isEmpty() && (0 until rows).all { scr.row(it).text().isEmpty() }

    @Synchronized fun resize(newCols: Int, newRows: Int) {
        val nc = newCols.coerceAtLeast(2); val nr = newRows.coerceAtLeast(2)
        if (nc == cols && nr == rows) return
        main = reshape(main, nc, nr, keepBottom = true); alt = reshape(alt, nc, nr, keepBottom = false)
        scr = if (altActive) alt else main
        cols = nc; rows = nr; top = 0; bottom = nr - 1
        x = x.coerceIn(0, nc - 1); y = y.coerceIn(0, nr - 1); pendingWrap = false; version++
    }

    private fun reshape(old: Screen, nc: Int, nr: Int, keepBottom: Boolean): Screen {
        val n = Screen(nc, nr)
        var shiftRows = 0
        if (keepBottom && old.rows > nr) { // te weinig regels: bovenste regels naar scrollback, cursor volgt
            shiftRows = old.rows - nr
            if (old === main) for (i in 0 until shiftRows) pushScrollback(old.row(i))
            y = (y - shiftRows).coerceAtLeast(0)
        }
        val cc = minOf(old.cols, nc)
        for (r in 0 until minOf(old.rows - shiftRows, nr)) {
            val src = (r + shiftRows) * old.cols; val dst = r * nc
            System.arraycopy(old.cp, src, n.cp, dst, cc); System.arraycopy(old.fg, src, n.fg, dst, cc); System.arraycopy(old.bg, src, n.bg, dst, cc); System.arraycopy(old.at, src, n.at, dst, cc)
        }
        return n
    }

    // ---------- parser ----------
    private fun step(cp: Int) {
        // C0-besturing werkt in (bijna) elke toestand
        if (st != St.OSC && st != St.STR || cp == 0x1B) {
            when (cp) {
                0x18, 0x1A -> { st = St.GROUND; return }
                0x07 -> if (st == St.GROUND) return
                0x08 -> { if (st == St.GROUND || st == St.CSI) { if (x > 0) x--; pendingWrap = false; return } }
                0x09 -> if (st == St.GROUND) { tab(); return }
                0x0A, 0x0B, 0x0C -> if (st == St.GROUND || st == St.CSI) { lineFeed(); return }
                0x0D -> if (st == St.GROUND || st == St.CSI) { x = 0; pendingWrap = false; return }
                0x0E -> if (st == St.GROUND) { shift = true; return }
                0x0F -> if (st == St.GROUND) { shift = false; return }
            }
        }
        when (st) {
            St.GROUND -> if (cp == 0x1B) st = St.ESC else if (cp >= 0x20 && cp != 0x7F) put(cp)
            St.ESC -> esc(cp)
            St.ESC_INT -> { designate(escInt, cp); st = St.GROUND }
            St.CSI -> if (cp == 0x1B) { st = St.ESC } else if (cp in 0x40..0x7E) { st = St.GROUND; csi(cp.toChar(), buf.toString()) } else if (cp in 0x20..0x3F) buf.appendCodePoint(cp) else if (cp >= 0x80) { st = St.GROUND }
            St.OSC -> when {
                cp == 0x07 -> { endOsc() }
                cp == 0x1B -> strEsc = true
                strEsc && cp == '\\'.code -> endOsc()
                else -> { strEsc = false; if (buf.length < 512) buf.appendCodePoint(cp) }
            }
            St.STR -> when { cp == 0x07 -> st = St.GROUND; cp == 0x1B -> strEsc = true; strEsc && cp == '\\'.code -> { st = St.GROUND; strEsc = false }; else -> strEsc = false }
        }
    }

    private fun endOsc() {
        st = St.GROUND; strEsc = false
        val s = buf.toString(); val semi = s.indexOf(';')
        if (semi > 0 && (s.substring(0, semi) == "0" || s.substring(0, semi) == "2")) title = s.substring(semi + 1)
    }

    private fun esc(cp: Int) {
        st = St.GROUND
        when (cp.toChar()) {
            '[' -> { st = St.CSI; buf.setLength(0) }
            ']' -> { st = St.OSC; buf.setLength(0); strEsc = false }
            'P', 'X', '^', '_' -> { st = St.STR; strEsc = false }
            '(', ')', '*', '+', '#', ' ', '%' -> { st = St.ESC_INT; escInt = cp.toChar() }
            '7' -> saveCursor(); '8' -> restoreCursor()
            'D' -> lineFeed(); 'E' -> { x = 0; lineFeed() }
            'M' -> reverseIndex()
            'c' -> reset()
            '=', '>', '\\' -> {}
            else -> {}
        }
    }

    private fun designate(which: Char, set: Int) {
        val c = set.toChar()
        when (which) { '(' -> g0 = c; ')' -> g1 = c }
    }

    private fun csi(final: Char, raw: String) {
        var prefix = ' '
        var p = raw
        if (p.isNotEmpty() && p[0] in "?>=<") { prefix = p[0]; p = p.substring(1) }
        val inter = p.takeLastWhile { it in " !\"#$%&'" }
        p = p.dropLast(inter.length)
        val a = if (p.isEmpty()) emptyList() else p.replace(':', ';').split(';').map { it.toIntOrNull() }
        fun n(i: Int, def: Int) = (a.getOrNull(i) ?: def).let { if (it == 0 && def == 1) 1 else it }
        pendingWrap = pendingWrap && final in "mhl"   // de meeste bewegingen heffen een uitgestelde wrap op
        when (final) {
            'A' -> y = maxOf(if (y >= top) top else 0, y - n(0, 1))
            'B' -> y = minOf(if (y <= bottom) bottom else rows - 1, y + n(0, 1))
            'C' -> x = minOf(cols - 1, x + n(0, 1))
            'D' -> x = maxOf(0, x - n(0, 1))
            'E' -> { y = minOf(rows - 1, y + n(0, 1)); x = 0 }
            'F' -> { y = maxOf(0, y - n(0, 1)); x = 0 }
            'G', '`' -> x = (n(0, 1) - 1).coerceIn(0, cols - 1)
            'H', 'f' -> { y = (n(0, 1) - 1).coerceIn(0, rows - 1); x = (n(1, 1) - 1).coerceIn(0, cols - 1) }
            'd' -> y = (n(0, 1) - 1).coerceIn(0, rows - 1)
            'J' -> eraseDisplay(a.getOrNull(0) ?: 0)
            'K' -> eraseLine(a.getOrNull(0) ?: 0)
            'L' -> insertLines(n(0, 1)); 'M' -> deleteLines(n(0, 1))
            '@' -> insertChars(n(0, 1)); 'P' -> deleteChars(n(0, 1)); 'X' -> eraseChars(n(0, 1))
            'S' -> repeat(n(0, 1)) { scrollUp() }; 'T' -> repeat(n(0, 1)) { scrollDown() }
            'm' -> sgr(a)
            'r' -> { val t = n(0, 1) - 1; val b = (a.getOrNull(1) ?: rows).let { if (it == 0) rows else it } - 1; if (t < b && b < rows) { top = t; bottom = b }; x = 0; y = 0 }
            's' -> if (prefix == ' ') saveCursor()
            'u' -> if (prefix == ' ') restoreCursor()
            'h' -> setModes(a, true, prefix)
            'l' -> setModes(a, false, prefix)
            'n' -> if (prefix == ' ') when (a.getOrNull(0)) { 5 -> reply("\u001B[0n"); 6 -> reply("\u001B[${y + 1};${x + 1}R") }
            'c' -> if (prefix == '>') reply("\u001B[>0;276;0c") else if (prefix == ' ') reply("\u001B[?62;22c")
            't' -> if (a.getOrNull(0) == 18) reply("\u001B[8;$rows;${cols}t")
            'q' -> {} // cursorvorm
            else -> {}
        }
    }

    private fun setModes(a: List<Int?>, on: Boolean, prefix: Char) {
        if (prefix != '?') return
        for (m in a) when (m) {
            1 -> appCursorKeys = on
            7 -> autowrap = on
            25 -> cursorVisible = on
            47, 1047 -> useAlt(on, clear = false)
            1048 -> if (on) saveCursor() else restoreCursor()
            1049 -> { if (on) { saveCursor(); useAlt(true, clear = true) } else { useAlt(false, clear = false); restoreCursor() } }
            2004 -> bracketedPaste = on
            else -> {}
        }
    }

    private fun useAlt(on: Boolean, clear: Boolean) {
        if (on == altActive) return
        altActive = on; scr = if (on) alt else main
        if (on && clear) { for (i in scr.cp.indices) { scr.cp[i] = 32; scr.fg[i] = -1; scr.bg[i] = -1; scr.at[i] = 0 } }
        top = 0; bottom = rows - 1; pendingWrap = false
    }

    private fun sgr(a: List<Int?>) {
        if (a.isEmpty()) { pfg = -1; pbg = -1; pat = 0; return }
        var i = 0
        while (i < a.size) {
            when (val v = a[i] ?: 0) {
                0 -> { pfg = -1; pbg = -1; pat = 0 }
                1 -> pat = pat or 1; 2 -> pat = pat or 2; 3 -> pat = pat or 4; 4, 21 -> pat = pat or 8; 7 -> pat = pat or 16; 8 -> pat = pat or 64; 9 -> pat = pat or 32
                22 -> pat = pat and 3.inv(); 23 -> pat = pat and 4.inv(); 24 -> pat = pat and 8.inv(); 27 -> pat = pat and 16.inv(); 28 -> pat = pat and 64.inv(); 29 -> pat = pat and 32.inv()
                in 30..37 -> pfg = v - 30; 39 -> pfg = -1; in 40..47 -> pbg = v - 40; 49 -> pbg = -1
                in 90..97 -> pfg = v - 90 + 8; in 100..107 -> pbg = v - 100 + 8
                38, 48 -> {
                    val mode = a.getOrNull(i + 1)
                    val color = if (mode == 5) { i += 2; (a.getOrNull(i) ?: 0).coerceIn(0, 255) }
                    else if (mode == 2) { val r = a.getOrNull(i + 2) ?: 0; val g = a.getOrNull(i + 3) ?: 0; val b = a.getOrNull(i + 4) ?: 0; i += 4; 0x01000000 or ((r and 255) shl 16) or ((g and 255) shl 8) or (b and 255) } else -2
                    if (color != -2) { if (v == 38) pfg = color else pbg = color }
                }
            }
            i++
        }
    }

    // ---------- scherm-operaties ----------
    private fun idx(cx: Int, cy: Int) = cy * cols + cx

    private fun put(cp0: Int) {
        var cp = cp0
        val set = if (shift) g1 else g0
        if (set == '0' && cp in 0x5F..0x7E) cp = DEC_GRAPHICS[cp - 0x5F]
        val w = charWidth(cp); if (w == 0) return
        if (pendingWrap && autowrap) { x = 0; lineFeed(); pendingWrap = false }
        if (w == 2 && x == cols - 1) { if (autowrap) { clearCell(x, y); x = 0; lineFeed() } else return }
        val i = idx(x, y)
        scr.cp[i] = cp; scr.fg[i] = pfg; scr.bg[i] = pbg; scr.at[i] = pat
        if (w == 2) { scr.cp[i + 1] = -1; scr.fg[i + 1] = pfg; scr.bg[i + 1] = pbg; scr.at[i + 1] = pat }
        x += w
        if (x >= cols) { x = cols - 1; pendingWrap = true }
    }

    private fun clearCell(cx: Int, cy: Int) { val i = idx(cx, cy); scr.cp[i] = 32; scr.fg[i] = -1; scr.bg[i] = pbg; scr.at[i] = 0 }
    private fun clearRange(from: Int, to: Int) { for (i in from until to) { scr.cp[i] = 32; scr.fg[i] = -1; scr.bg[i] = pbg; scr.at[i] = 0 } }

    private fun tab() { x = minOf(cols - 1, (x / 8 + 1) * 8); pendingWrap = false }

    private fun lineFeed() { if (y == bottom) scrollUp() else if (y < rows - 1) y++ }
    private fun reverseIndex() { if (y == top) scrollDown() else if (y > 0) y-- }

    private fun pushScrollback(r: Row) { scrollback.addLast(r); while (scrollback.size > maxScrollback) scrollback.removeFirst() }

    private fun scrollUp() {
        if (scr === main && top == 0) pushScrollback(scr.row(0))
        val c = cols
        System.arraycopy(scr.cp, (top + 1) * c, scr.cp, top * c, (bottom - top) * c); System.arraycopy(scr.fg, (top + 1) * c, scr.fg, top * c, (bottom - top) * c)
        System.arraycopy(scr.bg, (top + 1) * c, scr.bg, top * c, (bottom - top) * c); System.arraycopy(scr.at, (top + 1) * c, scr.at, top * c, (bottom - top) * c)
        clearRange(bottom * c, (bottom + 1) * c)
    }

    private fun scrollDown() {
        val c = cols
        System.arraycopy(scr.cp, top * c, scr.cp, (top + 1) * c, (bottom - top) * c); System.arraycopy(scr.fg, top * c, scr.fg, (top + 1) * c, (bottom - top) * c)
        System.arraycopy(scr.bg, top * c, scr.bg, (top + 1) * c, (bottom - top) * c); System.arraycopy(scr.at, top * c, scr.at, (top + 1) * c, (bottom - top) * c)
        clearRange(top * c, (top + 1) * c)
    }

    private fun insertLines(n: Int) { if (y in top..bottom) { val save = top; top = y; repeat(minOf(n, bottom - y + 1)) { scrollDown() }; top = save; x = 0 } }
    private fun deleteLines(n: Int) { if (y in top..bottom) { val save = top; top = y; val keep = scr === main; repeat(minOf(n, bottom - y + 1)) { scrollUpNoHistory() }; top = save; x = 0; if (keep) Unit } }
    private fun scrollUpNoHistory() {
        val c = cols
        System.arraycopy(scr.cp, (top + 1) * c, scr.cp, top * c, (bottom - top) * c); System.arraycopy(scr.fg, (top + 1) * c, scr.fg, top * c, (bottom - top) * c)
        System.arraycopy(scr.bg, (top + 1) * c, scr.bg, top * c, (bottom - top) * c); System.arraycopy(scr.at, (top + 1) * c, scr.at, top * c, (bottom - top) * c)
        clearRange(bottom * c, (bottom + 1) * c)
    }

    private fun eraseLine(mode: Int) {
        when (mode) { 0 -> clearRange(idx(x, y), idx(0, y) + cols); 1 -> clearRange(idx(0, y), idx(x, y) + 1); 2 -> clearRange(idx(0, y), idx(0, y) + cols) }
    }

    private fun eraseDisplay(mode: Int) {
        when (mode) {
            0 -> clearRange(idx(x, y), cols * rows)
            1 -> clearRange(0, idx(x, y) + 1)
            2 -> clearRange(0, cols * rows)
            3 -> { scrollback.clear(); clearRange(0, cols * rows) }
        }
    }

    private fun insertChars(n: Int) {
        val k = minOf(n, cols - x); val base = idx(0, y)
        for (arr in listOf(scr.cp, scr.fg, scr.bg, scr.at)) System.arraycopy(arr, base + x, arr, base + x + k, cols - x - k)
        clearRange(base + x, base + x + k)
    }
    private fun deleteChars(n: Int) {
        val k = minOf(n, cols - x); val base = idx(0, y)
        for (arr in listOf(scr.cp, scr.fg, scr.bg, scr.at)) System.arraycopy(arr, base + x + k, arr, base + x, cols - x - k)
        clearRange(base + cols - k, base + cols)
    }
    private fun eraseChars(n: Int) { val k = minOf(n, cols - x); clearRange(idx(x, y), idx(x, y) + k) }

    private fun saveCursor() { savedX = x; savedY = y; savedFg = pfg; savedBg = pbg; savedAt = pat }
    private fun restoreCursor() { x = savedX.coerceIn(0, cols - 1); y = savedY.coerceIn(0, rows - 1); pfg = savedFg; pbg = savedBg; pat = savedAt; pendingWrap = false }

    private fun reset() {
        scr = main; altActive = false; for (i in main.cp.indices) { main.cp[i] = 32; main.fg[i] = -1; main.bg[i] = -1; main.at[i] = 0 }
        x = 0; y = 0; pfg = -1; pbg = -1; pat = 0; top = 0; bottom = rows - 1; g0 = 'B'; g1 = 'B'; shift = false; cursorVisible = true; appCursorKeys = false; bracketedPaste = false; autowrap = true; pendingWrap = false
    }

    companion object {
        private val DEC_GRAPHICS = intArrayOf(
            0x20, 0x25C6, 0x2592, 0x2409, 0x240C, 0x240D, 0x240A, 0x00B0, 0x00B1, 0x2424, 0x240B, 0x2518, 0x2510, 0x250C, 0x2514, 0x253C,
            0x23BA, 0x23BB, 0x2500, 0x23BC, 0x23BD, 0x251C, 0x2524, 0x2534, 0x252C, 0x2502, 0x2264, 0x2265, 0x03C0, 0x2260, 0x00A3, 0x00B7,
        ) // index 0 = 0x5F

        /** Breedte van een teken in cellen: 0 (combineren), 1 of 2 (CJK/emoji). */
        fun charWidth(cp: Int): Int {
            if (cp == 0x200D || cp in 0xFE00..0xFE0F || cp in 0x0300..0x036F || cp in 0x20D0..0x20FF) return 0
            val t = Character.getType(cp)
            if (t == Character.NON_SPACING_MARK.toInt() || t == Character.ENCLOSING_MARK.toInt() || t == Character.FORMAT.toInt()) return 0
            if (cp in 0x1100..0x115F || cp in 0x2E80..0xA4CF || cp in 0xAC00..0xD7A3 || cp in 0xF900..0xFAFF || cp in 0xFE30..0xFE6F || cp in 0xFF00..0xFF60 || cp in 0xFFE0..0xFFE6 ||
                cp in 0x1F300..0x1F64F || cp in 0x1F680..0x1F6FF || cp in 0x1F900..0x1F9FF || cp in 0x1FA70..0x1FAFF || cp in 0x20000..0x3FFFD) return 2
            return 1
        }
    }
}
