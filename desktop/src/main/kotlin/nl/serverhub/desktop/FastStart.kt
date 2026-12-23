package nl.serverhub.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import nl.serverhub.ui.*
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/**
 * Sneller opstarten. Java leest bij elke start duizenden klassen in en controleert die. Na de eerste start van een versie zet ServerDeck
 * ze één keer klaar in een bestand naast de app (AppCDS); daarna staat het venster er in ongeveer de helft van de tijd.
 * Ontbreekt het bestand of hoort het bij andere app-bestanden, dan slaat Java het over en start ServerDeck zoals altijd.
 */
object FastStart {
    /** Staat in de instellingen van de installatie (desktop/build.gradle.kts). Leeg bij de losse jar en op de Mac; bij het Debian-pakket doet het pakket dit zelf. */
    private val file = System.getProperty("serverdeck.faststart")?.let(::File)
    private val launcher = System.getProperty("jpackage.app-path")?.let(::File)
    private val isWindows = System.getProperty("os.name").startsWith("Windows")

    fun needed(): Boolean {
        val f = file ?: return false; val jars = f.parentFile?.listFiles { j -> j.extension == "jar" } ?: return false
        return launcher?.canExecute() == true && f.parentFile.canWrite() && (!f.exists() || jars.any { it.lastModified() > f.lastModified() })
    }

    /** Maakt het bestand in een apart proces met lage prioriteit. Het komt pas op zijn plek als ServerDeck er echt mee start. */
    suspend fun make(): Boolean = withContext(Dispatchers.IO) {
        val f = file!!; val list = File(f.path + ".list"); val new = File(f.path + ".new")
        try {
            list.delete(); new.delete()
            run("--learn", "-Xshare:auto -XX:DumpLoadedClassList=\"$list\"", 120)
            if (!list.exists()) return@withContext false
            run("--version", "-Xshare:dump -XX:SharedClassListFile=\"$list\" -XX:SharedArchiveFile=\"$new\"", 180)
            if (!new.exists() || run("--version", "-Xshare:on -XX:SharedArchiveFile=\"$new\"", 60)?.lines()?.any { it.trim() == Updates.version } != true) return@withContext false
            f.parentFile.listFiles { o -> o != f && o != new && o != list && o.name.startsWith("faststart-") }?.forEach { it.delete() }   // van vorige versies
            f.delete(); new.renameTo(f)
        } finally { list.delete(); new.delete() }
    }
    private fun run(arg: String, options: String, seconds: Long): String? {
        val out = File.createTempFile("serverdeck", ".txt")
        try {
            val cmd = listOf(launcher!!.path, arg).let { if (isWindows || !File("/usr/bin/nice").exists()) it else listOf("/usr/bin/nice", "-n", "15") + it }
            val p = program(cmd).redirectErrorStream(true).redirectOutput(out).apply { environment().merge("_JAVA_OPTIONS", options) { a, b -> "$a $b" } }.start()
            if (!p.waitFor(seconds, TimeUnit.SECONDS)) { p.destroyForcibly(); return null }
            return if (p.exitValue() == 0) out.readText() else null
        } finally { out.delete() }
    }

    /** Wat dat aparte proces doet: het beginscherm tekenen zonder venster en de rest van de app inladen. Java bewaart bij het afsluiten wat er geladen is. */
    fun learn() {
        System.setProperty("java.awt.headless", "true")
        val dir = kotlin.io.path.createTempDirectory("serverdeck").toFile()
        try {
            runBlocking {
                val scope = CoroutineScope(coroutineContext); val store = DesktopStore(dir)
                val app = AppState(store, AppLog(store.dir), scope, { _, _ -> }, false) {}
                val scene = ImageComposeScene(1240, 820, Density(1f), coroutineContext) { ThemeId.of(app.prefs.theme).let { t -> ServerDeckTheme(t, accentColor(app.prefs.accent, t)) { DeckMenus { AppRoot(app) } } } }
                try { repeat(8) { i -> scene.render(i * 50_000_000L).close(); delay(50) } } finally { scene.close() }
                scope.coroutineContext.job.children.forEach { it.cancel() }
            }
        } finally { dir.deleteRecursively() }
        val loader = javaClass.classLoader
        file?.parentFile?.listFiles { j -> j.extension == "jar" && SKIP.none { j.name.startsWith(it) } }?.forEach { jar ->
            ZipFile(jar).use { z -> z.entries().asSequence().map { it.name }.filter { it.endsWith(".class") && !it.startsWith("META-INF") && it != "module-info.class" }
                .forEach { runCatching { Class.forName(it.removeSuffix(".class").replace('/', '.'), false, loader) } } }
        }
    }
    private val SKIP = listOf("bcprov", "core-3", "kotlinx-datetime", "annotation", "material-desktop")
}
