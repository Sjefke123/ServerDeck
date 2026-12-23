package nl.serverhub.app.ssh

/** Toets-codes zoals een echte terminal ze verstuurt. Puur, dus testbaar. */
object Keys {
    fun arrow(dir: Char, appMode: Boolean) = if (appMode) "\u001BO$dir" else "\u001B[$dir"
    fun home(appMode: Boolean) = if (appMode) "\u001BOH" else "\u001B[H"
    fun end(appMode: Boolean) = if (appMode) "\u001BOF" else "\u001B[F"
    const val PGUP = "\u001B[5~"; const val PGDN = "\u001B[6~"; const val DEL = "\u001B[3~"; const val BACKSPACE = "\u007F"; const val ENTER = "\r"; const val TAB = "\t"; const val ESC = "\u001B"
    const val SHIFT_TAB = "\u001B[Z"
    /** Ctrl+letter -> besturingsteken (Ctrl+C = 0x03). */
    fun ctrl(c: Char): String? = when (c.lowercaseChar()) { in 'a'..'z' -> (c.lowercaseChar().code - 96).toChar().toString(); '[' -> ESC; '\\' -> "\u001C"; ']' -> "\u001D"; ' ' -> "\u0000"; else -> null }
    /** Zonder verborgen stuurtekens: die kunnen in gekopieerde tekst van een website zitten en zouden zelf een opdracht kunnen uitvoeren. */
    fun paste(text: String, bracketed: Boolean): String {
        val clean = text.filter { it == '\t' || it == '\r' || it == '\n' || (it.code >= 32 && it.code !in 127..159) }
        return if (bracketed) "\u001B[200~$clean\u001B[201~" else clean
    }
}

