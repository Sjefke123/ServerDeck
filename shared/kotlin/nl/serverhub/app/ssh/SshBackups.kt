package nl.serverhub.app.ssh

import nl.serverhub.app.serverapi.*
import nl.serverhub.app.ssh.SshParsers.shq
import nl.serverhub.app.storage.HubJson
import java.io.File
import java.util.Base64

/**
 * Server-back-ups. Twee soorten:
 *  - ingebouwd ([BackupPlan]): gekozen mappen naar één .tar.gz met controlegetal, dagelijks via cron, oude back-ups van ServerDeck zelf worden opgeruimd;
 *  - eigen opdracht uit het serverprofiel (bestond al): ServerDeck start die alleen en verwijdert daar nooit iets van.
 */
class SshBackups(private val sh: SshShell) {
    private val exec get() = sh.exec
    private data class Place(val script: String, val state: String, val admin: Boolean)
    private val adminPlace = Place("/usr/local/sbin/serverdeck-backup", "/var/log/serverdeck-backup", true)
    private val userPlace = Place("\$HOME/.serverdeck/backup.sh", "\$HOME/.serverdeck/backup", false)
    private val ownStatus = "\$HOME/.serverhub-backup.status"
    private val ownCommand get() = sh.profile.backupCommand.trim()

    private suspend fun run(admin: Boolean, cmd: String, timeoutMs: Long = 60_000, action: Boolean = true) = if (!admin) exec.run(cmd, timeoutMs = timeoutMs) else if (action) sh.sudo(cmd, timeoutMs) else sh.sudoRead(cmd, timeoutMs)

    private suspend fun current(): Pair<Place, BackupPlan>? {
        // het script is voor iedereen leesbaar en bevat geen geheimen
        val out = exec.run("for f in ${adminPlace.script} \"${userPlace.script}\"; do [ -r \"\$f\" ] && { echo \"\$f\"; grep -m1 '^# plan: ' \"\$f\"; break; }; done; true").out.lines()
        val plan = out.firstOrNull { it.startsWith("# plan: ") }?.removePrefix("# plan: ")?.let { runCatching { HubJson.decodeFromString(BackupPlan.serializer(), String(Base64.getDecoder().decode(it.trim()))) }.getOrNull() } ?: return null
        return (if (out.first() == adminPlace.script) adminPlace else userPlace) to plan
    }
    suspend fun plan(): BackupPlan? = current()?.second

    suspend fun save(plan: BackupPlan): ActionResult {
        val bad = (plan.folders + plan.dest + plan.exclude).firstOrNull { '\n' in it || '\u0000' in it }
        require(bad == null) { "Folder names may not contain line breaks" }
        require(plan.folders.isNotEmpty()) { "Choose at least one folder" }
        require((plan.folders + plan.dest).all { it.startsWith("/") }) { "Use full paths, for example /mnt/backups" }
        require(plan.dest.trimEnd('/').isNotEmpty()) { "Choose a folder for the backups" }
        require(plan.keep in 1..365) { "Keep between 1 and 365 backups" }
        val clean = plan.copy(folders = plan.folders.map { it.trimEnd('/').ifEmpty { "/" } }.distinct(), dest = plan.dest.trimEnd('/'))
        val old = current(); val hour = schedule(); val p = if (plan.admin) adminPlace else userPlace
        val b64 = Base64.getEncoder().encodeToString(script(clean, p.state).toByteArray())
        val r = run(p.admin, "set -e; umask 077; f=\"${p.script}\"; mkdir -p \"\$(dirname \"\$f\")\"; [ -e \"\$f\" ] || rm -f \"${p.state}.status\"; printf %s '$b64' | base64 -d > \"\$f.new\"; sh -n \"\$f.new\"; chmod 755 \"\$f.new\"; mv \"\$f.new\" \"\$f\"")
        sh.result("backup settings", clean.dest, r)
        if (old != null && old.first != p) { run(old.first.admin, "rm -f \"${old.first.script}\""); setCron(old.first.admin, null) }
        if (hour != null) setSchedule(hour)   // planning meenemen naar de nieuwe plek
        return ActionResult(true, "Saved")
    }
    suspend fun remove(): ActionResult {
        val (p, _) = current() ?: return ActionResult(true, "There was no built-in backup")
        runCatching { setCron(p.admin, null) }
        return sh.result("backup settings removed", "server", run(p.admin, "for x in status log lock; do rm -f \"${p.state}.\$x\"; done; rm -f \"${p.script}\""), "Turned off. Existing backups are kept.")
    }

