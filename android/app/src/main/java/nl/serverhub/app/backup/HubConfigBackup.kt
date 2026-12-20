package nl.serverhub.app.backup

import kotlinx.serialization.Serializable
import nl.serverhub.app.model.*
import nl.serverhub.app.security.ConfigBackupCodec
import nl.serverhub.app.storage.HubJson
import nl.serverhub.app.storage.HubStore
import nl.serverhub.app.security.SecretStore

/** Volledige SERVER HUB-configuratie voor export/import. Geheimen alleen mee als de gebruiker een wachtwoord kiest. */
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

object HubConfigBackup {
    /** Plain = zonder geheimen (JSON). Met wachtwoord = inclusief geheimen, AES-GCM-versleuteld. */
    fun encode(snap: ConfigSnapshot, passphrase: CharArray?): String {
        val json = HubJson.encodeToString(ConfigSnapshot.serializer(), if (passphrase == null) snap.copy(secrets = emptyMap()) else snap)
        return if (passphrase == null) json else ConfigBackupCodec.encrypt(json, passphrase)
    }

    fun decode(text: String, passphrase: CharArray?): ConfigSnapshot {
        val t = text.trim()
        val json = if (t.startsWith(ConfigBackupCodec.PREFIX)) {
            require(passphrase != null && passphrase.isNotEmpty()) { "Deze back-up is versleuteld; voer het wachtwoord in." }
            ConfigBackupCodec.decrypt(t, passphrase)
        } else t
        val snap = try { HubJson.decodeFromString(ConfigSnapshot.serializer(), json) } catch (e: Exception) { throw IllegalArgumentException("Geen geldige SERVER HUB-configuratie") }
        require(snap.format <= 1) { "Back-up is gemaakt met een nieuwere versie van SERVER HUB" }
        return snap
    }

    fun isEncrypted(text: String) = text.trim().startsWith(ConfigBackupCodec.PREFIX)

    suspend fun collect(store: HubStore, secrets: SecretStore, includeSecrets: Boolean): ConfigSnapshot = ConfigSnapshot(
        createdAt = System.currentTimeMillis(), settings = store.settings.get(), profiles = store.profiles.get(), apps = store.apps.get(),
        widgets = store.widgets.get(), notifRules = store.notifRules.get(), sshKeys = store.sshKeys.get(), knownHosts = store.knownHosts.get(),
        secrets = if (includeSecrets) secrets.keys().mapNotNull { k -> secrets.get(k)?.let { k to it } }.toMap() else emptyMap(),
    )

    /** Herstelt de configuratie (vervangt lokale SERVER HUB-config; raakt de server nooit aan). */
    suspend fun apply(snap: ConfigSnapshot, store: HubStore, secrets: SecretStore) {
        store.profiles.set(snap.profiles); store.apps.set(snap.apps); store.widgets.set(snap.widgets); store.notifRules.set(snap.notifRules)
        store.sshKeys.set(snap.sshKeys); store.knownHosts.set(snap.knownHosts)
        store.settings.set(snap.settings.copy(onboardingDone = true))
        snap.secrets.forEach { (k, v) -> secrets.put(k, v) }
    }
}
