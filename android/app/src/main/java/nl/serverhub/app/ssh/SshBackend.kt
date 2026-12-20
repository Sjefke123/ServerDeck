package nl.serverhub.app.ssh

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.SftpException
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.serverapi.*
import nl.serverhub.app.ssh.SshParsers.shq
import nl.serverhub.app.storage.HubStore
import java.io.File

/**
 * Agentloze backend: alles via SSH-commando's en SFTP met de inloggegevens van de gebruiker.
 * Er wordt niets op de server geïnstalleerd of gewijzigd, behalve acties die de gebruiker zelf start.
 */
class SshBackend(
    private val profile: ServerProfile, val exec: SshExec, private val sudoPassword: String?, private val store: HubStore?,
) : HubBackend {
    private val isRoot get() = profile.sshUser == "root"

    private suspend fun audit(action: String, target: String, ok: Boolean, detail: String = "") {
        store?.audit?.update { (it + AuditEntry(System.currentTimeMillis() / 1000.0, action, target, ok, detail.take(200), "app")).takeLast(300) }
    }

    /** Voert een commando uit met sudo (wachtwoord via stdin, nooit in de commandoregel). */
    private suspend fun sudo(cmd: String, timeoutMs: Long = 60_000): ExecResult =
        if (isRoot) exec.run(cmd, timeoutMs = timeoutMs)
        else if (sudoPassword != null) exec.run("sudo -S -p '' sh -c ${shq(cmd)}", sudoPassword + "\n", timeoutMs)
        else exec.run("sudo -n sh -c ${shq(cmd)}", timeoutMs = timeoutMs)

    private fun sudoHint(r: ExecResult) =
        if (r.err.contains("password is required", true) || r.err.contains("a terminal is required", true) || r.err.contains("incorrect password", true) || r.err.contains("not in the sudoers", true))
            "sudo geweigerd: gebruiker heeft geen sudo-rechten of het wachtwoord klopt niet." else r.err.trim().take(300)

    private suspend fun actionResult(label: String, target: String, r: ExecResult): ActionResult {
        val ok = r.exit == 0
        audit(label, target, ok, if (ok) "" else sudoHint(r))
        return ActionResult(ok, if (ok) "OK" else sudoHint(r).ifBlank { "Mislukt (exit ${r.exit})" }).also { if (!ok) throw ApiException(r.exit, it.message) }
    }

    // ---------- Docker (met automatische sudo-terugval bij 'permission denied') ----------
    private suspend fun docker(args: String, timeoutMs: Long = 30_000): ExecResult {
        val r = exec.run("docker $args 2>&1", timeoutMs = timeoutMs)
        return if (r.exit != 0 && r.out.contains("permission denied", true)) sudo("docker $args 2>&1", timeoutMs) else r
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
        require(SshParsers.validName(name) && action in setOf("start", "stop", "restart")) { "Ongeldige service of actie" }
        return actionResult("service $action", name, sudo("systemctl $action ${shq(name)}"))
    }

    override suspend fun serviceLogs(name: String, lines: Int): LogsResult {
        require(SshParsers.validName(name)) { "Ongeldige servicenaam" }
        var r = exec.run("journalctl -u ${shq(name)} -n ${lines.coerceIn(1, 1000)} --no-pager 2>&1")
        if (r.out.contains("No journal files were opened") || r.out.contains("not seeing messages", true) || r.out.contains("permission", true)) r = sudo("journalctl -u ${shq(name)} -n ${lines.coerceIn(1, 1000)} --no-pager 2>&1")
        return LogsResult(r.out.lines().takeLast(lines))
    }

    override suspend fun docker(): DockerOverview {
        val r = docker("ps -a --format '{{json .}}'")
        return if (r.exit == 0) DockerOverview(true, "", SshParsers.dockerPs(r.out))
        else DockerOverview(false, when { r.out.contains("not found", true) || r.out.contains("command not found") -> "Docker is niet geïnstalleerd"; r.out.contains("permission denied", true) -> "Geen toegang tot Docker (gebruiker niet in groep 'docker' en sudo faalt)"; else -> r.out.trim().take(200) })
    }

    private fun validId(id: String) = Regex("^[A-Za-z0-9][A-Za-z0-9_.-]*$").matches(id)

    override suspend fun dockerAction(id: String, action: String): ActionResult {
        require(validId(id) && action in setOf("start", "stop", "restart")) { "Ongeldige container of actie" }
        return actionResult("docker $action", id, docker("$action $id"))
    }
    override suspend fun dockerLogs(id: String, lines: Int): LogsResult { require(validId(id)); return LogsResult(docker("logs --tail ${lines.coerceIn(1, 1000)} $id").out.lines()) }
    override suspend fun dockerInspect(id: String): InspectResult { require(validId(id)); return InspectResult(docker("inspect $id").out) }
    override suspend fun dockerImages() = SshParsers.dockerImages(docker("images --format '{{json .}}'").out)
    override suspend fun dockerVolumes() = SshParsers.dockerVolumes(docker("volume ls --format '{{json .}}'").out)

    override suspend fun power(action: String, confirm: String): ActionResult {
        require((action == "reboot" && confirm == "REBOOT") || (action == "shutdown" && confirm == "SHUTDOWN")) { "Bevestiging onjuist" }
        val r = sudo(if (action == "reboot") "systemctl reboot" else "systemctl poweroff")
        // De SSH-verbinding valt weg tijdens reboot; exit 255 is dan normaal.
        val ok = r.exit == 0 || r.exit == -1 || r.exit == 255
        audit(action, "server", ok, if (ok) "" else sudoHint(r))
        if (!ok) throw ApiException(r.exit, sudoHint(r))
        exec.close()
        return ActionResult(true, "Opdracht verstuurd; de server wordt nu ${if (action == "reboot") "herstart" else "afgesloten"}.")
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
                out += DiscoveredApp(k?.first ?: c.name, "$scheme://$host:$p", p, "docker", c.image, k?.second ?: "", k?.third ?: "", k?.fourth ?: "")
            }
        }
        val ss = exec.run("ss -tlnpH 2>/dev/null")
        val listening: List<Pair<Int, String>> = if (ss.exit == 0 && ss.out.isNotBlank()) SshParsers.listening(ss.out)
            else SshParsers.procListening(exec.run("cat /proc/net/tcp /proc/net/tcp6 2>/dev/null").out).map { it to "" }
        listening.filter { it.first !in dockerPorts && it.first != 22 && it.first > 0 }.forEach { (p, proc) ->
            out += DiscoveredApp("Poort $p${if (proc.isNotBlank()) " ($proc)" else ""}", "http://$host:$p", p, "poort", proc, "", "", "Luistert op de server; wordt getest of het een website is.")
        }
        return DiscoverResult(out.distinctBy { it.url }, host)
    }

    private data class K4(val first: String, val second: String, val third: String, val fourth: String)
    /** Herkent bekende apps aan imagenaam. Alleen naam/categorie; de poort komt altijd van de server. */
    private fun knownApp(s: String): K4? {
        val l = s.lowercase()
        return when {
            "immich" in l && "server" in l || l.contains("immich-server") -> K4("Immich", "", "PHOTOS", "Foto's en video's")
            "n8n" in l -> K4("n8n", "", "AUTOMATION", "Workflow-automatisering")
            "portainer" in l -> K4("Portainer", "", "SERVER", "Docker-beheer")
            "ampinstmgr" in l || "cubecoders" in l -> K4("AMP", "", "GAMING", "Game-serverbeheer")
            "grafana" in l -> K4("Grafana", "", "MONITORING", "Dashboards")
            "nextcloud" in l -> K4("Nextcloud", "", "FILES", "Bestanden")
            "jellyfin" in l -> K4("Jellyfin", "", "OTHER", "Media")
            "opencode" in l -> K4("OpenCode", "", "DEVELOPMENT", "")
            else -> null
        }
    }

    override suspend fun storage(): StorageInfo {
        val devs = SshParsers.lsblk(exec.run("lsblk -J -b -o NAME,SIZE,TYPE,MODEL,FSTYPE,MOUNTPOINTS,ROTA 2>/dev/null || lsblk -J -b -o NAME,SIZE,TYPE,MODEL,FSTYPE,MOUNTPOINT,ROTA 2>/dev/null").out)
        val fs = SshParsers.dfAll(exec.run("df -P -B1 -T 2>/dev/null").out)
        val dk = docker("system df --format '{{json .}}'").takeIf { it.exit == 0 }?.let { SshParsers.dockerDf(it.out) } ?: emptyList()
        return StorageInfo(devs, fs, dk)
    }

    override suspend fun dirUsage(path: String): List<DirUsage> {
        if (!path.startsWith("/")) throw ApiException(400, "Geef een absoluut pad op, bv. /var of /home")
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

    override suspend fun upgradeServer(): ActionResult {
        val r = sudo("DEBIAN_FRONTEND=noninteractive apt-get update -q 2>&1 && DEBIAN_FRONTEND=noninteractive apt-get -y -q -o Dpkg::Options::=--force-confold upgrade 2>&1 | tail -n 40", timeoutMs = 25 * 60_000L)
        val ok = r.exit == 0
        audit("server-upgrade", "apt", ok, if (ok) "" else sudoHint(r))
        if (!ok) throw ApiException(r.exit, sudoHint(r).ifBlank { r.out.takeLast(300) })
        return ActionResult(true, r.out.lines().takeLast(12).joinToString("\n").ifBlank { "Klaar." })
    }

    override suspend fun updateContainer(name: String): ActionResult {
        require(validId(name)) { "Ongeldige containernaam" }
        val labels = docker("inspect --format '{{index .Config.Labels \"com.docker.compose.project.working_dir\"}}|{{index .Config.Labels \"com.docker.compose.project.config_files\"}}|{{index .Config.Labels \"com.docker.compose.service\"}}|{{.Config.Image}}' $name")
        if (labels.exit != 0) throw ApiException(404, labels.out.trim().take(200))
        val (dir, files, service, image) = labels.out.trim().split('|').let { listOf(it.getOrElse(0) { "" }, it.getOrElse(1) { "" }, it.getOrElse(2) { "" }, it.getOrElse(3) { "" }) }
        val out: ExecResult = if (dir.isNotBlank() && service.isNotBlank() && Regex("^[A-Za-z0-9_./ -]+$").matches(dir)) {
            val f = files.split(',').filter { it.isNotBlank() }.joinToString(" ") { "-f ${shq(it)}" }
            docker("compose --project-directory ${shq(dir)} $f pull ${shq(service)} && docker compose --project-directory ${shq(dir)} $f up -d ${shq(service)}".removePrefix("compose ").let { "compose " + it }, timeoutMs = 20 * 60_000L)
        } else {
            val pulled = docker("pull ${shq(image)}", 20 * 60_000L)
            if (pulled.exit == 0) ExecResult(0, pulled.out + "\nImage opgehaald. Deze container is niet via Docker Compose beheerd: maak hem zelf opnieuw aan om de nieuwe versie te gebruiken.", "") else pulled
        }
        audit("container bijwerken", name, out.exit == 0, if (out.exit == 0) "" else out.out.takeLast(150))
        if (out.exit != 0) throw ApiException(out.exit, out.out.takeLast(300))
        return ActionResult(true, out.out.lines().takeLast(6).joinToString("\n"))
    }

    override suspend fun audit(limit: Int): List<AuditEntry> = (store?.audit?.get() ?: emptyList()).takeLast(limit).reversed()

    // ---------- Back-ups: leest bestaande back-upmap; start jouw eigen opdracht ----------
    private val statusFile = "\$HOME/.serverhub-backup.status"

    override suspend fun backups(): BackupOverview {
        val dir = profile.backupDir.trim()
        val items = if (dir.isBlank()) emptyList() else SshParsers.lsFiles(exec.run("ls -lt --time-style=+%s -- ${shq(dir)} 2>/dev/null | head -n 60").out)
        val st = exec.run("cat $statusFile 2>/dev/null").out.trim().split(' ')
        val ts = st.getOrNull(1)?.toDoubleOrNull() ?: 0.0
        val status = when (st.firstOrNull()) {
            "running" -> BackupStatus("running", ts, 0.0, "Back-up bezig", true)
            "ok" -> BackupStatus("ok", ts, ts, "", true)
            "failed" -> BackupStatus("failed", ts, items.firstOrNull()?.mtime ?: 0.0, "Het back-upcommando eindigde met een foutcode.", true)
            else -> if (items.isNotEmpty()) BackupStatus("unknown", 0.0, items.first().mtime, "Back-upbestanden gevonden; resultaat niet via ServerDeck gestart.", profile.backupCommand.isNotBlank()) else BackupStatus(if (profile.backupCommand.isBlank()) "unknown" else "never", 0.0, 0.0, "", profile.backupCommand.isNotBlank())
        }
        return BackupOverview(dir, items.map { BackupItem(it.name, it.size, it.mtime) }, status, profile.backupCommand.isNotBlank())
    }

    override suspend fun runBackup(): ActionResult {
        val cmd = profile.backupCommand.trim(); require(cmd.isNotBlank()) { "Geen back-upcommando ingesteld in het serverprofiel" }
        val wrapped = "echo \"running \$(date +%s)\" > $statusFile; if sh -c ${shq(cmd)}; then echo \"ok \$(date +%s)\" > $statusFile; else echo \"failed \$(date +%s)\" > $statusFile; fi"
        val r = exec.run("nohup sh -c ${shq(wrapped)} >/dev/null 2>&1 &\necho started")
        audit("back-up gestart", "server", r.exit == 0, cmd.take(80))
        return ActionResult(r.exit == 0, "Back-up gestart op de server (draait op de achtergrond).")
    }

    // ---------- Bestanden via SFTP ----------
    private suspend fun home(): String = exec.sftp { it.home }

    private suspend fun rootPath(name: String): String = fileRoots().firstOrNull { it.name == name }?.path ?: throw ApiException(403, "Map '$name' is niet toegestaan")
    private suspend fun resolve(root: String, rel: String): String = SshParsers.safeJoin(rootPath(root), rel) ?: throw ApiException(403, "Pad buiten de toegestane map")

    private var rootsCache: Pair<Long, List<FileRoot>>? = null

    /** Home + alle aangekoppelde schijven/mounts (automatisch) + door jou toegevoegde mappen. Gecachet (60 s). */
    override suspend fun fileRoots(): List<FileRoot> {
        rootsCache?.takeIf { System.currentTimeMillis() - it.first < 60_000 }?.let { return it.second }
        val h = home()
        val skip = listOf("/var/lib/docker", "/var/lib/containers", "/snap", "/run", "/sys", "/proc", "/boot/efi")
        val mounts = SshParsers.dfAll(exec.run("df -P -B1 -T 2>/dev/null").out).filter { f -> skip.none { f.mount.startsWith(it) } }
            .map { f -> FileRoot(f.mount, f.mount, "${f.type} · ${Fmt0.bytes(f.used)} van ${Fmt0.bytes(f.total)} (${f.percent.toInt()}%)", f.percent) }
        val extra = profile.fileRoots.split(',', '\n').map { it.trim() }.filter { it.startsWith("/") && it != "/" }.distinct().map { FileRoot(it, it, "extra map") }
        val list = (listOf(FileRoot("Home", h, "thuismap")) + mounts + extra).distinctBy { it.name }
        return list.also { rootsCache = System.currentTimeMillis() to it }
    }

    override suspend fun list(root: String, path: String): FileListing {
        val abs = resolve(root, path)
        val entries = exec.sftp { ch ->
            try {
                ch.ls(abs).filterIsInstance<ChannelSftp.LsEntry>().filter { it.filename != "." && it.filename != ".." }.map {
                    FileEntry(it.filename, if (path.isEmpty()) it.filename else "$path/${it.filename}", it.attrs.isDir, it.attrs.size, it.attrs.mTime.toDouble())
                }
            } catch (e: SftpException) { throw ApiException(404, "Map niet leesbaar: ${e.message}") }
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

    override suspend fun mkdir(root: String, path: String): ActionResult = actionResult("map maken", "$root/$path", exec.run("mkdir -p -- ${shq(resolve(root, path))}"))
    override suspend fun delete(root: String, path: String): ActionResult {
        if (path.isBlank()) throw ApiException(403, "De hoofdmap zelf kan niet worden verwijderd")
        return actionResult("verwijderd", "$root/$path", exec.run("rm -rf -- ${shq(resolve(root, path))}"))
    }
    override suspend fun rename(root: String, path: String, newName: String): ActionResult {
        if (newName.contains('/') || newName.isBlank() || newName == "." || newName == "..") throw ApiException(400, "Ongeldige naam")
        val src = resolve(root, path)
        return actionResult("hernoemd", "$root/$path", exec.run("mv -n -- ${shq(src)} ${shq(src.substringBeforeLast('/') + "/" + newName)}"))
    }
    override suspend fun copy(root: String, path: String, destDir: String) = actionResult("gekopieerd", "$root/$path", exec.run("cp -a -n -- ${shq(resolve(root, path))} ${shq(resolve(root, destDir))}/"))
    override suspend fun move(root: String, path: String, destDir: String) = actionResult("verplaatst", "$root/$path", exec.run("mv -n -- ${shq(resolve(root, path))} ${shq(resolve(root, destDir))}/"))

    override suspend fun download(root: String, path: String, out: File): Long {
        val abs = resolve(root, path)
        exec.sftp { ch -> out.outputStream().use { ch.get(abs, it) } }
        return out.length()
    }

    override suspend fun upload(root: String, dir: String, fileName: String, file: File): ActionResult {
        if (fileName.contains('/')) throw ApiException(400, "Ongeldige bestandsnaam")
        val abs = resolve(root, dir) + "/" + fileName
        exec.sftp { ch -> file.inputStream().use { ch.put(it, abs) } }
        audit("upload", "$root/$dir/$fileName", true)
        return ActionResult(true, "OK")
    }
}

private object Fmt0 { fun bytes(b: Long): String { val u = arrayOf("B", "KB", "MB", "GB", "TB"); var v = b.toDouble(); var i = 0; while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }; return "%.1f %s".format(v, u[i]) } }
