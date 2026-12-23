package nl.serverhub.desktop

import nl.serverhub.ui.*
import nl.serverhub.app.ssh.LanSearch
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import nl.serverhub.app.appmanager.WebProbe
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.serverapi.SystemInfo
import nl.serverhub.app.serverapi.MemInfo
import nl.serverhub.app.serverapi.DiskInfo
import java.io.File
import java.net.*
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.*

private fun tmp() = Files.createTempDirectory("sd-feature").toFile()

class RestorePointTest {
    private val p = ServerProfile(id = "p1", name = "Thuis", sshHost = "10.0.0.2", sshUser = "jan")

    @Test fun restoreBringsBackServersAndPasswordsAndKeepsTheCurrentState() {
        val s = DesktopStore(tmp()); s.saveProfile(p); s.secretPut("pw:p1", "geheim")
        val points = RestorePoints(s.dir); val point = points.create("manual")!!
        assertTrue(points.isValid(point.file))
        s.deleteProfile("p1"); s.saveProfile(p.copy(id = "p2", name = "Ander"))
        points.restore(point.file)
        assertEquals(listOf("Thuis"), s.profiles().map { it.name }); assertEquals("geheim", s.secretGet("pw:p1"))
        assertEquals(1, points.list().count { it.reason == "before-restore" })
    }
    @Test fun damagedOrForeignBackupIsNeverRestored() {
        val s = DesktopStore(tmp()); s.saveProfile(p); val points = RestorePoints(s.dir); val f = points.create("manual")!!.file
        val bytes = f.readBytes(); bytes[bytes.size / 3] = (bytes[bytes.size / 3] + 1).toByte(); val bad = File(s.dir, "bad.zip").apply { writeBytes(bytes) }
        assertFails { points.restore(bad) }
        assertFails { points.restore(File(s.dir, "nonsense.zip").apply { writeText("no zip") }) }
        val evil = File(s.dir, "evil.zip")
        java.util.zip.ZipOutputStream(evil.outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("manifest.sha256")); z.write("00  ../../.bashrc\n".toByteArray()); z.closeEntry() }
        assertFailsWith<IllegalArgumentException> { points.restore(evil) }
        assertEquals(listOf("Thuis"), s.profiles().map { it.name })
    }
    @Test fun oldPointsAreRemovedPerKindAndDailyOnlyOnce() {
        val s = DesktopStore(tmp()); val points = RestorePoints(s.dir, keep = 3)
        assertNull(points.create("manual"))   // niets te bewaren
        s.saveProfile(p); points.create("before-update"); repeat(5) { points.create("manual") }
        assertEquals(3, points.list().count { it.reason == "manual" }); assertEquals(1, points.list().count { it.reason == "before-update" })
        points.daily(); points.daily(); assertEquals(1, points.list().count { it.reason == "daily" })
    }
}

/** De installer bevat alleen de pictogrammen die de app gebruikt; deze test bewaakt dat er geen ontbreekt. */
class PackagedIconsTest {
    @Test fun everyIconThatIsUsedIsIncluded() {
        val code = File(Class.forName("nl.serverhub.desktop.MainKt").protectionDomain.codeSource.location.toURI()); val name = Regex("androidx/compose/material/icons/[a-z/]+/\\w+Kt")
        val used = code.walk().filter { it.extension == "class" }.flatMap { f -> name.findAll(f.readText(Charsets.ISO_8859_1)).map { it.value.replace('/', '.') } }.toSet()
        assertTrue(used.size > 80, "found only ${used.size}"); assertEquals(emptyList(), used.filter { runCatching { Class.forName(it) }.isFailure })
    }
}

class SizeTextTest {
    @Test fun dockerSizesLookLikeAllOtherSizes() {
        assertEquals("6.1 MB", Fmt.docker("6.066MiB")); assertEquals("1.5 GB", Fmt.docker("1.5GiB")); assertEquals("512 B", Fmt.docker("512B")); assertEquals("954 MB", Fmt.docker("1GB")); assertEquals("12 KB", Fmt.docker("12KiB").replace(".0", "")); assertEquals("--", Fmt.docker("--"))
    }
}

class AppLogTest {
    @Test fun rotatesAndKeepsAFewFiles() {
        val dir = tmp(); val log = AppLog(dir, maxBytes = 200, keep = 2)
        repeat(50) { log.add("INFO", "t", "regel nummer $it met wat tekst erbij") }
        assertTrue(File(dir, "serverdeck.log.1").exists()); assertFalse(File(dir, "serverdeck.log.3").exists()); assertTrue(log.lines().last().contains("49"))
    }
    @Test fun secretsNeverReachTheLog() {
        val log = AppLog(tmp()); log.add("ERROR", "x", "login failed password=Hunter2 token: abc123\n-----BEGIN OPENSSH PRIVATE KEY-----\nAAAA\n-----END OPENSSH PRIVATE KEY-----")
        val all = log.lines().joinToString("\n"); assertFalse(all.contains("Hunter2") || all.contains("abc123") || all.contains("AAAA"), all)
    }
    @Test fun warningAndErrorFilter() {
        assertTrue(LogFilter.matches("kernel: ERROR something", 2)); assertFalse(LogFilter.matches("just a warning here", 2)); assertTrue(LogFilter.matches("just a warning here", 1)); assertFalse(LogFilter.matches("all fine, errorless", 1))
    }
}

