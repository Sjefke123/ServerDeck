package nl.serverhub.app

import nl.serverhub.app.amp.AmpClient
import nl.serverhub.app.immich.ImmichClient
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.n8n.N8nClient
import nl.serverhub.app.security.SecretStore
import nl.serverhub.app.model.Backend
import nl.serverhub.app.serverapi.HubApi
import nl.serverhub.app.serverapi.HubBackend
import nl.serverhub.app.ssh.*
import nl.serverhub.app.serverapi.Tls
import nl.serverhub.app.storage.HubStore
import okhttp3.OkHttpClient

/** Bouwt (en cachet) API-clients voor een profiel. Geheimen komen uit de SecretStore. */
class Clients(private val store: HubStore, private val secrets: SecretStore) {
    private val httpCache = HashMap<String, OkHttpClient>()
    private val ampCache = HashMap<String, Pair<String, AmpClient>>()

    @Synchronized fun http(p: ServerProfile): OkHttpClient =
        httpCache.getOrPut("${p.id}:${p.pinnedCertSha256}") { Tls.client(p.pinnedCertSha256) }

    private val sshCache = HashMap<String, Pair<String, SshBackend>>()

    fun sshTarget(p: ServerProfile): SshTarget? {
        if (p.sshHost.isBlank() || p.sshUser.isBlank()) return null
        val key = p.sshKeyId.takeIf { it.isNotBlank() }
        val pw = secrets.get(SecretStore.sshPassword(p.id))
        if (key == null && pw == null) return null
        return SshTarget(p.sshHost.trim(), p.sshPort, p.sshUser.trim(), if (key == null) pw else null,
            key?.let { secrets.get(SecretStore.sshPrivateKey(it)) }, key?.let { secrets.get(SecretStore.sshPassphrase(it)) }, "${p.sshUser}@${p.sshHost}")
    }

    /** Eén gedeelde SSH-verbinding per profiel (ook voor de verbindingstest in de editor). */
    @Synchronized fun sshBackend(p: ServerProfile): SshBackend? {
        val t = sshTarget(p) ?: return null
        val sig = "${t.host}|${t.port}|${t.user}|${t.password?.hashCode()}|${t.privateKey?.hashCode()}|${p.backupDir}|${p.backupCommand}|${p.fileRoots}"
        sshCache[p.id]?.let { if (it.first == sig) return it.second else it.second.exec.close() }
        val exec = SshExec({ sshTarget(p) }, { store.knownHosts.get() }, { kh -> store.knownHosts.update { l -> l.filterNot { it.hostPort == kh.hostPort && it.type == kh.type } + kh } })
        return SshBackend(p, exec, secrets.get(SecretStore.sshPassword(p.id)), store).also { sshCache[p.id] = sig to it }
    }

    fun api(p: ServerProfile): HubApi? {
        val token = secrets.get(SecretStore.hubToken(p.id)) ?: return null
        if (p.apiUrl.isBlank()) return null
        return HubApi(p.apiUrl, token, http(p))
    }

    /** Backend volgens de keuze in het profiel (SSH of SERVER HUB API). */
    fun backend(p: ServerProfile): HubBackend? = if (p.backend == Backend.SSH) sshBackend(p) else api(p)
    fun hub(p: ServerProfile): HubBackend? = backend(p)

    @Synchronized fun amp(p: ServerProfile): AmpClient? {
        if (p.ampUrl.isBlank() || p.ampUser.isBlank()) return null
        val pw = secrets.get(SecretStore.ampPassword(p.id)) ?: return null
        val sig = "${p.ampUrl}|${p.ampUser}|${pw.hashCode()}"
        ampCache[p.id]?.let { if (it.first == sig) return it.second }
        return AmpClient(p.ampUrl, p.ampUser, pw, http(p)).also { ampCache[p.id] = sig to it }
    }

    fun immich(p: ServerProfile): ImmichClient? =
        if (p.immichUrl.isBlank()) null else ImmichClient(p.immichUrl, secrets.get(SecretStore.immichKey(p.id)), http(p))

    fun n8n(p: ServerProfile): N8nClient? {
        if (p.n8nUrl.isBlank()) return null
        val key = secrets.get(SecretStore.n8nKey(p.id)) ?: return null
        return N8nClient(p.n8nUrl, key, http(p))
    }

    fun invalidate() { synchronized(this) { httpCache.clear(); ampCache.clear(); sshCache.values.forEach { it.second.exec.close() }; sshCache.clear() } }
}
