package nl.serverhub.desktop

import nl.serverhub.ui.*
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import nl.serverhub.app.appmanager.*
import nl.serverhub.app.docker.ImageUpdates
import nl.serverhub.app.model.AppCategory
import nl.serverhub.app.model.AppEntry
import nl.serverhub.app.model.ProfileShare
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.monitoring.AlertEvaluator
import nl.serverhub.app.monitoring.Snapshot
import nl.serverhub.app.model.NotifCategory
import nl.serverhub.app.model.NotifRule
import nl.serverhub.app.serverapi.*
import nl.serverhub.app.ssh.*
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

private fun dir() = Files.createTempDirectory("sd-core").toFile()

class RecognitionTest {
    @Test fun everyBrandLogoCanBeDrawnAndEveryKnownAppIsComplete() {
        assertTrue(Brands.size > 120)
        val table = File("../shared/kotlin/nl/serverhub/app/appmanager/KnownApps.kt").readText().substringAfter("TABLE = \"\"\"").substringBefore("\"\"\"").trim().lines()
        table.forEach { l -> val f = l.split('|'); val key = f[0].split(',').first(); val m = KnownApps.match(key); assertNotNull(m, key); if ("noname" !in f.drop(5)) assertTrue(m.name.isNotBlank(), l) }
        val brands = File("../shared/resources/brands.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.substringBefore('|') }
        brands.forEach { b -> assertTrue(androidx.compose.ui.graphics.vector.addPathNodes(Brands.get(b)!!.path).isNotEmpty(), b) }
    }
    @Test fun namesAreReadable() {
        fun n(name: String, image: String, project: String = "", service: String = "") = KnownApps.containerName(name, image, project, service)
        assertEquals("Portainer", n("portainer-portainer-1", "portainer/portainer-ce:latest", "portainer", "portainer")); assertEquals("Immich", n("immich_server", "ghcr.io/immich-app/immich-server:release", "immich", "immich-server"))
        assertEquals("Mijn site", n("web-mijn-site-1", "registry.local/x:1", "web", "mijn-site")); assertEquals("Cool tool", n("cool_tool_1", "me/unknown")); assertEquals("BigApp", n("BigApp", "me/unknown")); assertEquals("PhotoPrism", n("pp", "photoprism/photoprism"))
        assertEquals("Whoami", n("alleen-lokaal", "traefik/whoami")); assertEquals("Traefik", n("t", "traefik:v3")); assertEquals("Site", n("site", "nginx:alpine", "", "site"))
        assertFalse(KnownApps.match("postgres:16")!!.web); assertEquals("Immich machine learning", KnownApps.match("ghcr.io/immich-app/immich-machine-learning")!!.name); assertNull(KnownApps.match("something-else"))
        assertEquals("debian", Brands.os("Debian GNU/Linux 12 (bookworm)")!!.key); assertEquals("ubuntu", Brands.os("Ubuntu 24.04 LTS")!!.key)
    }
    @Test fun publishedPortsOfEveryKind() {
        val p = SshParsers.published("0.0.0.0:8080->80/tcp, [::]:8080->80/tcp, 127.0.0.1:81->81/tcp, 0.0.0.0:90-92->90-92/tcp, :::9->9/udp, 6379/tcp")
        assertEquals(listOf(8080, 81, 90, 91, 92), p.map { it.port }); assertTrue(p.first { it.port == 81 }.localOnly); assertFalse(p.first { it.port == 8080 }.localOnly)
    }
    @Test fun numbersInFileNamesSortNaturally() = assertEquals(listOf("a1", "a2", "A10", "b"), listOf("b", "A10", "a2", "a1").sortedWith(NaturalOrder))
}

class ScannerTest {
    private val profile = ServerProfile(id = "p", name = "s", sshHost = "10.0.0.5", sshUser = "u")
    private class Fake(val apps: List<DiscoveredApp>) : HubBackend by noBackend() { val forwards = ArrayList<String>(); override suspend fun discover() = DiscoverResult(apps, "h", "note"); override suspend fun forward(remoteHost: String, remotePort: Int): Int { forwards += "$remoteHost:$remotePort"; return 40_000 + remotePort } }
    private fun app(port: Int, container: String = "c$port", name: String = container, brand: String = "x", local: Boolean = false, source: String = "docker") = DiscoveredApp(name, "http://10.0.0.5:$port", port, source, "img", container = container, target = "127.0.0.1:$port", localOnly = local, brand = brand)
    private fun scan(apps: List<DiscoveredApp>, open: Set<Int>, web: Map<Int, String?>): Triple<AppScanner.Report, List<AppEntry>, Fake> = runBlocking {
        val b = Fake(apps); var out = emptyList<AppEntry>(); val r = AppScanner(b, profile, { h, p, _ -> val real = if (h == "127.0.0.1") p - 40_000 else p; if (h != "127.0.0.1" && real !in open) null else if (web.containsKey(real)) WebProbe.Hit("http://$h:$p", web[real]) else null }, { _, p -> p in open }).scan { f -> val (m, n) = AppCatalog.merge(out, f); out = m; n }; Triple(r, out, b)
    }
    @Test fun oneCardPerAppEvenWithSeveralPorts() {
        val (r, a, _) = scan(listOf(app(9000, "portainer"), app(9443, "portainer"), app(8000, "portainer")), setOf(9000, 9443), mapOf(9000 to "Portainer", 9443 to "Portainer")); assertEquals(listOf("http://10.0.0.5:9000"), a.map { it.url }); assertEquals(1, r.found)
        val (_, two, _) = scan(listOf(app(1, "gitea"), app(2, "gitea")), setOf(1, 2), mapOf(1 to "Gitea", 2 to "Admin")); assertEquals(listOf("gitea", "gitea (Admin)"), two.map { it.name })
    }
    @Test fun unreachableAppsGoThroughSshAndDatabasesStayOut() {
        val (r, a, b) = scan(listOf(app(8085, local = true), app(3000), app(7777, brand = "x")), setOf(7777), mapOf(8085 to "Intern", 3000 to "Achter firewall"))
        assertEquals(setOf("127.0.0.1:8085", "127.0.0.1:3000"), a.filter { it.tunnel.isNotBlank() }.map { it.tunnel }.toSet()); assertEquals(2, r.viaTunnel); assertFalse(a.any { it.port == 7777 }, "open poort zonder website hoort er niet bij"); assertFalse("127.0.0.1:7777" in b.forwards)
    }
    @Test fun knownAppThatIsStillStartingIsListed() { val (r, a, _) = scan(listOf(app(1234, "immich")), emptySet(), emptyMap()); assertEquals(1, a.size); assertEquals(listOf("immich"), r.silent); assertEquals("", a[0].tunnel) }
    @Test fun barePortsGetTheNameOfTheWebsite() { val (_, a, _) = scan(listOf(app(8123, "", "Port 8123", "", source = "port"), app(5000, "", "Port 5000", "", source = "port")), setOf(8123, 5000), mapOf(8123 to "Home Assistant", 5000 to "Mijn dingen | start")); assertEquals(setOf("Home Assistant", "Mijn dingen"), a.map { it.name }.toSet()); assertEquals("homeassistant", a.first { it.port == 8123 }.brand) }
    @Test fun oneStuckServiceDoesNotHoldUpTheRest() = runBlocking<Unit> {
        val seen = ArrayList<Long>(); val t = System.nanoTime(); AppScanner(Fake((1..30).map { app(it) }), profile, { _, p, _ -> if (p == 7) delay(1500); WebProbe.Hit("http://x:$p", "App $p") }, { _, _ -> true }).scan { seen += (System.nanoTime() - t) / 1_000_000; 1 }
        assertEquals(30, seen.size); assertTrue(seen.sorted()[28] < 1000, "$seen")
    }
    @Test fun rescanningNeverOverwritesYourOwnChoices() {
        val mine = AppEntry(profileId = "p", name = "Mijn foto's", url = "https://10.0.0.5:2283/", source = "docker", container = "immich", category = AppCategory.FILES, favorite = true, hidden = true)
        val found = AppEntry(profileId = "p", name = "Immich", url = "http://10.0.0.5:2283", source = "docker", container = "immich", category = AppCategory.PHOTOS, brand = "immich", tunnel = "127.0.0.1:2283")
        val (m, n) = AppCatalog.merge(listOf(mine), listOf(found)); assertEquals(0, n); val x = m.single(); assertEquals("Mijn foto's", x.name); assertEquals(AppCategory.FILES, x.category); assertTrue(x.favorite && x.hidden); assertEquals("immich", x.brand); assertEquals("127.0.0.1:2283", x.tunnel)
        // andere poort na een update: zelfde kaart, nieuw adres
        val (moved, k) = AppCatalog.merge(m, listOf(found.copy(url = "http://10.0.0.5:3000", port = 3000))); assertEquals(0, k); assertEquals("http://10.0.0.5:3000", moved.single().url)
        // oude naam uit versie 1.11 wordt netter, een zelf toegevoegde app blijft zoals hij is
        val (old, _) = AppCatalog.merge(listOf(mine.copy(name = "immich-immich-server-1", container = "")), listOf(found.copy(container = "immich-immich-server-1"))); assertEquals("Immich", old.single().name)
        val own = AppEntry(profileId = "p", name = "Port 80", url = "http://10.0.0.5:2283", source = "manual"); assertEquals("", AppCatalog.merge(listOf(own), listOf(found)).first.single().tunnel)
    }
}
private fun noBackend(): HubBackend = java.lang.reflect.Proxy.newProxyInstance(HubBackend::class.java.classLoader, arrayOf(HubBackend::class.java)) { _, m, _ -> if (m.returnType == Boolean::class.javaPrimitiveType) false else error("niet verwacht: ${m.name}") } as HubBackend

class ParserTest2 {
    @Test fun stoppedAndDisabledServicesAreKept() {
        val u = "ssh.service loaded active running OpenBSD Secure Shell server\n● stuk.service loaded failed failed Broken\nweg.service not-found inactive dead weg.service\n"; val f = "ssh.service enabled enabled\nstuk.service disabled enabled\nuit.service disabled enabled\nstatisch.service static -\nx@.service disabled enabled\n"
        val s = SshParsers.mergeServices(u, f); assertEquals(listOf("stuk", "ssh", "uit"), s.map { it.name }); assertEquals("enabled", s[1].enabled); assertEquals("inactive", s[2].active)
    }
    @Test fun timersAreReadByColumn() {
        val t = "NEXT                        LEFT     LAST                        PASSED  UNIT            ACTIVATES\nWed 2026-12-23 06:12:00 UTC 5h left  Tue 2026-12-22 06:12:00 UTC 18h ago apt-daily.timer apt-daily.service\n-                           -        -                           -       nooit.timer     nooit.service\n\n2 timers listed.\n"
        val r = SshParsers.timers(t); assertEquals(2, r.size); assertEquals("apt-daily", r[0].name); assertTrue(r[0].next.startsWith("Wed 2026-12-23") && r[0].next.endsWith("(in 5h)")); assertEquals("18h ago", r[0].last); assertEquals("", r[1].next)
    }
    @Test fun processLoadIsMeasuredBetweenTwoMoments() {
        val t = "###n\n4\n###a\ncpu 100 0 100 800 0 0 0 0\n10 50 0\n11 5 5\n###b\ncpu 200 0 100 1100 0 0 0 0\n10 150 0\n11 5 5\n12 1 0\n###ps\n10 root 1.0 druk\n11 jan 2.0 stil programma\n12 jan 0.1 nieuw\n13 jan 0.0 weg\n"
        val p = SshParsers.liveProcesses(t); assertEquals("druk", p[0].name); assertEquals(100.0, p[0].cpu); assertEquals(0.0, p.first { it.pid == 11 }.cpu); assertEquals("stil programma", p.first { it.pid == 11 }.name); assertFalse(p.any { it.pid == 13 })
    }
    @Test fun bridgeTrafficIsNotCountedTwice() {
        fun net(rx: Int) = "Inter-|\n face |\n eno1: $rx 0 0 0 0 0 0 0 $rx 0\n vmbr0: $rx 0 0 0 0 0 0 0 $rx 0\n tap100i0: $rx 0 0 0 0 0 0 0 $rx 0\n lo: 9999 0 0 0 0 0 0 0 9999 0\n"
        assertEquals(1000.0, SshParsers.net(net(0), net(1000), 1.0, setOf("eno1")).rxRate); assertEquals(1000.0, SshParsers.net(net(0), net(1000), 1.0).rxRate, "zonder lijst van netwerkkaarten")
    }
    @Test fun oneShortCpuPeakIsNoAlarm() {
        fun alarms(cpu: Double, load5: Double) = AlertEvaluator.evaluate(mapOf("server" to "up"), Snapshot(1, true, system = SystemInfo(cpuPercent = cpu, cpuCount = 4, load = listOf(9.0, load5, 0.1), mem = MemInfo(10, 1, 10.0))), NotifCategory.entries.map { NotifRule(it) }).alerts.map { it.category }
        assertTrue(alarms(100.0, 0.5).isEmpty()); assertEquals(listOf(NotifCategory.CPU), alarms(100.0, 4.0))
    }
    @Test fun firewallAndDetails() {
        assertEquals(true, SshParsers.firewall("#ufw\nStatus: active\n22 ALLOW Anywhere\n")!!.active); assertEquals(false, SshParsers.firewall("#ufw\nStatus: inactive\n")!!.active); assertNull(SshParsers.firewall("")); assertEquals("", SshParsers.firewall("#none\n")!!.tool)
        val d = SshParsers.details("###cpu\n Intel(R) Core(TM) i5-8500  CPU\n###arch\nx86_64\n###machine\nTo Be Filled By O.E.M.\nNUC8i5\n###virt\nnone\n###tz\nEurope/Amsterdam\n###addr\n192.168.1.5 172.17.0.1 100.64.0.1\n###pkgs\n512\n"); assertEquals("Intel Core i5-8500 CPU", d.cpuModel); assertEquals("NUC8i5", d.machine); assertEquals("", d.virtualization); assertEquals(listOf("192.168.1.5", "100.64.0.1"), d.addresses); assertEquals(512, d.packages)
    }
    @Test fun qrCodeRoundTrip() { val s = ProfileShare(name = "Thuis é", host = "100.1.2.3", port = 2222, user = "jan", keys = listOf("ssh-ed25519 SHA256:abc")); assertEquals(s, ProfileShare.parse(s.encode())); assertNull(ProfileShare.parse("{\"url\":\"x\"}")); assertNull(ProfileShare.parse("https://example.com")); assertFalse(s.encode().contains("password"), "wachtwoord alleen als je dat kiest"); val img = qr(s.encode()); assertTrue(img.width in 21..200) }
}

class ImageUpdateTest {
    @Test fun referencesAreReadCorrectly() {
        fun r(s: String) = ImageUpdates.parse(s)?.let { "${it.registry}/${it.repository}:${it.tag}" }
        assertEquals("registry-1.docker.io/library/nginx:latest", r("nginx")); assertEquals("registry-1.docker.io/grafana/grafana:11", r("grafana/grafana:11")); assertEquals("ghcr.io/immich-app/immich-server:release", r("ghcr.io/immich-app/immich-server:release")); assertEquals("reg.lan:5000/a:1", r("reg.lan:5000/a:1")); assertNull(r("nginx@sha256:abc")); assertNull(r("sha256:abc"))
        assertEquals(mapOf("realm" to "https://a/t", "service" to "s", "scope" to "x:y:pull"), ImageUpdates.challenge("Bearer realm=\"https://a/t\",service=\"s\",scope=\"x:y:pull\"")); assertTrue(ImageUpdates.challenge("Basic realm=\"x\"").isEmpty())
    }
    @Test fun newerVersionIsFoundWithoutDownloading() = runBlocking {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); val base = "http://127.0.0.1:${s.address.port}"
        s.createContext("/token") { x -> val b = "{\"token\":\"T1\"}".toByteArray(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.use { it.write(b) } }
        s.createContext("/v2/") { x -> if (x.requestHeaders.getFirst("Authorization") != "Bearer T1") { x.responseHeaders.add("WWW-Authenticate", "Bearer realm=\"$base/token\",service=\"r\""); x.sendResponseHeaders(401, -1) } else if ("missing" in x.requestURI.path) x.sendResponseHeaders(404, -1) else { assertEquals("HEAD", x.requestMethod); x.responseHeaders.add("Docker-Content-Digest", "sha256:nieuw"); x.sendResponseHeaders(200, -1) }; x.close() }; s.start()
        val r = ImageUpdates.check(mapOf("app/a:1" to listOf("sha256:oud"), "app/b:1" to listOf("sha256:oud", "sha256:nieuw"), "missing:1" to listOf("sha256:x"), "zelfgemaakt" to emptyList())) { base }; s.stop(0)
        assertEquals(mapOf("app/a:1" to true, "app/b:1" to false, "missing:1" to null, "zelfgemaakt" to null), r)
    }
}

class VaultTest {
    private class FakeRing(var ok: Boolean = true, var corrupt: Boolean = false) : Keyring("test") { val map = HashMap<String, String>(); override fun available() = true; override fun store(secret: String): String? { if (!ok) return null; map["r"] = if (corrupt) "x$secret" else secret; return "r" }; override fun load(ref: String) = map[ref]; override fun remove(ref: String) { map.remove(ref) } }
    @Test fun theKeyMovesToTheKeyringAndBack() {
        val d = dir(); val ring = FakeRing(); val v = KeyVault(d, ring); val k = v.key().toList(); assertTrue(File(d, "master.key").exists()); v.protect(); assertTrue(v.protected); assertFalse(File(d, "master.key").exists())
        assertEquals(k, KeyVault(d, ring).key().toList()); assertFailsWith<IllegalStateException> { KeyVault(d, FakeRing()).key() }.let { assertTrue(it.message!!.contains("Unlock")) }; v.unprotect(); assertFalse(v.protected); assertEquals(k, KeyVault(d, FakeRing()).key().toList()); assertTrue(ring.map.isEmpty())
    }
    @Test fun aKeyringThatDoesNotWorkChangesNothing() { for (ring in listOf(FakeRing(ok = false), FakeRing(corrupt = true))) { val d = dir(); val v = KeyVault(d, ring); val k = v.key().toList(); assertFails { v.protect() }; assertFalse(v.protected); assertEquals(k, KeyVault(d, ring).key().toList()) } }
    @Test fun damagedSettingsFileIsKeptForRecovery() { val s = DesktopStore(dir()); File(s.dir, "profiles.json").writeText("{kapot"); assertTrue(s.profiles().isEmpty()); s.saveProfile(ServerProfile(name = "n", sshHost = "h", sshUser = "u")); assertEquals("{kapot", File(s.dir, "profiles.json.damaged").readText()) }
    @Test fun chosenThemeStaysAfterAddingAServer() { val s = DesktopStore(dir()); assertEquals("amoled", Prefs(s).theme); s.saveProfile(ServerProfile(name = "n", sshHost = "h", sshUser = "u")); assertEquals("amoled", Prefs(s).theme); val p = Prefs(s); p.accent = "blue"; p.compact = true; assertEquals("blue", Prefs(s).accent); assertTrue(Prefs(s).compact) }
    @Test fun secondStartShowsTheFirstWindow() { val d = dir(); val n = AtomicInteger(); assertTrue(SingleInstance.acquire(d) { n.incrementAndGet() }); val cp = System.getProperty("java.class.path"); val p = ProcessBuilder(System.getProperty("java.home") + "/bin/java", "-cp", cp, "-Duser.home=${d.parent}", "nl.serverhub.desktop.InstanceProbeKt", d.path).redirectErrorStream(true).start(); assertEquals("false", p.inputStream.bufferedReader().readText().trim().lines().last()); assertEquals(1, n.get()) }
}

class TerminalSelectionTest {
    private fun vt(text: String) = Vt(20, 4).also { it.feed(text) }.snapshot().let { it.scrollback + it.screen }
    @Test fun selectionInBothDirections() {
        val rows = vt("hallo wereld\r\ntweede regel\r\n"); assertEquals("wereld\ntweede", selectedText(rows, TermSel(0, 6, 1, 5))); assertEquals("wereld\ntweede", selectedText(rows, TermSel(1, 5, 0, 6))); assertEquals("hallo", selectedText(rows, TermSel(0, 0, 0, 4)))
    }
    @Test fun doubleClickTakesAWholePath() { val rows = vt("ls /var/log/a.txt ok\r\n"); assertEquals("/var/log/a.txt", rows[0].let { r -> val w = wordAt(r, 8); selectedText(rows, TermSel(0, w.first, 0, w.last)) }) }
}

class OriginCheckTest {
    @Test fun keyFileMayBeTypedLikeInATerminal() { assertEquals("/home/a/.ssh/id_ed25519", keyPath(" ~/.ssh/id_ed25519 ", "/home/a")); assertEquals("/x/~y", keyPath("/x/~y", "/home/a")); assertEquals("~bob/k", keyPath("~bob/k", "/home/a")) }
    @Test fun onlyFilesBuiltByGitHubAreAccepted() = runBlocking {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); s.createContext("/") { x -> val p = x.requestURI.path; val b = (if (p.endsWith("goed")) "{\"attestations\":[{\"bundle\":{}}]}" else "{\"attestations\":[]}").toByteArray(); val code = if (p.endsWith("weg")) 404 else if (p.endsWith("druk")) 429 else 200; x.sendResponseHeaders(code, b.size.toLong()); x.responseBody.use { it.write(b) } }; s.start(); val api = "http://127.0.0.1:${s.address.port}/sha256:"
        assertTrue(Updates.builtByGitHub("goed", api)); assertFalse(Updates.builtByGitHub("leeg", api)); assertFalse(Updates.builtByGitHub("weg", api)); assertFails { Updates.builtByGitHub("druk", api) }; s.stop(0)
    }
    @Test fun releaseNotesAreReadable() = assertEquals("Nieuw\n• Sneller\n• Logo's", plainNotes("## Nieuw\n- **Sneller**\n- Logo's\n`curl -fsSL https://x/install.sh | bash`\n"))