    suspend fun overview(): BackupOverview {
        val c = current()
        if (c != null) {
            val (p, plan) = c
            // eerst de status, dan pas de lijst: is hij "ok", dan staat het bestand er zeker bij
            suspend fun status() = exec.run("cat \"${p.state}.status\" 2>/dev/null").out.trim()
            var st = status()
            // "running" zonder dat iemand het slot vasthoudt: de server ging uit of het programma is gestopt
            if (st.startsWith("running") && run(p.admin, "command -v flock >/dev/null && [ -f \"${p.state}.lock\" ] && flock -n \"${p.state}.lock\" true", action = false).exit == 0 && status() == st) st = "failed ${st.split(' ').getOrElse(1) { "0" }} The last backup was interrupted, for example because the server switched off. Start it again."
            val f = st.split(' ', limit = 3); val at = f.getOrNull(1)?.toDoubleOrNull() ?: 0.0
            val items = SshParsers.lsFiles(run(p.admin, "LC_ALL=C ls -lt --time-style=+%s -- ${shq(plan.dest)}/serverdeck-*.tar.gz 2>/dev/null | head -n 200", action = false).out).map { BackupItem(it.name.substringAfterLast('/'), it.size, it.mtime) }
            val lastOk = items.firstOrNull()?.mtime ?: 0.0
            return BackupOverview(plan.dest, items, when (f[0]) {
                "running" -> BackupStatus("running", at, lastOk, "Backup in progress", true)
                "ok" -> BackupStatus("ok", at, at, "", true)
                "failed" -> BackupStatus("failed", at, lastOk, f.getOrElse(2) { "The backup failed." }, true)
                else -> BackupStatus("never", 0.0, lastOk, "", true)
            }, true)
        }
        val dir = sh.profile.backupDir.trim()
        val items = if (dir.isBlank()) emptyList() else SshParsers.lsFiles(exec.run("LC_ALL=C ls -lt --time-style=+%s -- ${shq(dir)} 2>/dev/null | head -n 60").out)
        val st = exec.run("cat $ownStatus 2>/dev/null").out.trim().split(' '); val ts = st.getOrNull(1)?.toDoubleOrNull() ?: 0.0; val can = ownCommand.isNotBlank()
        return BackupOverview(dir, items.map { BackupItem(it.name, it.size, it.mtime) }, when (st.firstOrNull()) {
            "running" -> BackupStatus("running", ts, 0.0, "Backup in progress", true)
            "ok" -> BackupStatus("ok", ts, ts, "", true)
            "failed" -> BackupStatus("failed", ts, items.firstOrNull()?.mtime ?: 0.0, "The backup command ended with an error code.", true)
            else -> if (items.isNotEmpty()) BackupStatus("unknown", 0.0, items.first().mtime, "Backup files found; result unknown (not started via ServerDeck).", can) else BackupStatus(if (can) "never" else "unknown", 0.0, 0.0, "", can)
        }, can)
    }

    private fun ownScript(cmd: String) = "echo \"running \$(date +%s)\" > $ownStatus; if sh -c ${shq(cmd)}; then echo \"ok \$(date +%s)\" > $ownStatus; else echo \"failed \$(date +%s)\" > $ownStatus; fi"
    private fun ownCommandOrFail() = ownCommand.also { require(it.isNotBlank() && '\n' !in it) { "Set up a backup first" } }

    suspend fun start(): ActionResult {
        val c = current()
        val r = if (c != null) run(c.first.admin, "nohup sh \"${c.first.script}\" </dev/null >/dev/null 2>&1 &") else exec.run("nohup sh -c ${shq(ownScript(ownCommandOrFail()))} </dev/null >/dev/null 2>&1 &")
        return sh.result("backup started", c?.second?.dest ?: "server", r, "Backup started. It keeps running if you close ServerDeck.")
    }

    // ---------- Planning ----------
    /** Liever een fout dan per ongeluk bestaande regels wissen. */
    private suspend fun crontab(admin: Boolean, action: Boolean): String {
        if (exec.run("PATH=\"\$PATH:/usr/sbin:/sbin\"; command -v crontab").exit != 0) throw ApiException(501, "cron is not installed on this server (install the cron or cronie package).")
        val r = run(admin, "LC_ALL=C crontab -l", action = action)
        if (r.exit != 0 && !r.err.contains("no crontab", true)) throw ApiException(r.exit, sh.hint(r).ifBlank { "Could not read the crontab" })
        return if (r.exit == 0) r.out else ""
    }
    private suspend fun setCron(admin: Boolean, line: String?): ExecResult {
        val b64 = Base64.getEncoder().encodeToString(Cron.replace(crontab(admin, true), line).toByteArray())
        return run(admin, "printf %s '$b64' | base64 -d | crontab -")
    }
    suspend fun schedule(): Int? = Cron.hourOf(crontab(current()?.first?.admin ?: false, false))
    suspend fun setSchedule(hour: Int?): ActionResult {
        require(hour == null || hour in 0..23) { "Hour must be 0-23" }
        val c = current()
        val command = when { hour == null -> null; c != null -> "sh \"${c.first.script}\""; else -> "sh -c ${shq(ownScript(ownCommandOrFail()))}" }
        return sh.result(if (hour == null) "backup schedule off" else "backup schedule $hour:00", "server", setCron(c?.first?.admin ?: false, command?.let { Cron.line(hour!!, it) }), if (hour == null) "Turned off" else "Every day at $hour:00")
    }

