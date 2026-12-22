package nl.serverhub.app.ssh

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.SftpException
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.serverapi.*
import nl.serverhub.app.ssh.SshParsers.shq
import java.io.File

/**
 * Agentloze backend: alles via SSH-commando's en SFTP met de inloggegevens van de gebruiker.
 * Er wordt niets op de server geïnstalleerd of gewijzigd, behalve acties die de gebruiker zelf start.
 */
class SshBackend(
    private val profile: ServerProfile, val exec: SshExec, private val sudoPassword: String?, private val store: AuditStore?,
) : HubBackend {
    private val isRoot get() = profile.sshUser == "root"

    private suspend fun audit(action: String, target: String, ok: Boolean, detail: String = "") {
        store?.add(AuditEntry(System.currentTimeMillis() / 1000.0, action, target, ok, detail.take(200), "app"))
    }

    /** Voert een commando uit met sudo (wachtwoord via stdin, nooit in de commandoregel). */
    private suspend fun sudo(cmd: String, timeoutMs: Long = 60_000): ExecResult =
        if (isRoot) exec.run(cmd, timeoutMs = timeoutMs)
        else if (sudoPassword != null) exec.run("sudo -S -p '' sh -c ${shq(cmd)}", sudoPassword + "\n", timeoutMs)
        else exec.run("sudo -n sh -c ${shq(cmd)}", timeoutMs = timeoutMs)

    private fun sudoHint(r: ExecResult) =
        if (r.err.contains("password is required", true) || r.err.contains("a terminal is required", true) || r.err.contains("incorrect password", true) || r.err.contains("not in the sudoers", true))
            "sudo refused: the user has no sudo rights or the password is wrong." else r.err.trim().take(300)

    private suspend fun actionResult(label: String, target: String, r: ExecResult): ActionResult {
        val ok = r.exit == 0
        audit(label, target, ok, if (ok) "" else sudoHint(r))
        if (!ok) nl.serverhub.app.diagnostics.ErrorSink.log("action", "$label $target failed (exit ${r.exit}): ${sudoHint(r)}")
        return ActionResult(ok, if (ok) "OK" else sudoHint(r).ifBlank { "Failed (exit ${r.exit})" }).also { if (!ok) throw ApiException(r.exit, it.message) }
    }

    // ---------- Docker (met automatische sudo-terugval bij 'permission denied') ----------
    private suspend fun docker(args: String, timeoutMs: Long = 30_000): ExecResult {
        val cmd = "{ docker $args; } 2>&1"
        val r = exec.run(cmd, timeoutMs = timeoutMs)
        return if (r.exit != 0 && r.out.contains("permission denied", true)) sudo(cmd, timeoutMs) else r
    }

    override suspend fun system(): SystemInfo {
        val r = exec.run(SshParsers.SYSTEM_SCRIPT, timeoutMs = 20_000)
        val dock = runCatching { docker("ps -a --format '{{json .}}'") }.getOrNull()?.takeIf { it.exit == 0 }?.let { SshParsers.dockerPs(it.out) }
        return SshParsers.system(r.out, dock?.count { it.state == "running" }, dock?.size)
    }

    override suspend fun processes(limit: Int): List<ProcInfo> =
        SshParsers.processes(exec.run("ps -eo pid,user:20,pcpu,pmem,comm --sort=-pcpu | head -n ${limit + 1}").out)

    override suspend fun services(): List<ServiceInfo> {
        val r = exec.run("systemctl list-units --type=service --all --plain --no-legend --no-pager 2>/dev/null")
        val all = SshParsers.services(r.out)
        val enabled = exec.run("systemctl list-unit-files --type=service --state=enabled --plain --no-legend --no-pager 2>/dev/null | cut -d' ' -f1").out.lineSequence().map { it.removeSuffix(".service") }.toSet()
        return all.filter { it.active == "active" || it.active == "failed" }.map { it.copy(enabled = if (it.name in enabled) "enabled" else "disabled") }.sortedWith(compareBy({ it.active != "failed" }, { it.name }))
    }

    override suspend fun serviceAction(name: String, action: String): ActionResult {
        require(SshParsers.validName(name) && action in setOf("start", "stop", "restart")) { "Invalid service or action" }
        return actionResult("service $action", name, sudo("systemctl $action ${shq(name)}"))
    }

    override suspend fun serviceLogs(name: String, lines: Int): LogsResult {
        require(SshParsers.validName(name)) { "Invalid service name" }
        var r = exec.run("journalctl -u ${shq(name)} -n ${lines.coerceIn(1, 1000)} --no-pager 2>&1")
        if (r.out.contains("No journal files were opened") || r.out.contains("not seeing messages", true) || r.out.contains("permission", true)) r = sudo("journalctl -u ${shq(name)} -n ${lines.coerceIn(1, 1000)} --no-pager 2>&1")
        return LogsResult(r.out.lines().takeLast(lines))
    }

    override suspend fun docker(): DockerOverview {
        val r = docker("ps -a --format '{{json .}}'")
        return if (r.exit == 0) DockerOverview(true, "", SshParsers.dockerPs(r.out))
        else DockerOverview(false, when { r.out.contains("not found", true) || r.out.contains("command not found") -> "Docker is not installed"; r.out.contains("permission denied", true) -> "No access to Docker (user not in the 'docker' group and sudo fails)"; else -> r.out.trim().take(200) })
    }

    private fun validId(id: String) = Regex("^[A-Za-z0-9][A-Za-z0-9_.-]*$").matches(id)

    override suspend fun dockerAction(id: String, action: String): ActionResult {
        require(validId(id) && action in setOf("start", "stop", "restart")) { "Invalid container or action" }
        return actionResult("docker $action", id, docker("$action $id"))
    }
    override suspend fun dockerLogs(id: String, lines: Int): LogsResult { require(validId(id)); return LogsResult(docker("logs --tail ${lines.coerceIn(1, 1000)} $id").out.lines()) }
    override suspend fun dockerInspect(id: String): InspectResult { require(validId(id)); return InspectResult(docker("inspect $id").out) }
    override suspend fun dockerImages() = SshParsers.dockerImages(docker("images --format '{{json .}}'").out)
    override suspend fun dockerVolumes() = SshParsers.dockerVolumes(docker("volume ls --format '{{json .}}'").out)

    // ---------- Systeem: poorten, verbindingen, firewall, processen, logboek ----------
    override suspend fun ports(): List<PortInfo> {
        val r = exec.run("PATH=\"\$PATH:/usr/sbin:/sbin\"; ss -tulnpH 2>/dev/null")
        if (r.exit == 0 && r.out.isNotBlank()) return SshParsers.ports(r.out)
        // zonder `ss` (iproute2): rechtstreeks uit de kernel, alleen TCP en zonder procesnamen
        return SshParsers.procSockets(exec.run("cat /proc/net/tcp /proc/net/tcp6 2>/dev/null").out).filter { it.state == "0A" }
            .map { PortInfo(it.localPort, "tcp", it.localAddress) }.distinct().sortedBy { it.port }
    }
    override suspend fun connections(): List<ConnectionInfo> {
        val r = exec.run("PATH=\"\$PATH:/usr/sbin:/sbin\"; ss -tnpH state established 2>/dev/null")
        if (r.exit == 0) return SshParsers.connections(r.out)
        return SshParsers.procSockets(exec.run("cat /proc/net/tcp /proc/net/tcp6 2>/dev/null").out).filter { it.state == "01" }
            .map { ConnectionInfo("${it.localAddress}:${it.localPort}", "${it.peerAddress}:${it.peerPort}") }
    }

    /** Alleen lezen. Vraagt beheerdersrechten; zonder die rechten zeggen we dat in plaats van te raden. */
    override suspend fun firewall(): FirewallInfo {
        val r = sudo("PATH=\"\$PATH:/usr/sbin:/sbin\"; if command -v ufw >/dev/null 2>&1; then echo '#ufw'; ufw status; elif command -v firewall-cmd >/dev/null 2>&1; then echo '#firewalld'; firewall-cmd --state; firewall-cmd --list-all 2>/dev/null; elif command -v nft >/dev/null 2>&1; then echo '#nftables'; nft list ruleset; else echo '#none'; fi", 20_000)
        val lines = r.out.lines(); val tool = lines.firstOrNull { it.startsWith("#") }?.removePrefix("#")
        if (tool == null) return FirewallInfo(note = "Administrator (sudo) rights are needed to read the firewall. " + sudoHint(r))
        val rest = lines.dropWhile { !it.startsWith("#") }.drop(1).filter { it.isNotBlank() }
        val active = when (tool) { "ufw" -> rest.firstOrNull()?.contains("inactive")?.not(); "firewalld" -> rest.firstOrNull() == "running"; "nftables" -> rest.isNotEmpty(); else -> false }
        return FirewallInfo(if (tool == "none") "" else tool, active, rest.take(200), if (tool == "none") "No firewall tool (ufw, firewalld, nftables) found on this server." else "")
    }

    override suspend fun killProcess(pid: Int, force: Boolean): ActionResult {
        require(pid > 1) { "This process cannot be stopped" }
        val cmd = "kill ${if (force) "-KILL" else "-TERM"} $pid"
        var r = exec.run("$cmd 2>&1")
        if (r.exit != 0 && (r.out.contains("not permitted", true) || r.out.contains("not allowed", true))) r = sudo(cmd)
        return actionResult(if (force) "kill -9" else "kill", "pid $pid", r.copy(err = r.err.ifBlank { r.out }))
    }

    override suspend fun dockerNetworks(): List<NetworkInfo> = docker("network ls --format '{{json .}}'").also { if (it.exit != 0) throw ApiException(it.exit, it.out.trim().take(200)) }.let { SshParsers.dockerNetworks(it.out) }
    override suspend fun dockerStats(): List<ContainerStats> = docker("stats --no-stream --format '{{json .}}'", 45_000).also { if (it.exit != 0) throw ApiException(it.exit, it.out.trim().take(200)) }.let { SshParsers.dockerStats(it.out) }
    /** Zonder -f: Docker weigert zelf een image dat nog in gebruik is. */
    override suspend fun dockerRemoveImage(id: String): ActionResult {
        require(Regex("^(sha256:)?[A-Fa-f0-9]{6,64}$").matches(id)) { "Invalid image" }
        val r = docker("rmi $id")
        return actionResult("remove image", id, r.copy(err = r.out))
    }

    /** [errorsOnly] = hoogste syslog-prioriteit die nog meekomt (7 = alles, 4 = waarschuwingen en erger, 3 = fouten). */
    override suspend fun journal(lines: Int, errorsOnly: Int): LogsResult {
        val cmd = "journalctl -n ${lines.coerceIn(10, 2000)} -p ${errorsOnly.coerceIn(0, 7)} -o short-iso --no-pager 2>&1"
        var r = exec.run(cmd)
        if (r.out.contains("No journal files were opened") || r.out.contains("not seeing messages", true) || r.out.contains("insufficient permissions", true)) sudo(cmd).let { if (it.exit == 0) r = it }
        if (r.exit != 0) throw ApiException(r.exit, r.out.trim().take(200).ifBlank { "journalctl is not available on this server." })
        return LogsResult(r.out.lines().filter { it.isNotBlank() })
    }

    override suspend fun power(action: String, confirm: String): ActionResult {
        require((action == "reboot" && confirm == "REBOOT") || (action == "shutdown" && confirm == "SHUTDOWN")) { "Incorrect confirmation" }
        val r = sudo(if (action == "reboot") "systemctl reboot" else "systemctl poweroff")
        // De SSH-verbinding valt weg tijdens reboot; exit 255 is dan normaal.
        val ok = r.exit == 0 || r.exit == -1 || r.exit == 255
        audit(action, "server", ok, if (ok) "" else sudoHint(r))
        if (!ok) throw ApiException(r.exit, sudoHint(r))
        exec.close()
        return ActionResult(true, "Command sent; the server is now ${if (action == "reboot") "restarting" else "shutting down"}.")
    }

    override suspend fun updates(): UpdatesInfo {
        val r = exec.run("apt list --upgradable 2>/dev/null; echo '###stamp'; stat -c %Y /var/lib/apt/periodic/update-success-stamp 2>/dev/null || stat -c %Y /var/lib/apt/lists 2>/dev/null")
        val (list, stamp) = r.out.substringBefore("###stamp") to r.out.substringAfter("###stamp", "").trim()
        val a = SshParsers.apt(list)
        return UpdatesInfo(a.packages.size, a.packages, stamp.toDoubleOrNull() ?: 0.0, a.security)
    }

    override suspend fun discover(): DiscoverResult {
        val host = profile.sshHost
        val out = mutableListOf<DiscoveredApp>()
        val d = docker("ps --format '{{json .}}'")
        val dockerPorts = HashSet<Int>()
        if (d.exit == 0) SshParsers.dockerPs(d.out).forEach { c ->
            SshParsers.hostPorts(c.ports).forEach { p ->
                dockerPorts += p
                val k = knownApp(c.image + " " + c.name)
                val scheme = if (p == 443 || p == 8443) "https" else "http"
                out += DiscoveredApp(k?.first?.takeIf { it.isNotBlank() } ?: c.name, "$scheme://$host:$p", p, "docker", c.image, k?.second ?: "", k?.fourth ?: "", k?.third ?: "", c.project)
            }
        }
        val ss = exec.run("ss -tlnpH 2>/dev/null")
        val listening: List<Pair<Int, String>> = if (ss.exit == 0 && ss.out.isNotBlank()) SshParsers.listening(ss.out)
            else SshParsers.procListening(exec.run("cat /proc/net/tcp /proc/net/tcp6 2>/dev/null").out).map { it to "" }
        listening.filter { it.first !in dockerPorts && it.first != 22 && it.first > 0 }.forEach { (p, proc) ->
            out += DiscoveredApp("Port $p${if (proc.isNotBlank()) " ($proc)" else ""}", "http://$host:$p", p, "port", proc, "", "", "Listening on the server; being tested to see if it is a website.")
        }
        val docker = if (d.exit == 0) "Docker: ${out.count { it.source == "docker" }} published container ports" else "Docker could not be read: ${d.out.trim().lines().lastOrNull().orEmpty().take(160)}"
        return DiscoverResult(out.distinctBy { it.url }, host, "$docker. Other listening ports: ${out.count { it.source == "port" }}.")
    }

    private data class K4(val first: String, val second: String, val third: String, val fourth: String)
    /** Herkent bekende apps aan imagenaam. Alleen naam/categorie; de poort komt altijd van de server. */
    private fun knownApp(s: String): K4? = nl.serverhub.app.appmanager.KnownApps.match(s)?.let { K4(it.name, "", it.category.name, it.description) }

    override suspend fun storage(): StorageInfo {
        val devs = SshParsers.lsblk(exec.run("lsblk -J -b -o NAME,SIZE,TYPE,MODEL,FSTYPE,MOUNTPOINTS,ROTA 2>/dev/null || lsblk -J -b -o NAME,SIZE,TYPE,MODEL,FSTYPE,MOUNTPOINT,ROTA 2>/dev/null").out)
        val fs = SshParsers.dfAll(exec.run("df -P -B1 -T 2>/dev/null").out)
        val dk = docker("system df --format '{{json .}}'").takeIf { it.exit == 0 }?.let { SshParsers.dockerDf(it.out) } ?: emptyList()
        val pools = SshParsers.zpools(exec.run(SshParsers.POOL_CMD).out)
        return StorageInfo(devs, fs, dk, pools)
    }

    override suspend fun dirUsage(path: String): List<DirUsage> {
        if (!path.startsWith("/")) throw ApiException(400, "Enter an absolute path, e.g. /var or /home")
        val r = exec.run("du -x -B1 --max-depth=1 -- ${shq(path)} 2>/dev/null | sort -rn | head -n 40", timeoutMs = 90_000)
        return SshParsers.du(r.out, path).take(25)
    }

    override suspend fun versions(): VersionsInfo {
        val s = SshParsers.sections(exec.run("echo '###os'; (. /etc/os-release 2>/dev/null && echo \"\$PRETTY_NAME\"); echo '###k'; uname -r; echo '###apt'; apt list --upgradable 2>/dev/null").out)
        val dv = docker("version --format '{{.Server.Version}}'").takeIf { it.exit == 0 }?.out?.trim().orEmpty()
        val cv = docker("compose version --short").takeIf { it.exit == 0 }?.out?.trim().orEmpty()
        val ps = docker("ps -a --format '{{json .}}'").takeIf { it.exit == 0 }?.let { SshParsers.dockerPs(it.out) } ?: emptyList()
        val ages = docker("images --format '{{json .}}'").takeIf { it.exit == 0 }?.let { SshParsers.dockerImages(it.out) } ?: emptyList()
        val cont = ps.map { c -> val (img, tag) = SshParsers.splitImage(c.image); ContainerVersion(c.name, img, tag, c.state, ages.firstOrNull { it.repository == img && it.tag == tag }?.created.orEmpty()) }
        return VersionsInfo(s["os"].orEmpty(), s["k"].orEmpty(), dv, cv, cont, SshParsers.aptDetailed(s["apt"].orEmpty()))
    }

    /**
     * Start `apt update` + `apt upgrade` LOS van deze SSH-verbinding (nohup/setsid): een wegvallende verbinding of
     * slapende telefoon breekt de installatie dus niet af. Voortgang staat in /tmp en wordt met [upgradeStatus] gelezen.
     */
    override suspend fun upgradeServer(withContainers: Boolean): ActionResult {
        // Geen eigen lock-controle: apt wacht zelf tot de dpkg/apt-lock vrij is (DPkg::Lock::Timeout) en meldt anders de echte fout in het log.
        val st = upgradeStatus()
        if (st.state == "running") throw ApiException(409, "An update is already running. Open the progress below.")
        val check = sudo("true", 20_000)
        if (check.exit != 0) { audit("server-upgrade", "apt", false, sudoHint(check)); nl.serverhub.app.diagnostics.ErrorSink.log("upgrade", "sudo check failed: ${sudoHint(check)}"); throw ApiException(check.exit, sudoHint(check).ifBlank { "sudo is not available for this user." }) }
        // Oude status weg en wachten tot de nieuwe er is: anders leest de app direct daarna nog "ok" van de vorige keer.
        val r = sudo("rm -f $UPGRADE_STATUS; nohup setsid sh -c ${shq(upgradeScript(UPGRADE_LOG, UPGRADE_STATUS, withContainers))} </dev/null >/dev/null 2>&1 & i=0; while [ ! -s $UPGRADE_STATUS ] && [ \$i -lt 25 ]; do sleep 0.2; i=\$((i+1)); done; [ -s $UPGRADE_STATUS ]", 20_000)
        audit("server-upgrade", if (withContainers) "apt + containers" else "apt", r.exit == 0, if (r.exit == 0) "started" else sudoHint(r))
        if (r.exit != 0) throw ApiException(r.exit, sudoHint(r))
        return ActionResult(true, "Update started on the server. It runs in the background, so you can close the app; you will get a notification when it is done.")
    }

    override suspend fun upgradeStatus(): UpgradeStatus {
        val r = exec.run("${statusCommand(UPGRADE_STATUS)}; echo '###log'; tail -n 40 $UPGRADE_LOG 2>/dev/null; echo '###reboot'; test -f /var/run/reboot-required && echo yes || echo no")
        val sec = SshParsers.sections(r.out.replace("\n###log", "\n###log"))
        val head = r.out.substringBefore("###log").trim().split(' ')
        val state = head.firstOrNull()?.takeIf { it in setOf("running", "ok", "failed") } ?: "none"
        return UpgradeStatus(state, head.getOrNull(1)?.toIntOrNull() ?: 0, (sec["log"] ?: "").lines().filter { it.isNotBlank() }, sec["reboot"]?.trim() == "yes")
    }

    override suspend fun updateContainer(name: String): ActionResult {
        require(validId(name)) { "Invalid container name" }
        val labels = docker("inspect --format '{{index .Config.Labels \"com.docker.compose.project.working_dir\"}}|{{index .Config.Labels \"com.docker.compose.project.config_files\"}}|{{index .Config.Labels \"com.docker.compose.service\"}}|{{.Config.Image}}|{{index .Config.Labels \"com.docker.compose.project\"}}' $name")
        if (labels.exit != 0) throw ApiException(404, labels.out.trim().take(200))
        val project = labels.out.trim().split('|').getOrElse(4) { "" }
        val (dir, files, service, image) = labels.out.trim().split('|').let { listOf(it.getOrElse(0) { "" }, it.getOrElse(1) { "" }, it.getOrElse(2) { "" }, it.getOrElse(3) { "" }) }
        val out: ExecResult = if (dir.isNotBlank() && service.isNotBlank() && Regex("^[A-Za-z0-9_./ -]+$").matches(dir)) {
            val f = files.split(',').filter { it.isNotBlank() }.joinToString(" ") { "-f ${shq(it)}" }
            // -p: zonder projectnaam maakt Compose bij een afwijkende naam dubbele containers aan
            val base = "compose ${if (project.isNotBlank()) "-p ${shq(project)} " else ""}--project-directory ${shq(dir)} $f"
            docker("$base pull ${shq(service)} && docker $base up -d ${shq(service)}", timeoutMs = 20 * 60_000L)
        } else {
            val pulled = docker("pull ${shq(image)}", 20 * 60_000L)
            if (pulled.exit == 0) ExecResult(0, pulled.out + "\nImage pulled. This container is not managed by Docker Compose: recreate it yourself to use the new version.", "") else pulled
        }
        audit("update container", name, out.exit == 0, if (out.exit == 0) "" else out.out.takeLast(150))
        if (out.exit != 0) throw ApiException(out.exit, out.out.takeLast(300))
        return ActionResult(true, out.out.lines().takeLast(6).joinToString("\n"))
    }

    override suspend fun audit(limit: Int): List<AuditEntry> = (store?.all() ?: emptyList()).takeLast(limit).reversed()

    // ---------- Back-ups: leest bestaande back-upmap; start jouw eigen opdracht ----------
    private val statusFile = "\$HOME/.serverhub-backup.status"

    override suspend fun backups(): BackupOverview {
        val dir = profile.backupDir.trim()
        val items = if (dir.isBlank()) emptyList() else SshParsers.lsFiles(exec.run("ls -lt --time-style=+%s -- ${shq(dir)} 2>/dev/null | head -n 60").out)
        val st = exec.run("cat $statusFile 2>/dev/null").out.trim().split(' ')
        val ts = st.getOrNull(1)?.toDoubleOrNull() ?: 0.0
        val status = when (st.firstOrNull()) {
            "running" -> BackupStatus("running", ts, 0.0, "Backup in progress", true)
            "ok" -> BackupStatus("ok", ts, ts, "", true)
            "failed" -> BackupStatus("failed", ts, items.firstOrNull()?.mtime ?: 0.0, "The backup command ended with an error code.", true)
            else -> if (items.isNotEmpty()) BackupStatus("unknown", 0.0, items.first().mtime, "Backup files found; result unknown (not started via ServerDeck).", profile.backupCommand.isNotBlank()) else BackupStatus(if (profile.backupCommand.isBlank()) "unknown" else "never", 0.0, 0.0, "", profile.backupCommand.isNotBlank())
        }
        return BackupOverview(dir, items.map { BackupItem(it.name, it.size, it.mtime) }, status, profile.backupCommand.isNotBlank())
    }

    private fun backupScript(cmd: String) = "echo \"running \$(date +%s)\" > $statusFile; if sh -c ${shq(cmd)}; then echo \"ok \$(date +%s)\" > $statusFile; else echo \"failed \$(date +%s)\" > $statusFile; fi"
    private fun backupCommandOrFail() = profile.backupCommand.trim().also { require(it.isNotBlank() && '\n' !in it) { "Set a one-line backup command first" } }

    override suspend fun runBackup(): ActionResult {
        val cmd = backupCommandOrFail()
        val r = exec.run("nohup sh -c ${shq(backupScript(cmd))} >/dev/null 2>&1 &\necho started")
        audit("backup started", "server", r.exit == 0, cmd.take(80))
        return ActionResult(r.exit == 0, "Backup started on the server (running in the background).")
    }

    /** Huidige crontab van de gebruiker. Liever een fout dan per ongeluk bestaande regels wissen. */
    private suspend fun crontab(): String {
        if (exec.run("command -v crontab").exit != 0) throw ApiException(501, "cron is not installed on this server (install the cron or cronie package).")
        val r = exec.run("LC_ALL=C crontab -l")
        if (r.exit != 0 && !r.err.contains("no crontab", true)) throw ApiException(r.exit, r.err.trim().take(200).ifBlank { "Could not read the crontab" })
        return if (r.exit == 0) r.out else ""
    }
    override suspend fun backupSchedule(): Int? = Cron.hourOf(crontab())
    override suspend fun setBackupSchedule(hour: Int?): ActionResult {
        val line = hour?.let { require(it in 0..23) { "Hour must be 0-23" }; Cron.line(it, "sh -c ${shq(backupScript(backupCommandOrFail()))}") }
        val r = exec.run("crontab -", Cron.replace(crontab(), line))
        return actionResult(if (hour == null) "backup schedule off" else "backup schedule $hour:00", "server", r)
    }

    // ---------- Bestanden via SFTP ----------
    private suspend fun home(): String = exec.sftp { it.home }

    private suspend fun rootPath(name: String): String = fileRoots().firstOrNull { it.name == name }?.path ?: throw ApiException(403, "Folder '$name' is not allowed")
    private suspend fun resolve(root: String, rel: String): String = SshParsers.safeJoin(rootPath(root), rel) ?: throw ApiException(403, "Path outside the allowed folder")

    companion object {
        // Niet in /tmp: root schrijft hierheen en in /tmp kan iedere gebruiker zo'n naam vooraf claimen.
        const val UPGRADE_LOG = "/var/log/serverdeck-upgrade.log"; const val UPGRADE_STATUS = "/var/log/serverdeck-upgrade.status"

        /** Leest de status; "running" zonder levend proces (server herstart, proces gestopt) wordt "failed 143". */
        fun statusCommand(status: String) =
            "st=\$(cat $status 2>/dev/null); pid=\${st#running }; if [ \"\$pid\" != \"\$st\" ] && [ -r /proc/1/cmdline ] && ! grep -qs $status /proc/\$pid/cmdline; then st=\$(cat $status 2>/dev/null); case \"\$st\" in running*) st='failed 143';; esac; fi; echo \"\$st\""

        /** Het script dat op de server draait (los testbaar). */
        fun upgradeScript(log: String, status: String, withContainers: Boolean = false): String {
            val lock = "-o DPkg::Lock::Timeout=600"
            val containers = if (!withContainers) "" else
                " && echo '== docker containers' && docker ps --format '{{.Label \"com.docker.compose.project\"}}|{{.Label \"com.docker.compose.project.working_dir\"}}|{{.Label \"com.docker.compose.project.config_files\"}}' 2>/dev/null | sort -u | " +
                "{ bad=0; while IFS='|' read -r proj wd cf; do [ -z \"\$cf\" ] && continue; echo \"-- \$proj\"; found=1; set --; oldifs=\$IFS; IFS=,; for f in \$cf; do [ -f \"\$f\" ] || found=0; set -- \"\$@\" -f \"\$f\"; done; IFS=\$oldifs; " +
                "if [ \$found -eq 0 ]; then echo '!! skipped: compose file not found on this server (managed by another tool, e.g. Portainer)'; continue; fi; " +
                "set -- -p \"\$proj\" --project-directory \"\$wd\" \"\$@\"; " +
                // alleen services die nu draaien: bewust gestopte apps blijven gestopt
                "run=\$(docker compose \"\$@\" ps --services --status running </dev/null); [ -z \"\$run\" ] && continue; " +
                "{ docker compose \"\$@\" pull \$run </dev/null && docker compose \"\$@\" up -d \$run </dev/null; } || { echo \"!! update failed: \$proj\"; bad=1; }; done; [ \$bad -eq 0 ]; }"
            return "export DEBIAN_FRONTEND=noninteractive NEEDRESTART_MODE=a; echo running \$\$ > $status; chmod 644 $status; " +
                "( echo '== apt-get update'; apt-get update -q $lock --allow-releaseinfo-change && echo '== apt-get upgrade' && " +
                "apt-get -y -q $lock -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold upgrade$containers && echo '== done' ) > $log 2>&1; rc=\$?; chmod 644 $log; " +
                "if [ \$rc -eq 0 ]; then echo ok 0 > $status; else echo failed \$rc > $status; fi"
        }
    }

    private var rootsCache: Pair<Long, List<FileRoot>>? = null

    /** Home + alle aangekoppelde schijven/mounts (automatisch) + door jou toegevoegde mappen. Gecachet (60 s). */
    override suspend fun fileRoots(): List<FileRoot> {
        rootsCache?.takeIf { System.currentTimeMillis() - it.first < 60_000 }?.let { return it.second }
        val h = home()
        val skip = listOf("/var/lib/docker", "/var/lib/containers", "/snap", "/run", "/sys", "/proc", "/boot/efi")
        val mounts = SshParsers.dfAll(exec.run("df -P -B1 -T 2>/dev/null").out).filter { f -> skip.none { f.mount.startsWith(it) } }
            .map { f -> if (f.type == "zfs") FileRoot(f.mount, f.mount, "zfs · ${Fmt0.bytes(f.used)} used") else FileRoot(f.mount, f.mount, "${f.type} · ${Fmt0.bytes(f.used)} of ${Fmt0.bytes(f.total)} (${f.percent.toInt()}%)", f.percent) }
        val extra = profile.fileRoots.split(',', '\n').map { it.trim() }.filter { it.startsWith("/") && it != "/" }.distinct().map { FileRoot(it, it, "extra folder") }
        val list = (listOf(FileRoot("Home", h, "home folder")) + mounts + extra).distinctBy { it.name }
        return list.also { rootsCache = System.currentTimeMillis() to it }
    }

    override suspend fun list(root: String, path: String): FileListing {
        val abs = resolve(root, path)
        val entries = exec.sftp { ch ->
            try {
                ch.ls(abs).filterIsInstance<ChannelSftp.LsEntry>().filter { it.filename != "." && it.filename != ".." }.map {
                    FileEntry(it.filename, if (path.isEmpty()) it.filename else "$path/${it.filename}", it.attrs.isDir, it.attrs.size, it.attrs.mTime.toDouble())
                }
            } catch (e: SftpException) { throw ApiException(404, "Folder not readable: ${e.message}") }
        }
        return FileListing(root, path, entries)
    }

    override suspend fun search(root: String, path: String, q: String): List<FileEntry> {
        val base = resolve(root, path); val rootP = rootPath(root)
        val r = exec.run("find ${shq(base)} -maxdepth 6 -iname ${shq("*${q.replace("*", "")}*")} -printf '%y\\t%s\\t%T@\\t%p\\n' 2>/dev/null | head -n 200", timeoutMs = 25_000)
        return r.out.lineSequence().mapNotNull { l ->
            val f = l.split('\t', limit = 4); if (f.size < 4) return@mapNotNull null
            val rel = f[3].removePrefix(rootP).trimStart('/'); FileEntry(f[3].substringAfterLast('/'), rel, f[0] == "d", f[1].toLongOrNull() ?: 0, f[2].toDoubleOrNull() ?: 0.0)
        }.toList()
    }

    /** Nooit overschrijven, en het ook melden: `mv -n` geeft op oudere systemen "gelukt" terwijl er niets gebeurde. */
    private fun noClobber(cmd: String, src: String, dst: String) = "if [ -e ${shq(dst)} ]; then echo 'A file or folder with that name already exists.' >&2; exit 1; fi; $cmd -n -- ${shq(src)} ${shq(dst)}"

    override suspend fun mkdir(root: String, path: String): ActionResult = actionResult("create folder", "$root/$path", exec.run("mkdir -p -- ${shq(resolve(root, path))}"))
    override suspend fun delete(root: String, path: String): ActionResult {
        if (path.isBlank()) throw ApiException(403, "The root folder itself cannot be deleted")
        return actionResult("deleted", "$root/$path", exec.run("rm -rf -- ${shq(resolve(root, path))}"))
    }
    override suspend fun rename(root: String, path: String, newName: String): ActionResult {
        if (newName.contains('/') || newName.isBlank() || newName == "." || newName == "..") throw ApiException(400, "Invalid name")
        val src = resolve(root, path)
        return actionResult("renamed", "$root/$path", exec.run(noClobber("mv", src, src.substringBeforeLast('/') + "/" + newName)))
    }
    override suspend fun copy(root: String, path: String, destDir: String) = actionResult("copied", "$root/$path", exec.run(noClobber("cp -a", resolve(root, path), resolve(root, destDir).trimEnd('/') + "/" + path.trimEnd('/').substringAfterLast('/'))))
    override suspend fun move(root: String, path: String, destDir: String) = actionResult("moved", "$root/$path", exec.run(noClobber("mv", resolve(root, path), resolve(root, destDir).trimEnd('/') + "/" + path.trimEnd('/').substringAfterLast('/'))))

    override suspend fun download(root: String, path: String, out: File): Long {
        val abs = resolve(root, path)
        try { exec.sftp { ch -> out.outputStream().use { ch.get(abs, it) } } } catch (e: Exception) { out.delete(); throw e }   // geen half bestand achterlaten
        return out.length()
    }

    override suspend fun upload(root: String, dir: String, fileName: String, file: File): ActionResult {
        if (fileName.contains('/')) throw ApiException(400, "Invalid file name")
        val abs = resolve(root, dir) + "/" + fileName
        exec.sftp { ch -> file.inputStream().use { ch.put(it, abs) } }
        audit("upload", "$root/$dir/$fileName", true)
        return ActionResult(true, "OK")
    }
}

private object Fmt0 { fun bytes(b: Long): String { val u = arrayOf("B", "KB", "MB", "GB", "TB"); var v = b.toDouble(); var i = 0; while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }; return "%.1f %s".format(v, u[i]) } }
