package nl.serverhub.app.ssh

import kotlinx.coroutines.flow.first
import com.jcraft.jsch.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import nl.serverhub.app.security.SecretStore
import nl.serverhub.app.storage.HubStore

/** Houdt SSH-sessies in leven buiten het scherm (meerdere sessies tegelijk). */
class SshManager(private val store: HubStore, private val secrets: SecretStore, private val scope: CoroutineScope) {
    val sessions = MutableStateFlow<List<SshSession>>(emptyList())
    private var counter = 0

    /** Titel en eerste opdracht per sessie (bv. "console in container"). */
    val titles = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile var active: String? = null

    fun open(target: SshTarget, title: String? = null, command: String? = null): SshSession {
        val s = SshSession("ssh-${++counter}", target, { store.knownHosts.get() }, { kh -> store.knownHosts.update { l -> l.filterNot { it.hostPort == kh.hostPort && it.type == kh.type } + kh } }, scope)
        titles[s.id] = title ?: "Terminal $counter"; active = s.id
        sessions.value = sessions.value + s
        s.connect()
        if (command != null) scope.launch { s.state.first { it is SshState.Connected }; kotlinx.coroutines.delay(900); s.send(command + "\r") }
        return s
    }

    fun close(id: String) { sessions.value.firstOrNull { it.id == id }?.disconnect(); sessions.value = sessions.value.filterNot { it.id == id }; titles.remove(id) }

    /** Terminals van een server die je weghaalt mogen niet verbonden blijven. */
    fun closeFor(host: String, port: Int, user: String) { sessions.value.filter { it.target.host == host && it.target.port == port && it.target.user == user }.forEach { close(it.id) } }

    fun closeAll() { sessions.value.map { it.id }.forEach(::close) }

    suspend fun forgetHost(hostPort: String) { store.knownHosts.update { l -> l.filterNot { it.hostPort == hostPort } } }

    /** Genereert een Ed25519-sleutelpaar; privésleutel (OpenSSH-formaat) wordt versleuteld opgeslagen. */
    suspend fun generateKey(name: String): nl.serverhub.app.model.SshKey {
        val kp = KeyPair.genKeyPair(JSch(), KeyPair.ED25519)
        val priv = java.io.ByteArrayOutputStream().also { kp.writePrivateKey(it) }.toString(Charsets.UTF_8)
        val pub = java.io.ByteArrayOutputStream().also { kp.writePublicKey(it, name) }.toString(Charsets.UTF_8).trim()
        val key = nl.serverhub.app.model.SshKey(name = name, publicKey = pub)
        secrets.put(SecretStore.sshPrivateKey(key.id), priv)
        store.sshKeys.update { it + key }
        kp.dispose()
        return key
    }

    suspend fun importKey(name: String, privatePem: String, passphrase: String?): nl.serverhub.app.model.SshKey {
        val kp = KeyPair.load(JSch(), privatePem.toByteArray(), null)
        if (kp.isEncrypted) require(passphrase != null && kp.decrypt(passphrase)) { "Key is encrypted: enter the correct passphrase." }
        val pub = java.io.ByteArrayOutputStream().also { kp.writePublicKey(it, name) }.toString(Charsets.UTF_8).trim()
        val key = nl.serverhub.app.model.SshKey(name = name, publicKey = pub)
        secrets.put(SecretStore.sshPrivateKey(key.id), privatePem)
        if (!passphrase.isNullOrEmpty()) secrets.put(SecretStore.sshPassphrase(key.id), passphrase)
        store.sshKeys.update { it + key }
        kp.dispose()
        return key
    }

    suspend fun deleteKey(id: String) { secrets.remove(SecretStore.sshPrivateKey(id)); secrets.remove(SecretStore.sshPassphrase(id)); store.sshKeys.update { l -> l.filter { it.id != id } } }
}