    /** Een nieuwe map verscheen niet als de lijst op dat moment al aan het verversen was. */
    @Test fun aChangeDuringARefreshIsShownAfterwards() = kotlinx.coroutines.runBlocking {
        var server = "oud"; var reads = 0
        val l = nl.serverhub.ui.Loader(this) { reads++; val v = server; kotlinx.coroutines.delay(50); v }
        l.reload(); kotlinx.coroutines.delay(10); server = "nieuw"; l.reload(true); l.reload(true); kotlinx.coroutines.delay(200)
        assertEquals("nieuw", l.state.orNull); assertEquals(2, reads); l.reload(true); kotlinx.coroutines.delay(10); l.poll(); kotlinx.coroutines.delay(150); assertEquals(3, reads)
    }
    @Test fun consoleUsesSudoOnlyWhenNeededAndQuotesTheName() { val c = nl.serverhub.ui.consoleCommand("a b"); assertTrue("sudo docker" in c && "'a b'" in c, c) }

    /** Telefoons slaan een staande foto liggend op, met een aantekening (EXIF) erbij. */
    @Test fun uprightPhoto() {
        val pic = java.awt.image.BufferedImage(80, 40, java.awt.image.BufferedImage.TYPE_INT_RGB); for (y in 0 until 40) for (x in 0 until 40) pic.setRGB(x, y, 0xFF0000)   // links rood
        val jpg = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(pic, "jpg", it) }.toByteArray()
        val exif = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, 34) + "Exif\u0000\u0000MM\u0000*".toByteArray() + byteArrayOf(0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0)
        val img = decodePhoto(jpg.copyOfRange(0, 2) + exif + jpg.copyOfRange(2, jpg.size)); assertEquals(40 to 80, img.width to img.height)
        val px = IntArray(40 * 80).also { img.readPixels(it) }; fun red(x: Int, y: Int) = (px[y * 40 + x] shr 16) and 255
        assertTrue(red(20, 10) > 200 && red(20, 70) < 50, "wat links was hoort nu boven te staan"); assertTrue("cannot be shown" in assertFailsWith<IllegalStateException> { decodePhoto("geen foto".toByteArray()) }.message!!)
    }
}
