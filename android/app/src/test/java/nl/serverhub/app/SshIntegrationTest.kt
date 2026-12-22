package nl.serverhub.app

import kotlinx.coroutines.runBlocking
import nl.serverhub.app.model.KnownHost
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.ssh.*
import org.junit.Assume.assumeTrue
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Draait alleen als er een echte sshd is: SSHTEST_PORT=2222 SSHTEST_USER=.. SSHTEST_PASS=.. */
class SshIntegrationTest {
    private val port = System.getenv("SSHTEST_PORT")?.toIntOrNull()
    private val user = System.getenv("SSHTEST_USER") ?: ""
    private val pass = System.getenv("SSHTEST_PASS") ?: ""
    private val known = ArrayList<KnownHost>()
    private fun exec(password: String = pass) = SshExec({ SshTarget("127.0.0.1", port!!, user, password, null, null, "t") }, { known.toList() }, { known.add(it) })
    private fun backend(e: SshExec) = SshBackend(ServerProfile(name = "t", sshHost = "127.0.0.1", sshPort = port!!, sshUser = user), e, pass, null)

    @Test fun fullFlowAgainstRealSshd() = runBlocking<Unit> {
        assumeTrue(port != null)
        val e = exec()
        val first = e.connect()
        assertTrue("verwacht UnknownHost, kreeg $first", first is SshState.UnknownHost)
        val fp = (first as SshState.UnknownHost).fingerprint; assertTrue(fp.startsWith("SHA256:"))
        assertEquals(SshState.Connected, e.connect(fp)); assertEquals(1, known.size)
        val b = backend(e)
        val sys = b.system(); println("SYSTEM: $sys")
        assertTrue(sys.hostname.isNotBlank()); assertTrue(sys.cpuCount > 0); assertTrue(sys.mem.total > 0); assertTrue(sys.uptimeS > 0); assertTrue(sys.cpuPercent in 0.0..100.0)
        val st = b.storage(); println("STORAGE fs=${st.filesystems.size} dev=${st.devices.size}"); assertTrue(st.filesystems.isNotEmpty())
        println("PROCS: " + b.processes(3)); assertTrue(b.processes(3).isNotEmpty())
        // systeemschermen tegen de echte server
        val ports = b.ports(); assertTrue("eigen sshd-poort ontbreekt: $ports", ports.any { it.port == port })
        assertTrue(b.connections().any { it.local.endsWith(":$port") })
        val fw = b.firewall(); println("FIREWALL: $fw")   // zonder sudo-rechten: nette uitleg in plaats van een crash
        assertTrue(fw.note.isNotBlank() || fw.tool.isNotBlank())
        e.run("nohup sleep 300 >/dev/null 2>&1 & echo $! > ~/sd-sleep.pid")
        val pid = e.run("cat ~/sd-sleep.pid").out.trim().toInt()
        b.killProcess(pid, false); Thread.sleep(300); assertTrue("proces draait nog", e.run("ps -o stat= -p $pid").out.trim().let { it.isEmpty() || it.startsWith("Z") })
        assertThrows { b.killProcess(1, true) }
        runCatching { b.journal(50, 7) }.fold({ println("JOURNAL lines=${it.lines.size}") }, { println("JOURNAL unavailable: ${it.message}") })
        // geplande back-up met een echte crontab: bestaande regels blijven staan
        e.run("crontab -", "MAILTO=x\n")
        val bb = SshBackend(ServerProfile(name = "t", sshHost = "127.0.0.1", sshPort = port!!, sshUser = user, backupCommand = "echo 100% > /dev/null"), e, pass, null)
        if (e.run("command -v crontab").exit == 0) {
            bb.setBackupSchedule(2); assertEquals(2, bb.backupSchedule()); assertTrue(e.run("crontab -l").out.startsWith("MAILTO=x"))
            bb.setBackupSchedule(null); assertEquals("MAILTO=x\n", e.run("crontab -l").out); e.run("crontab -r")
        } else println("CRON: not installed")
        println("DOCKER: " + b.docker().let { it.available to it.error })
        println("SERVICES: " + b.services().size)
        println("UPDATES: " + b.updates().count)
        println("DISCOVER: " + b.discover().apps.map { it.url })
        val roots = b.fileRoots(); assertEquals("/home/$user", roots[0].path); println("ROOTS: " + roots.map { it.name }); assertTrue("schijven moeten als map verschijnen", roots.any { it.name == "/" && it.percent >= 0 })
        assertTrue(b.list("Home", "docs").entries.any { it.name == "a.txt" })
        assertEquals("a.txt", b.search("Home", "", "a.tx").first().name)
        assertThrows(Exception::class.java) { runBlocking { b.list("Home", "../../etc") } }
        b.mkdir("Home", "nieuw"); val tmp = File.createTempFile("upload", ".txt").apply { writeText("upload!") }
        b.upload("Home", "nieuw", "u.txt", tmp)
        val back = File.createTempFile("download", ".txt"); b.download("Home", "nieuw/u.txt", back); assertEquals("upload!", back.readText())
        b.rename("Home", "nieuw/u.txt", "v.txt"); assertTrue(b.list("Home", "nieuw").entries.any { it.name == "v.txt" })
        b.copy("Home", "nieuw/v.txt", "docs"); assertTrue(b.list("Home", "docs").entries.any { it.name == "v.txt" })
        b.delete("Home", "nieuw"); b.delete("Home", "docs/v.txt")
        assertFalse(b.list("Home", "").entries.any { it.name == "nieuw" })
        val du = b.dirUsage("/home/$user"); println("DU: $du")
        assertThrows(Exception::class.java) { runBlocking { b.dirUsage("relatief") } }
        val up = runCatching { b.upgradeServer(false) }.exceptionOrNull(); println("UPGRADE without sudo: " + up?.message)
        assertTrue("zonder sudo moet de update netjes weigeren", up is nl.serverhub.app.serverapi.ApiException && up.message!!.contains("sudo", ignoreCase = true))
        assertEquals("none", b.upgradeStatus().state)
        e.close()
    }

