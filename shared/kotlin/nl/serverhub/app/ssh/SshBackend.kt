package nl.serverhub.app.ssh

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import nl.serverhub.app.appmanager.KnownApps
import nl.serverhub.app.appmanager.WebProbe
import nl.serverhub.app.diagnostics.ErrorSink
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.serverapi.*
import nl.serverhub.app.ssh.SshParsers.shq
import java.io.File

/**
 * Agentloze backend: alles via SSH-commando's en SFTP met de inloggegevens van de gebruiker.
 * Er wordt niets op de server geïnstalleerd of gewijzigd, behalve acties die de gebruiker zelf start.
 */
class SshBackend(
    private val profile: ServerProfile, val exec: SshExec, sudoPassword: String?, store: AuditStore?,
) : HubBackend {
    private val sh = SshShell(profile, exec, sudoPassword, store)
    private val docker = SshDocker(sh)
    private val files = SshFiles(sh)
    private val backups = SshBackups(sh)
    private val sbin = "PATH=\"\$PATH:/usr/sbin:/sbin:/usr/local/sbin\"; "

    // ---------- Systeem ----------
    override suspend fun system(): SystemInfo = coroutineScope {
        val dock = async { docker.containers() }
        val r = exec.run(SshParsers.SYSTEM_SCRIPT, timeoutMs = 20_000)
        val c = dock.await()
        SshParsers.system(r.out, c?.count { it.running }, c?.size)
    }

    override suspend fun systemDetails(): SystemDetails = SshParsers.details(exec.run(SshParsers.DETAILS_SCRIPT, timeoutMs = 20_000).out)
    /** Belasting op dit moment: twee metingen kort na elkaar. (`ps` alleen geeft het gemiddelde sinds het starten van een programma.) */
    override suspend fun processes(limit: Int): List<ProcInfo> = SshParsers.liveProcesses(exec.run(SshParsers.PROCESS_SCRIPT).out).take(limit)

    /** Alle diensten, ook gestopte: anders kun je een gestopte dienst nooit meer starten. */
    override suspend fun services(): List<ServiceInfo> {
        val cmd = "echo '###units'; systemctl list-units --type=service --all --plain --no-legend --no-pager 2>/dev/null; echo '###files'; systemctl list-unit-files --type=service --plain --no-legend --no-pager 2>/dev/null"
        fun parse(r: ExecResult) = SshParsers.sections(r.out).let { SshParsers.mergeServices(it["units"].orEmpty(), it["files"].orEmpty()) }
        // zonder dbus (kleine containers) mag een gewone gebruiker systemd niet bevragen
        return parse(exec.run(cmd)).ifEmpty { if (exec.run("[ -d /run/systemd/system ]").exit == 0) parse(sh.sudoRead(cmd)) else emptyList() }
    }
    override suspend fun serviceAction(name: String, action: String): ActionResult {
        require(SshParsers.validName(name) && action in setOf("start", "stop", "restart")) { "Invalid service or action" }
        return sh.result("service $action", name, sh.sudo("systemctl $action ${shq("$name.service")}"))
    }
    override suspend fun serviceEnable(name: String, enable: Boolean): ActionResult {
        require(SshParsers.validName(name)) { "Invalid service" }
        return sh.result(if (enable) "service enable" else "service disable", name, sh.sudo("systemctl ${if (enable) "enable" else "disable"} ${shq("$name.service")}"), if (enable) "Starts with the server" else "No longer starts with the server")
    }
    private fun journalDenied(out: String) = out.contains("No journal files were opened") || out.contains("not seeing messages", true) || out.contains("insufficient permissions", true)
    override suspend fun serviceLogs(name: String, lines: Int): LogsResult {
        require(SshParsers.validName(name)) { "Invalid service name" }
        val cmd = "journalctl -u ${shq(name)} -n ${lines.coerceIn(1, 2000)} --no-pager 2>&1"
        var r = exec.run(cmd); if (journalDenied(r.out)) sh.sudoRead(cmd).let { if (it.exit == 0) r = it }
        return LogsResult(r.out.lines().filterNot { it.startsWith("Hint: ") }.dropLastWhile { it.isBlank() }.takeLast(lines))
    }
    override suspend fun timers(): List<TimerInfo> = SshParsers.timers(exec.run("LC_ALL=C systemctl list-timers --all --no-pager 2>/dev/null").out).ifEmpty { SshParsers.timers(sh.sudoRead("LC_ALL=C systemctl list-timers --all --no-pager 2>/dev/null").out) }

    override suspend fun ports(): List<PortInfo> {
        val cmd = sbin + "ss -tulnpH 2>/dev/null"; val r = exec.run(cmd)
        if (r.exit == 0 && r.out.isNotBlank()) {
            val own = SshParsers.ports(r.out)
            // procesnamen van andere gebruikers zijn alleen met beheerdersrechten te zien
            return if (own.any { it.process.isBlank() }) sh.sudoRead(cmd).takeIf { it.exit == 0 }?.let { SshParsers.ports(it.out) }?.takeIf { it.size >= own.size } ?: own else own
        }
        // zonder `ss` (iproute2): rechtstreeks uit de kernel, alleen TCP en zonder procesnamen
        return SshParsers.procSockets(exec.run("cat /proc/net/tcp /proc/net/tcp6 2>/dev/null").out).filter { it.state == "0A" }.map { PortInfo(it.localPort, "tcp", it.localAddress) }.distinct().sortedBy { it.port }
    }
    override suspend fun connections(): List<ConnectionInfo> {
        val r = exec.run(sbin + "ss -tnpH state established 2>/dev/null")
        if (r.exit == 0) return SshParsers.connections(r.out)
        return SshParsers.procSockets(exec.run("cat /proc/net/tcp /proc/net/tcp6 2>/dev/null").out).filter { it.state == "01" }.map { ConnectionInfo("${it.localAddress}:${it.localPort}", "${it.peerAddress}:${it.peerPort}") }
    }
    /** Alleen lezen. Vraagt beheerdersrechten; zonder die rechten zeggen we dat in plaats van te raden. */
    override suspend fun firewall(): FirewallInfo {
        val r = sh.sudoRead(sbin + "if command -v ufw >/dev/null 2>&1; then echo '#ufw'; ufw status verbose; elif command -v pve-firewall >/dev/null 2>&1; then echo '#pve-firewall'; pve-firewall status; elif command -v firewall-cmd >/dev/null 2>&1; then echo '#firewalld'; firewall-cmd --state; firewall-cmd --list-all 2>/dev/null; elif command -v nft >/dev/null 2>&1; then echo '#nftables'; nft list ruleset; else echo '#none'; fi", 20_000)
        return SshParsers.firewall(r.out) ?: FirewallInfo(note = "Administrator (sudo) rights are needed to read the firewall. " + sh.hint(r))
    }
    override suspend fun killProcess(pid: Int, force: Boolean): ActionResult {
        require(pid > 1) { "This process cannot be stopped" }
        val cmd = "kill ${if (force) "-KILL" else "-TERM"} $pid"
        var r = exec.run("LC_ALL=C $cmd 2>&1")
        if (r.exit != 0 && (r.out.contains("not permitted", true) || r.out.contains("not allowed", true))) r = sh.sudo(cmd)
        return sh.result(if (force) "kill -9" else "kill", "pid $pid", r.copy(err = r.err.ifBlank { r.out }))
    }
    /** [errorsOnly] = hoogste syslog-prioriteit die nog meekomt (7 = alles, 4 = waarschuwingen en erger, 3 = fouten). */
    override suspend fun journal(lines: Int, errorsOnly: Int): LogsResult {
        val cmd = "journalctl -n ${lines.coerceIn(10, 5000)} -p ${errorsOnly.coerceIn(0, 7)} -o short-iso --no-pager 2>&1"
        var r = exec.run(cmd); if (journalDenied(r.out)) sh.sudoRead(cmd).let { if (it.exit == 0) r = it }
        if (r.exit != 0) throw ApiException(r.exit, r.out.trim().take(200).ifBlank { "journalctl is not available on this server." })
        return LogsResult(r.out.lines().filter { it.isNotBlank() && !it.startsWith("Hint: ") && !it.startsWith("-- ") })
    }
    override fun follow(source: LogSource): Flow<String> = flow {
        when (source) {
            is LogSource.Journal -> emitAll(sh.follow("journalctl -f -n 200 -p ${source.priority.coerceIn(0, 7)} -o short-iso --no-pager", journalNeedsAdmin()))
            is LogSource.Service -> { require(SshParsers.validName(source.name)); emitAll(sh.follow("journalctl -f -n 200 -u ${shq(source.name)} -o short-iso --no-pager", journalNeedsAdmin())) }
            is LogSource.Container -> { require(Regex("^[A-Za-z0-9][A-Za-z0-9_.-]*$").matches(source.id)); emitAll(sh.follow("docker logs -f --tail 200 ${source.id}", sh.dockerNeedsAdmin())) }
            is LogSource.LogFile -> { require(source.path.startsWith("/") && '\n' !in source.path); emitAll(sh.follow("tail -n 200 -F -- ${shq(source.path)}", exec.run("[ -r ${shq(source.path)} ]").exit != 0)) }
        }
    }
    private suspend fun journalNeedsAdmin() = journalDenied(exec.run("journalctl -n 1 --no-pager 2>&1").out) && sh.sudoRead("true").exit == 0

    override suspend fun power(action: String, confirm: String): ActionResult {
        require((action == "reboot" && confirm == "REBOOT") || (action == "shutdown" && confirm == "SHUTDOWN")) { "Incorrect confirmation" }
        val r = sh.sudo(if (action == "reboot") "systemctl reboot" else "systemctl poweroff")
        // De SSH-verbinding valt weg tijdens het herstarten; exit 255 is dan normaal.
        val ok = r.exit == 0 || r.exit == -1 || r.exit == 255
        sh.audit(action, "server", ok, if (ok) "" else sh.hint(r))
        if (!ok) throw ApiException(r.exit, sh.hint(r))
        exec.close()
        return ActionResult(true, "Command sent; the server is now ${if (action == "reboot") "restarting" else "shutting down"}.")
    }

    // ---------- Updates ----------
    override suspend fun updates(): UpdatesInfo {
        val r = exec.run("command -v apt >/dev/null 2>&1 || { echo '###none'; exit 0; }; apt list --upgradable 2>/dev/null; echo '###stamp'; stat -c %Y /var/lib/apt/periodic/update-success-stamp 2>/dev/null || stat -c %Y /var/lib/apt/lists 2>/dev/null")
        // liever eerlijk dan "alles is bijgewerkt" op een systeem waar we niet in kunnen kijken
        if (r.out.startsWith("###none")) throw ApiException(501, "ServerDeck can only update servers that use apt, such as Debian, Ubuntu and Proxmox. Update this server in the terminal.")
        val (list, stamp) = r.out.substringBefore("###stamp") to r.out.substringAfter("###stamp", "").trim()
        val a = SshParsers.apt(list)
        return UpdatesInfo(a.packages.size, a.packages, stamp.toDoubleOrNull() ?: 0.0, a.security)
    }
    override suspend fun versions(): VersionsInfo {
        val s = SshParsers.sections(exec.run("echo '###os'; (. /etc/os-release 2>/dev/null && echo \"\$PRETTY_NAME\"); echo '###k'; uname -r; echo '###apt'; apt list --upgradable 2>/dev/null").out)
        val dv = sh.docker("version --format '{{.Server.Version}}'").takeIf { it.exit == 0 }?.out?.trim().orEmpty()
        val cv = sh.docker("compose version --short").takeIf { it.exit == 0 }?.out?.trim().orEmpty()
        val ages = if (dv.isEmpty()) emptyList() else runCatching { docker.images() }.getOrDefault(emptyList())
        val cont = docker.containers().orEmpty().map { c -> val (img, tag) = SshParsers.splitImage(c.image); ContainerVersion(c.name, img, tag, c.state, ages.firstOrNull { it.repository == img && it.tag == tag }?.created.orEmpty()) }
        return VersionsInfo(s["os"].orEmpty(), s["k"].orEmpty(), dv, cv, cont, SshParsers.aptDetailed(s["apt"].orEmpty()))
    }

    /**
     * Start `apt update` + `apt upgrade` LOS van deze SSH-verbinding (nohup/setsid): een wegvallende verbinding of
     * slapende telefoon breekt de installatie dus niet af. De voortgang wordt met [upgradeStatus] gelezen.
     */
    override suspend fun upgradeServer(withContainers: Boolean): ActionResult {
        // Geen eigen lock-controle: apt wacht zelf tot de dpkg/apt-lock vrij is (DPkg::Lock::Timeout) en meldt anders de echte fout in het log.
        if (upgradeStatus().state == "running") throw ApiException(409, "An update is already running. Open the progress below.")
        val check = sh.sudo("true", 20_000)
        if (check.exit != 0) { val why = sh.hint(check).ifBlank { "sudo is not available for this user." }; sh.audit("server-upgrade", "apt", false, why); ErrorSink.log("upgrade", "sudo check failed: $why"); throw ApiException(check.exit, why) }
        // Oude status weg en wachten tot de nieuwe er is: anders leest de app direct daarna nog "ok" van de vorige keer.
        val r = sh.sudo("rm -f $UPGRADE_STATUS; nohup setsid sh -c ${shq(upgradeScript(UPGRADE_LOG, UPGRADE_STATUS, withContainers))} </dev/null >/dev/null 2>&1 & i=0; while [ ! -s $UPGRADE_STATUS ] && [ \$i -lt 25 ]; do sleep 0.2; i=\$((i+1)); done; [ -s $UPGRADE_STATUS ]", 20_000)
        return sh.result("server-upgrade", if (withContainers) "apt + containers" else "apt", r, "Update started on the server. It runs in the background, so you can close the app.")
    }
    override suspend fun upgradeStatus(): UpgradeStatus {
        val r = exec.run("${statusCommand(UPGRADE_STATUS)}; echo '###log'; tail -n 40 $UPGRADE_LOG 2>/dev/null; echo '###reboot'; test -f /var/run/reboot-required && echo yes || echo no")
        val sec = SshParsers.sections(r.out)
        val head = r.out.substringBefore("###log").trim().split(' ')
        return UpgradeStatus(head.firstOrNull()?.takeIf { it in setOf("running", "ok", "failed") } ?: "none", head.getOrNull(1)?.toIntOrNull() ?: 0, (sec["log"] ?: "").lines().filter { it.isNotBlank() }, sec["reboot"]?.trim() == "yes")
    }

    // ---------- Apps zoeken ----------
    override suspend fun discover(): DiscoverResult {
        val host = profile.sshHost.trim(); val out = mutableListOf<DiscoveredApp>()
        val overview = docker.overview(); val dockerPorts = HashSet<Int>()
        overview.containers.filter { it.running }.forEach { c ->
            val ports = SshParsers.published(c.ports); dockerPorts += ports.map { it.port }
            val known = KnownApps.match(c.image) ?: KnownApps.match(c.name)
            if (known?.web == false) return@forEach   // databases en hulpdiensten hebben geen eigen website
            val name = KnownApps.containerName(c.name, c.image, c.project, c.service)
            ports.filterNot { WebProbe.skip(it.port) }.forEach { p -> out += app(name, host, p.port, "docker", c.image, known, p.address, p.localOnly, c.project, c.name) }
        }
        val listening = runCatching { ports() }.getOrDefault(emptyList()).filter { it.proto == "tcp" && it.port !in dockerPorts && it.port != profile.sshPort && !WebProbe.skip(it.port) }
        listening.groupBy { it.port }.forEach { (port, l) ->
            val process = l.firstOrNull { it.process.isNotBlank() }?.process.orEmpty()
            val known = process.takeIf { it.isNotBlank() }?.let { KnownApps.match(it) }
            if (known?.web == false || process in SYSTEM_PROCESSES) return@forEach
            val open = l.firstOrNull { !it.localOnly }
            // tijdelijke poorten zonder naam op 127.0.0.1 zijn vrijwel altijd interne onderdelen van een programma
            if (open == null && (port >= 32768 || process.isBlank())) return@forEach
            out += app(known?.name?.ifBlank { null } ?: "Port $port", host, port, "port", process, known, (open ?: l.first()).address, open == null, "", "")
        }
        val note = (if (overview.available) "Docker: ${overview.containers.count { it.running }} running containers, ${out.count { it.source == "docker" }} published ports" else overview.error.removeSuffix(".")) + ". Other listening ports: ${out.count { it.source == "port" }}."
        return DiscoverResult(out.distinctBy { it.port }, host, note)
    }
    private fun app(name: String, host: String, port: Int, source: String, image: String, known: KnownApps.Match?, address: String, localOnly: Boolean, project: String, container: String) =
        DiscoveredApp(name, "${if (port == 443 || port == 8443 || port == 9443) "https" else "http"}://${WebProbe.hostForUrl(host)}:$port", port, source, image, "", known?.description.orEmpty(), known?.category?.name.orEmpty(), project, container,
            "${address.removePrefix("[").removeSuffix("]").substringBefore('%').let { if (it in ANY) "127.0.0.1" else it }}:$port", localOnly, known?.brand.orEmpty())

    override suspend fun forward(remoteHost: String, remotePort: Int): Int = exec.forward(remoteHost, remotePort)
    override fun forwardedTo(localPort: Int): String? = exec.remoteOf(localPort)

    // ---------- Docker ----------
    override val dockerViaSudo get() = sh.dockerNeedsSudo
    override suspend fun docker() = docker.overview()
    override suspend fun dockerAction(id: String, action: String) = docker.action(id, action)
    override suspend fun dockerLogs(id: String, lines: Int) = docker.logs(id, lines)
    override suspend fun dockerInspect(id: String) = docker.inspect(id)
    override suspend fun dockerImages() = docker.images()
    override suspend fun dockerVolumes() = docker.volumes()
    override suspend fun dockerNetworks() = docker.networks()
    override suspend fun dockerStats() = docker.stats()
    override suspend fun dockerRemoveImage(id: String) = docker.removeImage(id)
    override suspend fun dockerPruneImages() = docker.pruneImages()
    override suspend fun dockerPull(image: String) = docker.pull(image)
    override suspend fun dockerRemove(id: String) = docker.remove(id)
    override suspend fun dockerRemoveVolume(name: String) = docker.removeVolume(name)
    override suspend fun dockerCreateNetwork(name: String) = docker.createNetwork(name)
    override suspend fun dockerRemoveNetwork(name: String) = docker.removeNetwork(name)
    override suspend fun composeAction(project: String, action: String) = docker.project(project, action)
    override suspend fun imageDigests() = docker.digests()
    override suspend fun updateContainer(name: String) = docker.update(name)

    // ---------- Opslag ----------
    override suspend fun storage(): StorageInfo {
        val devs = SshParsers.lsblk(exec.run("lsblk -J -b -o NAME,SIZE,TYPE,MODEL,FSTYPE,MOUNTPOINTS,ROTA 2>/dev/null || lsblk -J -b -o NAME,SIZE,TYPE,MODEL,FSTYPE,MOUNTPOINT,ROTA 2>/dev/null").out)
        val fs = SshParsers.dfAll(exec.run("df -P -B1 -T 2>/dev/null").out)
        val dk = sh.docker("system df --format '{{json .}}'").takeIf { it.exit == 0 }?.let { SshParsers.dockerDf(it.out) } ?: emptyList()
        val pools = SshParsers.zpools(exec.run(SshParsers.POOL_CMD).out)
        return StorageInfo(devs, fs, dk, pools)
    }
    override suspend fun dirUsage(path: String): List<DirUsage> {
        if (!path.startsWith("/")) throw ApiException(400, "Enter an absolute path, e.g. /var or /home")
        val cmd = "du -x -B1 --max-depth=1 -- ${shq(path)} 2>/dev/null | sort -rn | head -n 60"
        // met beheerdersrechten klopt de telling ook voor mappen van andere gebruikers
        val r = sh.sudoRead(cmd, 90_000).takeIf { it.exit == 0 && it.out.isNotBlank() } ?: exec.run(cmd, timeoutMs = 90_000)
        return SshParsers.du(r.out, path).take(40)
    }

    // ---------- Back-ups ----------
    override suspend fun audit(limit: Int) = sh.auditLog(limit)
    override suspend fun backups() = backups.overview()
    override suspend fun runBackup() = backups.start()
    override suspend fun backupSchedule() = backups.schedule()
    override suspend fun setBackupSchedule(hour: Int?) = backups.setSchedule(hour)
    override suspend fun backupPlan() = backups.plan()
    override suspend fun saveBackupPlan(plan: BackupPlan) = backups.save(plan)
    override suspend fun removeBackupPlan() = backups.remove()
    override suspend fun verifyBackup(fileName: String) = backups.verify(fileName)
    override suspend fun restoreBackup(fileName: String, targetDir: String) = backups.restore(fileName, targetDir)
    override suspend fun downloadBackup(fileName: String, out: File) = backups.download(fileName, out)
    override suspend fun backupSuggestions(): List<DirUsage> {
        val dirs = sh.docker("ps -a --format '{{.Label \"com.docker.compose.project.working_dir\"}}'").takeIf { it.exit == 0 }?.out.orEmpty().lines().filter { it.startsWith("/") }.distinct()
        return backups.suggestions(dirs)
    }

    // ---------- Bestanden ----------
    override suspend fun fileRoots() = files.roots()
    override suspend fun list(root: String, path: String) = files.list(root, path)
    override suspend fun search(root: String, path: String, q: String) = files.search(root, path, q)
    override suspend fun mkdir(root: String, path: String) = files.mkdir(root, path)
    override suspend fun delete(root: String, path: String) = files.delete(root, path)
    override suspend fun rename(root: String, path: String, newName: String) = files.rename(root, path, newName)
    override suspend fun copy(root: String, path: String, destDir: String) = files.copy(root, path, destDir)
    override suspend fun move(root: String, path: String, destDir: String) = files.move(root, path, destDir)
    override suspend fun download(root: String, path: String, out: File) = files.download(root, path, out)
    override suspend fun download(root: String, path: String, out: File, progress: (Long) -> Unit) = files.download(root, path, out, progress)
    override suspend fun downloadFolder(root: String, path: String, out: File) = files.downloadFolder(root, path, out)
    override suspend fun upload(root: String, dir: String, fileName: String, file: File) = files.upload(root, dir, fileName, file)
    override suspend fun upload(root: String, dir: String, fileName: String, file: File, progress: (Long) -> Unit) = files.upload(root, dir, fileName, file, progress)
    override suspend fun readText(root: String, path: String) = files.readText(root, path)
    override suspend fun writeText(root: String, path: String, file: TextFile, newText: String) = files.writeText(root, path, file, newText)

    companion object {
        private val ANY = setOf("", "*", "0.0.0.0", "::", "::1")
        private val SYSTEM_PROCESSES = setOf("docker-proxy", "containerd", "dockerd", "systemd-resolve", "systemd-resolved", "systemd", "master", "exim4", "cupsd", "rpcbind", "rpc.statd", "rpc.mountd", "tailscaled", "dnsmasq", "chronyd", "named", "init", "sshd", "sshd-session", "ssh", "avahi-daemon", "pmxcfs", "spiceproxy", "pvedaemon", "pvedaemon worke", "iscsid", "zed", "glusterd", "smbd", "nmbd", "node_exporter")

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
            // --with-new-pkgs: ook updates die een nieuw pakket nodig hebben (zoals een nieuwe kernel op Proxmox); er wordt nooit iets verwijderd
            return "export DEBIAN_FRONTEND=noninteractive NEEDRESTART_MODE=a; echo running \$\$ > $status; chmod 644 $status; " +
                "( echo '== apt-get update'; apt-get update -q $lock --allow-releaseinfo-change && echo '== apt-get upgrade' && " +
                "apt-get -y -q $lock -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold --with-new-pkgs upgrade$containers && echo '== done' ) > $log 2>&1; rc=\$?; chmod 644 $log; " +
                "if [ \$rc -eq 0 ]; then echo ok 0 > $status; else echo failed \$rc > $status; fi"
        }
    }
}
