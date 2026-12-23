package nl.serverhub.desktop

import nl.serverhub.ui.*
import java.io.File
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

data class RestorePoint(val file: File, val time: Long, val reason: String, val size: Long)

/**
 * Herstelpunten van de ServerDeck-configuratie (servers, apps, instellingen, vertrouwde sleutels, versleutelde wachtwoorden).
 * Elke zip bevat een manifest met SHA-256 per bestand, zodat een beschadigde backup nooit wordt teruggezet.
 */
class RestorePoints(private val data: File, private val keep: Int = 10) {
    private val dir = File(data, "backups")
    private fun configFiles() = data.listFiles().orEmpty().filter { it.isFile && (it.name in FIXED || (it.name.startsWith("apps-") && it.name.endsWith(".json"))) }.sortedBy { it.name }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    fun list(): List<RestorePoint> = dir.listFiles { f -> f.name.endsWith(".zip") }.orEmpty()
        .map { RestorePoint(it, it.lastModified(), it.name.removeSuffix(".zip").split('_', limit = 3).getOrElse(2) { "manual" }.replace(Regex("-\\d+$"), ""), it.length()) }
        .sortedWith(compareByDescending<RestorePoint> { it.time }.thenByDescending { it.file.name })

    /** Null als er nog niets te bewaren is. */
    @Synchronized fun create(reason: String): RestorePoint? {
        val files = configFiles(); if (files.isEmpty()) return null
        dir.mkdirs()
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        val target = generateSequence(0) { it + 1 }.map { File(dir, "${stamp}_$reason${if (it == 0) "" else "-$it"}.zip") }.first { !it.exists() }
        val tmp = File(dir, target.name + ".tmp")
        ZipOutputStream(tmp.outputStream()).use { z ->
            val manifest = StringBuilder()
            files.forEach { f -> val b = f.readBytes(); manifest.appendLine("${sha(b)}  ${f.name}"); z.putNextEntry(ZipEntry(f.name)); z.write(b); z.closeEntry() }
            z.putNextEntry(ZipEntry(MANIFEST)); z.write(manifest.toString().toByteArray()); z.closeEntry()
        }
        check(tmp.renameTo(target)) { "Could not save the restore point" }
        list().filter { it.reason == reason }.drop(keep).forEach { it.file.delete() }
        return list().first { it.file.name == target.name }
    }

    /** Leest en controleert; gooit een fout bij een beschadigde of vreemde zip. */
    fun read(file: File): Map<String, ByteArray> = ZipFile(file).use { z ->
        val manifest = z.getEntry(MANIFEST) ?: error("Not a ServerDeck backup")
        String(z.getInputStream(manifest).readBytes()).lines().filter { it.isNotBlank() }.associate { line ->
            val (hash, name) = line.split("  ", limit = 2)
            require(name in FIXED || Regex("apps-[A-Za-z0-9-]+\\.json").matches(name)) { "Unexpected file in backup: $name" }
            val bytes = z.getInputStream(z.getEntry(name) ?: error("Backup is incomplete: $name")).readBytes()
            require(sha(bytes) == hash) { "Backup is damaged: $name" }
            name to bytes
        }
    }
    fun isValid(file: File) = runCatching { read(file) }.isSuccess

    /** Controleert eerst, bewaart de huidige toestand, en zet dan pas terug. */
    @Synchronized fun restore(file: File) {
        val content = read(file)
        create("before-restore")
        configFiles().filter { it.name !in content }.forEach { it.delete() }
        content.forEach { (name, bytes) -> val tmp = File(data, "$name.tmp"); tmp.writeBytes(bytes); java.nio.file.Files.move(tmp.toPath(), File(data, name).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
    }
    /** Eén automatisch herstelpunt per dag. */
    fun daily(now: Long = System.currentTimeMillis()) { if (list().none { it.reason == "daily" && now - it.time < 20 * 3600_000L }) create("daily") }

    companion object { private const val MANIFEST = "manifest.sha256"; private val FIXED = setOf("profiles.json", "known_hosts.json", "settings.json", "secrets.json", "master.key", "master.keyring") }
}
