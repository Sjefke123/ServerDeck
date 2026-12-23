package nl.serverhub.app.backup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.serverhub.app.HubApp
import nl.serverhub.app.security.KeystoreCipher
import nl.serverhub.app.security.SecretCipher
import nl.serverhub.app.storage.HubJson
import java.io.File

/**
 * Kopieën van alle ServerDeck-gegevens op dit toestel: elke dag één, en vóór een update of terugzetten. Versleuteld met een sleutel uit
 * de Android Keystore, dus buiten dit toestel onbruikbaar.
 */
class RestorePoints(private val app: HubApp, private val cipher: SecretCipher = KeystoreCipher("serverdeck_restore_v1")) {
    class Point(val file: File, val time: Long, val reason: String) { val size get() = file.length() }
    private val dir get() = File(app.filesDir, "restore").apply { mkdirs() }

    fun list(): List<Point> = dir.listFiles().orEmpty().mapNotNull { f -> val n = f.name.removeSuffix(".bin"); n.substringBefore('-').toLongOrNull()?.let { Point(f, it, n.substringAfter('-')) } }.sortedByDescending { it.time }

    /** Voor een app die leeg begint: het nieuwste punt waar echt een server in staat. */
    suspend fun latestWithServers(): Point? = list().firstOrNull { p -> runCatching { read(p).profiles.isNotEmpty() }.getOrDefault(false) }

    suspend fun create(reason: String) = withContext(Dispatchers.IO) {
        if (reason != "manual" && app.store.profiles.get().isEmpty()) return@withContext   // niets om te bewaren
        val text = HubJson.encodeToString(ConfigSnapshot.serializer(), HubConfigBackup.collect(app.store, app.secrets, includeSecrets = true))
        val out = File(dir, "${System.currentTimeMillis()}-$reason.bin"); val tmp = File(dir, "new.tmp"); tmp.writeBytes(cipher.encrypt(text.toByteArray())); tmp.renameTo(out)
        list().filter { it.reason == reason }.drop(KEEP).forEach { it.file.delete() }
    }
    /** Hooguit één keer per dag, en alleen als er iets te bewaren is. */
    suspend fun daily() { if (app.store.profiles.get().isNotEmpty() && list().none { it.reason == "daily" && System.currentTimeMillis() - it.time < 20 * 3600_000L }) create("daily") }

    suspend fun read(p: Point): ConfigSnapshot = withContext(Dispatchers.IO) { HubConfigBackup.decode(String(try { cipher.decrypt(p.file.readBytes()) } catch (e: Exception) { throw IllegalStateException("This restore point is damaged.") }), null) }
    suspend fun restore(p: Point) { val s = read(p); create("before-restore"); app.applyConfig(s) }
    fun clear() { dir.listFiles()?.forEach { it.delete() } }

    companion object {
        const val KEEP = 10
        fun label(reason: String) = when (reason) { "manual" -> "Made by you"; "daily" -> "Daily"; "before-update" -> "Before an update"; "before-restore" -> "Before restoring"; else -> reason }
    }
}
