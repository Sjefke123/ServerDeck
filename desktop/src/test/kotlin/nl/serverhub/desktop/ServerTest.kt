package nl.serverhub.desktop

import org.junit.jupiter.api.Assumptions.assumeTrue
import nl.serverhub.ui.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import nl.serverhub.app.appmanager.AppCatalog
import nl.serverhub.app.appmanager.AppLauncher
import nl.serverhub.app.appmanager.AppScanner
import nl.serverhub.app.model.AppEntry
import nl.serverhub.app.model.KnownHost
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.serverapi.*
import nl.serverhub.app.ssh.*
import java.io.File
import java.net.URI
import java.nio.file.Files
import kotlin.test.*

/**
 * Tegen een echte server met systemd, sudo en Docker (zie e2e/server-setup.sh). Draait alleen als SD_TEST_PORT is gezet.
 * De server is een wegwerpmachine: de tests maken en verwijderen er bestanden, containers en back-ups.
 */
class ServerTest {
    private val port = System.getenv("SD_TEST_PORT")?.toIntOrNull(); private val pass = System.getenv("SD_TEST_PASS").orEmpty(); private val known = java.util.Collections.synchronizedList(ArrayList<KnownHost>()); private val audit = java.util.Collections.synchronizedList(ArrayList<AuditEntry>())
    private val opened = ArrayList<SshExec>()
    private fun profile(user: String) = ServerProfile(id = "t", name = "Test", sshHost = "127.0.0.1", sshPort = port!!, sshUser = user)
    private suspend fun backend(user: String = "sjef", password: String = pass, p: ServerProfile = profile(user)): SshBackend {
        val exec = SshExec({ SshTarget("127.0.0.1", port!!, user, password, null, null, "t") }, { known.toList() }, { known.add(it) }).also { opened += it }
        val st = exec.connect(); if (st is SshState.UnknownHost) assertEquals(SshState.Connected, exec.connect(st.fingerprint)) else assertEquals(SshState.Connected, st)
        return SshBackend(p, exec, password, object : AuditStore { override suspend fun add(e: AuditEntry) { audit += e }; override suspend fun all() = audit.toList() })
    }
    private fun server(block: suspend CoroutineScope.() -> Unit) { assumeTrue(port != null, "geen testserver (SD_TEST_PORT)"); try { runBlocking { block() } } finally { opened.forEach { it.close() } } }
    private suspend fun fails(part: String, f: suspend () -> Unit) { val e = runCatching { f() }.exceptionOrNull() ?: fail("had moeten mislukken met '$part'"); assertTrue(e.message.orEmpty().contains(part, true), "onverwachte fout: ${e.message}") }
    private fun tmp() = Files.createTempDirectory("sd-server").toFile()

    @Test fun systemOverview() = server {
        val b = backend(); val s = b.system(); assertTrue(s.hostname.isNotBlank() && s.cpuCount > 0 && s.mem.total > 0 && s.uptimeS > 0 && s.disks.isNotEmpty()); assertTrue(s.load.size == 3); assertTrue((s.dockerRunning ?: 0) > 0)
        val d = b.systemDetails(); assertTrue(d.arch.isNotBlank() && d.packages > 50, "$d")
        val sv = b.services(); assertEquals("failed", sv.first { it.name == "kapot" }.active); assertEquals("active", sv.first { it.name == "demo-app" }.active)
        assertTrue(b.ports().any { it.port == port && it.process.startsWith("sshd") }, "met sudo zijn ook programma's van anderen te zien: ${b.ports()}")
        assertTrue(b.connections().any { it.local.endsWith(":$port") }); assertTrue(b.storage().filesystems.isNotEmpty()); assertTrue(b.dirUsage("/etc").size > 1)
        val fw = b.firewall(); assertTrue(fw.tool == "ufw" || fw.note.isNotBlank() || fw.active != null, "$fw"); assertTrue(b.versions().os.isNotBlank()); assertTrue(b.journal(50).lines.isNotEmpty())
    }
    @Test fun aDroppedConnectionIsRestoredWithoutAnError() = server {
        val b = backend(); val f = SshExec::class.java.getDeclaredField("session").apply { isAccessible = true }; assertTrue(b.processes(5000).size > 5)
        // verbroken door de server, precies op het moment dat er een kanaal opengaat
        repeat(5) { i ->
            val s = f.get(b.exec) as com.jcraft.jsch.Session
            runBlocking { val cut = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async { delay(i * 3L); s.disconnect() }; val r = runCatching { b.exec.sftp { it.home } }; cut.join(); val m = r.exceptionOrNull()?.message.orEmpty(); assertFalse(m.contains("session is down"), m) }
            assertEquals("ok", b.exec.run("echo ok").out.trim())
        }
    }
    @Test fun aStoppedServiceStaysVisibleAndCanBeStartedAgain() = server {
        val b = backend(); b.serviceAction("demo-app", "stop"); val s = b.services().first { it.name == "demo-app" }; assertEquals("inactive", s.active)
        b.serviceAction("demo-app", "start"); assertEquals("active", b.services().first { it.name == "demo-app" }.active)
        fails("Invalid") { b.serviceAction("demo-app; reboot", "start") }; assertTrue(audit.any { it.action == "service stop" && it.ok })
    }
    @Test fun busyProgramIsShownAsBusyNow() = server {
        val b = backend(); b.exec.run("nohup timeout 12 sha256sum /dev/zero >/dev/null 2>&1 &"); delay(700)
        val top = b.processes(5); assertTrue(top.first().cpu > 40, "$top")
        b.exec.run("nohup sleep 300 >/dev/null 2>&1 & echo \$! > ~/slaap.pid"); val pid = b.exec.run("cat ~/slaap.pid").out.trim().toInt(); b.killProcess(pid, false); delay(300)
        assertTrue(b.exec.run("ps -o stat= -p $pid").out.trim().let { it.isEmpty() || it.startsWith("Z") }); fails("cannot be stopped") { b.killProcess(1, true) }
    }

