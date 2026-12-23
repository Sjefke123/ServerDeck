package nl.serverhub.app

import nl.serverhub.app.model.ServerProfile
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
        val sig = "${t.host}|${t.port}|${t.user}|${t.password?.hashCode()}|${t.privateKey?.hashCode()}|${p.backupDir}|${p.backupCommand}|${p.fileRoots}|${p.sshKeyId}"
        sshCache[p.id]?.let { if (it.first == sig) return it.second else it.second.exec.close() }
        val exec = SshExec({ sshTarget(p) }, { store.knownHosts.get() }, { kh -> store.knownHosts.update { l -> l.filterNot { it.hostPort == kh.hostPort && it.type == kh.type } + kh } }, { nl.serverhub.app.diagnostics.ErrorSink.log("ssh", it) })
        return SshBackend(p, exec, secrets.get(SecretStore.sshPassword(p.id)), object : nl.serverhub.app.serverapi.AuditStore {
            override suspend fun add(e: nl.serverhub.app.serverapi.AuditEntry) { store.audit.update { (it + e).takeLast(300) } }
            override suspend fun all() = store.audit.get()
        }).also { sshCache[p.id] = sig to it }
    }

    fun api(p: ServerProfile): HubApi? {
        val token = secrets.get(SecretStore.hubToken(p.id)) ?: return null
        if (p.apiUrl.isBlank()) return null
        return HubApi(p.apiUrl, token, http(p))
    }

    /** Backend volgens de keuze in het profiel (SSH of server-API). */
    fun backend(p: ServerProfile): HubBackend? = if (p.backend == Backend.SSH) sshBackend(p) else api(p)
    fun hub(p: ServerProfile): HubBackend? = backend(p)

    /** Gewone HTTP-client (voor GitHub); niet aan een serverprofiel gebonden. */
    fun plainHttp(): OkHttpClient = nl.serverhub.app.serverapi.Tls.client(null)

    /** Sluit ongebruikte SSH-verbindingen; bij de volgende opdracht (of open tunnel) worden ze vanzelf weer gemaakt. */
    fun closeIdle(busy: Boolean) { if (!busy) synchronized(this) { sshCache.values.forEach { it.second.exec.close() } } }

    fun invalidate() { synchronized(this) { httpCache.clear(); sshCache.values.forEach { it.second.exec.close() }; sshCache.clear() } }
}