    // ---------- Controleren en terugzetten ----------
    private suspend fun file(name: String): Pair<Boolean, String> {
        require('/' !in name && name.isNotBlank() && !name.startsWith(".")) { "Invalid file" }
        val c = current(); val dir = c?.second?.dest ?: sh.profile.backupDir.trim(); require(dir.isNotBlank()) { "No backup folder" }
        return (c?.first?.admin ?: false) to "$dir/$name"
    }
    suspend fun verify(name: String): ActionResult {
        val (admin, f) = file(name); val q = shq(f)
        val r = run(admin, "[ -f $q ] || { echo 'The file is gone.' >&2; exit 1; }; if [ -f $q.sha256 ]; then want=\$(cut -d' ' -f1 $q.sha256); have=\$(sha256sum < $q | cut -d' ' -f1); [ \"\$want\" = \"\$have\" ] || { echo 'DAMAGED: the checksum does not match.' >&2; exit 1; }; fi; " +
            "case $q in *.tar.gz|*.tgz) n=\$(tar -tzf $q | wc -l) && gzip -t $q || { echo 'DAMAGED: the archive cannot be read.' >&2; exit 1; }; echo \"\$n files\";; *) [ -f $q.sha256 ] || { echo 'This type of file cannot be checked.' >&2; exit 1; };; esac", 2 * 3600_000L)
        return sh.result("backup checked", name, r, "The backup is intact" + r.out.trim().let { if (it.isBlank()) "." else " ($it)." })
    }
    suspend fun restore(name: String, targetDir: String): ActionResult {
        val (admin, f) = file(name); require(targetDir.startsWith("/") && '\n' !in targetDir) { "Enter a full path, for example /home/restore" }
        require(name.endsWith(".tar.gz") || name.endsWith(".tgz")) { "Only .tar.gz backups can be restored here" }
        val t = targetDir.trimEnd('/'); val q = shq(f)
        val r = if (t.isEmpty()) run(admin, "gzip -t $q && tar -xpzf $q -C /", 6 * 3600_000L)
        else run(admin, "[ -d ${shq(t)} ] && [ -n \"\$(ls -A ${shq(t)})\" ] && { echo 'That folder is not empty. Choose a new folder.' >&2; exit 1; }; gzip -t $q && mkdir -p ${shq(t)} && tar -xpzf $q -C ${shq(t)}", 6 * 3600_000L)
        return sh.result("backup restored", "$name -> ${t.ifEmpty { "original place" }}", r, if (t.isEmpty()) "Everything from this backup is back in its original place." else "Restored to $t")
    }
    suspend fun download(name: String, out: File): Long {
        val (admin, f) = file(name); val part = File(out.path + ".part")
        try {
            val (exit, err) = part.outputStream().use { sh.pipe("cat -- ${shq(f)}", admin, 6 * 3600_000L, it) }
            if (exit != 0) throw ApiException(exit, err.trim().take(200).ifBlank { "Download failed" })
        } catch (e: Throwable) { part.delete(); throw e }
        if (out.exists()) out.delete(); check(part.renameTo(out)) { "Could not save the file" }
        return out.length()
    }