class NetTest {
    @Test fun diagnosisExplainsWhatIsWrong() = runBlocking<Unit> {
        val closed = ServerSocket(0).use { it.localPort }
        assertTrue(WebProbe.diagnose("http://127.0.0.1:$closed").last().contains("refuses"))
        assertTrue(WebProbe.diagnose("http://does-not-exist.invalid").single().contains("could not be found"))
        assertTrue(WebProbe.diagnose("not a url").single().startsWith("✗"))
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); s.createContext("/") { x -> x.responseHeaders.add("Content-Type", "text/html"); x.sendResponseHeaders(200, 0); x.responseBody.use { it.write("<html>".toByteArray()) } }; s.start()
        assertTrue(WebProbe.diagnose("http://127.0.0.1:${s.address.port}").last().startsWith("✓ A web page")); assertTrue(WebProbe.reachable("127.0.0.1", s.address.port)); assertFalse(WebProbe.reachable("127.0.0.1", closed)); s.stop(0)
    }
    @Test fun findsOnlySshServers() = runBlocking<Unit> {
        fun server(greeting: String) = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).also { s -> Thread { runCatching { while (true) s.accept().use { c -> c.getOutputStream().write(greeting.toByteArray()); c.getOutputStream().flush(); Thread.sleep(100) } } }.apply { isDaemon = true }.start() }
        val ssh = server("SSH-2.0-OpenSSH_9.6\r\n"); val other = server("220 mail\r\n")
        assertEquals("OpenSSH_9.6", LanSearch.findSsh(listOf("127.0.0.1"), ssh.localPort).single().banner); assertTrue(LanSearch.findSsh(listOf("127.0.0.1"), other.localPort).isEmpty()); ssh.close(); other.close()
    }
}

class WarningsAndThemeTest {
    @Test fun warnsOnlyWhenSomethingIsWrong() {
        assertTrue(Warnings.of(SystemInfo(cpuPercent = 10.0)).isEmpty())
        assertEquals(3, Warnings.of(SystemInfo(cpuPercent = 95.0, mem = MemInfo(10, 10, 100.0), disks = listOf(DiskInfo("/data", 10, 10, 99.0)))).size)
    }
    @Test fun newInstallGetsAmoledButExistingUsersKeepTheirTheme() {
        assertEquals("amoled", initialTheme(DesktopStore(tmp())))
        val old = DesktopStore(tmp()); old.saveProfile(ServerProfile(name = "x", sshHost = "h", sshUser = "u")); assertEquals("warm", initialTheme(old))
        val light = DesktopStore(tmp()); light.setSetting("dark", "false"); assertEquals("light", initialTheme(light))
    }
}

class DownloadResumeAndRollbackTest {
    private val body = ByteArray(200_000) { (it % 251).toByte() }
    private val hash = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }

    @Test fun anInterruptedDownloadContinuesWhereItStopped() = runBlocking<Unit> {
        val ranges = ArrayList<String?>(); var broken = true
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { x ->
            val range = x.requestHeaders.getFirst("Range"); ranges.add(range)
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            x.sendResponseHeaders(if (range != null) 206 else 200, (body.size - from).toLong())
            val out = x.responseBody
            if (broken) { broken = false; out.write(body, from, 50_000); out.flush(); x.close() } else { out.write(body, from, body.size - from); out.close() }
        }
        s.start(); val dir = tmp(); val release = AppRelease("9.9.9", "file.bin", "http://127.0.0.1:${s.address.port}/f", hash)
        assertFails { Updates.download(release, dir) }
        assertContentEquals(body, Updates.download(release, dir).readBytes())
        assertEquals(2, ranges.size); assertEquals("bytes=50000-", ranges[1]); s.stop(0)
    }
    /** Echte Linux-updatescript: een nieuwe versie die niet start wordt teruggedraaid. */
    @Test fun aNewVersionThatCannotStartIsRolledBack() {
        if (System.getProperty("os.name") != "Linux") return
        val base = tmp()
        fun make(dir: File, script: String) = File(dir, "bin/ServerDeck").apply { parentFile.mkdirs(); writeText("#!/bin/sh\n$script\n"); setExecutable(true) }
        val app = make(File(base, "ServerDeck"), "echo old > '$base/started'")
        make(File(base, "src/ServerDeck"), "exit 1")
        val tgz = File(base, "u.tar.gz"); ProcessBuilder("tar", "-czf", tgz.path, "-C", File(base, "src").path, "ServerDeck").start().waitFor()
        val log = File(base, "log")
        ProcessBuilder("sh", "-c", Updates.script(InstallKind.PORTABLE, tgz.path, app.path, log.path, 999999)).start().waitFor()
        assertTrue(log.readText().contains("rollback") && log.readText().contains("update-failed"), log.readText())
        assertEquals("old", File(base, "started").readText().trim()); assertFalse(File(base, "ServerDeck.old").exists())
    }
    @Test fun picksTheRightFileForTheProcessor() {
        assertEquals("ServerDeck-linux-arm64.tar.gz", Updates.assetNames(InstallKind.PORTABLE, "aarch64").first())
        assertEquals("ServerDeck-linux-x64.deb", Updates.assetNames(InstallKind.DEB, "amd64").first())
        assertEquals(listOf("ServerDeck-macos-arm64.dmg", "ServerDeck-macos-intel.dmg"), Updates.assetNames(InstallKind.MAC, "aarch64"))
    }
}
