package nl.serverhub.app.ssh

/**
 * Beperkte terminal-emulatie voor regelgebaseerde shells: tekst, \r \n \b, kleuren (SGR), wissen van regel (CSI K),
 * cursor links/rechts, en het negeren van overige escape-sequenties. Géén volledig-scherm-apps (vim/htop).
 */
class AnsiTerminal(private val maxLines: Int = 3000) {
    data class Cell(val ch: Char, val fg: Int, val bold: Boolean)
    class Line { val cells = ArrayList<Cell>() }

    val lines = ArrayList<Line>().apply { add(Line()) }
    private var col = 0
    private var fg = -1       // -1 = standaard, 0..15 = ANSI palette, >= 0x1000000 = 24-bit RGB (|0x1000000)
    private var bold = false
    private enum class St { TEXT, ESC, CSI, OSC, OSC_ESC }
    private var st = St.TEXT
    private val csi = StringBuilder()
    /** Teller die oploopt bij elke wijziging, zodat de UI kan herrenderen. */
    var version = 0L; private set

    /** Onveranderlijke kopie van de laatste regels; veilig om vanuit de UI-thread te lezen terwijl de lees-thread verder schrijft. */
    @Volatile var snapshot: List<List<Cell>> = emptyList(); private set

    @Synchronized fun feed(s: String) {
        s.forEach(::ch); version++
        snapshot = lines.takeLast(600).map { it.cells.toList() }
    }

    private fun ch(c: Char) {
        when (st) {
            St.TEXT -> when (c) {
                '\u001B' -> st = St.ESC
                '\n' -> { newLine() }
                '\r' -> col = 0
                '\b' -> if (col > 0) col--
                '\t' -> { val n = 8 - (col % 8); repeat(n) { put(' ') } }
                '\u0007', '\u0000' -> {}
                else -> if (c >= ' ') put(c)
            }
            St.ESC -> when (c) {
                '[' -> { st = St.CSI; csi.setLength(0) }
                ']' -> st = St.OSC
                else -> st = St.TEXT // andere 2-tekens-sequenties negeren
            }
            St.CSI -> if (c in '@'..'~') { st = St.TEXT; csi(c, csi.toString()) } else csi.append(c)
            St.OSC -> when (c) { '\u0007' -> st = St.TEXT; '\u001B' -> st = St.OSC_ESC }
            St.OSC_ESC -> st = St.TEXT
        }
    }

    private fun newLine() { lines.add(Line()); col = 0; if (lines.size > maxLines) lines.removeAt(0) }

    private fun put(c: Char) {
        val l = lines.last()
        while (l.cells.size < col) l.cells.add(Cell(' ', -1, false))
        val cell = Cell(c, fg, bold)
        if (col < l.cells.size) l.cells[col] = cell else l.cells.add(cell)
        col++
    }

    private fun csi(final: Char, params: String) {
        val p = params.removePrefix("?").split(';').map { it.toIntOrNull() }
        when (final) {
            'm' -> sgr(p)
            'K' -> { val l = lines.last(); when (p.firstOrNull() ?: 0) { 0 -> while (l.cells.size > col) l.cells.removeAt(l.cells.size - 1); 2 -> { l.cells.clear() }; 1 -> for (i in 0 until minOf(col, l.cells.size)) l.cells[i] = Cell(' ', -1, false) } }
            'C' -> col += (p.firstOrNull() ?: 1).coerceAtLeast(1)
            'D' -> col = (col - (p.firstOrNull() ?: 1).coerceAtLeast(1)).coerceAtLeast(0)
            'G' -> col = ((p.firstOrNull() ?: 1) - 1).coerceAtLeast(0)
            'P' -> { val l = lines.last(); repeat((p.firstOrNull() ?: 1).coerceAtLeast(1)) { if (col < l.cells.size) l.cells.removeAt(col) } }
            'J' -> if ((p.firstOrNull() ?: 0) >= 2) { lines.clear(); lines.add(Line()); col = 0 }
            else -> {}
        }
    }

    private fun sgr(p: List<Int?>) {
        if (p.isEmpty()) { fg = -1; bold = false; return }
        var i = 0
        while (i < p.size) {
            when (val v = p[i] ?: 0) {
                0 -> { fg = -1; bold = false }
                1 -> bold = true; 22 -> bold = false
                in 30..37 -> fg = v - 30; in 90..97 -> fg = v - 90 + 8; 39 -> fg = -1
                38 -> {
                    if (p.getOrNull(i + 1) == 5) { fg = (p.getOrNull(i + 2) ?: 7).coerceIn(0, 255).let { xterm256(it) }; i += 2 }
                    else if (p.getOrNull(i + 1) == 2) { val r = p.getOrNull(i + 2) ?: 0; val g = p.getOrNull(i + 3) ?: 0; val b = p.getOrNull(i + 4) ?: 0; fg = 0x1000000 or ((r and 255) shl 16) or ((g and 255) shl 8) or (b and 255); i += 4 }
                }
                else -> {}
            }
            i++
        }
    }

    private fun level(x: Int) = if (x == 0) 0 else 55 + 40 * x
    private fun xterm256(n: Int): Int = when {
        n < 16 -> n
        n < 232 -> { val k = n - 16; 0x1000000 or (level(k / 36) shl 16) or (level((k / 6) % 6) shl 8) or level(k % 6) }
        else -> { val g = 8 + (n - 232) * 10; 0x1000000 or (g shl 16) or (g shl 8) or g }
    }

    @Synchronized fun plainText(): String = lines.joinToString("\n") { l -> l.cells.joinToString("") { it.ch.toString() }.trimEnd() }

    companion object {
        val PALETTE = intArrayOf(
            0x000000, 0xCD3131, 0x0DBC79, 0xE5E510, 0x2472C8, 0xBC3FBC, 0x11A8CD, 0xE5E5E5,
            0x666666, 0xF14C4C, 0x23D18B, 0xF5F543, 0x3B8EEA, 0xD670D6, 0x29B8DB, 0xFFFFFF,
        )
    }
}
