package nl.serverhub.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import nl.serverhub.app.diagnostics.ErrorSink
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.ssh.*
import java.io.File

/** Eén verbinding met een server: gedeelde SSH-sessie voor commando's/SFTP plus losse terminal-sessies. */
class Conn(profile: ServerProfile, private val password: String?, val store: DesktopStore) {
    var profile = profile; private set
    var backupVersion by mutableStateOf(0); private set
    /** Bij sleutel-login staat het pad van het sleutelbestand in profile.sshKeyId (op desktop); het wachtwoord is dan de passphrase. */
    private fun target(): SshTarget? {
        if (profile.sshHost.isBlank() || profile.sshUser.isBlank()) return null
        // sleutel: bestand op deze computer, of via Google-sync meegekomen van de telefoon
        val synced = profile.sshKeyId.takeIf { it.isNotBlank() }?.let { store.secretGet("ssh_key:$it") }
        val key = synced ?: profile.sshKeyId.takeIf { it.isNotBlank() }?.let { runCatching { File(it).readText() }.getOrNull() }
        if (synced != null) return SshTarget(profile.sshHost.trim(), profile.sshPort, profile.sshUser.trim(), password, synced, store.secretGet("ssh_kp:${profile.sshKeyId}"), "${profile.sshUser}@${profile.sshHost}")
        return SshTarget(profile.sshHost.trim(), profile.sshPort, profile.sshUser.trim(), if (key == null) password else null, key, if (key != null) password else null, "${profile.sshUser}@${profile.sshHost}")
    }
    val exec = SshExec({ target() }, { store.knownHosts() }, { store.addKnownHost(it) }, { ErrorSink.log("ssh", it) })
    var backend = SshBackend(profile, exec, password, store.audit); private set
    /** Alleen instellingen die de verbinding niet veranderen (back-upmap en -opdracht). */
    fun updateProfile(p: ServerProfile) { profile = p; store.saveProfile(p); backend = SshBackend(p, exec, password, store.audit); backupVersion++ }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var n = 0
    /** Open terminals: blijven lopen als je naar een ander tabblad gaat. */
    val terminals = mutableStateListOf<SshSession>()
    val apps by lazy { AppsModel(this, scope) }
    fun newTerminal() { val t = target() ?: return; terminals.add(SshSession("t${++n}", t, { store.knownHosts() }, { store.addKnownHost(it) }, scope).also { it.connect() }) }
    fun close() { terminals.forEach { it.disconnect() }; terminals.clear(); scope.cancel(); exec.close() }
}
