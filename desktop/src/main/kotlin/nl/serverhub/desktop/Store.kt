package nl.serverhub.desktop

import nl.serverhub.ui.*
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import nl.serverhub.app.model.AppEntry
import nl.serverhub.app.model.KnownHost
import nl.serverhub.app.model.NotifRecord
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.serverapi.AuditEntry
import nl.serverhub.app.serverapi.AuditStore
import nl.serverhub.app.serverapi.MetricSample
import nl.serverhub.app.storage.HubJson
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Alles staat in ~/.serverdeck, alleen leesbaar voor de gebruiker zelf. Wachtwoorden zijn AES-GCM-versleuteld; zie [KeyVault] voor de sleutel. */
class DesktopStore(val dir: File = File(System.getProperty("user.home"), ".serverdeck")) {
    init { dir.mkdirs(); runCatching { Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString("rwx------")) } }
    private val strings = MapSerializer(String.serializer(), String.serializer()); private val profileList = ListSerializer(ServerProfile.serializer()); private val appList = ListSerializer(AppEntry.serializer())
    val vault = KeyVault(dir)

    private fun <T> read(name: String, s: KSerializer<T>, default: T): T {
        val f = File(dir, name); if (!f.exists()) return default
        return runCatching { HubJson.decodeFromString(s, f.readText()) }.getOrElse {
            // onleesbaar bestand niet stilletjes overschrijven: bewaar een kopie om te kunnen herstellen
            runCatching { val copy = File(dir, "$name.damaged"); if (!copy.exists()) f.copyTo(copy) }; default
        }
    }
    private fun <T> write(name: String, s: KSerializer<T>, v: T) = writeBytes(name, HubJson.encodeToString(s, v).toByteArray())
    internal fun writeBytes(name: String, data: ByteArray) {
        val tmp = File(dir, "$name.tmp")
        if (!tmp.exists()) runCatching { Files.createFile(tmp.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))) }
        tmp.writeBytes(data); Files.move(tmp.toPath(), File(dir, name).toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    @Synchronized fun profiles(): List<ServerProfile> = read("profiles.json", profileList, emptyList())
    @Synchronized fun setProfiles(l: List<ServerProfile>) = write("profiles.json", profileList, l)
    /** Bestaande servers houden hun plaats in de lijst. */
    @Synchronized fun saveProfile(p: ServerProfile) { val l = profiles(); setProfiles(if (l.any { it.id == p.id }) l.map { if (it.id == p.id) p else it } else l + p) }
    @Synchronized fun deleteProfile(id: String) {
        val all = profiles()
        all.firstOrNull { it.id == id }?.let { p -> if (all.none { it.id != id && it.sshHost == p.sshHost && it.sshPort == p.sshPort }) setKnownHosts(knownHosts().filterNot { it.hostPort == "${p.sshHost}:${p.sshPort}" }) }
        setProfiles(all.filterNot { it.id == id }); secretPut("pw:$id", null); listOf("apps-$id.json", "metrics-$id.json", "alerts-$id.json").forEach { File(dir, it).delete() }
    }

    @Synchronized fun knownHosts(): List<KnownHost> = read("known_hosts.json", ListSerializer(KnownHost.serializer()), emptyList())
    @Synchronized fun setKnownHosts(l: List<KnownHost>) = write("known_hosts.json", ListSerializer(KnownHost.serializer()), l)
    @Synchronized fun addKnownHost(k: KnownHost) = setKnownHosts(knownHosts().filterNot { it.hostPort == k.hostPort && it.type == k.type } + k)

    @Synchronized fun apps(profileId: String): List<AppEntry> = read("apps-$profileId.json", appList, emptyList())
    @Synchronized fun saveApps(profileId: String, l: List<AppEntry>) = write("apps-$profileId.json", appList, l)

    @Synchronized fun setting(key: String, def: String): String = read("settings.json", strings, emptyMap())[key] ?: def
    @Synchronized fun setSetting(key: String, v: String) = write("settings.json", strings, read("settings.json", strings, emptyMap()) + (key to v))

    @Synchronized fun metrics(id: String): List<MetricSample> = read("metrics-$id.json", ListSerializer(MetricSample.serializer()), emptyList())
    @Synchronized fun saveMetrics(id: String, l: List<MetricSample>) = write("metrics-$id.json", ListSerializer(MetricSample.serializer()), l)
    @Synchronized fun alertState(id: String): Map<String, String> = read("alerts-$id.json", strings, emptyMap())
    @Synchronized fun saveAlertState(id: String, m: Map<String, String>) = write("alerts-$id.json", strings, m)
    @Synchronized fun notifications(): List<NotifRecord> = read("notifications.json", ListSerializer(NotifRecord.serializer()), emptyList())
    @Synchronized fun saveNotifications(l: List<NotifRecord>) = write("notifications.json", ListSerializer(NotifRecord.serializer()), l.takeLast(200))

    val audit = object : AuditStore {
        override suspend fun add(e: AuditEntry) = synchronized(this@DesktopStore) { write("audit.json", ListSerializer(AuditEntry.serializer()), (read("audit.json", ListSerializer(AuditEntry.serializer()), emptyList()) + e).takeLast(300)) }
        override suspend fun all(): List<AuditEntry> = synchronized(this@DesktopStore) { read("audit.json", ListSerializer(AuditEntry.serializer()), emptyList()) }
    }

    // --- geheimen ---
    @Synchronized fun secretPut(key: String, value: String?) {
        val m = read("secrets.json", strings, emptyMap()).toMutableMap()
        if (value == null) { if (m.remove(key) == null) return } else m[key] = Aes.encrypt(vault.key(), value.toByteArray())
        write("secrets.json", strings, m)
    }
    @Synchronized fun secretGet(key: String): String? = read("secrets.json", strings, emptyMap())[key]?.let { raw -> runCatching { String(Aes.decrypt(vault.key(), raw)) }.getOrNull() }
    @Synchronized fun secretKeys(): Set<String> = read("secrets.json", strings, emptyMap()).keys
}

