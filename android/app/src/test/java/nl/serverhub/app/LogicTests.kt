package nl.serverhub.app

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import nl.serverhub.app.appmanager.AppCatalog
import nl.serverhub.app.backup.ConfigSnapshot
import nl.serverhub.app.backup.HubConfigBackup
import nl.serverhub.app.browser.TabManager
import nl.serverhub.app.model.*
import nl.serverhub.app.monitoring.AlertEvaluator
import nl.serverhub.app.monitoring.Snapshot
import nl.serverhub.app.serverapi.*
import nl.serverhub.app.settings.ProfileUtil
import nl.serverhub.app.ssh.SshParsers
import nl.serverhub.app.storage.HubJson
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class ProfileUtilTest {
    @Test fun buildsUrls() {
        assertEquals("https://192.168.1.5:8443", ProfileUtil.buildApiUrl("192.168.1.5", "8443", true))
        assertEquals("http://host:80", ProfileUtil.buildApiUrl("host", "80", false))
        assertEquals("https://hub.example.com", ProfileUtil.buildApiUrl("https://hub.example.com/", "", false))
        assertEquals("http://h:9000", ProfileUtil.buildApiUrl("http://h:9000", "8443", true))
        assertNull(ProfileUtil.buildApiUrl("", "1", true)); assertNull(ProfileUtil.buildApiUrl("a b", "1", true)); assertNull(ProfileUtil.buildApiUrl("h", "70000", true))
    }
    @Test fun splits() { assertEquals(Triple("h", "8443", true), ProfileUtil.splitApiUrl("https://h:8443")); assertEquals(Triple("h", "", false), ProfileUtil.splitApiUrl("http://h")) }
    @Test fun pairing() {
        val p = ProfileUtil.parsePairing("""{"v":1,"name":"S","url":"https://a:1","token":"t","pin":"AA"}""")
        assertEquals("t", p?.token); assertNull(ProfileUtil.parsePairing("garbage")); assertNull(ProfileUtil.parsePairing("""{"url":"ftp://x","token":"t"}"""))
    }
}

class AlertEvaluatorTest {
    private val rules = nl.serverhub.app.storage.HubStore.defaultRules()
    private fun sys(cpu: Double = 10.0, ram: Double = 10.0, disk: Double = 10.0) = SystemInfo(cpuPercent = cpu, mem = MemInfo(100, 10, ram), disks = listOf(DiskInfo("/", 100, 10, disk)))
    @Test fun offlineOnlyOnTransition() {
        val down = Snapshot(serverReachable = false, error = "x")
        // één gemiste meting is nog geen storing; de tweede wel, en daarna blijft het stil
        val r0 = AlertEvaluator.evaluate(emptyMap(), down, rules); assertTrue(r0.alerts.isEmpty())
        assertTrue(AlertEvaluator.evaluate(r0.newState, Snapshot(serverReachable = true, system = sys()), rules).alerts.isEmpty())
        val r1 = AlertEvaluator.evaluate(r0.newState, down, rules); assertEquals("Server offline", r1.alerts.single().title); assertEquals(NotifCategory.SERVER, r1.alerts[0].category)
        assertEquals(0, AlertEvaluator.evaluate(r1.newState, down, rules).alerts.size)
        val up = AlertEvaluator.evaluate(r1.newState, Snapshot(serverReachable = true, system = sys()), rules)
        assertEquals("Server back online", up.alerts.single().title)
    }
    @Test fun thresholdsAlertOnce() {
        val hot = Snapshot(serverReachable = true, system = sys(cpu = 95.0, disk = 97.0))
        val r = AlertEvaluator.evaluate(emptyMap(), hot, rules); assertEquals(setOf(NotifCategory.CPU, NotifCategory.DISK), r.alerts.map { it.category }.toSet())
        assertTrue(AlertEvaluator.evaluate(r.newState, hot, rules).alerts.isEmpty())
        val cool = AlertEvaluator.evaluate(r.newState, Snapshot(serverReachable = true, system = sys()), rules); assertTrue(cool.alerts.isEmpty())
        assertEquals(1, AlertEvaluator.evaluate(cool.newState, hot, rules).alerts.count { it.category == NotifCategory.CPU })
    }
    @Test fun noRepeatedMessagesAroundTheLimitOrAfterInstalling() {
        val limit = rules.first { it.category == NotifCategory.DISK }.threshold.toDouble()
        fun at(d: Double) = Snapshot(serverReachable = true, system = sys(disk = d))
        var st = AlertEvaluator.evaluate(emptyMap(), at(limit), rules).also { assertEquals(1, it.alerts.size) }.newState
        listOf(limit - 0.5, limit + 0.1, limit - 1, limit).forEach { d -> val r = AlertEvaluator.evaluate(st, at(d), rules); assertTrue("$d", r.alerts.isEmpty()); st = r.newState }
        st = AlertEvaluator.evaluate(st, at(limit - 5), rules).newState; assertEquals("na echt opruimen telt het opnieuw", 1, AlertEvaluator.evaluate(st, at(limit), rules).alerts.size)
        fun upd(n: Int, sec: Int) = Snapshot(serverReachable = true, updates = UpdatesInfo(n, emptyList(), 0.0, sec))
        val u = AlertEvaluator.evaluate(emptyMap(), upd(9, 4), rules); assertEquals(1, u.alerts.size)
        val less = AlertEvaluator.evaluate(u.newState, upd(5, 2), rules); assertTrue(less.alerts.isEmpty())
        assertTrue(AlertEvaluator.evaluate(less.newState, upd(8, 2), rules).alerts.isEmpty()); assertEquals(1, AlertEvaluator.evaluate(less.newState, upd(6, 3), rules).alerts.size)
    }
    @Test fun disabledAndCustomThreshold() {
        val r = rules.map { if (it.category == NotifCategory.CPU) it.copy(enabled = false) else if (it.category == NotifCategory.RAM) it.copy(threshold = 50) else it }
        val res = AlertEvaluator.evaluate(emptyMap(), Snapshot(serverReachable = true, system = sys(cpu = 99.0, ram = 60.0)), r)
        assertEquals(listOf(NotifCategory.RAM), res.alerts.map { it.category })
    }
    @Test fun dockerStopAndBackupFail() {
        fun c(state: String) = DockerOverview(true, "", listOf(ContainerInfo("1", "web", "img", state)))
        val s1 = AlertEvaluator.evaluate(emptyMap(), Snapshot(serverReachable = true, system = sys(), docker = c("running")), rules)
        val s2 = AlertEvaluator.evaluate(s1.newState, Snapshot(serverReachable = true, system = sys(), docker = c("exited")), rules)
        assertEquals(NotifCategory.DOCKER, s2.alerts.single().category)
        val b = BackupOverview(status = BackupStatus("failed", lastRun = 5.0))
        val b1 = AlertEvaluator.evaluate(emptyMap(), Snapshot(serverReachable = true, backup = b), rules); assertEquals(NotifCategory.BACKUP, b1.alerts.single().category)
        assertTrue(AlertEvaluator.evaluate(b1.newState, Snapshot(serverReachable = true, backup = b), rules).alerts.isEmpty())
    }
    @Test fun appHealth() {
        val a = Snapshot(serverReachable = true, appHealth = mapOf("a" to true), appNames = mapOf("a" to "Immich"))
        val s1 = AlertEvaluator.evaluate(emptyMap(), a, rules)
        val s2 = AlertEvaluator.evaluate(s1.newState, a.copy(appHealth = mapOf("a" to false)), rules); assertTrue(s2.alerts.single().title.contains("Immich"))
    }
}

