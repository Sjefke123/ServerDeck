package nl.serverhub.app.ssh

import com.jcraft.jsch.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.serverhub.app.model.KnownHost
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class SshFailure(val state: SshState, message: String) : Exception(message)
data class ExecResult(val exit: Int, val out: String, val err: String)

/** Hergebruikt één SSH-verbinding voor losse commando's en SFTP. Hostkeys worden strikt gecontroleerd. */
class SshExec(
    private val target: () -> SshTarget?,
    private val known: suspend () -> List<KnownHost>,
    private val remember: suspend (KnownHost) -> Unit,
) {
    private var session: Session? = null
    private val mutex = Mutex()

    /** Test/maak verbinding. [trust] = vingerafdruk die de gebruiker zojuist heeft goedgekeurd. */
    suspend fun connect(trust: String? = null): SshState = mutex.withLock { open(trust) }

    private suspend fun open(trust: String?): SshState = withContext(Dispatchers.IO) {
        session?.takeIf { it.isConnected }?.let { return@withContext SshState.Connected }
        val t = target() ?: return@withContext SshState.Failed("Geen SSH-gegevens (host/gebruiker/wachtwoord) ingesteld.")
        val hostPort = "${t.host}:${t.port}"; val kh = known()
        var seen: Pair<String, String>? = null
        try {
            val jsch = JSch()
            if (t.privateKey != null) jsch.addIdentity("serverhub", t.privateKey.toByteArray(), null, t.passphrase?.toByteArray())
            jsch.hostKeyRepository = object : HostKeyRepository {
                override fun check(host: String?, key: ByteArray): Int {
                    val fp = sha256Fingerprint(key); val type = runCatching { HostKey(host, key).type }.getOrDefault("?"); seen = type to fp
                    val k = kh.firstOrNull { it.hostPort == hostPort && it.type == type }
                    return when { k == null && trust == fp -> HostKeyRepository.OK; k == null -> HostKeyRepository.NOT_INCLUDED; k.fingerprintSha256 == fp -> HostKeyRepository.OK; else -> HostKeyRepository.CHANGED }
                }
                override fun add(hostkey: HostKey?, ui: UserInfo?) {}
                override fun remove(host: String?, type: String?) {}
                override fun remove(host: String?, type: String?, key: ByteArray?) {}
                override fun getKnownHostsRepositoryID() = "serverhub"
                override fun getHostKey(): Array<HostKey> = emptyArray()
                override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
            }
            val s = jsch.getSession(t.user, t.host, t.port)
            t.password?.let { s.setPassword(it) }
            s.setConfig("StrictHostKeyChecking", "yes")
            s.setConfig("PreferredAuthentications", if (t.privateKey != null) "publickey,keyboard-interactive,password" else "password,keyboard-interactive")
            s.setServerAliveInterval(20_000)
            s.connect(10_000)
            if (trust != null) seen?.let { (ty, fp) -> remember(KnownHost(hostPort, ty, fp)) }
            session = s
            SshState.Connected
        } catch (e: JSchException) {
            val m = e.message.orEmpty()
            when {
                m.contains("HostKey has been changed", true) || m.contains("IDENTIFICATION HAS CHANGED", true) -> SshState.HostKeyChanged(hostPort, kh.firstOrNull { it.hostPort == hostPort }?.fingerprintSha256 ?: "?", seen?.second ?: "?")
                m.contains("UnknownHostKey", true) || m.contains("reject HostKey", true) -> seen?.let { SshState.UnknownHost(hostPort, it.first, it.second) } ?: SshState.Failed(m)
                m.contains("Auth fail", true) || m.contains("Auth cancel", true) -> SshState.Failed("Inloggen mislukt: gebruikersnaam of wachtwoord/sleutel onjuist.")
                m.contains("timeout", true) || m.contains("timed out", true) -> SshState.Failed("Time-out: ${t.host}:${t.port} reageert niet (juist IP? firewall? staat SSH aan?).")
                m.contains("refused", true) -> SshState.Failed("Verbinding geweigerd door $hostPort: draait SSH op die poort?")
                m.contains("UnknownHost", true) || m.contains("unresolved", true) -> SshState.Failed("Host ${t.host} niet gevonden.")
                else -> SshState.Failed(m.ifBlank { "SSH-fout" })
            }
        } catch (e: Exception) { SshState.Failed(e.message ?: "Onbekende fout") }
    }

    private suspend fun ready(): Session {
        val st = mutex.withLock { open(null) }
        if (st !is SshState.Connected) throw SshFailure(st, when (st) {
            is SshState.Failed -> st.message
            is SshState.UnknownHost -> "Server nog niet vertrouwd (hostkey). Open de serverinstellingen en voer de verbindingstest uit."
            is SshState.HostKeyChanged -> "WAARSCHUWING: hostkey van de server is gewijzigd. Verbinding geblokkeerd."
            else -> "Niet verbonden"
        })
        return session!!
    }

    fun close() { runCatching { session?.disconnect() }; session = null }

    suspend fun run(cmd: String, stdin: String? = null, timeoutMs: Long = 30_000): ExecResult {
        val s = ready()
        return withContext(Dispatchers.IO) {
            val ch = s.openChannel("exec") as ChannelExec
            val err = ByteArrayOutputStream(); val out = ByteArrayOutputStream()
            try {
                ch.setCommand(cmd); ch.setErrStream(err)
                ch.setInputStream(if (stdin != null) ByteArrayInputStream(stdin.toByteArray()) else null)
                val input = ch.inputStream; ch.connect(8_000)
                val buf = ByteArray(8192); val end = System.currentTimeMillis() + timeoutMs
                while (true) {
                    while (input.available() > 0) { val n = input.read(buf); if (n < 0) break; if (out.size() < 4_000_000) out.write(buf, 0, n) }
                    if (ch.isClosed) { if (input.available() > 0) continue; break }
                    if (System.currentTimeMillis() > end) { throw SshFailure(SshState.Failed("Time-out"), "Commando duurde te lang (>${timeoutMs / 1000}s)") }
                    delay(40)
                }
                ExecResult(ch.exitStatus, out.toString(Charsets.UTF_8), err.toString(Charsets.UTF_8))
            } finally { runCatching { ch.disconnect() } }
        }
    }

    suspend fun <T> sftp(block: (ChannelSftp) -> T): T {
        val s = ready()
        return withContext(Dispatchers.IO) {
            val ch = s.openChannel("sftp") as ChannelSftp
            try { ch.connect(8_000); block(ch) } finally { runCatching { ch.disconnect() } }
        }
    }
}
