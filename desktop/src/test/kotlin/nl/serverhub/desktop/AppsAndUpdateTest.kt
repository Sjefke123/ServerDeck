package nl.serverhub.desktop

import nl.serverhub.ui.*
import com.sun.net.httpserver.HttpServer
import nl.serverhub.app.appmanager.AppCatalog
import nl.serverhub.app.appmanager.WebProbe
import kotlinx.coroutines.*
import java.io.File
import java.net.*
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.*

class WebProbeTest {
    private fun raw(answer: String?): ServerSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).also { s ->
        Thread { while (!s.isClosed) runCatching { val c = s.accept(); Thread { runCatching { if (answer != null) { c.getOutputStream().write(answer.toByteArray()); c.getOutputStream().flush() }; Thread.sleep(60_000) } }.apply { isDaemon = true }.start() } }.apply { isDaemon = true }.start()
    }
    private fun timed(port: Int): Pair<WebProbe.Hit?, Long> { val t = System.nanoTime(); val r = runBlocking { WebProbe.probe("127.0.0.1", port, 1500) }; return r to (System.nanoTime() - t) / 1_000_000 }

    @Test fun aServiceThatNeverFinishesItsAnswerDoesNotBlockTheScan() {
        val stream = raw("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n\r\ndata: x\n\n"); val silent = raw(null); val slowPage = raw("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 9999\r\n\r\n<html>")
        timed(stream.localPort).let { (r, ms) -> assertNull(r); assertTrue(ms < 4000, "duurde $ms ms") }
        timed(silent.localPort).let { (r, ms) -> assertNull(r); assertTrue(ms < 4000, "duurde $ms ms") }
        timed(slowPage.localPort).let { (r, ms) -> assertEquals("http://127.0.0.1:${slowPage.localPort}", r?.url); assertTrue(ms < 4000, "duurde $ms ms") }
        listOf(stream, silent, slowPage).forEach { it.close() }
    }
    @Test fun aRedirectToAnUnknownNameStillCountsAsAWebsite() {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); s.createContext("/") { x -> x.responseHeaders.add("Location", "https://cloud.does-not-exist.invalid/login"); x.sendResponseHeaders(302, -1); x.close() }; s.start()
        assertEquals("http://127.0.0.1:${s.address.port}", timed(s.address.port).first?.url); s.stop(0)
    }
    @Test fun theSameAppOnHttpAndHttpsIsNotAddedTwice() {
        assertTrue(AppCatalog.sameAddress("http://h:8006", "https://h:8006/")); assertTrue(AppCatalog.sameAddress("http://H", "http://h:80")); assertFalse(AppCatalog.sameAddress("http://h:80", "http://h:81")); assertFalse(AppCatalog.sameAddress("http://h:80/a", "http://h:80/b"))
    }
    @Test fun nonWebServicesAreNotMistakenForAWebsite() { val s = raw("SSH-2.0-OpenSSH\r\n"); assertNull(timed(s.localPort).first); s.close() }
    @Test fun normalSiteIsFoundWithItsTitle() {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); s.createContext("/") { x -> val b = "<html><title> My\n App </title></html>".toByteArray(); x.responseHeaders.add("Content-Type", "text/html"); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.use { it.write(b) } }; s.start()
        val (r, ms) = timed(s.address.port); assertEquals("My App", r?.title); assertTrue(ms < 1400, "duurde $ms ms"); s.stop(0)
    }
    @Test fun selfSignedHttpsLikeProxmoxIsFound() {
        val ks = File.createTempFile("test-ks", ".p12").also { it.delete() }
        ProcessBuilder(System.getProperty("java.home") + "/bin/keytool", "-genkeypair", "-alias", "a", "-keyalg", "RSA", "-dname", "CN=pve", "-storetype", "PKCS12", "-keystore", ks.path, "-storepass", "changeit").start().waitFor()
        val store = java.security.KeyStore.getInstance("PKCS12").apply { ks.inputStream().use { load(it, "changeit".toCharArray()) } }
        val km = javax.net.ssl.KeyManagerFactory.getInstance("SunX509").apply { init(store, "changeit".toCharArray()) }
        val ssl = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(km.keyManagers, null, null) }
        val s = com.sun.net.httpserver.HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0); s.httpsConfigurator = com.sun.net.httpserver.HttpsConfigurator(ssl); s.createContext("/") { it.close() }; s.start()
        assertEquals("https://127.0.0.1:${s.address.port}", timed(s.address.port).first?.url); s.stop(0)
    }
}