class AppCatalogTest {
    private fun app(n: String, cat: AppCategory = AppCategory.OTHER, fav: Boolean = false, hidden: Boolean = false, url: String = "http://h/$n") = AppEntry(profileId = "p", name = n, url = url, category = cat, favorite = fav, hidden = hidden)
    @Test fun filterSort() {
        val l = listOf(app("Immich", AppCategory.PHOTOS, true), app("n8n", AppCategory.AUTOMATION), app("Secret", hidden = true))
        assertEquals(2, AppCatalog.filter(l, "", null, false, false).size); assertEquals(3, AppCatalog.filter(l, "", null, false, true).size)
        assertEquals(listOf("Immich"), AppCatalog.filter(l, "imm", null, false, false).map { it.name }); assertEquals(listOf("Immich"), AppCatalog.filter(l, "", null, true, false).map { it.name })
        assertEquals(listOf("n8n"), AppCatalog.filter(l, "", AppCategory.AUTOMATION, false, false).map { it.name })
        assertEquals(listOf("Immich", "n8n"), AppCatalog.sort(l.take(2).reversed(), AppCatalog.Sort.NAME).map { it.name })
    }
    @Test fun mergeDedupesAndExportImport() {
        val (m, added) = AppCatalog.merge(listOf(app("a")), listOf(app("a2", url = "http://h/a/"), app("b"))); assertEquals(1, added); assertEquals(2, m.size)
        val back = AppCatalog.import(AppCatalog.export(m), "other"); assertEquals(2, back.size); assertTrue(back.all { it.profileId == "other" }); assertNotEquals(m[0].id, back[0].id)
    }
    @Test fun fromDiscoveredUsesServerPortOnly() {
        val e = AppCatalog.fromDiscovered(DiscoveredApp("Immich", "http://h:2283", 2283, "docker", "img", "", "", "PHOTOS"), "p")
        assertEquals(AppCategory.PHOTOS, e.category); assertEquals(2283, e.port)
    }
    @Test fun validate() { assertNull(AppCatalog.validateUrl("https://a.b")); assertNotNull(AppCatalog.validateUrl("a.b")); assertNotNull(AppCatalog.validateUrl("javascript:alert(1)")) }
    @Test fun healthUrl() { assertEquals("http://h:1/api/ping", app("x", url = "http://h:1/").copy(healthPath = "/api/ping").healthUrl()) }
}

class BackupCodecTest {
    private fun snap() = ConfigSnapshot(settings = AppSettings(), profiles = listOf(ServerProfile(name = "S", sshHost = "1.2.3.4")), apps = emptyList(), widgets = emptyList(), notifRules = emptyList(), secrets = mapOf("k" to "geheim"))
    @Test fun plainHasNoSecrets() { val t = HubConfigBackup.encode(snap(), null); assertFalse(t.contains("geheim")); assertEquals("S", HubConfigBackup.decode(t, null).profiles[0].name) }
    @Test fun encryptedRoundTrip() {
        val t = HubConfigBackup.encode(snap(), "wachtwoord".toCharArray()); assertFalse(t.contains("geheim")); assertTrue(HubConfigBackup.isEncrypted(t))
        assertEquals("geheim", HubConfigBackup.decode(t, "wachtwoord".toCharArray()).secrets["k"])
    }
    @Test fun wrongPasswordFails() {
        val t = HubConfigBackup.encode(snap(), "a".toCharArray())
        assertThrows(IllegalArgumentException::class.java) { HubConfigBackup.decode(t, "b".toCharArray()) }
        assertThrows(IllegalArgumentException::class.java) { HubConfigBackup.decode(t, null) }
        assertThrows(IllegalArgumentException::class.java) { HubConfigBackup.decode("{niet json", null) }
    }
}

class SshParsersTest {
    private val script = """
###host
srv
###os
Debian GNU/Linux 12 (bookworm)
###kernel
6.1.0
###uptime
90061.5
###load
0.10 0.20 0.30 1/200 123
###ncpu
4
###t1
100.00
###cpu1
cpu  100 0 100 800 0 0 0 0 0 0
###net1
Inter-|   Receive
 eth0: 1000 10 0 0 0 0 0 0 2000 10 0 0 0 0 0 0
    lo: 5000 1 0 0 0 0 0 0 5000 1 0 0 0 0 0 0
###t2
100.50
###cpu2
cpu  200 0 200 1000 0 0 0 0 0 0
###net2
Inter-|   Receive
 eth0: 2000 20 0 0 0 0 0 0 4000 20 0 0 0 0 0 0
    lo: 9000 1 0 0 0 0 0 0 9000 1 0 0 0 0 0 0
###mem
MemTotal:        1000 kB
MemAvailable:     250 kB
SwapTotal:        200 kB
SwapFree:         100 kB
###disk
Filesystem     1-blocks    Used Available Capacity Mounted on
/dev/sda1      1000      500      500      50% /
tmpfs          100       1        99       1% /run
/dev/sda1      1000      500      500      50% /var/lib/docker
###temp
45000
###svc
23
###end
"""
    @Test fun systemParsing() {
        val s = SshParsers.system(script, 2, 3)
        assertEquals("srv", s.hostname); assertEquals(90061L, s.uptimeS); assertEquals(4, s.cpuCount)
        assertEquals(50.0, s.cpuPercent, 0.1)               // dt=400, idle-delta=200
        assertEquals(75.0, s.mem.percent, 0.01); assertEquals(50.0, s.swap.percent, 0.01)
        assertEquals(1, s.disks.size); assertEquals("/", s.disks[0].mount); assertEquals(50.0, s.disks[0].percent, 0.01)
        assertEquals(2000.0, s.net.rxRate, 0.1); assertEquals(4000.0, s.net.txRate, 0.1)   // lo wordt genegeerd
        assertEquals(45.0, s.temperatureC!!, 0.01); assertEquals(23, s.servicesRunning); assertEquals(2, s.dockerRunning)
        assertEquals(0.1, s.load[0], 0.001)
    }
    @Test fun docker() {
        val j = """{"ID":"abc","Names":"web","Image":"nginx","State":"running","Status":"Up 2 hours","Ports":"0.0.0.0:8080->80/tcp, :::8080->80/tcp, 0.0.0.0:8443->443/tcp"}"""
        val c = SshParsers.dockerPs(j + "\nongeldig").single(); assertEquals("web", c.name); assertEquals("running", c.state)
        assertEquals(listOf(8080, 8443), SshParsers.hostPorts(c.ports)); assertTrue(SshParsers.hostPorts("80/tcp").isEmpty())
    }
    @Test fun servicesProcessesApt() {
        val sv = SshParsers.services("ssh.service loaded active running OpenBSD Secure Shell server\n● foo.service loaded failed failed Foo\nx.timer loaded active waiting t")
        assertEquals(listOf("ssh", "foo"), sv.map { it.name }); assertEquals("failed", sv[1].active); assertEquals("OpenBSD Secure Shell server", sv[0].description)
        assertEquals("nginx", SshParsers.processes("  PID USER %CPU %MEM COMMAND\n 12 www 5.5 1.0 nginx").single().name)
        val a = SshParsers.apt("Listing...\nopenssl/stable-security 3.0.2 amd64 [upgradable from: 3.0.1]\nvim/stable 9.0 amd64 [upgradable from: 8]"); assertEquals(2, a.packages.size); assertEquals(1, a.security)
        assertEquals(1, SshParsers.listening("LISTEN 0 4096 0.0.0.0:8080 0.0.0.0:* users:((\"x\",pid=1,fd=3))\nLISTEN 0 1 127.0.0.1:5432 0.0.0.0:*").size)
    }
    @Test fun safeJoinBlocksEscape() {
        assertEquals("/home/u/a/b", SshParsers.safeJoin("/home/u", "a/./b")); assertEquals("/home/u", SshParsers.safeJoin("/home/u/", ""))
        assertNull(SshParsers.safeJoin("/home/u", "../etc")); assertNull(SshParsers.safeJoin("/home/u", "a/../../x")); assertEquals("/home/u/b", SshParsers.safeJoin("/home/u", "a/../b"))
    }
    @Test fun shellQuoting() { assertEquals("'a'\\''b; rm -rf /'", SshParsers.shq("a'b; rm -rf /")); assertTrue(SshParsers.validName("my-svc@1.service")); assertFalse(SshParsers.validName("a; reboot")) }
}

