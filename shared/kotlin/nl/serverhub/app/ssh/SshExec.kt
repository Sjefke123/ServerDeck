package nl.serverhub.app.ssh

import com.jcraft.jsch.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.serverhub.app.model.KnownHost
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream

class SshFailure(val state: SshState, message: String) : Exception(message)
data class ExecResult(val exit: Int, val out: String, val err: String)

/** Hergebruikt één SSH-verbinding voor losse commando's en SFTP. Hostkeys worden strikt gecontroleerd. */
class SshExec(
    private val target: () -> SshTarget?,
    private val known: suspend () -> List<KnownHost>,
    private val remember: suspend (KnownHost) -> Unit,
    private val onError: (String) -> Unit = {},
) {
    private var session: Session? = null
    private val mutex = Mutex()
    /** Na een mislukte verbinding proberen we een tijdje niet opnieuw: voorkomt aanvalsachtige herhaalpogingen (fail2ban!) door parallelle aanroepen. */
    private var lastFail: Pair<Long, SshState>? = null
    var cooldownMs = 30_000L

    /** Test/maak verbinding. [trust] = vingerafdruk die de gebruiker zojuist heeft goedgekeurd. */
    suspend fun connect(trust: String? = null): SshState = mutex.withLock { lastFail = null; open(trust) }

    private suspend fun open(trust: String?): SshState = withContext(Dispatchers.IO) {
        session?.takeIf { it.isConnected }?.let { return@withContext SshState.Connected }
        val t = target() ?: return@withContext SshState.Failed("No SSH details (host/user/password) set.")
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
            SshAlgorithms.apply(s, kh.filter { it.hostPort == hostPort }.map { it.type })
            s.setServerAliveInterval(20_000)
            s.connect(10_000)
            if (trust != null) seen?.let { (ty, fp) -> remember(KnownHost(hostPort, ty, fp)) }
            session = s; restoreForwards(s)
            SshState.Connected
        } catch (e: JSchException) {
            val m = e.message.orEmpty()
            when {
                m.contains("HostKey has been changed", true) || m.contains("IDENTIFICATION HAS CHANGED", true) -> SshState.HostKeyChanged(hostPort, kh.firstOrNull { it.hostPort == hostPort }?.fingerprintSha256 ?: "?", seen?.second ?: "?")
                m.contains("UnknownHostKey", true) || m.contains("reject HostKey", true) -> seen?.let { SshState.UnknownHost(hostPort, it.first, it.second) } ?: SshState.Failed(m)
                m.contains("server_host_key", true) -> SshState.Failed("The server no longer offers the host key type you trusted earlier. If you reinstalled the server or changed its SSH keys, delete this server in ServerDeck and add it again to trust the new key.")
                m.contains("Auth fail", true) || m.contains("Auth cancel", true) -> SshState.Failed("Login failed: wrong username or password/key.")
                m.contains("timeout", true) || m.contains("timed out", true) -> SshState.Failed("Timeout: ${t.host}:${t.port} does not respond (correct IP? firewall? is SSH enabled?).")
                m.contains("closed by foreign host", true) || m.contains("Connection reset", true) || m.contains("Broken pipe", true) || m.contains("End of IO Stream", true) ->
                    SshState.Failed("The server closed the connection immediately (${t.host}:${t.port}). Common causes: (1) Tailscale SSH is enabled on the server — it does not accept passwords; turn it off with `sudo tailscale set --ssh=false` or use an SSH key; (2) fail2ban/firewall has temporarily blocked this device after failed attempts (wait 10 min or `sudo fail2ban-client unban <ip>`); (3) sshd only allows certain users/addresses (AllowUsers, MaxStartups).")
                m.contains("refused", true) -> SshState.Failed("Connection refused by $hostPort: is SSH running on that port?")
                m.contains("UnknownHost", true) || m.contains("unresolved", true) -> SshState.Failed("Host ${t.host} not found.")
                else -> SshState.Failed(m.ifBlank { "SSH error" })
            }
        } catch (e: Exception) { SshState.Failed(e.message ?: "Unknown error") }
    }

    private suspend fun ready(): Session {
        val st = mutex.withLock {
            val f = lastFail
            if (f != null && System.currentTimeMillis() - f.first < cooldownMs) f.second
            else open(null).also { r -> lastFail = if (r is SshState.Connected) null else System.currentTimeMillis() to r; if (r is SshState.Failed) onError("SSH connect: ${r.message}") else if (r is SshState.HostKeyChanged) onError("SSH host key changed for ${r.hostPort}") }
        }
        if (st !is SshState.Connected) throw SshFailure(st, when (st) {
            is SshState.Failed -> st.message
            is SshState.UnknownHost -> "Server not trusted yet (host key). Open the server settings and run the connection test."
            is SshState.HostKeyChanged -> "WARNING: the server's host key has changed. Connection blocked."
            else -> "Not connected"
        })
        return session ?: throw SshFailure(SshState.Failed("Connection lost."), "Connection lost.")
    }

    fun close() { runCatching { session?.disconnect() }; session = null }

    /**
     * Opent een kanaal. Viel de verbinding net weg (wifi gewisseld, app kwam terug van de achtergrond), dan één keer opnieuw verbinden.
     * JSch meldt "session is down" alleen vóórdat het kanaal open is: er is dan nog geen opdracht verstuurd, dus niets gebeurt dubbel.
     */
    private suspend fun <C : Channel> channel(type: String, prepare: (C) -> Unit = {}): C {
        var again = true
        while (true) {
            val s = ready()
            try {
                @Suppress("UNCHECKED_CAST") val ch = s.openChannel(type) as C
                try { prepare(ch); ch.connect(8_000); return ch } catch (e: Throwable) { runCatching { ch.disconnect() }; throw e }
            } catch (e: JSchException) {
                if (s.isConnected || e.message?.contains("session is down") != true) throw e
                if (!again) throw SshFailure(SshState.Failed("Connection lost."), "The connection to the server was lost. Try again.")
                again = false
            }
        }
    }

    /** sshd staat standaard 10 sessies per verbinding toe. Ruim daaronder blijven, anders weigert de server willekeurige commando's. */
    private val slots = Semaphore(6)
    private val streams = Semaphore(3)

    suspend fun run(cmd: String, stdin: String? = null, timeoutMs: Long = 30_000): ExecResult {
        val out = ByteArrayOutputStream()
        val (exit, err) = pipe(cmd, stdin, timeoutMs, LimitedStream(out, 4_000_000))
        return ExecResult(exit, out.toString("UTF-8"), err)
    }

    private class LimitedStream(private val to: ByteArrayOutputStream, private val max: Int) : OutputStream() {
        override fun write(b: Int) { if (to.size() < max) to.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) { if (to.size() < max) to.write(b, off, len) }
    }

    /** Voert [cmd] uit en schrijft de uitvoer rechtstreeks naar [out] (ook grote of binaire uitvoer). Geeft (exitcode, stderr). */
    suspend fun pipe(cmd: String, stdin: String?, timeoutMs: Long, out: OutputStream): Pair<Int, String> {
        return slots.withPermit { withContext(Dispatchers.IO) {
            val err = ByteArrayOutputStream(); lateinit var input: java.io.InputStream
            val ch = channel<ChannelExec>("exec") { c ->
                c.setCommand(cmd); c.setErrStream(err); c.setInputStream(if (stdin != null) ByteArrayInputStream(stdin.toByteArray()) else null); input = c.inputStream
            }
            try {
                val buf = ByteArray(32_768); val end = System.nanoTime() + timeoutMs * 1_000_000; var idle = 5L
                while (true) {
                    var got = false
                    while (input.available() > 0) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); got = true; currentCoroutineContext().ensureActive() }
                    if (ch.isClosed) { if (input.available() > 0) continue; break }
                    if (System.nanoTime() > end) throw SshFailure(SshState.Failed("Timeout"), "Command took too long (>${timeoutMs / 1000}s)")
                    idle = if (got) 5L else (idle * 2).coerceAtMost(50L)   // snel bij uitvoer, zuinig bij wachten
                    delay(idle)
                }
                ch.exitStatus to err.toString("UTF-8")
            } finally { runCatching { ch.disconnect() } }
        } }
    }

    /**
     * Regels van een doorlopend commando (zoals `journalctl -f`), tot de verzamelaar stopt. [cmd] wordt op de server netjes
     * beëindigd zodra de verbinding sluit, zodat er geen processen achterblijven.
     */
    fun stream(cmd: String, stdin: String? = null, wrap: (String) -> String = { it }): Flow<String> = callbackFlow {
        streams.withPermit {
            val s = ready(); val ch = s.openChannel("exec") as ChannelExec
            val guarded = "exec 3<&0; { $cmd ; } 2>&1 </dev/null & p=\$!; ( cat <&3 >/dev/null; kill \$p ) >/dev/null 2>&1 & c=\$!; wait \$p; kill \$c 2>/dev/null"
            val job = launch(Dispatchers.IO) {
                try {
                    ch.setCommand(wrap(guarded)); val toServer = ch.outputStream; val lines = ch.inputStream.bufferedReader()
                    ch.connect(8_000)
                    if (stdin != null) { toServer.write(stdin.toByteArray()); toServer.flush() }
                    while (true) { val l = lines.readLine() ?: break; trySend(l) }
                    channel.close()
                } catch (e: Exception) { channel.close(e) }
            }
            try { awaitClose() } finally { runCatching { ch.disconnect() }; job.cancel() }
        }
    }.buffer(5000, kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)

    suspend fun <T> sftp(block: (ChannelSftp) -> T): T {
        return slots.withPermit { withContext(Dispatchers.IO) {
            val ch = channel<ChannelSftp>("sftp")
            try { block(ch) } finally { runCatching { ch.disconnect() } }
        } }
    }

    /** "host:poort" op de server -> lokale poort op dit apparaat. Blijft na opnieuw verbinden dezelfde poort. */
    private val forwards = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val forwardLock = Mutex()
    suspend fun forward(remoteHost: String, remotePort: Int): Int = forwardLock.withLock {
        val s = ready(); val key = "$remoteHost:$remotePort"
        withContext(Dispatchers.IO) {
            forwards[key]?.let { local -> if (runCatching { s.portForwardingL }.getOrNull().orEmpty().any { it.startsWith("$local:") }) return@withContext local }
            val before = forwards[key]
            val local = try { s.setPortForwardingL("127.0.0.1", before ?: 0, remoteHost, remotePort) }
                catch (e: JSchException) { if (before == null) throw SshFailure(SshState.Failed("Tunnel"), "Could not open a tunnel: ${e.message}"); s.setPortForwardingL("127.0.0.1", 0, remoteHost, remotePort) }
            forwards[key] = local; local
        }
    }
    /** Waar een lokale poort op de server naartoe gaat ("127.0.0.1:8006"); null als die poort niet van ons is. */
    fun remoteOf(local: Int): String? = forwards.entries.firstOrNull { it.value == local }?.key
    /** Zet tunnels terug na een verbroken verbinding, zodat een open browsertabblad gewoon verder kan. */
    private fun restoreForwards(s: Session) = forwards.forEach { (key, local) -> runCatching { s.setPortForwardingL("127.0.0.1", local, key.substringBeforeLast(':'), key.substringAfterLast(':').toInt()) } }
}

