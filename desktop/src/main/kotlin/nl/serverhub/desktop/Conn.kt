package nl.serverhub.desktop

import nl.serverhub.ui.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import nl.serverhub.app.diagnostics.ErrorSink
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.serverapi.HubBackend
import nl.serverhub.app.ssh.*
import java.io.File

/** Eén verbonden server: gedeelde SSH-verbinding, bewaking, apps en open terminals. Er kunnen er meerdere tegelijk open zijn. */
class Conn(profile: ServerProfile, private val password: String?, val store: DesktopStore, speed: () -> ServerMonitor.Speed = { ServerMonitor.Speed.NORMAL }, private val onAlert: (ServerProfile, nl.serverhub.app.monitoring.Alert) -> Unit = { _, _ -> }, fake: HubBackend? = null) : ServerLink {
    override var profile by mutableStateOf(profile); private set

    /** Sleutel: bestand op deze computer, of via Google-sync meegekomen van de telefoon. Bij een sleutelbestand is het wachtwoord de passphrase. */
    private fun target(): SshTarget? {
        val p = profile; if (p.sshHost.isBlank() || p.sshUser.isBlank()) return null
        val label = "${p.sshUser}@${p.sshHost}"; val synced = p.sshKeyId.takeIf { it.isNotBlank() }?.let { store.secretGet("ssh_key:$it") }
        if (synced != null) return SshTarget(p.sshHost.trim(), p.sshPort, p.sshUser.trim(), password, synced, store.secretGet("ssh_kp:${p.sshKeyId}"), label)
        val key = p.sshKeyId.takeIf { it.isNotBlank() }?.let { runCatching { File(it).readText() }.getOrNull() }
        return SshTarget(p.sshHost.trim(), p.sshPort, p.sshUser.trim(), if (key == null) password else null, key, if (key != null) password else null, label)
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val exec = SshExec({ target() }, { store.knownHosts() }, { store.addKnownHost(it) }, { ErrorSink.log("ssh", it) })
    override var backend: HubBackend by mutableStateOf(fake ?: SshBackend(profile, exec, password, store.audit)); private set

    /** Wijzigingen die de verbinding zelf niet raken (naam, extra mappen, eigen back-upopdracht). */
    override val system get() = monitor.system; override val docker get() = monitor.docker; override val services get() = monitor.services
    override fun refresh(slow: Boolean, updates: Boolean) = monitor.refresh(slow, updates)
    private var upgrade: kotlinx.coroutines.Job? = null
    /** Meldt het resultaat ook als je intussen iets anders doet of het venster dicht is. */
    override fun upgradeStarted() {
        upgrade?.cancel(); upgrade = scope.launch {
            var gone = 0
            while (gone < 60) {
                kotlinx.coroutines.delay(10_000); val s = runCatching { backend.upgradeStatus() }.getOrNull()
                if (s == null || s.state == "none") { gone++; continue }; gone = 0; if (s.state == "running") continue
                val ok = s.state == "ok"
                onAlert(profile, nl.serverhub.app.monitoring.Alert(nl.serverhub.app.model.NotifCategory.MAINTENANCE, if (ok) "Server update finished" else "Server update failed", if (!ok) "Open Updates to see what went wrong." else if (s.rebootRequired) "All packages are updated. A restart is recommended." else "All packages are updated.", !ok))
                refresh(true, updates = true); return@launch
            }
        }
    }
    override fun updateProfile(p: ServerProfile) { profile = p; store.saveProfile(p); if (backend is SshBackend) backend = SshBackend(p, exec, password, store.audit) }

    val monitor = ServerMonitor(this, speed, onAlert)
    val apps by lazy { AppsModel(this) }

    class Term(val session: SshSession, title: String, val firstCommand: String?) { var title by mutableStateOf(title); var sent = false }
    /** Open terminals: blijven lopen als je naar een andere pagina of server gaat. */
    val terminals = mutableStateListOf<Term>(); var activeTerminal by mutableStateOf(0); private var n = 0
    override fun openTerminal(title: String?, command: String?) {
        val t = target() ?: return; val id = ++n
        terminals.add(Term(SshSession("t$id", t, { store.knownHosts() }, { store.addKnownHost(it) }, scope).also { it.connect() }, title ?: "Terminal $id", command)); activeTerminal = terminals.size - 1
    }
    fun closeTerminal(t: Term) { t.session.disconnect(); val i = terminals.indexOf(t); terminals.remove(t); if (i <= activeTerminal) activeTerminal = (activeTerminal - 1).coerceAtLeast(0) }
    fun close() { terminals.toList().forEach { it.session.disconnect() }; terminals.clear(); monitor.save(); scope.cancel(); exec.close() }
}