class HubApiTest {
    @Test fun authHeaderAndParsing() = runBlocking {
        val srv = MockWebServer(); srv.enqueue(MockResponse().setBody("""{"hostname":"h","cpu_percent":12.5,"uptime_s":5,"mem":{"total":10,"used":5,"percent":50.0},"extra":"x"}""")); srv.start()
        val s = HubApi(srv.url("/").toString(), "TOK", OkHttpClient()).system()
        assertEquals("Bearer TOK", srv.takeRequest().getHeader("Authorization")); assertEquals(12.5, s.cpuPercent, 0.001); assertEquals(50.0, s.mem.percent, 0.001); srv.shutdown()
    }
    @Test fun errorsAreMapped() = runBlocking {
        val srv = MockWebServer(); srv.enqueue(MockResponse().setResponseCode(401)); srv.enqueue(MockResponse().setResponseCode(403).setBody("""{"detail":"nee"}""")); srv.start()
        val api = HubApi(srv.url("/").toString(), "x", OkHttpClient())
        assertEquals(401, (runCatching { api.system() }.exceptionOrNull() as ApiException).code); assertEquals(403, (runCatching { api.docker() }.exceptionOrNull() as ApiException).code)
        srv.shutdown()
        val off = runCatching { api.system() }.exceptionOrNull() as ApiException; assertEquals(-1, off.code)
    }
}

class MiscTest {
    @Test fun urlNormalizeDefaultsToHttps() { assertEquals("https://a.nl", TabManager.normalize("a.nl")); assertEquals("http://1.2.3.4:8080", TabManager.normalize("http://1.2.3.4:8080")); assertEquals("about:blank", TabManager.normalize(" ")) }
    @Test fun homeAddressesUseHttpUnlessTheyAreKnownToBeSecure() {
        assertEquals("http://192.168.1.10:8080", TabManager.normalize("192.168.1.10:8080")); assertEquals("http://100.101.1.2/x", TabManager.normalize("100.101.1.2/x")); assertEquals("http://nas", TabManager.normalize("nas")); assertEquals("http://nas.local", TabManager.normalize("nas.local"))
        assertEquals("https://192.168.1.10:8006", TabManager.normalize("192.168.1.10:8006")); assertEquals("https://100.200.1.2", TabManager.normalize("100.200.1.2")); assertEquals("https://8.8.8.8", TabManager.normalize("8.8.8.8"))
    }
    @Test fun jsonDefaultsSurviveUnknownKeys() { val p = HubJson.decodeFromString(ServerProfile.serializer(), """{"name":"x","futureField":1}"""); assertEquals(Backend.SSH, p.backend) }
}

class WebTitleTest {
    @Test fun titleExtraction() {
        assertEquals("Immich", nl.serverhub.app.appmanager.WebProbe.title("<html><head><TITLE>\n  Immich \n</title>"))
        assertNull(nl.serverhub.app.appmanager.WebProbe.title("<html>geen titel</html>"))
    }
}

/** Toetsenborden die een woord eerst opbouwen: er mag geen letter dubbel of kwijt raken. */
class ComposedTextTest {
    private fun typed(f: nl.serverhub.app.ssh.ComposedText.() -> Unit): String { val b = StringBuilder(); nl.serverhub.app.ssh.ComposedText({ b.append(it) }, { n -> repeat(n) { b.setLength(b.offsetByCodePoints(b.length, -1)) } }).f(); return b.toString() }
    @Test fun letterByLetter() = assertEquals("ls -la ", typed { compose("l"); compose("ls"); commit("ls "); compose("-"); compose("-l"); compose("-la"); commit("-la ") })
    @Test fun correctionReplacesOnlyTheDifference() {
        assertEquals("docker ps", typed { compose("dokcer"); commit("docker"); commit(" "); compose("p"); compose("ps"); finish() })
        val sent = ArrayList<String>(); var erased = 0; nl.serverhub.app.ssh.ComposedText({ sent += it }, { erased += it }).run { compose("hal"); compose("hallo"); commit("hallo") }; assertEquals(listOf("hal", "lo"), sent); assertEquals(0, erased)
    }
    @Test fun finishKeepsTheTextAndStartsFresh() = assertEquals("topq", typed { compose("top"); finish(); compose("q"); finish() })
    @Test fun wordCanBeRemovedAgain() = assertEquals("", typed { compose("exit"); compose("exi"); compose("") })
    @Test fun emojiCountsAsOneCharacter() = assertEquals("a\uD83D\uDE80", typed { compose("a\uD83D\uDE00"); compose("a\uD83D\uDE80"); finish() })
}