    @Test fun appsAreFoundWithProperNamesAndLocalOnesOpenThroughSsh() = server {
        val b = backend(); val p = profile("sjef"); var apps = emptyList<AppEntry>()
        val r = AppScanner(b, p).scan { found -> val (m, n) = AppCatalog.merge(apps, found); apps = m; n }
        println(r.details); val names = apps.map { it.name }
        for (n in listOf("Portainer", "Uptime Kuma", "Jellyfin", "Sonarr", "Immich")) assertEquals(1, names.count { it == n }, "$n in $names")
        assertFalse(names.any { it.contains("redis", true) || it.contains("Port 7777") }, "database hoort er niet bij: $names")
        val local = apps.first { it.container == "alleen-lokaal" }; assertEquals("127.0.0.1:8085", local.tunnel)
        val url = AppLauncher.resolve(local, p, b); assertTrue(url.startsWith("http://127.0.0.1:")); assertTrue(URI(url).toURL().readText().contains("Hostname"))
        assertEquals(url, AppLauncher.resolve(local, p, b)); assertEquals("http://127.0.0.1:8096", AppLauncher.resolve(apps.first { it.name == "Jellyfin" }, p, b))
        assertEquals(r.found, AppScanner(b, p).scan { found -> val (m, n) = AppCatalog.merge(apps, found); apps = m; assertEquals(0, n); n }.found)
        // de tunnel overleeft een verbroken verbinding, op dezelfde poort
        b.exec.close(); assertEquals(SshState.Connected, b.exec.connect()); assertTrue(URI(url).toURL().readText().contains("Hostname"))
    }

    @Test fun dockerActions() = server {
        val b = backend(); val o = b.docker(); assertTrue(o.available); val c = o.containers.first { it.name == "kapotte-poort" }
        b.dockerAction(c.id, "stop"); assertFalse(b.docker().containers.first { it.id == c.id }.running); b.dockerAction(c.id, "start"); assertTrue(b.docker().containers.first { it.id == c.id }.running)
        assertEquals("jellyfin", o.containers.first { it.project == "media" && it.image.startsWith("jellyfin") }.service)
        b.composeAction("media", "stop"); assertTrue(b.docker().containers.filter { it.project == "media" }.none { it.running }); b.composeAction("media", "start"); assertTrue(b.docker().containers.filter { it.project == "media" }.all { it.running })
        fails("being used") { b.dockerRemoveImage(b.dockerImages().first { it.repository == "redis" }.id) }
        fails("container") { b.dockerRemove(c.id) }   // draait nog
        b.dockerCreateNetwork("sd-proef"); assertTrue(b.dockerNetworks().any { it.name == "sd-proef" }); b.dockerRemoveNetwork("sd-proef"); assertFalse(b.dockerNetworks().any { it.name == "sd-proef" })
        fails("") { b.dockerCreateNetwork("x; touch /tmp/pwned") }; fails("not a valid") { b.dockerPull("\$(reboot)") }
        assertTrue(b.dockerStats().any { it.name == "kapotte-poort" }); assertTrue(b.dockerInspect(c.id).json.contains("kapotte-poort")); assertTrue(b.dockerVolumes().isNotEmpty())
        assertTrue(b.imageDigests().getValue("redis:7-alpine").all { it.startsWith("sha256:") })
    }

