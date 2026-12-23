package nl.serverhub.app.backup

import nl.serverhub.app.storage.HubStore
import nl.serverhub.app.security.SecretStore

object HubConfigBackup {
    fun encode(snap: ConfigSnapshot, passphrase: CharArray?) = SnapshotCodec.encode(snap, passphrase)
    fun decode(text: String, passphrase: CharArray?) = SnapshotCodec.decode(text, passphrase)
    fun isEncrypted(text: String) = SnapshotCodec.isEncrypted(text)

    suspend fun collect(store: HubStore, secrets: SecretStore, includeSecrets: Boolean): ConfigSnapshot = ConfigSnapshot(
        createdAt = System.currentTimeMillis(), settings = store.settings.get(), profiles = store.profiles.get(), apps = store.apps.get(),
        widgets = store.widgets.get(), notifRules = store.notifRules.get(), sshKeys = store.sshKeys.get(), knownHosts = store.knownHosts.get(),
        secrets = if (includeSecrets) secrets.keys().filterNot { it.startsWith("gsync_") }.mapNotNull { k -> secrets.get(k)?.let { k to it } }.toMap() else emptyMap(),
    )

    /** Herstelt de configuratie (vervangt lokale ServerDeck-config; raakt de server nooit aan). */
    suspend fun apply(snap: ConfigSnapshot, store: HubStore, secrets: SecretStore) {
        store.profiles.set(snap.profiles); store.apps.set(snap.apps)
        // De computer kent geen blokken op Home, meldingsregels of telefooninstellingen. Komt de kopie daarvandaan, dan houdt de telefoon de zijne.
        val fromPhone = snap.notifRules.isNotEmpty()
        if (fromPhone) { store.widgets.set(snap.widgets); store.notifRules.set(snap.notifRules) }
        store.sshKeys.set(snap.sshKeys); store.knownHosts.set(snap.knownHosts)
        if (fromPhone) store.settings.set(snap.settings.copy(onboardingDone = true)) else store.settings.update { it.copy(onboardingDone = true) }
        snap.secrets.forEach { (k, v) -> secrets.put(k, v) }
    }
}