    @Test fun wrongPasswordAndChangedHostKey() = runBlocking<Unit> {
        assumeTrue(port != null)
        val bad = exec("fout").connect(); println("BAD: $bad")
        // eerst vertrouwen, dan met het verkeerde wachtwoord => Auth-fout (niet Unknown)
        val e0 = exec(); val uh = e0.connect() as SshState.UnknownHost; val fp = uh.fingerprint
        val e1 = exec("fout"); val r = e1.connect(fp); println("WRONGPW: $r"); assertTrue("kreeg $r", r is SshState.Failed && r.message.contains("Login failed"))
        // gewijzigde sleutel
        val tampered = listOf(KnownHost("127.0.0.1:$port", uh.type, "SHA256:AAAA"))
        val e2 = SshExec({ SshTarget("127.0.0.1", port!!, user, pass, null, null, "t") }, { tampered.toList() }, { _: KnownHost -> })
        val c = e2.connect(); assertTrue("kreeg $c", c is SshState.HostKeyChanged)
        val closed = SshExec({ SshTarget("127.0.0.1", 1, user, pass, null, null, "t") }, { emptyList<KnownHost>() }, { _: KnownHost -> }).connect(); println("CLOSED: $closed"); assertTrue(closed is SshState.Failed)
    }

    @Test fun interactiveShellSession() = runBlocking<Unit> {
        assumeTrue(port != null)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val s = SshSession("t1", SshTarget("127.0.0.1", port!!, user, pass, null, null, "t"), { known.toList() }, { known.add(it) }, scope)
        s.connect(); var w = 0; while (s.state.value is SshState.Connecting && w++ < 100) Thread.sleep(100)
        val st = s.state.value; assertTrue("kreeg $st", st is SshState.UnknownHost || st is SshState.Connected)
        if (st is SshState.UnknownHost) { s.connect(st.fingerprint); w = 0; while (s.state.value !is SshState.Connected && w++ < 100) Thread.sleep(100) }
        assertEquals(SshState.Connected, s.state.value)
        s.sendLine("printf '\\033[31mrood\\033[0m %s\\n' \$((6*7))"); Thread.sleep(1500)
        val text = s.vt.plainText(); println("TERMINAL:\n$text"); assertTrue(text.contains("rood 42"))
        s.sendLine("exit"); Thread.sleep(1000); s.disconnect(); scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    @Test fun fullScreenProgramsRenderCorrectly() = runBlocking<Unit> {
        assumeTrue(port != null)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val s = SshSession("t2", SshTarget("127.0.0.1", port!!, user, pass, null, null, "t"), { known.toList() }, { known.add(it) }, scope)
        s.resize(100, 30)
        s.connect(); var w = 0; while (s.state.value is SshState.Connecting && w++ < 100) Thread.sleep(100)
        val st = s.state.value
        if (st is SshState.UnknownHost) { s.connect(st.fingerprint); w = 0; while (s.state.value !is SshState.Connected && w++ < 100) Thread.sleep(100) }
        assertEquals(SshState.Connected, s.state.value)
        Thread.sleep(800)
        // 1) less: alternatief scherm, tekst op de juiste plek
        s.sendLine("less /etc/os-release"); Thread.sleep(1500)
        val lessScreen = s.vt.snapshot().screen.map { it.text() }; println("LESS first rows: " + lessScreen.take(3))
        assertTrue("less moet het alternatieve scherm gebruiken", s.vt.altActive)
        assertTrue(lessScreen.any { it.contains("NAME=") || it.contains("PRETTY_NAME") })
        s.send("q"); Thread.sleep(800); assertFalse("na q terug op het hoofdscherm", s.vt.altActive)
        // 2) top: cursorpositionering + kleuren + herschilderen
        s.sendLine("top"); Thread.sleep(2500)
        val top = s.vt.snapshot().screen.map { it.text() }; println("TOP rows: " + top.take(8).map { it.take(70) })
        assertTrue("top-header moet leesbaar zijn", top.any { it.contains("load average") || it.contains("Tasks") })
        assertTrue("geen losse tekensetcode-resten: " + top.filter { it.contains("B(") || it.startsWith("B ") || it.contains("(B") }, top.none { it.contains("B(") || it.startsWith("B ") || it.contains("(B") })
        s.send("q"); Thread.sleep(2000)
        println("AFTER q: alt=${s.vt.altActive} title=${s.vt.title} last=" + s.vt.snapshot().screen.map { it.text() }.filter { it.isNotBlank() }.takeLast(3))
        // 3) shell werkt nog en het scherm bevat geen rommel
        s.sendLine("echo klaar-$((20+22))"); Thread.sleep(800)
        assertTrue(s.vt.plainText().contains("klaar-42")); println("MAIN:\n" + s.vt.plainText().takeLast(300))
        s.disconnect(); scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    private suspend fun assertThrows(block: suspend () -> Unit) { try { block() } catch (_: IllegalArgumentException) { return }; throw AssertionError("expected to be refused") }
}
