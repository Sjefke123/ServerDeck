package nl.serverhub.app.ssh

import com.jcraft.jsch.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import nl.serverhub.app.model.KnownHost
import nl.serverhub.app.security.SecretStore
import nl.serverhub.app.storage.HubStore
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64

sealed interface SshState {
    data object Idle : SshState; data object Connecting : SshState; data object Connected : SshState
    data class Failed(val message: String) : SshState
    /** Onbekende hostkey: gebruiker moet de vingerafdruk bevestigen. */
    data class UnknownHost(val hostPort: String, val type: String, val fingerprint: String) : SshState
    /** Bekende host presenteert een ANDERE sleutel: mogelijke MITM. Nooit automatisch accepteren. */
    data class HostKeyChanged(val hostPort: String, val expected: String, val actual: String) : SshState
}

data class SshTarget(val host: String, val port: Int, val user: String, val password: String?, val privateKey: String?, val passphrase: String?, val label: String)

fun sha256Fingerprint(keyBlob: ByteArray): String =
    "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(keyBlob))

/** Eén SSH-sessie met eigen terminal-buffer. */
class SshSession(val id: String, val target: SshTarget, private val known: suspend () -> List<KnownHost>, private val remember: suspend (KnownHost) -> Unit, private val scope: CoroutineScope) {
    val terminal = AnsiTerminal()
    val state = MutableStateFlow<SshState>(SshState.Idle)
    val tick = MutableStateFlow(0L)
    val history = ArrayList<String>()
    private var session: Session? = null
    private var channel: ChannelShell? = null
    private var out: OutputStream? = null
    private var reader: Job? = null
    @Volatile var cols = 80; @Volatile var rows = 24

    fun connect(trustFingerprint: String? = null) {
        if (state.value is SshState.Connecting) return
        state.value = SshState.Connecting
        scope.launch(Dispatchers.IO) {
            val hostPort = "${target.host}:${target.port}"
            val knownHosts = known()
            var seen: Pair<String, String>? = null // type, fingerprint
            try {
                val jsch = JSch()
                if (target.privateKey != null) jsch.addIdentity("serverhub", target.privateKey.toByteArray(), null, target.passphrase?.toByteArray())
                val repo = object : HostKeyRepository {
                    override fun check(host: String?, key: ByteArray): Int {
                        val fp = sha256Fingerprint(key)
                        val type = runCatching { HostKey(host, key).type }.getOrDefault("?")
                        seen = type to fp
                        val k = knownHosts.firstOrNull { it.hostPort == hostPort && it.type == type }
                        return when {
                            k == null && trustFingerprint == fp -> HostKeyRepository.OK
                            k == null -> HostKeyRepository.NOT_INCLUDED
                            k.fingerprintSha256 == fp -> HostKeyRepository.OK
                            else -> HostKeyRepository.CHANGED
                        }
                    }
                    override fun add(hostkey: HostKey?, ui: UserInfo?) {}
                    override fun remove(host: String?, type: String?) {}
                    override fun remove(host: String?, type: String?, key: ByteArray?) {}
                    override fun getKnownHostsRepositoryID(): String = "serverhub"
                    override fun getHostKey(): Array<HostKey> = emptyArray()
                    override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
                }
                jsch.hostKeyRepository = repo
                val s = jsch.getSession(target.user, target.host, target.port)
                target.password?.let { s.setPassword(it) }
                s.setConfig("StrictHostKeyChecking", "yes")
                s.setConfig("PreferredAuthentications", if (target.privateKey != null) "publickey,keyboard-interactive,password" else "password,keyboard-interactive")
                SshAlgorithms.apply(s, knownHosts.filter { it.hostPort == hostPort }.map { it.type })
                s.setServerAliveInterval(20_000)
                s.connect(10_000)
                if (trustFingerprint != null) seen?.let { (t, fp) -> remember(KnownHost(hostPort, t, fp)) }
                val ch = s.openChannel("shell") as ChannelShell
                ch.setPtyType("xterm-256color"); ch.setPtySize(cols, rows, 0, 0)
                val input: InputStream = ch.inputStream; out = ch.outputStream
                ch.connect(8_000)
                session = s; channel = ch
                state.value = SshState.Connected
                reader = launch { readLoop(input) }
                launch { delay(2500); if (terminal.snapshot.isEmpty() && state.value is SshState.Connected) send("\n") } // sommige shells tonen pas een prompt na een Enter
            } catch (e: JSchException) {
                val m = e.message.orEmpty()
                state.value = when {
                    m.contains("HostKey has been changed", true) || m.contains("REMOTE HOST IDENTIFICATION HAS CHANGED", true) ->
                        SshState.HostKeyChanged(hostPort, knownHosts.firstOrNull { it.hostPort == hostPort }?.fingerprintSha256 ?: "?", seen?.second ?: "?")
                    m.contains("UnknownHostKey", true) || m.contains("reject HostKey", true) -> seen?.let { SshState.UnknownHost(hostPort, it.first, it.second) } ?: SshState.Failed(m)
                    m.contains("Auth fail", true) || m.contains("Auth cancel", true) -> SshState.Failed("Authenticatie mislukt (gebruikersnaam, wachtwoord of sleutel onjuist).")
                    m.contains("timeout", true) || m.contains("timed out", true) -> SshState.Failed("Time-out bij verbinden met $hostPort.")
                    m.contains("closed by foreign host", true) || m.contains("Connection reset", true) -> SshState.Failed("De server sloot de verbinding meteen. Mogelijke oorzaken: Tailscale SSH staat aan (geen wachtwoord-login; zet uit met `sudo tailscale set --ssh=false` of gebruik een SSH-sleutel), fail2ban/firewall blokkeert dit toestel tijdelijk, of sshd beperkt gebruikers/adressen.")
                    m.contains("Connection refused", true) -> SshState.Failed("Verbinding geweigerd door $hostPort (draait sshd op die poort?).")
                    else -> SshState.Failed(m.ifBlank { "SSH-fout" })
                }
                close()
            } catch (e: Exception) { state.value = SshState.Failed(e.message ?: "Onbekende fout"); close() }
        }
    }