class ThemeTest {
    @Test fun oldChoicesStillWork() {
        assertEquals(nl.serverhub.ui.ThemeId.AMOLED, nl.serverhub.app.ui.themeOf(ThemeMode.SYSTEM, true)); assertEquals(nl.serverhub.ui.ThemeId.LIGHT, nl.serverhub.app.ui.themeOf(ThemeMode.SYSTEM, false))
        assertEquals(nl.serverhub.ui.ThemeId.PAPER, nl.serverhub.app.ui.themeOf(ThemeMode.CLAUDE_LIGHT, true)); ThemeMode.values().forEach { nl.serverhub.app.ui.themeOf(it, true) }
    }
    private fun linear(v: Float): Double = if (v > 0.04045f) Math.pow((v + 0.055) / 1.055, 2.4) else v / 12.92
    private fun lum(c: androidx.compose.ui.graphics.Color): Double = 0.2126 * linear(c.red) + 0.7152 * linear(c.green) + 0.0722 * linear(c.blue)
    private fun ratio(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }
    /** Leesbaarheid: gewone tekst minstens 4,5:1 en de accentkleur minstens 3:1 op de kaarten, in elk thema met elke kleur. */
    @Test fun everyThemeAndAccentIsReadable() {
        val bad = ArrayList<String>()
        for (t in nl.serverhub.ui.ThemeId.entries) for (hex in nl.serverhub.ui.ACCENTS.keys.map { nl.serverhub.app.ui.hexOf(it) } + listOf("FFFF00", "000080", "FFFFFF", "000000")) {
            val c = nl.serverhub.ui.deckColors(t, nl.serverhub.app.ui.accentOn(hex, t))
            for ((n, r) in listOf("text" to ratio(c.text, c.card) / 4.5, "muted" to ratio(c.muted, c.cardHover) / 4.5, "faint" to ratio(c.faint, c.cardHover) / 4.49, "accent" to ratio(c.accent, c.card) / 3.0, "accentText" to ratio(c.accentText, c.card) / 4.5, "onAccent" to ratio(c.onAccent, c.accent) / 4.5)) if (r < 1.0) bad += "${t.key}/$hex/$n ${"%.2f".format(r)}"
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}

/** Werkt een app met een eigen controleadres? */
class HealthPathTest {
    @Test fun ownAddressDecides() = runBlocking {
        MockWebServer().use { s -> s.dispatcher = object : okhttp3.mockwebserver.Dispatcher() { override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) = MockResponse().setResponseCode(when (request.path) { "/api/ok" -> 200; "/login" -> 401; "/kapot" -> 503; else -> 404 }) }; s.start()
            fun a(id: String, path: String) = AppEntry(id = id, profileId = "p", name = id, url = "http://127.0.0.1:${s.port}/", healthPath = path)
            assertEquals(mapOf("ok" to true, "login" to true, "down" to false, "missing" to false, "plain" to true), nl.serverhub.app.appmanager.AppHealth.check(listOf(a("ok", "/api/ok"), a("login", "login"), a("down", "/kapot"), a("missing", "/nee"), a("plain", "")), null, true))
        }
    }
}

class StorageParsersTest {
    @Test fun lsblkTree() {
        val j = """{"blockdevices":[{"name":"sda","size":"500107862016","type":"disk","model":"Samsung SSD ","fstype":null,"mountpoints":[null],"rota":false,"children":[{"name":"sda1","size":"1000","type":"part","fstype":"ext4","mountpoints":["/"],"rota":false}]},{"name":"loop0","type":"loop","size":"1"}]}"""
        val d = SshParsers.lsblk(j); assertEquals(2, d.size); assertEquals(0, d[0].depth); assertEquals("Samsung SSD", d[0].model); assertEquals(false, d[0].rotational)
        assertEquals(1, d[1].depth); assertEquals("/", d[1].mountpoint); assertEquals(500107862016L, d[0].size)
    }
    @Test fun dfAllFiltersPseudoAndDupes() {
        val t = "Filesystem Type 1-blocks Used Available Capacity Mounted on\n/dev/sda1 ext4 1000 400 600 40% /\ntmpfs tmpfs 100 1 99 1% /run\n/dev/sda1 ext4 1000 400 600 40% /var/lib/docker/x\nnas:/vol nfs4 2000 1000 1000 50% /mnt/nas share\noverlay overlay 1000 1 1 1% /var/lib/docker/overlay2/a"
        val f = SshParsers.dfAll(t); assertEquals(listOf("/", "/mnt/nas share"), f.map { it.mount }); assertEquals(50.0, f[1].percent, 0.01)
    }
    @Test fun dockerDfAndDu() {
        assertEquals("Images", SshParsers.dockerDf("""{"Type":"Images","TotalCount":"5","Size":"2GB","Reclaimable":"1GB (50%)"}""").single().type)
        val u = SshParsers.du("10\t/var/a\n500\t/var/b\n600\t/var\n", "/var"); assertEquals(listOf("/var/b", "/var/a"), u.map { it.path })
    }
}

class UpdaterTest {
    @Test fun parseAndCompare() {
        val i = nl.serverhub.app.update.Updater.parse("""{"versionCode":3,"versionName":"1.2","apk":"output/a.apk","sha256":"ab"}""")!!
        assertTrue(nl.serverhub.app.update.Updater.isNewer(i, 2)); assertFalse(nl.serverhub.app.update.Updater.isNewer(i, 3))
        assertNull(nl.serverhub.app.update.Updater.parse("kapot"))
    }
}

class HistoryMathTest {
    private fun s(t: Long, up: Boolean) = nl.serverhub.app.serverapi.MetricSample(t, up, cpu = if (up) 10.0 else 0.0)
    @Test fun segmentsAndUptime() {
        val m = 60_000L
        val l = listOf(s(0, true), s(m, true), s(2 * m, false), s(3 * m, false), s(4 * m, true), s(5 * m, true))
        val seg = nl.serverhub.app.monitoring.HistoryMath.segments(l); assertEquals(listOf(true, false, true), seg.map { it.up })
        val up = nl.serverhub.app.monitoring.HistoryMath.uptimePercent(l)!!; assertTrue(up in 55.0..65.0)
        assertNull(nl.serverhub.app.monitoring.HistoryMath.uptimePercent(emptyList()))
    }
    @Test fun bigGapIsNotCountedAsDowntime() {
        val l = listOf(s(0, true), s(1 * 60_000L, true), s(5 * 3600_000L, true), s(5 * 3600_000L + 60_000L, true))
        assertEquals(100.0, nl.serverhub.app.monitoring.HistoryMath.uptimePercent(l)!!, 0.001); assertEquals(2, nl.serverhub.app.monitoring.HistoryMath.segments(l).size)
    }
    @Test fun downsampleAndNearest() {
        val l = (0 until 1000).map { s(it * 1000L, true) }
        assertEquals(120, nl.serverhub.app.monitoring.HistoryMath.downsample(l, 120).size); assertEquals(5, nl.serverhub.app.monitoring.HistoryMath.downsample(l.take(5), 120).size)
        assertEquals(3000L, nl.serverhub.app.monitoring.HistoryMath.nearest(l, 3100)!!.t)
    }
    @Test fun aptAndImageParsing() {
        val a = SshParsers.aptDetailed("openssl/stable-security 3.0.2 amd64 [upgradable from: 3.0.1]\nvim/stable 9.0 amd64 [upgradable from: 8.9]")
        assertEquals("3.0.1", a[0].from); assertEquals("3.0.2", a[0].to); assertTrue(a[0].security); assertFalse(a[1].security)
        assertEquals("nginx" to "1.25", SshParsers.splitImage("nginx:1.25")); assertEquals("nginx" to "latest", SshParsers.splitImage("nginx"))
        assertEquals("localhost:5000/app" to "2", SshParsers.splitImage("localhost:5000/app:2")); assertEquals("reg:5000/app" to "latest", SshParsers.splitImage("reg:5000/app"))
    }
}

class AppMatchTest {
    @Test fun matchesContainerByPublishedPort() {
        val cs = listOf(nl.serverhub.app.serverapi.ContainerInfo("1", "a", "i", "running", "Up", "0.0.0.0:8080->80/tcp"), nl.serverhub.app.serverapi.ContainerInfo("2", "b", "i", "exited", "", "0.0.0.0:2283->2283/tcp"))
        assertEquals("b", nl.serverhub.app.dashboard.AppMatch.container(AppEntry(profileId = "p", name = "x", url = "http://h:2283"), cs)?.name)
        assertEquals("a", nl.serverhub.app.dashboard.AppMatch.container(AppEntry(profileId = "p", name = "x", url = "http://h/", port = 8080), cs)?.name)
        assertNull(nl.serverhub.app.dashboard.AppMatch.container(AppEntry(profileId = "p", name = "x", url = "http://h:9999"), cs))
        assertEquals("APP:app1", WidgetConfig(WidgetType.APP, appId = "app1").key)
    }
}

class SshCooldownTest {
    @Test fun failedConnectionIsNotRetriedInParallel() = kotlinx.coroutines.runBlocking<Unit> {
        var attempts = 0
        val e = nl.serverhub.app.ssh.SshExec({ attempts++; nl.serverhub.app.ssh.SshTarget("127.0.0.1", 1, "u", "p", null, null, "t") }, { emptyList<KnownHost>() }, { _: KnownHost -> })
        val results = (1..6).map { async(kotlinx.coroutines.Dispatchers.Default) { runCatching { e.run("true") } } }.map { it.await() }
        assertTrue(results.all { it.isFailure }); assertEquals("alleen één echte verbindingspoging", 1, attempts)
    }
}

class UpdaterSourceTest {
    @Test fun oldSettingsAreMigrated() {
        assertEquals("Sjefke123/ServerDeck", nl.serverhub.app.update.Updater.normalizeRepo("sjefke123/homepage"))
        assertEquals("eigen/fork", nl.serverhub.app.update.Updater.normalizeRepo(" eigen/fork "))
        assertEquals("main", nl.serverhub.app.update.Updater.normalizeBranch("claude/zealous-goodall-aucvhu")); assertEquals("dev", nl.serverhub.app.update.Updater.normalizeBranch("dev"))
    }
}

class IconLinksTest {
    private val base = "http://100.1.2.3:2283/web/"
    @Test fun prefersAppleTouchThenLargestAndSkipsSvg() {
        val html = """<html><head>
            <link rel="icon" href="/fav.ico">
            <link rel="icon" type="image/svg+xml" href="/logo.svg">
            <link rel="shortcut icon" sizes="32x32" href="icon-32.png">
            <link href='/apple-touch-icon.png' rel='apple-touch-icon' sizes="180x180">
            </head>"""
        val c = nl.serverhub.app.appmanager.IconLinks.candidates(html, base)
        assertEquals("http://100.1.2.3:2283/apple-touch-icon.png", c[0]); assertTrue(c.none { it.endsWith(".svg") })
        assertTrue(c.contains("http://100.1.2.3:2283/web/icon-32.png")); assertTrue(c.contains("http://100.1.2.3:2283/favicon.ico"))
    }
    @Test fun fallsBackToDefaultLocationsWithoutLinks() {
        val c = nl.serverhub.app.appmanager.IconLinks.candidates("<html></html>", base)
        assertEquals(listOf("http://100.1.2.3:2283/apple-touch-icon.png", "http://100.1.2.3:2283/favicon.ico"), c)
    }
}

class GroupingTest {
    @Test fun composeProjectFromLabels() {
        assertEquals("immich", SshParsers.composeProject("com.docker.compose.config-hash=abc,com.docker.compose.project=immich,com.docker.compose.service=server"))
        assertEquals("", SshParsers.composeProject("maintainer=x")); assertEquals("a b", SshParsers.composeProject("com.docker.compose.project=a b"))
        val c = SshParsers.dockerPs("""{"ID":"1","Names":"immich_server","Image":"i","State":"running","Status":"Up","Ports":"","Labels":"com.docker.compose.project=immich"}""").single()
        assertEquals("immich", c.project)
    }
    @Test fun discoveryAssignsGroupAndMergeFillsMissingGroup() {
        val d = DiscoveredApp("Immich", "http://h:2283", 2283, "docker", "img", "", "", "PHOTOS", group = "immich")
        assertEquals("immich", AppCatalog.fromDiscovered(d, "p").group)
        val old = AppEntry(profileId = "p", name = "Immich", url = "http://h:2283")
        val (m, added) = AppCatalog.merge(listOf(old), listOf(AppCatalog.fromDiscovered(d, "p")))
        assertEquals(0, added); assertEquals("immich", m.single().group)
        val own = old.copy(group = "Photos"); assertEquals("Photos", AppCatalog.merge(listOf(own), listOf(AppCatalog.fromDiscovered(d, "p"))).first.single().group)
    }
}

class KnownAppsTest {
    @Test fun categorizesPopularApps() {
        fun cat(s: String) = nl.serverhub.app.appmanager.KnownApps.match(s)?.category
        assertEquals(AppCategory.MEDIA, cat("deluan/navidrome:0.64.2")); assertEquals(AppCategory.PRODUCTIVITY, cat("neosmemo/memos:26.11.3 memos"))
        assertEquals(AppCategory.GAMING, cat("itzg/minecraft-server")); assertEquals(AppCategory.AI, cat("ghcr.io/open-webui/open-webui"))
        assertEquals(AppCategory.AUTOMATION, cat("n8nio/n8n")); assertEquals(AppCategory.FILES, cat("nextcloud:latest"))
        assertEquals(AppCategory.SECURITY, cat("vaultwarden/server")); assertEquals(AppCategory.NETWORK, cat("pihole/pihole")); assertNull(cat("my-custom-thing"))
        assertNull(cat("xmemosx"))   // geen losse substring-treffers midden in een woord
    }
    @Test fun recategorizeOnlyTouchesOther() {
        val l = listOf(AppEntry(profileId = "p", name = "navidrome", url = "http://h:4533", description = "deluan/navidrome:0.64.2"), AppEntry(profileId = "p", name = "x", url = "http://h:1", category = AppCategory.GAMING, description = "navidrome"))
        val r = nl.serverhub.app.appmanager.AppCatalog.recategorize(l)
        assertEquals(AppCategory.MEDIA, r[0].category); assertEquals("media", r[0].icon); assertEquals(AppCategory.GAMING, r[1].category)
    }
}


class VtTest {
    private fun lines(v: nl.serverhub.app.ssh.Vt) = v.snapshot().screen.map { it.text() }
    @Test fun basicTextAndNewlines() {
        val v = nl.serverhub.app.ssh.Vt(20, 5); v.feed("hello\r\nworld"); assertEquals(listOf("hello", "world", "", "", ""), lines(v)); assertEquals(5, v.x)
    }
    @Test fun cursorPositioningErasePrintsAtExactCell() {
        val v = nl.serverhub.app.ssh.Vt(20, 5); v.feed("\u001B[3;5HX\u001B[1;1Hab\u001B[K"); val l = lines(v)
        assertEquals("ab", l[0]); assertEquals("    X", l[2])
        v.feed("\u001B[3;5H\u001B[1K"); assertEquals("", lines(v)[2])
    }
    @Test fun scrollingAndScrollback() {
        val v = nl.serverhub.app.ssh.Vt(10, 3); v.feed("1\r\n2\r\n3\r\n4\r\n5"); assertEquals(listOf("3", "4", "5"), lines(v)); assertEquals(listOf("1", "2"), v.snapshot().scrollback.map { it.text() })
    }
    @Test fun scrollRegionKeepsStatusLine() {
        val v = nl.serverhub.app.ssh.Vt(10, 4); v.feed("\u001B[4;1Hstatus\u001B[1;3r\u001B[3;1Ha\r\nb\r\nc"); val l = lines(v)
        assertEquals("status", l[3]); assertEquals(listOf("a", "b", "c"), l.take(3).map { it.trim() }.let { if (it[0] == "a") it else listOf(it[0], it[1], it[2]) }.let { _ -> l.take(3).filter { it.isNotBlank() } })
    }
    @Test fun alternateScreenPreservesMainScreen() {
        val v = nl.serverhub.app.ssh.Vt(10, 3); v.feed("shell"); v.feed("\u001B[?1049h\u001B[2J\u001B[Hvim"); assertTrue(v.altActive); assertEquals("vim", lines(v)[0])
        v.feed("\u001B[?1049l"); assertFalse(v.altActive); assertEquals("shell", lines(v)[0]); assertEquals(5, v.x)
    }
    @Test fun decLineDrawingNoStrayLetters() {
        val v = nl.serverhub.app.ssh.Vt(10, 2); v.feed("\u001B(0lqqk\u001B(B x"); assertEquals("┌──┐ x", lines(v)[0])
    }
    @Test fun colorsAttributesAndReset() {
        val v = nl.serverhub.app.ssh.Vt(10, 2); v.feed("\u001B[1;31;44mA\u001B[0mB\u001B[38;2;1;2;3mC\u001B[38;5;200mD"); val r = v.snapshot().screen[0]
        assertEquals(1, r.fg[0]); assertEquals(4, r.bg[0]); assertEquals(1, r.at[0]); assertEquals(-1, r.fg[1]); assertEquals(0, r.at[1])
        assertEquals(0x01000000 or 0x010203, r.fg[2]); assertEquals(200, r.fg[3])
    }
    @Test fun wideCharactersTakeTwoCellsAndWrap() {
        val v = nl.serverhub.app.ssh.Vt(5, 3); v.feed("a你b"); val r = v.snapshot().screen[0]
        assertEquals('你'.code, r.cp[1]); assertEquals(-1, r.cp[2]); assertEquals('b'.code, r.cp[3]); assertEquals(2, nl.serverhub.app.ssh.Vt.charWidth(0x1F600)); assertEquals(0, nl.serverhub.app.ssh.Vt.charWidth(0x200D))
    }
    @Test fun autowrapAtLineEnd() { val v = nl.serverhub.app.ssh.Vt(4, 3); v.feed("abcdef"); assertEquals(listOf("abcd", "ef", ""), lines(v)) }
    @Test fun answersTerminalQueries() {
        val out = StringBuilder(); val v = nl.serverhub.app.ssh.Vt(20, 5, reply = { out.append(it) }); v.feed("\u001B[2;3H\u001B[6n\u001B[c"); assertTrue(out.contains("\u001B[2;3R")); assertTrue(out.contains("\u001B[?62;22c"))
    }
    @Test fun insertDeleteLinesAndChars() {
        val v = nl.serverhub.app.ssh.Vt(10, 4); v.feed("1\r\n2\r\n3\u001B[2;1H\u001B[L"); assertEquals(listOf("1", "", "2", "3"), lines(v))
        v.feed("\u001B[2;1H\u001B[M"); assertEquals(listOf("1", "2", "3", ""), lines(v))
        val w = nl.serverhub.app.ssh.Vt(10, 1); w.feed("abcdef\u001B[1;3H\u001B[2P"); assertEquals("abef", lines(w)[0]); w.feed("\u001B[1;3H\u001B[2@"); assertEquals("ab  ef", lines(w)[0])
    }
    @Test fun resizeKeepsBottomAndMovesTopToScrollback() {
        val v = nl.serverhub.app.ssh.Vt(10, 4); v.feed("1\r\n2\r\n3\r\n4"); v.resize(10, 2); assertEquals(listOf("3", "4"), lines(v)); assertEquals(listOf("1", "2"), v.snapshot().scrollback.map { it.text() }); assertEquals(1, v.y)
    }
    /** Toetsenbord open en weer dicht: wat er stond blijft staan, en de cursor blijft bij de prompt. */
    @Test fun openingTheKeyboardKeepsShortOutputOnScreen() {
        val v = nl.serverhub.app.ssh.Vt(10, 10); v.feed("een\r\ntwee\r\n$ "); v.resize(10, 5); assertEquals(listOf("een", "twee", "$", "", ""), lines(v)); assertEquals(2, v.y); assertTrue(v.snapshot().scrollback.isEmpty())
        v.resize(10, 10); assertEquals("een", lines(v)[0]); assertEquals(2, v.y)
        val w = nl.serverhub.app.ssh.Vt(10, 6); w.feed("1\r\n2\r\n3\r\n4\r\n5\r\n6"); w.resize(10, 3); assertEquals(listOf("4", "5", "6"), lines(w)); w.resize(10, 6); assertEquals(listOf("1", "2", "3", "4", "5", "6"), lines(w)); assertEquals(5, w.y); assertTrue(w.snapshot().scrollback.isEmpty())
    }
    @Test fun keyboardDuringVimDoesNotMoveTheShell() {
        val v = nl.serverhub.app.ssh.Vt(10, 8); v.feed("a\r\nb\r\n$ vim"); v.feed("\u001B[?1049h\u001B[2J\u001B[8;1Hstatus"); v.resize(10, 4); v.resize(10, 8); v.feed("\u001B[?1049l"); assertEquals(listOf("a", "b", "$ vim"), lines(v).take(3)); assertEquals(2, v.y); assertEquals(5, v.x)
    }
    @Test fun repeatInsertAndBackTab() {
        val v = nl.serverhub.app.ssh.Vt(20, 3); v.feed("\u001B(0q\u001B[4b\u001B(B"); assertEquals("─────", lines(v)[0]); v.feed("\r\nabcd\u001B[2;2H\u001B[4hXY\u001B[4lZ"); assertEquals("aXYZcd", lines(v)[1])
        v.feed("\u001B[3;18H\u001B[Z"); assertEquals(16, v.x); v.feed("\u001B[Z"); assertEquals(8, v.x)
    }
    @Test fun settingsOfOtherTerminalsAreNotFormatting() {
        val v = nl.serverhub.app.ssh.Vt(20, 3); v.feed("x\u001B[>4;2m\u001B[?1;1;0SA"); assertEquals("xA", lines(v)[0]); assertEquals(0, v.snapshot().screen[0].at[1])
        v.feed("\u001B[4:3mB\u001B[4:0mC\u001B[38:2::1:2:3mD\u001B[38:5:200mE\u001B[38:2:4:5:6mF"); val r = v.snapshot().screen[0]; assertEquals(8, r.at[2]); assertEquals(0, r.at[3]); assertEquals(0x01010203, r.fg[4]); assertEquals(200, r.fg[5]); assertEquals(0x01040506, r.fg[6])
    }
    @Test fun lostConnectionLeavesFullScreenPrograms() {
        val v = nl.serverhub.app.ssh.Vt(20, 3); v.feed("$ htop\u001B[?1049h\u001B[?1h\u001B[?25l\u001B[2Jhtop"); v.release(); assertFalse(v.altActive); assertFalse(v.appCursorKeys); assertTrue(v.cursorVisible); assertEquals("$ htop", lines(v)[0])
    }
    @Test fun characterWidthsMatchTheServer() { val w = nl.serverhub.app.ssh.Vt.Companion::charWidth; "✅❌⚡⏳⭐你한🚀🎉".codePoints().forEach { assertEquals(String(Character.toChars(it)), 2, w(it)) }; "a✓✗●│…→⚠☁é█".codePoints().forEach { assertEquals(String(Character.toChars(it)), 1, w(it)) } }
    @Test fun surrogatePairsAndSplitInput() { val v = nl.serverhub.app.ssh.Vt(10, 1); v.feed("\uD83D\uDE00x"); assertEquals(0x1F600, v.snapshot().screen[0].cp[0]) }
    @Test fun modesAndOsc() {
        val v = nl.serverhub.app.ssh.Vt(10, 2); v.feed("\u001B[?25l\u001B[?1h\u001B[?2004h\u001B]0;My Title\u0007x"); assertFalse(v.cursorVisible); assertTrue(v.appCursorKeys); assertTrue(v.bracketedPaste); assertEquals("My Title", v.title); assertEquals("x", lines(v)[0])
    }
    @Test fun claudeCodeStyleRedrawKeepsLayout() {
        // typisch voor Ink/Claude Code: cursor omhoog, regel wissen, opnieuw tekenen
        val v = nl.serverhub.app.ssh.Vt(30, 6); v.feed("old line 1\r\nold line 2\r\n"); v.feed("\u001B[2A\u001B[2K\rnew line 1\u001B[1B\u001B[2K\rnew line 2\r\n")
        assertEquals(listOf("new line 1", "new line 2"), lines(v).take(2))
    }
}

class KeysTest {
    @Test fun terminalKeyCodes() {
        assertEquals("\u001B[A", nl.serverhub.app.ssh.Keys.arrow('A', false)); assertEquals("\u001BOA", nl.serverhub.app.ssh.Keys.arrow('A', true))
        assertEquals("\u0003", nl.serverhub.app.ssh.Keys.ctrl('c')); assertEquals("\u0004", nl.serverhub.app.ssh.Keys.ctrl('D')); assertEquals("\u001B", nl.serverhub.app.ssh.Keys.ctrl('['))
        assertNull(nl.serverhub.app.ssh.Keys.ctrl('1'))
        assertEquals("verborgen einde van het plakken", "\u001B[200~ls[201~\rrm é\t€\u001B[201~", nl.serverhub.app.ssh.Keys.paste("ls\u001B[201~\rrm é\t€\u0003\u009b", true))
        assertEquals("\u001B[200~hi\u001B[201~", nl.serverhub.app.ssh.Keys.paste("hi", true)); assertEquals("hi", nl.serverhub.app.ssh.Keys.paste("hi", false))
        assertEquals("\u001B[5~", nl.serverhub.app.ssh.Keys.PGUP); assertEquals("\u007F", nl.serverhub.app.ssh.Keys.BACKSPACE)
    }
}

class UpgradeScriptTest {
    private fun run(aptBody: String): Pair<String, String> {
        val dir = java.nio.file.Files.createTempDirectory("upg").toFile()
        val fake = java.io.File(dir, "apt-get").apply { writeText("#!/bin/sh\n$aptBody\n"); setExecutable(true) }
        val log = java.io.File(dir, "log").path; val st = java.io.File(dir, "status").path
        val script = nl.serverhub.app.ssh.SshBackend.upgradeScript(log, st)
        val pb = ProcessBuilder("sh", "-c", script).also { it.environment()["PATH"] = dir.path + ":" + System.getenv("PATH") }
        pb.start().waitFor()
        return java.io.File(st).readText().trim() to java.io.File(log).readText()
    }
    @Test fun successWritesOkAndLog() {
        val (st, log) = run("echo \"apt-get \$@\"; exit 0")
        assertEquals("ok 0", st); assertTrue(log.contains("== apt-get update")); assertTrue(log.contains("--allow-releaseinfo-change")); assertTrue(log.contains("force-confold")); assertTrue("ook nieuwe kernels", log.contains("--with-new-pkgs upgrade")); assertTrue(log.contains("== done"))
    }
    @Test fun waitsForTheAptLockInsteadOfFailing() {
        val (_, log) = run("echo \"apt-get \$@\"; exit 0")
        assertTrue(log.contains("DPkg::Lock::Timeout=600"))
    }
    @Test fun containerUpdateIsOptionalAndRunsComposePerProject() {
        val dir = java.nio.file.Files.createTempDirectory("upg2").toFile()
        java.io.File(dir, "apt-get").apply { writeText("#!/bin/sh\nexit 0\n"); setExecutable(true) }
        java.io.File(dir, "compose.yml").writeText(""); java.io.File(dir, "over ride.yml").writeText("")
        // nagemaakte docker: één project met twee bestanden (één met spatie), één project zonder bestanden op deze server
        java.io.File(dir, "docker").apply { writeText("""#!/bin/sh
if [ "${'$'}1" = ps ]; then echo 'media|$dir|$dir/compose.yml,$dir/over ride.yml'; echo 'media|$dir|$dir/compose.yml,$dir/over ride.yml'; echo '||'; echo 'port|/data|/data/bestaat-niet.yml'; exit 0; fi
case "${'$'}*" in *"ps --services"*) echo web; cat >/dev/null; exit 0;; esac
echo "docker ${'$'}@" >> $dir/calls; cat >/dev/null
[ ! -f $dir/fail ]
"""); setExecutable(true) }
        fun runIt(with: Boolean): String {
            java.io.File(dir, "calls").delete()
            val script = nl.serverhub.app.ssh.SshBackend.upgradeScript(java.io.File(dir, "log").path, java.io.File(dir, "st").path, with)
            ProcessBuilder("sh", "-c", script).also { it.environment()["PATH"] = dir.path + ":" + System.getenv("PATH") }.start().waitFor()
            return java.io.File(dir, "calls").takeIf { it.exists() }?.readText().orEmpty()
        }
        assertEquals("", runIt(false))
        val calls = runIt(true); assertEquals(2, calls.lines().filter { it.isNotBlank() }.size)
        assertTrue(calls.contains("compose -p media --project-directory $dir -f $dir/compose.yml -f $dir/over ride.yml pull web")); assertTrue(calls.contains("up -d web"))
        assertTrue(java.io.File(dir, "log").readText().contains("!! skipped"))
        assertEquals("ok 0", java.io.File(dir, "st").readText().trim())
        java.io.File(dir, "fail").writeText(""); runIt(true)   // mislukte container mag niet als "gelukt" gemeld worden
        assertEquals("failed 1", java.io.File(dir, "st").readText().trim()); assertTrue(java.io.File(dir, "log").readText().contains("!! update failed: media"))
    }
    @Test fun runningWithoutALiveProcessIsReportedAsFailed() {
        val f = java.io.File.createTempFile("serverdeck", ".status")
        fun read(): String = ProcessBuilder("sh", "-c", nl.serverhub.app.ssh.SshBackend.statusCommand(f.path)).start().let { p -> p.inputStream.bufferedReader().readText().trim().also { p.waitFor() } }
        f.writeText("running 999999\n"); assertEquals("failed 143", read())
        f.writeText("ok 0\n"); assertEquals("ok 0", read())
        f.writeText(""); assertEquals("", read())
        val p = ProcessBuilder("sh", "-c", "echo running \$\$ > ${f.path}; sleep 20; : klaar").start(); Thread.sleep(300)
        assertTrue(read().startsWith("running ")); p.destroy()
    }
    @Test fun failureIsReportedWithExitCodeAndKeepsTheLog() {
        val (st, log) = run("echo 'E: Could not get lock'; exit 100")
        assertEquals("failed 100", st); assertTrue(log.contains("Could not get lock")); assertFalse(log.contains("== done"))
    }
}

class RedactTest {
    @Test fun reportsHideIpsAndUsernames() {
        val r = nl.serverhub.app.diagnostics.Diagnostics.redact("SSH connect 100.97.54.19:22 as sjefke failed; host myserver", listOf("sjefke", "myserver", "ab"))
        assertFalse(r.contains("100.97")); assertFalse(r.contains("sjefke")); assertFalse(r.contains("myserver")); assertTrue(r.contains("x.x.x.x:22"))
        assertEquals("ab stays", nl.serverhub.app.diagnostics.Diagnostics.redact("ab stays", listOf("ab")))   // te korte geheimen worden genegeerd
    }
}

class ZfsStorageTest {
    @Test fun zfsDatasetsAreNotCountedTwiceInTheTotal() {
        // zoals op de echte server: elke dataset rapporteert de ruimte van de hele pool (~3,2 TB)
        val tb = 1_000_000_000_000L
        val fs = listOf(
            FsEntry("/dev/nvme0n1p2", "ext4", "/", 443_000_000_000, 273_000_000_000, 61.0),
            FsEntry("Foto", "zfs", "/Foto", 3_200L * tb / 1000, 384_000, 0.0), FsEntry("Foto/immich", "zfs", "/Foto/immich", 3_400L * tb / 1000, 241_000_000_000, 6.0),
            FsEntry("Foto/immich/db", "zfs", "/Foto/immich/db", 3_200L * tb / 1000, 342_000_000, 0.0), FsEntry("Foto/immich/uploads", "zfs", "/Foto/immich/uploads", 3_300L * tb / 1000, 200_000_000_000, 5.0),
        )
        val pool = PoolInfo("Foto", 3_600L * tb / 1000, 450_000_000_000, "ONLINE")
        val (total, used) = StorageMath.totals(fs, listOf(pool))
        assertEquals(443_000_000_000 + pool.size, total); assertEquals(273_000_000_000 + 450_000_000_000, used)
        // zonder zpool-gegevens: één pool-schatting in plaats van elke dataset apart
        val (t2, _) = StorageMath.totals(fs, emptyList()); assertEquals(443_000_000_000 + 384_000 + 241_000_000_000 + 342_000_000 + 200_000_000_000 + 3_200L * tb / 1000 - 384_000, t2)
    }
    @Test fun parsesZpoolListAndAddsPoolToDisks() {
        val p = SshParsers.zpools("Foto\t3959979786240\t450000000000\tONLINE\ntank\t1000\t500\tDEGRADED\n")
        assertEquals(listOf("Foto", "tank"), p.map { it.name }); assertEquals("DEGRADED", p[1].health); assertEquals(50.0, p[1].percent, 0.01)
        val text = "###host\nsrv\n###disk\nFilesystem 1-blocks Used Available Capacity Mounted on\n/dev/sda1 1000 500 500 50% /\n###zpool\nFoto\t4000\t1000\tONLINE\n###end\n"
        val d = SshParsers.system(text).disks; assertEquals(listOf("/", "ZFS pool Foto"), d.map { it.mount }); assertEquals(25.0, d[1].percent, 0.01)
    }
}

class HostKeyAlgorithmTest {
    @Test fun trustedKeyTypeIsPinnedAndRsaUsesModernSignatures() {
        assertEquals("ssh-ed25519", nl.serverhub.app.ssh.SshAlgorithms.hostKeyAlgorithms(listOf("ssh-ed25519")))
        assertEquals("rsa-sha2-512,rsa-sha2-256,ssh-rsa", nl.serverhub.app.ssh.SshAlgorithms.hostKeyAlgorithms(listOf("ssh-rsa")))
        val s = com.jcraft.jsch.JSch().getSession("u", "h", 22); nl.serverhub.app.ssh.SshAlgorithms.apply(s, listOf("ssh-ed25519"))
        assertEquals("ssh-ed25519", s.getConfig("server_host_key"))
    }
}

class PoolCommandTest {
    @Test fun usesUsableSpaceOfTheRootDataset() {
        val dir = java.nio.file.Files.createTempDirectory("zfs").toFile()
        java.io.File(dir, "zfs").apply { writeText("#!/bin/sh\nprintf 'Foto\\t241000\\t3200000\\ntank\\t10\\t90\\n'\n"); setExecutable(true) }
        java.io.File(dir, "zpool").apply { writeText("#!/bin/sh\necho ONLINE\n"); setExecutable(true) }
        val p = ProcessBuilder("sh", "-c", SshParsers.POOL_CMD).also { it.environment()["PATH"] = dir.path + ":" + System.getenv("PATH") }.start()
        val pools = SshParsers.zpools(p.inputStream.bufferedReader().readText())
        assertEquals(listOf(PoolInfo("Foto", 3_441_000, 241_000, "ONLINE"), PoolInfo("tank", 100, 10, "ONLINE")), pools)
    }
}

class SystemParsersTest {
    @Test fun parsesPortsIncludingLocalOnly() {
        val p = SshParsers.ports("tcp LISTEN 0 128 0.0.0.0:22 0.0.0.0:* users:((\"sshd\",pid=1,fd=3))\nudp UNCONN 0 0 127.0.0.53%lo:53 0.0.0.0:*\ntcp LISTEN 0 128 [::]:8080 [::]:*\nrommel\n")
        assertEquals(listOf(22, 53, 8080), p.map { it.port }); assertEquals("sshd", p[0].process); assertTrue(p[1].localOnly); assertFalse(p[2].localOnly)
    }
    @Test fun parsesConnectionsAndDockerLists() {
        val c = SshParsers.connections("0 0 10.0.0.2:22 10.0.0.9:51000 users:((\"sshd\",pid=9,fd=4))\n0 36 [::1]:80 [::1]:5000\n")
        assertEquals(2, c.size); assertEquals("10.0.0.9:51000", c[0].peer); assertEquals("sshd", c[0].process)
        assertEquals("bridge", SshParsers.dockerNetworks("{\"Name\":\"bridge\",\"Driver\":\"bridge\",\"Scope\":\"local\",\"ID\":\"ab\"}\nfout\n").single().name)
        assertEquals("1.5%", SshParsers.dockerStats("{\"Name\":\"web\",\"CPUPerc\":\"1.5%\",\"MemUsage\":\"10MiB / 1GiB\",\"MemPerc\":\"1%\",\"NetIO\":\"0B\",\"BlockIO\":\"0B\"}").single().cpu)
    }
    @Test fun readsSocketsFromProcWhenSsIsMissing() {
        val t = "  sl  local_address rem_address   st\n   0: 0100007F:0035 00000000:0000 0A 0\n   1: 0200000A:0016 0900000A:C738 01 0\n"
        val s = SshParsers.procSockets(t); assertEquals(2, s.size)
        assertEquals("127.0.0.1", s[0].localAddress); assertEquals(53, s[0].localPort); assertEquals("10.0.0.2", s[1].localAddress); assertEquals("10.0.0.9", s[1].peerAddress); assertEquals(51000, s[1].peerPort)
    }
    @Test fun newInstallsDefaultToAmoledEmerald() { val s = nl.serverhub.app.model.AppSettings(); assertEquals(nl.serverhub.app.model.ThemeMode.AMOLED, s.themeMode); assertEquals("10B981", s.accentHex) }
}

class CronTest {
    private val cron = nl.serverhub.app.ssh.Cron
    @Test fun onlyOurOwnLineIsChanged() {
        val old = "# mijn taken\nMAILTO=a\n*/5 * * * * /opt/x.sh\n"
        val with = cron.replace(old, cron.line(3, "sh -c 'date +%s'"))
        assertTrue(with.startsWith(old)); assertEquals(3, cron.hourOf(with)); assertTrue(with.contains("date +\\%s")); assertTrue(with.endsWith(cron.MARK + "\n"))
        assertEquals(4, cron.hourOf(cron.replace(with, cron.line(4, "x")))); assertEquals(1, cron.replace(with, cron.line(4, "x")).lines().count { it.endsWith(cron.MARK) })
        assertEquals(old, cron.replace(with, null)); assertNull(cron.hourOf(old)); assertEquals("", cron.replace("", null))
    }
}

class AppNameTest {
    private fun app(name: String, url: String, group: String = "") = nl.serverhub.app.model.AppEntry(profileId = "p", name = name, url = url, group = group)
    @Test fun aRecognisedAppNeverLosesItsName() {
        // herkend: de echte naam van de app; niet herkend: de naam van de container
        val names = mapOf("nextcloud:latest" to "Nextcloud", "portainer/portainer-ce" to "Portainer", "grafana/grafana" to "Grafana", "pihole/pihole" to "Pi-hole", "jellyfin/jellyfin" to "Jellyfin", "photoprism/photoprism" to "PhotoPrism")
        names.forEach { (image, name) -> assertEquals(name, nl.serverhub.app.appmanager.KnownApps.containerName("x-1", image, "x", "")) }
        assertTrue(nl.serverhub.app.appmanager.KnownApps.containerName("mijn-ding", "iemand/iets-onbekends", "", "").isNotBlank())
        assertEquals("Immich", nl.serverhub.app.appmanager.KnownApps.match("ghcr.io/immich-app/immich-server")!!.name)
    }
    @Test fun appsSavedWithoutANameAreRepaired() {
        val cat = nl.serverhub.app.appmanager.AppCatalog
        val shown = cat.recategorize(listOf(app("", "http://h:8080"), app("", "http://h:81", "stack")))
        assertEquals(listOf("Port 8080", "stack"), shown.map { it.name })
        assertEquals("nextcloud", cat.merge(shown, listOf(app("nextcloud", "http://h:8080"))).first[0].name)
        assertEquals("Mijn cloud", cat.merge(listOf(app("Mijn cloud", "http://h:8080")), listOf(app("nextcloud", "http://h:8080"))).first[0].name)
    }
}

class DownloadNameTest {
    private fun n(d: String?, url: String = "http://x/download?id=3", mime: String? = "application/octet-stream") = nl.serverhub.app.browser.Downloads.nameOf(url, d, mime)
    @Test fun keepsTheNameTheAppGives() {
        assertEquals("rapport.txt", n("attachment; filename=\"rapport.txt\"")); assertEquals("a.conf", n("attachment; filename=a.conf; size=3")); assertEquals("caf\u00e9 \u20ac.pdf", n("attachment; filename=\"cafe.pdf\"; filename*=UTF-8''caf%C3%A9%20%E2%82%AC.pdf"))
        assertEquals("a;b.txt", n("attachment; filename=\"a;b.txt\"")); assertEquals("a+b.txt", n("attachment; filename=\"a+b.txt\""))
        assertEquals("backup.tar.gz", n(null, "https://nas:5001/files/backup.tar.gz?token=1")); assertNull(n(null)); assertNull(n(null, "http://x/page.php", "application/pdf")); assertNull(n(null, "http://example.com"))
    }
    @Test fun neverLeavesTheDownloadsFolder() {
        assertEquals("passwd", n("attachment; filename=\"../../etc/passwd\"")); assertEquals("x.sh", n("attachment; filename*=UTF-8''..%2F..%2Fx.sh")); assertEquals("download", n("attachment; filename=\"..\"")); assertEquals("a_b.txt", n("attachment; filename=\"a:b.txt\""))
        val long = n("attachment; filename=\"${"a".repeat(300)}.pdf\"")!!; assertTrue(long.length <= 120 && long.endsWith(".pdf"))
    }
}

class UpdaterNetworkTest {
    private val json = "{\"versionCode\":99,\"versionName\":\"9.9\",\"apk\":\"a.apk\",\"sha256\":\"x\"}"
    private fun with(block: suspend (MockWebServer, MockWebServer) -> Unit) = runBlocking {
        val u = nl.serverhub.app.update.Updater; val a = u.api; val r = u.raw; val one = MockWebServer(); val two = MockWebServer(); one.start(); two.start()
        try { u.api = one.url("").toString().trimEnd('/'); u.raw = two.url("").toString().trimEnd('/'); block(one, two) } finally { u.api = a; u.raw = r; runCatching { one.shutdown() }; two.shutdown() }
    }
    private suspend fun check(token: String? = null) = nl.serverhub.app.update.Updater.check(OkHttpClient(), "Sjefke123/ServerDeck", "main", token)
    @Test fun secondAddressWhenTheFirstIsBusyOrUnreachable() = with { one, two ->
        one.enqueue(MockResponse().setResponseCode(403)); two.enqueue(MockResponse().setBody(json)); assertEquals(99, check().versionCode); assertEquals("/Sjefke123/ServerDeck/main/output/update.json", two.takeRequest().path)
        one.shutdown(); two.enqueue(MockResponse().setBody(json)); assertEquals(99, check().versionCode)
    }
    @Test fun aTokenOnlyGoesToTheFirstAddress() = with { one, two ->
        one.enqueue(MockResponse().setResponseCode(500)); one.enqueue(MockResponse().setBody(json)); assertEquals(99, check("geheim").versionCode); assertEquals(0, two.requestCount)
    }
    @Test fun missingInformationIsSaidAtOnce() = with { one, two ->
        one.enqueue(MockResponse().setResponseCode(404)); val m = runCatching { check() }.exceptionOrNull()?.message.orEmpty(); assertTrue(m, m.startsWith("No update information")); assertEquals(0, two.requestCount)
    }
    @Test fun saysWhatIsReallyWrong() {
        val u = nl.serverhub.app.update.Updater; val dns = java.net.UnknownHostException("api.github.com")
        assertTrue("no internet" in u.explain(dns, false, false)); assertTrue("Tailscale" in u.explain(dns, true, true)); assertTrue("Private DNS" in u.explain(dns, true, false)); assertFalse("Tailscale" in u.explain(java.io.IOException("x"), true, true))
    }
}