    @Test fun liveLogStopsOnTheServerWhenYouLeave() = server {
        val b = backend(); val id = b.docker().containers.first { it.name == "alleen-lokaal" }.id
        val lines = async { withTimeout(20_000) { b.follow(LogSource.LogFile("/tmp/sd-live.log")).take(3).toList() } }
        b.exec.run("rm -f /tmp/sd-live.log; echo een > /tmp/sd-live.log"); delay(1200)
        val f = async { withTimeout(20_000) { b.follow(LogSource.LogFile("/tmp/sd-live2.log")).first { it == "twee" } } }; b.exec.run("echo een > /tmp/sd-live2.log"); delay(1500); b.exec.run("echo twee >> /tmp/sd-live2.log"); assertEquals("twee", f.await())
        b.exec.run("echo twee >> /tmp/sd-live.log; echo drie >> /tmp/sd-live.log"); assertTrue("drie" in lines.await())
        assertTrue(withTimeout(20_000) { b.follow(LogSource.Container(id)).first().isNotBlank() }); assertTrue(withTimeout(20_000) { b.follow(LogSource.Journal()).first().isNotBlank() })
        delay(1500); assertEquals("", b.exec.run("ps -eo args= | grep -E '^(tail|docker logs|journalctl) ' | grep -v grep").out.trim(), "er mag niets achterblijven op de server")
    }

    @Test fun manyCommandsAtOnceDoNotHitTheServerLimit() = server { val b = backend(); assertEquals((1..40).map { "$it" }, (1..40).map { i -> async { b.exec.run("sleep 0.1; echo $i").out.trim() } }.map { it.await() }) }

