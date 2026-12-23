package nl.serverhub.app.ssh

import com.jcraft.jsch.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import nl.serverhub.app.model.KnownHost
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
    val vt: Vt = Vt(80, 24, reply = { r -> send(r) })
    val state = MutableStateFlow<SshState>(SshState.Idle)
    val tick = MutableStateFlow(0L)
    val history = ArrayList<String>()
    private var session: Session? = null
    private var channel: ChannelShell? = null
    private var out: OutputStream? = null
    private var reader: Job? = null
    @Volatile private var attempt = 0
    @Volatile var cols = 80; @Volatile var rows = 24

    fun connect(trustFingerprint: String? = null) {
        if (state.value is SshState.Connecting) return
        state.value = SshState.Connecting; val mine = ++attempt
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
                if (mine != attempt) { runCatching { s.disconnect() }; return@launch }   // intussen geannuleerd
                session = s; channel = ch
                state.value = SshState.Connected
                reader = launch { readLoop(input) }
                launch { delay(2500); if (vt.isBlank() && state.value is SshState.Connected) send("\r") } // sommige shells tonen pas een prompt na een Enter
            } catch (e: JSchException) {
                val m = e.message.orEmpty()
                state.value = when {
                    m.contains("HostKey has been changed", true) || m.contains("REMOTE HOST IDENTIFICATION HAS CHANGED", true) ->
                        SshState.HostKeyChanged(hostPort, knownHosts.firstOrNull { it.hostPort == hostPort }?.fingerprintSha256 ?: "?", seen?.second ?: "?")
                    m.contains("UnknownHostKey", true) || m.contains("reject HostKey", true) -> seen?.let { SshState.UnknownHost(hostPort, it.first, it.second) } ?: SshState.Failed(m)
                    m.contains("server_host_key", true) -> SshState.Failed("The server no longer offers the host key type you trusted earlier. If you reinstalled the server or changed its SSH keys, delete this server in ServerDeck and add it again to trust the new key.")
                    m.contains("Auth fail", true) || m.contains("Auth cancel", true) -> SshState.Failed("Authentication failed (wrong username, password or key).")
                    m.contains("timeout", true) || m.contains("timed out", true) -> SshState.Failed("Timeout connecting to $hostPort.")
                    m.contains("closed by foreign host", true) || m.contains("Connection reset", true) -> SshState.Failed("The server closed the connection immediately. Possible causes: Tailscale SSH is enabled (no password login; turn it off with `sudo tailscale set --ssh=false` or use an SSH key), fail2ban/firewall is temporarily blocking this device, or sshd restricts users/addresses.")
                    m.contains("Connection refused", true) -> SshState.Failed("Connection refused by $hostPort (is sshd running on that port?).")
                    else -> SshState.Failed(m.ifBlank { "SSH error" })
                }
                close()
            } catch (e: Exception) { state.value = SshState.Failed(e.message ?: "Unknown error"); close() }
        }
    }

    private suspend fun readLoop(input: InputStream) = withContext(Dispatchers.IO) {
        val buf = ByteArray(4096)
        val dec = Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE).onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE)
        val bb = java.nio.ByteBuffer.allocate(16384); val cb = java.nio.CharBuffer.allocate(16384)
        try {
            while (isActive) {
                val n = input.read(buf); if (n < 0) break
                bb.put(buf, 0, n); bb.flip(); dec.decode(bb, cb, false); cb.flip(); vt.feed(cb.toString()); cb.clear(); bb.compact(); tick.value = vt.version
            }
        } catch (e: Exception) { vt.feed("\r\n[read error: ${e.message}]\r\n"); tick.value = vt.version }
        if (state.value is SshState.Connected) { vt.release(); state.value = SshState.Failed("Connection lost."); vt.feed("\r\n[connection lost]\r\n"); tick.value = vt.version }
        close()
    }

    /** Eén schrijver tegelijk, op volgorde: losse launches op Dispatchers.IO kunnen snel getypte letters verwisselen. */
    @OptIn(ExperimentalCoroutinesApi::class) private val writer = Dispatchers.IO.limitedParallelism(1)
    fun send(text: String) { scope.launch(writer) { try { out?.write(text.toByteArray(Charsets.UTF_8)); out?.flush() } catch (_: Exception) { state.value = SshState.Failed("Write failed: connection lost.") } } }
    fun sendLine(line: String) { if (line.isNotBlank()) { if (history.lastOrNull() != line) history.add(line); if (history.size > 200) history.removeAt(0) }; send(line + "\n") }
    fun resize(c: Int, r: Int) {
        if (c == cols && r == rows) return
        cols = c; rows = r; vt.resize(c, r)
        // Moet op een achtergrondthread: netwerk-I/O op de hoofdthread gooit een exception en verpest het SSH-pakketvolgnummer.
        scope.launch(Dispatchers.IO) { runCatching { channel?.setPtySize(c, r, 0, 0) } }
    }

    fun close() { runCatching { reader?.cancel() }; runCatching { channel?.disconnect() }; runCatching { session?.disconnect() }; channel = null; session = null; out = null }
    fun disconnect() { attempt++; close(); state.value = SshState.Idle }
}