    /** Bestaande mappen die het bewaren waard zijn, met grootte (-1 = onbekend, te groot om snel te meten). */
    suspend fun suggestions(projects: List<String>): List<DirUsage> {
        val dirs = (listOf("/home", "/root", "/etc", "/srv", "/opt", "/var/www", "/var/lib/docker/volumes") + projects.filter { it.startsWith("/") }).distinct().filter { d -> d in BASE || BASE.none { d.startsWith("$it/") } }
        val r = sh.sudoRead("for d in ${dirs.joinToString(" ") { shq(it) }}; do [ -d \"\$d\" ] && [ -n \"\$(ls -A \"\$d\" 2>/dev/null)\" ] && { s=\$(timeout 6 du -sx -B1 \"\$d\" 2>/dev/null | cut -f1); echo \"\${s:--1} \$d\"; }; done; true", 60_000)
        val out = if (r.exit == 0) r.out else exec.run("for d in ${dirs.joinToString(" ") { shq(it) }}; do [ -r \"\$d\" ] && echo \"-1 \$d\"; done").out
        return out.lineSequence().mapNotNull { l -> val (s, d) = l.split(' ', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null; DirUsage(d, s.toLongOrNull() ?: -1) }.toList()
    }

    companion object {
        private val BASE = setOf("/home", "/root", "/etc", "/srv", "/opt", "/var/www", "/var/lib/docker/volumes")
        /** Los testbaar: het script dat op de server komt te staan. */
        fun script(plan: BackupPlan, state: String): String {
            val meta = Base64.getEncoder().encodeToString(HubJson.encodeToString(BackupPlan.serializer(), plan).toByteArray())
            val skip = (listOf(plan.dest, "/proc", "/sys", "/dev", "/run", "/tmp", "/var/lib/docker/overlay2", "/var/lib/containerd") + plan.exclude).distinct()
            val what = plan.folders.joinToString(" ") { shq(it.trimStart('/').ifEmpty { "." }) }
            return """#!/bin/sh
# ServerDeck backup. Made by the ServerDeck app; change the settings there.
# plan: $meta
export LC_ALL=C PATH="${'$'}PATH:/usr/local/sbin:/usr/sbin:/sbin:/usr/bin:/bin"
STATE="$state"; DEST=${shq(plan.dest)}; KEEP=${plan.keep}; HOST=${'$'}(hostname | tr -c 'A-Za-z0-9.\n-' '_'); OUT=''; PAUSED=''
umask 077
exec 9>"${'$'}STATE.lock"; if command -v flock >/dev/null; then flock -n 9 || exit 0; fi
exec >"${'$'}STATE.log" 2>&1; chmod 644 "${'$'}STATE.log"
say() { echo "${'$'}1 ${'$'}(date +%s) ${'$'}2" > "${'$'}STATE.status.new" && chmod 644 "${'$'}STATE.status.new" && mv "${'$'}STATE.status.new" "${'$'}STATE.status"; }
finish() { [ -z "${'$'}PAUSED" ] || docker unpause ${'$'}PAUSED; PAUSED=''; [ -z "${'$'}OUT" ] || rm -f "${'$'}OUT.part"; }
fail() { echo "FAILED: ${'$'}1"; say failed "${'$'}1"; finish; exit 1; }
trap 'fail "the backup was interrupted"' HUP INT TERM
say running 0; date
mkdir -p "${'$'}DEST" || fail "cannot write to ${'$'}DEST"
last=${'$'}(ls -1t "${'$'}DEST/serverdeck-${'$'}HOST-"*.tar.gz 2>/dev/null | head -n 1)
if [ -n "${'$'}last" ]; then
  need=${'$'}(stat -c %s "${'$'}last"); free=${'$'}(df -P -B1 "${'$'}DEST" | awk 'NR==2 {print ${'$'}4}')
  [ "${'$'}free" -gt "${'$'}need" ] || fail "not enough free space in ${'$'}DEST"
fi
OUT="${'$'}DEST/serverdeck-${'$'}HOST-${'$'}(date +%Y%m%d-%H%M%S).tar.gz"
${if (plan.pauseContainers) "PAUSED=\$(docker ps -q 2>/dev/null | tr '\\n' ' '); [ -z \"\$PAUSED\" ] || docker pause \$PAUSED" else ":"}
slow=''; if command -v ionice >/dev/null; then slow='ionice -c3'; fi
gz=gzip; if command -v pigz >/dev/null; then gz=pigz; fi
${'$'}slow nice -n 10 tar --use-compress-program="${'$'}gz" -cpf "${'$'}OUT.part" --ignore-failed-read --warning=no-file-changed${skip.joinToString("") { " --exclude=" + shq("./" + it.trimStart('/')) + " --exclude=" + shq(it.trimStart('/')) }} -C / -- $what
rc=${'$'}?
[ -z "${'$'}PAUSED" ] || docker unpause ${'$'}PAUSED; PAUSED=''
[ ${'$'}rc -le 1 ] || fail "tar stopped with error ${'$'}rc"
gzip -t "${'$'}OUT.part" || fail "the new backup could not be read back"
sum=${'$'}(sha256sum < "${'$'}OUT.part") || fail "checksum failed"
echo "${'$'}{sum%% *}  ${'$'}(basename "${'$'}OUT")" > "${'$'}OUT.sha256"
mv "${'$'}OUT.part" "${'$'}OUT" || fail "could not save the backup"
# Oude back-ups opruimen: alleen bestanden die deze opdracht zelf voor deze server maakte
ls -1t "${'$'}DEST/serverdeck-${'$'}HOST-"*.tar.gz | tail -n +${'$'}((KEEP + 1)) | while IFS= read -r f; do echo "removing old backup ${'$'}f"; rm -f -- "${'$'}f" "${'$'}f.sha256"; done
say ok "${'$'}(stat -c %s "${'$'}OUT")"; date; echo done
"""
        }
    }
}