    @Test fun editingFiles() = server {
        val b = backend(); val dir = tmp(); val f = File(dir, "a b'c.txt").apply { writeText("regel 1\nregel 2 é €\n") }
        runCatching { b.delete("Home", "proef") }; b.mkdir("Home", "proef"); b.upload("Home", "proef", f.name, f); val t = b.readText("Home", "proef/${f.name}"); assertEquals(f.readText(), t.text); assertFalse(t.admin)
        val t2 = b.writeText("Home", "proef/${f.name}", t, "nieuw\n"); assertEquals("nieuw\n", b.readText("Home", "proef/${f.name}").text)
        b.exec.run("sleep 1.1; echo ander > ~/proef/\"a b'c.txt\""); fails("changed on the server") { b.writeText("Home", "proef/${f.name}", t2, "zou ander werk wissen") }; assertEquals("ander\n", b.readText("Home", "proef/${f.name}").text)
        b.exec.run("printf 'a\\000b' > ~/proef/binair; mkdir ~/proef/map; ln -s ~/proef/map ~/proef/koppeling; touch ~/proef/map/x"); fails("not a text file") { b.readText("Home", "proef/binair") }
        assertTrue(b.list("Home", "proef").entries.first { it.name == "koppeling" }.let { it.isDir && it.link }, "een link naar een map is te openen"); assertEquals(1, b.list("Home", "proef/koppeling").entries.size)
        fails("already exists") { b.rename("Home", "proef/binair", "map") }; b.copy("Home", "proef/binair", "proef/map"); fails("already exists") { b.copy("Home", "proef/binair", "proef/map") }; fails("into itself") { b.move("Home", "proef/map", "proef/map") }
        val out = File(dir, "proef.tar.gz"); b.downloadFolder("Home", "proef", out); assertEquals(0, ProcessBuilder("tar", "-tzf", out.path).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor())
        val dl = File(dir, "terug"); assertEquals(6, b.download("Home", "proef/${f.name}", dl)); fails("no longer exists") { b.download("Home", "proef/weg", File(dir, "weg")) }; assertFalse(File(dir, "weg.part").exists())
        assertTrue(b.search("Home", "", "binair").size >= 2); fails("outside") { b.list("Home", "../../etc") }; b.delete("Home", "proef"); assertFalse(b.list("Home", "").entries.any { it.name == "proef" })
    }
    @Test fun uploadNeverHidesAFileInAFolderAndKeepsPermissions() = server {
        val b = backend(); val f = File(tmp(), "doel").apply { writeText("nieuw") }; runCatching { b.delete("Home", "proef2") }; b.mkdir("Home", "proef2"); b.mkdir("Home", "proef2/doel")
        fails("already a folder") { b.upload("Home", "proef2", "doel", f) }; assertEquals("doel", b.exec.run("find ~/proef2 -mindepth 1 -printf '%P\\n'").out.trim(), "er mag niets achterblijven")
        b.exec.run("rmdir ~/proef2/doel; printf oud > ~/proef2/doel; chmod 750 ~/proef2/doel"); b.upload("Home", "proef2", "doel", f); assertEquals("750 nieuw", b.exec.run("stat -c %a ~/proef2/doel | tr '\\n' ' '; cat ~/proef2/doel").out.trim()); b.delete("Home", "proef2")
    }
    @Test fun aFullDiskLeavesTheFileAsItWas() = server {
        val b = backend(p = profile("sjef").copy(fileRoots = "/mnt/sd-vol")); val sh = SshShell(profile("sjef"), b.exec, pass, null)
        val r = sh.sudo("mkdir -p /mnt/sd-vol && mount -t tmpfs -o size=64k,mode=777 tmpfs /mnt/sd-vol"); assumeTrue(r.exit == 0, "kan hier geen kleine schijf maken: ${r.err}")
        try {
            b.exec.run("head -c 20000 /dev/zero | tr '\\0' a > /mnt/sd-vol/x.txt"); val t = b.readText("/mnt/sd-vol", "x.txt")
            fails("disk full") { b.writeText("/mnt/sd-vol", "x.txt", t, "b".repeat(200_000)) }; assertEquals(t.text, b.readText("/mnt/sd-vol", "x.txt").text)
        } finally { sh.sudo("umount /mnt/sd-vol; rmdir /mnt/sd-vol") }
    }
    @Test fun systemFilesCanBeEditedWithAdministratorRights() = server {
        val b = backend(p = profile("sjef").copy(fileRoots = "/etc")); b.exec.run("true"); val sh = SshShell(profile("sjef"), b.exec, pass, null); sh.sudo("printf 'geheim=1\\n' > /etc/sd-proef.conf; chmod 600 /etc/sd-proef.conf")
        val t = b.readText("/etc", "sd-proef.conf"); assertTrue(t.admin); assertEquals("geheim=1\n", t.text); b.writeText("/etc", "sd-proef.conf", t, "geheim=2\n")
        assertEquals("600 root geheim=2", sh.sudo("stat -c '%a %U' /etc/sd-proef.conf | tr '\\n' ' '; cat /etc/sd-proef.conf").out.trim()); sh.sudo("rm /etc/sd-proef.conf"); assertEquals("", b.exec.run("ls -A /tmp | grep serverdeck-").out.trim())
    }

