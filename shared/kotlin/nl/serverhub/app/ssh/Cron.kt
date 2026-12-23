package nl.serverhub.app.ssh

/** Beheert precies één regel van ServerDeck in de crontab; alle andere regels blijven ongemoeid. */
object Cron {
    const val MARK = "# serverdeck-backup"
    fun line(hour: Int, command: String) = "0 $hour * * * ${command.replace("%", "\\%")} >/dev/null 2>&1 $MARK"
    fun hourOf(crontab: String): Int? = crontab.lines().firstOrNull { it.trimEnd().endsWith(MARK) }?.trim()?.split(Regex("\\s+"))?.getOrNull(1)?.toIntOrNull()
    fun replace(crontab: String, line: String?): String {
        val kept = crontab.lines().filterNot { it.trimEnd().endsWith(MARK) }.dropLastWhile { it.isBlank() }
        return (kept + listOfNotNull(line)).joinToString("") { "$it\n" }
    }
}