/** Conservatieve voorkeursvolgorde: algoritmes die Android/Java zelf kan, met curve25519/chacha20 als laatste keus. Niets wordt uitgesloten. */
object SshAlgorithms {
    /** Een RSA-sleutel heet altijd "ssh-rsa", maar wordt op moderne servers met rsa-sha2-* ondertekend. */
    fun hostKeyAlgorithms(trustedTypes: List<String>): String =
        if (trustedTypes.isEmpty()) "ecdsa-sha2-nistp256,ecdsa-sha2-nistp384,ecdsa-sha2-nistp521,rsa-sha2-512,rsa-sha2-256,ssh-ed25519,ssh-rsa"
        else trustedTypes.flatMap { if (it == "ssh-rsa") listOf("rsa-sha2-512", "rsa-sha2-256", "ssh-rsa") else listOf(it) }.distinct().joinToString(",")

    /** "ecdsa-sha2-nistp256" -> "ECDSA", zoals ssh-keygen het zelf ook noemt. */
    fun keyName(type: String): String = when { "ecdsa" in type.lowercase() -> "ECDSA"; "ed25519" in type.lowercase() -> "ED25519"; "rsa" in type.lowercase() -> "RSA"; else -> type.uppercase() }
    /** Opdracht waarmee je op de server zelf de vingerafdruk van precies deze soort sleutel ziet. */
    fun checkCommand(type: String): String = "ssh-keygen -lf /etc/ssh/ssh_host_${keyName(type).lowercase()}_key.pub"