    private suspend fun readLoop(input: InputStream) = withContext(Dispatchers.IO) {
        val buf = ByteArray(4096)
        val dec = Charsets.UTF_8.newDecoder()
        try {
            while (isActive) {
                val n = input.read(buf); if (n < 0) break
                terminal.feed(String(buf, 0, n, Charsets.UTF_8)); tick.value = terminal.version
            }
        } catch (e: Exception) { terminal.feed("\r\n[leesfout: ${e.message}]\r\n"); tick.value = terminal.version }
        if (state.value is SshState.Connected) { state.value = SshState.Failed("Verbinding verbroken."); terminal.feed("\r\n[verbinding verbroken]\r\n"); tick.value = terminal.version }
        close()
    }

    fun send(text: String) { scope.launch(Dispatchers.IO) { try { out?.write(text.toByteArray(Charsets.UTF_8)); out?.flush() } catch (_: Exception) { state.value = SshState.Failed("Schrijven mislukt: verbinding verbroken.") } } }
    fun sendLine(line: String) { if (line.isNotBlank()) { if (history.lastOrNull() != line) history.add(line); if (history.size > 200) history.removeAt(0) }; send(line + "\n") }
    fun resize(c: Int, r: Int) {
        if (c == cols && r == rows) return
        cols = c; rows = r
        // Moet op een achtergrondthread: netwerk-I/O op de hoofdthread gooit een exception en verpest het SSH-pakketvolgnummer.
        scope.launch(Dispatchers.IO) { runCatching { channel?.setPtySize(c, r, 0, 0) } }
    }

    fun close() { runCatching { reader?.cancel() }; runCatching { channel?.disconnect() }; runCatching { session?.disconnect() }; channel = null; session = null; out = null }
    fun disconnect() { close(); state.value = SshState.Idle }
}

/** Houdt SSH-sessies in leven buiten het scherm (meerdere sessies tegelijk). */
class SshManager(private val store: HubStore, private val secrets: SecretStore, private val scope: CoroutineScope) {
    val sessions = MutableStateFlow<List<SshSession>>(emptyList())
    private var counter = 0

    fun open(target: SshTarget): SshSession {
        val s = SshSession("ssh-${++counter}", target, { store.knownHosts.get() }, { kh -> store.knownHosts.update { l -> l.filterNot { it.hostPort == kh.hostPort && it.type == kh.type } + kh } }, scope)
        sessions.value = sessions.value + s
        s.connect()
        return s
    }

    fun close(id: String) { sessions.value.firstOrNull { it.id == id }?.disconnect(); sessions.value = sessions.value.filterNot { it.id == id } }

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
        if (kp.isEncrypted) require(passphrase != null && kp.decrypt(passphrase)) { "Sleutel is versleuteld: vul de juiste passphrase in." }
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