    @Test fun backupMakesChecksRestoresAndCleansUp() = server {
        val b = backend(); val sh = SshShell(profile("sjef"), b.exec, pass, null)
        sh.sudo("rm -rf /srv/sd-back /srv/sd-data /home/sd-terug; mkdir -p /srv/sd-data/skip; echo belangrijk > '/srv/sd-data/be langrijk.txt'; echo weg > /srv/sd-data/skip/x; echo oud > /srv/sd-data/oud")
        sh.sudo("crontab -r 2>/dev/null; echo '# van mij' | crontab -"); assertTrue(b.backupSuggestions().any { it.path == "/home" }); runCatching { b.removeBackupPlan() }; assertNull(b.backupPlan())
        val plan = BackupPlan(listOf("/srv/sd-data"), "/srv/sd-back", 2, true, listOf("/srv/sd-data/skip")); b.saveBackupPlan(plan); assertEquals(plan, b.backupPlan()); assertEquals("never", b.backups().status.state)
        suspend fun run(): BackupOverview { val before = b.backups().status.lastRun; b.runBackup(); repeat(60) { delay(250); val o = b.backups(); if (o.status.state != "running" && o.status.lastRun >= before && o.status.state != "never") { delay(1100); return o } }; fail("back-up niet klaar") }
        val first = run(); assertEquals("ok", first.status.state, "${first.status} ${sh.sudo("cat /var/log/serverdeck-backup.log").out}"); assertEquals(1, first.items.size); val name = first.items[0].name; assertTrue(b.verifyBackup(name).message.contains("intact"))
        fails("not empty") { b.restoreBackup(name, "/srv/sd-data") }; b.restoreBackup(name, "/home/sd-terug"); assertEquals("belangrijk", sh.sudo("cat '/home/sd-terug/srv/sd-data/be langrijk.txt'").out.trim()); assertNotEquals(0, sh.sudo("ls /home/sd-terug/srv/sd-data/skip").exit)
        sh.sudo("echo kapot > '/srv/sd-data/be langrijk.txt'"); b.restoreBackup(name, "/"); assertEquals("belangrijk", sh.sudo("cat '/srv/sd-data/be langrijk.txt'").out.trim())
        val out = File(tmp(), "b.tar.gz"); assertEquals(first.items[0].size, b.downloadBackup(name, out))
        sh.sudo("touch /srv/sd-back/van-mij.tar.gz"); run(); val three = run(); assertEquals(2, three.items.size, "bewaart er 2"); assertEquals(0, sh.sudo("ls /srv/sd-back/van-mij.tar.gz").exit, "andermans bestand blijft staan")
        sh.sudo("printf x | dd of=/srv/sd-back/${three.items[0].name} bs=1 seek=40 conv=notrunc"); fails("DAMAGED") { b.verifyBackup(three.items[0].name) }; fails("Invalid file") { b.verifyBackup("../../etc/passwd") }
        b.setBackupSchedule(4); assertEquals(4, b.backupSchedule()); assertTrue(sh.sudo("crontab -l").out.startsWith("# van mij")); b.saveBackupPlan(plan.copy(keep = 5)); assertEquals(4, b.backupSchedule(), "planning blijft na wijzigen")
        // uitgevallen tijdens een back-up: niet voor altijd "bezig"
        sh.sudo("echo 'running 123 0' > /var/log/serverdeck-backup.status"); b.backups().status.let { assertEquals("failed", it.state); assertTrue("interrupted" in it.message, it.message) }
        // een onmogelijke bestemming moet als mislukt gemeld worden
        sh.sudo("touch /srv/sd-bestand"); b.saveBackupPlan(plan.copy(dest = "/srv/sd-bestand/x")); val bad = run(); assertEquals("failed", bad.status.state); assertTrue(bad.status.message.contains("cannot write"), bad.status.message)
        b.removeBackupPlan(); assertNull(b.backupPlan()); assertEquals("# van mij", sh.sudo("crontab -l").out.trim()); sh.sudo("crontab -r; rm -rf /srv/sd-back /srv/sd-data /srv/sd-bestand /home/sd-terug")
    }

    @Test fun userWithoutAdministratorRightsGetsAClearAnswer() = server {
        val b = backend("beperkt"); val s = b.system(); assertTrue(s.cpuCount > 0); assertTrue(b.services().any { it.name == "demo-app" }); val d = b.docker(); assertFalse(d.available); assertTrue(d.error.contains("No access"), d.error)
        fails("Administrator rights") { b.serviceAction("demo-app", "stop") }; assertNotNull(b.firewall().note.takeIf { it.contains("Administrator") }); assertTrue(b.discover().note.contains("No access")); assertTrue(b.ports().isNotEmpty())
        val before = b.exec.run("true"); assertEquals(0, before.exit); fails("Administrator rights") { b.upgradeServer(false) }
        val plan = BackupPlan(listOf("/home/beperkt"), "/home/beperkt/kopie", 3, false); b.exec.run("rm -rf ~/kopie; echo hoi > ~/dagboek"); b.saveBackupPlan(plan); b.runBackup(); var o = b.backups(); repeat(40) { if (o.status.state != "ok") { delay(250); o = b.backups() } }; assertEquals("ok", o.status.state, "${o.status}"); assertEquals(1, o.items.size); b.removeBackupPlan(); b.exec.run("rm -rf ~/kopie")
    }
    @Test fun updateOfTheServerIsDetectedAsRunningOrFinished() = server { val b = backend(); assertTrue(b.upgradeStatus().state in setOf("none", "ok", "failed", "running")); assertTrue(b.updates().checkedAt > 0) }
}