    /** [trustedTypes]: al vertrouwde hostkey-typen voor deze host. Dan eisen we ook precies dat type: een andere sleutel-soort aanbieden kan geen ongemerkte vervanging zijn. */
    fun apply(s: Session, trustedTypes: List<String> = emptyList()) {
        s.setConfig("kex", "ecdh-sha2-nistp256,ecdh-sha2-nistp384,ecdh-sha2-nistp521,diffie-hellman-group-exchange-sha256,diffie-hellman-group16-sha512,diffie-hellman-group14-sha256,curve25519-sha256,curve25519-sha256@libssh.org,diffie-hellman-group14-sha1")
        s.setConfig("server_host_key", hostKeyAlgorithms(trustedTypes))
        s.setConfig("cipher.s2c", "aes128-ctr,aes256-ctr,aes192-ctr,aes128-gcm@openssh.com,aes256-gcm@openssh.com,chacha20-poly1305@openssh.com")
        s.setConfig("cipher.c2s", "aes128-ctr,aes256-ctr,aes192-ctr,aes128-gcm@openssh.com,aes256-gcm@openssh.com,chacha20-poly1305@openssh.com")
        s.setConfig("mac.s2c", "hmac-sha2-256-etm@openssh.com,hmac-sha2-512-etm@openssh.com,hmac-sha2-256,hmac-sha2-512,hmac-sha1")
        s.setConfig("mac.c2s", "hmac-sha2-256-etm@openssh.com,hmac-sha2-512-etm@openssh.com,hmac-sha2-256,hmac-sha2-512,hmac-sha1")
    }
}