internal object Aes {
    fun encrypt(key: ByteArray, data: ByteArray): String { val iv = ByteArray(12).also(SecureRandom()::nextBytes); val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }; return Base64.getEncoder().encodeToString(iv + c.doFinal(data)) }
    fun decrypt(key: ByteArray, b64: String): ByteArray { val raw = Base64.getDecoder().decode(b64); val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, raw.copyOfRange(0, 12))) }; return c.doFinal(raw, 12, raw.size - 12) }
}

/**
 * De hoofdsleutel voor opgeslagen wachtwoorden. Standaard in een bestand dat alleen de gebruiker kan lezen. Op verzoek in de
 * sleutelbos van het systeem (KWallet/GNOME-sleutelbos, macOS-sleutelhanger, Windows DPAPI): dan heeft een kopie van
 * ~/.serverdeck zonder dit gebruikersaccount geen waarde.
 */
class KeyVault(private val dir: File, private val keyring: Keyring = Keyring.system()) {
    private val file = File(dir, "master.key"); private val marker = File(dir, "master.keyring")
    @Volatile private var cached: ByteArray? = null
    val name get() = keyring.name
    val available: Boolean by lazy { keyring.available() }
    val protected get() = marker.exists()

    @Synchronized fun key(): ByteArray {
        cached?.let { return it }
        val k = if (marker.exists()) keyring.load(marker.readText())?.let { Base64.getDecoder().decode(it) } ?: throw IllegalStateException("The key for your saved passwords could not be read from ${keyring.name}. Unlock it and restart ServerDeck, or enter your passwords again.")
        else {
            if (!file.exists() || file.length() != 32L) save(ByteArray(32).also(SecureRandom()::nextBytes))
            file.readBytes()
        }
        return k.also { cached = it }
    }
    private fun save(k: ByteArray) {
        file.delete(); runCatching { Files.createFile(file.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))) }; file.writeBytes(k)
    }
    /** Pas als teruglezen lukt verdwijnt het bestand. */
    @Synchronized fun protect() {
        if (protected) return
        val k = key(); val text = Base64.getEncoder().encodeToString(k)
        val ref = keyring.store(text) ?: error("${keyring.name} did not accept the key.")
        check(keyring.load(ref) == text) { "${keyring.name} did not give the key back correctly; nothing was changed." }
        marker.writeText(ref); file.delete()
    }
    @Synchronized fun unprotect() { if (!protected) return; val k = key(); save(k); val ref = marker.readText(); marker.delete(); runCatching { keyring.remove(ref) } }
    /** Na het terugzetten van een herstelpunt kan er een andere sleutel gelden. */
    @Synchronized fun reload() { cached = null }
}

