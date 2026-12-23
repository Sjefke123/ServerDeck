package nl.serverhub.desktop

import nl.serverhub.ui.*
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Eigen logboek van de app (~/.serverdeck/serverdeck.log) met rotatie. Geheimen worden niet gelogd. */
class AppLog(private val dir: File, private val maxBytes: Long = 1_000_000, private val keep: Int = 3) {
    private val file = File(dir, "serverdeck.log")
    private val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    @Synchronized fun add(level: String, tag: String, message: String) {
        runCatching {
            dir.mkdirs()
            if (file.length() > maxBytes) rotate()
            file.appendText("${LocalDateTime.now().format(time)} $level $tag: ${redact(message).replace("\n", "\n    ")}\n")
        }
    }
    private fun rotate() {
        File(dir, "serverdeck.log.$keep").delete()
        for (i in keep - 1 downTo 1) File(dir, "serverdeck.log.$i").renameTo(File(dir, "serverdeck.log.${i + 1}"))
        file.renameTo(File(dir, "serverdeck.log.1"))
    }
    @Synchronized fun lines(max: Int = 1000): List<String> = (listOf(File(dir, "serverdeck.log.1"), file)).filter { it.exists() }.flatMap { it.readLines() }.takeLast(max)

    fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e -> add("CRASH", t.name, e.stackTraceToString().take(8000)); previous?.uncaughtException(t, e) }
    }
    companion object {
        private val SECRET = Regex("(?i)(password|passwd|passphrase|token|secret|authorization)([\"' ]*[:=]\\s*)(\\S+)")
        fun redact(s: String) = SECRET.replace(s) { "${it.groupValues[1]}${it.groupValues[2]}***" }.replace(Regex("-----BEGIN[^-]*PRIVATE KEY-----[\\s\\S]*?(-----END[^-]*PRIVATE KEY-----|$)"), "[private key removed]")
    }
}
