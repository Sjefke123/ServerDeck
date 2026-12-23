package nl.serverhub.app.backup

import kotlinx.serialization.Serializable
import nl.serverhub.app.model.*
import nl.serverhub.app.security.ConfigBackupCodec
import nl.serverhub.app.storage.HubJson

/** Volledige ServerDeck-configuratie voor export/import. Geheimen alleen mee als de gebruiker een wachtwoord kiest. */
@Serializable
data class ConfigSnapshot(
    val format: Int = 1,
    val createdAt: Long = 0,
    val settings: AppSettings,
    val profiles: List<ServerProfile>,
    val apps: List<AppEntry>,
    val widgets: List<WidgetConfig>,
    val notifRules: List<NotifRule>,
    val sshKeys: List<SshKey> = emptyList(),
    val knownHosts: List<KnownHost> = emptyList(),
    /** Alleen gevuld bij versleutelde export. */
    val secrets: Map<String, String> = emptyMap(),
)

object SnapshotCodec {
    /** Plain = zonder geheimen (JSON). Met wachtwoord = inclusief geheimen, AES-GCM-versleuteld. */
    fun encode(snap: ConfigSnapshot, passphrase: CharArray?): String {
        val json = HubJson.encodeToString(ConfigSnapshot.serializer(), if (passphrase == null) snap.copy(secrets = emptyMap()) else snap)
        return if (passphrase == null) json else ConfigBackupCodec.encrypt(json, passphrase)
    }

    fun decode(text: String, passphrase: CharArray?): ConfigSnapshot {
        val t = text.trim()
        val json = if (t.startsWith(ConfigBackupCodec.PREFIX)) {
            require(passphrase != null && passphrase.isNotEmpty()) { "This backup is encrypted; enter the password." }
            ConfigBackupCodec.decrypt(t, passphrase)
        } else t
        val snap = try { HubJson.decodeFromString(ConfigSnapshot.serializer(), json) } catch (e: Exception) { throw IllegalArgumentException("Not a valid ServerDeck configuration") }
        require(snap.format <= 1) { "Backup was made with a newer version of ServerDeck" }
        return snap
    }

    fun isEncrypted(text: String) = text.trim().startsWith(ConfigBackupCodec.PREFIX)
}