/** Sleutelbos van het besturingssysteem, via de hulpmiddelen die er al op staan. Geheimen gaan via stdin, nooit via de opdrachtregel. */
abstract class Keyring(val name: String) {
    abstract fun available(): Boolean
    /** Geeft een verwijzing terug om later mee te laden. */
    abstract fun store(secret: String): String?
    abstract fun load(ref: String): String?
    open fun remove(ref: String) {}

    protected fun run(cmd: List<String>, stdin: String = "", seconds: Long = 60): Pair<Int, String> {
        val p = ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        p.outputStream.use { it.write(stdin.toByteArray()) }
        val out = StringBuilder(); val t = Thread { runCatching { out.append(p.inputStream.bufferedReader().readText()) } }.apply { isDaemon = true; start() }
        if (!p.waitFor(seconds, java.util.concurrent.TimeUnit.SECONDS)) { p.destroyForcibly(); return -1 to "" }
        t.join(1000); return p.exitValue() to out.toString().trim()
    }
    protected fun has(cmd: String) = System.getenv("PATH").orEmpty().split(File.pathSeparator).any { File(it, cmd).canExecute() }

    private class SecretTool : Keyring("your system keyring") {
        override fun available() = has("secret-tool") && System.getenv("DBUS_SESSION_BUS_ADDRESS") != null
        override fun store(secret: String) = if (run(listOf("secret-tool", "store", "--label=ServerDeck", "application", "serverdeck"), secret).first == 0) "secret-tool" else null
        override fun load(ref: String) = run(listOf("secret-tool", "lookup", "application", "serverdeck")).let { if (it.first == 0 && it.second.isNotBlank()) it.second else null }
        override fun remove(ref: String) { run(listOf("secret-tool", "clear", "application", "serverdeck")) }
    }
    private class MacKeychain : Keyring("the macOS Keychain") {
        override fun available() = has("security")
        // -i leest de opdracht van stdin, zodat de sleutel niet in de proceslijst staat
        override fun store(secret: String) = run(listOf("security", "-i"), "add-generic-password -U -a serverdeck -s ServerDeck -w $secret\n").let { "keychain" }
        override fun load(ref: String) = run(listOf("security", "find-generic-password", "-a", "serverdeck", "-s", "ServerDeck", "-w")).let { if (it.first == 0) it.second else null }
        override fun remove(ref: String) { run(listOf("security", "delete-generic-password", "-a", "serverdeck", "-s", "ServerDeck")) }
    }
    /** DPAPI: de verwijzing is de sleutel zelf, versleuteld voor dit Windows-account. */
    private class Dpapi : Keyring("Windows account protection") {
        private fun ps(op: String, data: String) = run(listOf("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", "Add-Type -AssemblyName System.Security; \$b=[Convert]::FromBase64String([Console]::In.ReadToEnd().Trim()); [Convert]::ToBase64String([Security.Cryptography.ProtectedData]::$op(\$b,\$null,'CurrentUser'))"), data)
        override fun available() = true
        override fun store(secret: String) = ps("Protect", secret).let { if (it.first == 0 && it.second.isNotBlank()) it.second else null }
        override fun load(ref: String) = ps("Unprotect", ref).let { if (it.first == 0 && it.second.isNotBlank()) it.second else null }
    }
    companion object { fun system(): Keyring { val os = System.getProperty("os.name").orEmpty(); return if (os.startsWith("Windows")) Dpapi() else if (os.startsWith("Mac")) MacKeychain() else SecretTool() } }
}
