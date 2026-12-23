package nl.serverhub.app.ssh

import nl.serverhub.app.diagnostics.ErrorSink
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.serverapi.ActionResult
import nl.serverhub.app.serverapi.ApiException
import nl.serverhub.app.serverapi.AuditEntry
import nl.serverhub.app.serverapi.AuditStore
import nl.serverhub.app.ssh.SshParsers.shq

/** Commando's uitvoeren, met of zonder beheerdersrechten, en vastleggen in het auditlog. */
class SshShell(val profile: ServerProfile, val exec: SshExec, private val sudoPassword: String?, private val store: AuditStore?) {
    val isRoot get() = profile.sshUser == "root"

    /**
     * Zodra blijkt dat deze gebruiker geen sudo mag, proberen we het op de achtergrond niet opnieuw: elke mislukte poging komt
     * in het serverlog en kan het account tijdelijk blokkeren. Een actie die de gebruiker zelf start probeert het wel.
     */
    @Volatile private var sudoDenied = false
    private val stdin get() = if (isRoot) null else sudoPassword?.let { it + "\n" }
    private fun asAdmin(cmd: String) = when { isRoot -> cmd; sudoPassword != null -> "sudo -S -p '' sh -c ${shq(cmd)}"; else -> "sudo -n sh -c ${shq(cmd)}" }

    /** Wachtwoord gaat via stdin, nooit in de commandoregel. */
    suspend fun sudo(cmd: String, timeoutMs: Long = 60_000): ExecResult {
        val r = exec.run(asAdmin(cmd), stdin, timeoutMs)
        if (!isRoot) { if (r.exit == 0) sudoDenied = false else if (denied(r.err)) sudoDenied = true }
        return r
    }
    /** Voor schermen en achtergrondwerk. */
    suspend fun sudoRead(cmd: String, timeoutMs: Long = 30_000): ExecResult = if (sudoDenied) ExecResult(1, "", "Administrator rights (sudo) are not available for this user.") else sudo(cmd, timeoutMs)

    /** Grote of binaire uitvoer rechtstreeks naar [out]. */
    suspend fun pipe(cmd: String, admin: Boolean, timeoutMs: Long, out: java.io.OutputStream) = if (admin) exec.pipe(asAdmin(cmd), stdin, timeoutMs, out) else exec.pipe(cmd, null, timeoutMs, out)

    fun denied(err: String) = listOf("password is required", "terminal is required", "incorrect password", "not in the sudoers", "may not run sudo", "try again", "not allowed to", "not available for this user").any { err.contains(it, true) }
    fun hint(r: ExecResult) = if (denied(r.err)) "Administrator rights (sudo) refused: this user has no sudo rights, or the password is wrong." else r.err.trim().ifBlank { r.out.trim() }.take(300)

    suspend fun audit(action: String, target: String, ok: Boolean, detail: String = "") {
        store?.add(AuditEntry(System.currentTimeMillis() / 1000.0, action, target, ok, detail.take(200), "app"))
    }
    suspend fun auditLog(limit: Int) = (store?.all() ?: emptyList()).takeLast(limit).reversed()

    /** Legt het resultaat vast en gooit een leesbare fout als het niet lukte. */
    suspend fun result(label: String, target: String, r: ExecResult, message: String = "OK"): ActionResult {
        val ok = r.exit == 0; val why = if (ok) "" else hint(r).ifBlank { "Failed (exit ${r.exit})" }
        audit(label, target, ok, why)
        if (!ok) { ErrorSink.log("action", "$label $target failed (exit ${r.exit}): $why"); throw ApiException(r.exit, why) }
        return ActionResult(true, message)
    }

    // ---------- Docker: rechtstreeks als het mag, anders met sudo ----------
    /** Elke sudo-opdracht komt in het logboek van de server; dan vragen we minder vaak. */
    @Volatile var dockerNeedsSudo = false; private set
    suspend fun docker(args: String, timeoutMs: Long = 30_000, action: Boolean = false): ExecResult {
        val cmd = "{ docker $args; } 2>&1"
        var first: ExecResult? = null
        if (!dockerNeedsSudo) {
            val r = exec.run(cmd, timeoutMs = timeoutMs)
            if (r.exit == 0 || !r.out.contains("permission denied", true)) return r
            first = r
        }
        val r = if (action) sudo(cmd, timeoutMs) else sudoRead(cmd, timeoutMs)
        if (r.exit == 0) dockerNeedsSudo = true
        return if (r.exit != 0 && denied(r.err)) first ?: ExecResult(r.exit, "permission denied: ${hint(r)}", r.err) else r
    }

    /** Doorlopende uitvoer; [admin] = met beheerdersrechten. */
    fun follow(cmd: String, admin: Boolean) = if (admin && !isRoot) exec.stream(cmd, stdin, ::asAdmin) else exec.stream(cmd, null) { "sh -c ${shq(it)}" }
    suspend fun dockerNeedsAdmin(): Boolean { if (!dockerNeedsSudo) docker("ps -q"); return dockerNeedsSudo }
}
