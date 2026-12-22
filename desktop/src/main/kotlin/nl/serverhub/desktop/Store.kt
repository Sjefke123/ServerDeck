package nl.serverhub.desktop

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import nl.serverhub.app.model.AppEntry
import nl.serverhub.app.model.KnownHost
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.serverapi.AuditEntry
import nl.serverhub.app.serverapi.AuditStore
import nl.serverhub.app.storage.HubJson
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Alles staat in ~/.serverdeck. Wachtwoorden alleen als de gebruiker "onthouden" kiest, AES-GCM-versleuteld. */
class DesktopStore(val dir: File = File(System.getProperty("user.home"), ".serverdeck")) {
    init { dir.mkdirs(); runCatching { Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString("rwx------")) } }

    private fun <T> read(name: String, s: KSerializer<T>, default: T): T =
        runCatching { File(dir, name).takeIf { it.exists() }?.readText()?.let { HubJson.decodeFromString(s, it) } }.getOrNull() ?: default
    private fun <T> write(name: String, s: KSerializer<T>, v: T) {
        val f = File(dir, name); val tmp = File(dir, "$name.tmp"); tmp.writeText(HubJson.encodeToString(s, v))
        runCatching { Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------")) }
        Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    @Synchronized fun profiles(): List<ServerProfile> = read("profiles.json", ListSerializer(ServerProfile.serializer()), emptyList())
    @Synchronized fun saveProfile(p: ServerProfile) = write("profiles.json", ListSerializer(ServerProfile.serializer()), profiles().filterNot { it.id == p.id } + p)
    @Synchronized fun deleteProfile(id: String) {
        profiles().firstOrNull { it.id == id }?.let { p -> if (profiles().none { it.id != id && it.sshHost == p.sshHost && it.sshPort == p.sshPort }) setKnownHosts(knownHosts().filterNot { it.hostPort == "${p.sshHost}:${p.sshPort}" }) }
        write("profiles.json", ListSerializer(ServerProfile.serializer()), profiles().filterNot { it.id == id }); secretPut("pw:$id", null); write("apps-$id.json", ListSerializer(AppEntry.serializer()), emptyList()) }

    @Synchronized fun knownHosts(): List<KnownHost> = read("known_hosts.json", ListSerializer(KnownHost.serializer()), emptyList())
    @Synchronized fun setKnownHosts(l: List<KnownHost>) = write("known_hosts.json", ListSerializer(KnownHost.serializer()), l)
    @Synchronized fun setProfiles(l: List<ServerProfile>) = write("profiles.json", ListSerializer(ServerProfile.serializer()), l)
    @Synchronized fun addKnownHost(k: KnownHost) = write("known_hosts.json", ListSerializer(KnownHost.serializer()), knownHosts().filterNot { it.hostPort == k.hostPort && it.type == k.type } + k)

    @Synchronized fun apps(profileId: String): List<AppEntry> = read("apps-$profileId.json", ListSerializer(AppEntry.serializer()), emptyList())
    @Synchronized fun saveApps(profileId: String, l: List<AppEntry>) = write("apps-$profileId.json", ListSerializer(AppEntry.serializer()), l)

    @Synchronized fun setting(key: String, def: String): String = read("settings.json", MapSerializer(String.serializer(), String.serializer()), emptyMap())[key] ?: def
    @Synchronized fun setSetting(key: String, v: String) = write("settings.json", MapSerializer(String.serializer(), String.serializer()), read("settings.json", MapSerializer(String.serializer(), String.serializer()), emptyMap()) + (key to v))

    val audit = object : AuditStore {
        override suspend fun add(e: AuditEntry) = synchronized(this@DesktopStore) { write("audit.json", ListSerializer(AuditEntry.serializer()), (read("audit.json", ListSerializer(AuditEntry.serializer()), emptyList()) + e).takeLast(300)) }
        override suspend fun all(): List<AuditEntry> = synchronized(this@DesktopStore) { read("audit.json", ListSerializer(AuditEntry.serializer()), emptyList()) }
    }

    // --- geheimen ---
    private fun masterKey(): SecretKeySpec {
        val f = File(dir, "master.key")
        if (!f.exists()) { f.writeBytes(ByteArray(32).also(SecureRandom()::nextBytes)); runCatching { Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rw-------")) } }
        return SecretKeySpec(f.readBytes(), "AES")
    }
    @Synchronized fun secretPut(key: String, value: String?) {
        val m = read("secrets.json", MapSerializer(String.serializer(), String.serializer()), emptyMap()).toMutableMap()
        if (value == null) m.remove(key) else {
            val iv = ByteArray(12).also(SecureRandom()::nextBytes)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, masterKey(), GCMParameterSpec(128, iv)) }
            m[key] = Base64.getEncoder().encodeToString(iv + c.doFinal(value.toByteArray()))
        }
        write("secrets.json", MapSerializer(String.serializer(), String.serializer()), m)
    }
    @Synchronized fun secretGet(key: String): String? = runCatching {
        val raw = Base64.getDecoder().decode(read("secrets.json", MapSerializer(String.serializer(), String.serializer()), emptyMap())[key] ?: return null)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, masterKey(), GCMParameterSpec(128, raw.copyOfRange(0, 12))) }
        String(c.doFinal(raw, 12, raw.size - 12))
    }.getOrNull()
}