class AppUpdateTest {
    @Test fun versionsAreComparedAsNumbers() { assertTrue(Updates.isNewer("1.10.1", "1.10.0")); assertTrue(Updates.isNewer("1.10.0", "1.9.9")); assertFalse(Updates.isNewer("1.10.0", "1.10.0")); assertFalse(Updates.isNewer("1.9", "1.10")); assertTrue(Updates.version.matches(Regex("\\d+\\.\\d+\\.\\d+"))) }
    @Test fun noUpdateIsOfferedWithoutAFileOrChecksumForThisSystem() {
        val j = "{\"tag_name\":\"v2.0.0\",\"assets\":[{\"name\":\"a.msi\",\"browser_download_url\":\"u\",\"digest\":\"sha256:AB\"},{\"name\":\"b.deb\",\"browser_download_url\":\"u\",\"digest\":null}]}"
        assertEquals(AppRelease("2.0.0", "a.msi", "u", "ab"), Updates.parse(j, listOf("a.msi"))); assertNull(Updates.parse(j, listOf("b.deb"))); assertNull(Updates.parse(j, listOf("c.dmg")))
    }
    @Test fun damagedDownloadIsRejectedAndRemoved() = runBlocking<Unit> {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); s.createContext("/") { x -> x.sendResponseHeaders(200, 4); x.responseBody.use { it.write("data".toByteArray()) } }; s.start()
        val dir = Files.createTempDirectory("dl").toFile(); val u = "http://127.0.0.1:${s.address.port}/x"
        assertFailsWith<IllegalStateException> { Updates.download(AppRelease("1", "x", u, "00"), dir) }; assertFalse(File(dir, "x").exists())
        val good = MessageDigest.getInstance("SHA-256").digest("data".toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals("data", Updates.download(AppRelease("1", "x", u, good), dir).readText()); s.stop(0)
    }
    /** Draait het echte Linux-script met een nagemaakte app, in een map met spatie en aanhalingsteken. */
    @Test fun portableUpdateReplacesTheAppAndKeepsTheOldOneOnFailure() {
        if (System.getProperty("os.name") != "Linux") return
        val base = File(Files.createTempDirectory("up").toFile(), "it's a map").apply { mkdirs() }
        fun make(dir: File, text: String) = File(dir, "bin/ServerDeck").apply { parentFile.mkdirs(); writeText("#!/bin/sh\n[ \"\$1\" = --version ] && exit 0\necho $text > '${base.parentFile}/started'\n"); setExecutable(true) }
        val app = make(File(base, "ServerDeck"), "oud"); make(File(base.parentFile, "src/ServerDeck"), "nieuw")
        val tgz = File(base, "u.tar.gz"); ProcessBuilder("tar", "-czf", tgz.path, "-C", File(base.parentFile, "src").path, "ServerDeck").start().waitFor()
        val log = File(base, "log")
        fun go(f: File) { ProcessBuilder("sh", "-c", Updates.script(InstallKind.PORTABLE, f.path, app.path, log.path, 999999)).start().waitFor() }
        val broken = File(base, "stuk.tar.gz").apply { writeText("geen tar") }
        go(broken); assertTrue(log.readText().contains("update-failed")); assertEquals("oud", File(base.parentFile, "started").readText().trim())
        go(tgz); assertTrue(log.readText().contains("update-ok")); assertEquals("nieuw", File(base.parentFile, "started").readText().trim()); assertFalse(File(base, "ServerDeck.old").exists())
    }

    /** Met deze resten van onze eigen starter kwam ServerDeck op Linux na een update niet terug. */
    @Test fun startsOtherProgramsWithoutLeftoversOfOurLauncher() {
        val e = mutableMapOf("_JPACKAGE_LAUNCHER" to "0", "LD_LIBRARY_PATH" to ":/home/jan/app/lib/app", "HOME" to "/home/jan"); cleanEnvironment(e, "/home/jan/app/lib/app"); assertEquals(mapOf("HOME" to "/home/jan"), e)
        val own = mutableMapOf("_JPACKAGE_LAUNCHER" to "0", "LD_LIBRARY_PATH" to "/opt/cuda/lib:/app"); cleanEnvironment(own, "/app"); assertEquals(mapOf("LD_LIBRARY_PATH" to "/opt/cuda/lib"), own)
        val plain = mutableMapOf("LD_LIBRARY_PATH" to "/opt/cuda/lib"); cleanEnvironment(plain, "/app"); assertEquals("/opt/cuda/lib", plain["LD_LIBRARY_PATH"])
    }
}
