package nl.serverhub.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flowOf
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.serverapi.*
import nl.serverhub.ui.*
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.lang.reflect.Proxy
import kotlin.test.*

/**
 * Tekent elke gedeelde pagina op telefoonbreedte, met en zonder grote letters. Vangt pagina's die op een smal scherm afbreken
 * (zoals een schuivende rij in een schuivende rij) zonder dat er een telefoon voor nodig is.
 * Met SD_SHOTS=map worden de beelden bewaard; met SD_TEST_PORT komen de gegevens van de echte testserver.
 */
class PhoneLayoutTest {
    private val long = "een-container-met-een-werkelijk-heel-erg-lange-naam-1"
    private fun answer(name: String): Any? = when (name) {
        "getDockerViaSudo" -> false
        "system" -> SystemInfo()
        "processes" -> (1..30).map { ProcInfo(it, "program-$it", if (it % 2 == 0) "root" else "sjef", it * 3.1, it / 2.0) }
        "services" -> (1..20).map { ServiceInfo("service-$it", "What it does, told in quite a few words so it does not fit", if (it == 1) "failed" else if (it % 5 == 0) "inactive" else "active", "running", "enabled") }
        "docker" -> DockerOverview(true, "", listOf(long, "media-sonarr-1", "web").mapIndexed { i, n -> ContainerInfo(id = "$i", name = n, image = "ghcr.io/voorbeeld/$n:latest", state = if (i == 2) "exited" else "running", status = "Up 3 hours", ports = "0.0.0.0:80->80/tcp", project = if (i == 2) "" else "media") })
        "dockerStats" -> listOf(ContainerStats(long, "12.5%", "120MiB / 4GiB", "3%", "1kB / 2kB", "0B / 0B"))
        "dockerInspect" -> InspectResult("""[{"Created":"2026-01-01T10:00:00Z","Config":{"Env":["GEHEIM=xyz"]},"Mounts":[{"Name":"data","Destination":"/data","RW":true}]}]""")
        "dockerImages" -> listOf(ImageInfo("1", "ghcr.io/voorbeeld/$long", "latest", "1.2GB", "2 days ago"), ImageInfo("2", "nginx", "alpine", "40MB", "3 weeks ago"))
        "dockerVolumes" -> listOf(VolumeInfo("a".repeat(64), "local", "/var/lib/docker/volumes/" + "a".repeat(64)))
        "dockerNetworks" -> listOf(NetworkInfo("bridge", "bridge", "local", "1"), NetworkInfo("media_default", "bridge", "local", "2"))
        "ports" -> listOf(PortInfo(22, "tcp", "0.0.0.0", "sshd"), PortInfo(5432, "tcp", "127.0.0.1", "postgres"), PortInfo(8080, "tcp", "[::]", ""))
        "connections" -> listOf(ConnectionInfo("192.168.1.2:22", "[2001:db8:1234:5678:9abc:def0:1234:5678]:54321", "sshd"))
        "firewall" -> FirewallInfo("ufw", true, listOf("22/tcp ALLOW IN Anywhere", "80,443/tcp ALLOW IN Anywhere (v6)"))
        "timers" -> listOf(TimerInfo("apt-daily.timer", "Thu 2026-12-24 06:12:00 UTC", "Wed 2026-12-23 06:12:00 UTC", "apt-daily.service"))
        "systemDetails" -> SystemDetails()
        "storage" -> StorageInfo(listOf(BlockDevice("sda", 0, 4_000_000_000_000, "disk", "Samsung SSD 870 EVO 4TB")), listOf(FsEntry("/dev/mapper/pve-root", "ext4", "/", 100_000_000_000, 91_000_000_000, 91.0), FsEntry("tank", "zfs", "/mnt/tank/een/lange/map", 4_000_000_000_000, 1_000_000_000_000, 25.0)), listOf(DockerUsage("Images", "11", "4.5GB", "3.5GB")), listOf(PoolInfo("tank", 4_000_000_000_000, 1_000_000_000_000, "ONLINE")))
        "updates" -> UpdatesInfo(3, listOf("curl"), 1.7e9, 2)
        "versions" -> VersionsInfo("Debian GNU/Linux 13 (trixie)", "6.12.0-amd64", "28.1", "2.35", listOf(ContainerVersion(long, "nginx", "latest", "running", "2 days ago")), listOf(PkgUpgrade("binutils-x86-64-linux-gnu", "2.46-3ubuntu2.1", "2.46-3ubuntu2.2", true), PkgUpgrade("curl", "1", "2")))
        "upgradeStatus" -> UpgradeStatus("done", 0, listOf("Klaar"), true)
        "backups" -> BackupOverview("/mnt/backup", listOf(BackupItem("serverdeck-2026-12-22-0300.tar.gz", 5_000_000_000, 1.7e9)), BackupStatus(), true)
        "backupSchedule" -> 3; "backupPlan" -> BackupPlan(listOf("/home", "/etc"), "/mnt/backup")
        "backupSuggestions" -> listOf(DirUsage("/home", 5_000_000_000), DirUsage("/etc", 5_000_000))
        "journal", "serviceLogs", "dockerLogs" -> LogsResult((1..200).map { "2026-12-23T02:40:50 server sudo[$it]: pam_unix(sudo:session): session opened ERROR ${"x".repeat(it % 90)}" })
        "follow" -> flowOf(*(1..200).map { "2026-12-23T02:40:50 server sudo[$it]: ${if (it % 9 == 0) "error: failed" else "session opened"} ${"x".repeat(it % 90)}" }.toTypedArray())
        else -> throw ApiException(501, "Not supported in this mode ($name)")
    }
    private val fake = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(HubBackend::class.java)) { p, m, a -> when (m.name) { "hashCode" -> 1; "equals" -> a[0] === p; "toString" -> "nep"; else -> answer(m.name) } } as HubBackend
    private inner class Link(override val backend: HubBackend) : ServerLink {
        override val profile = ServerProfile(id = "t", name = "Thuisserver", sshHost = "192.168.1.2", sshUser = "sjef"); override val system: SystemInfo? = null; override val docker: DockerOverview? = null; override val services: List<ServiceInfo>? = null
        override fun refresh(slow: Boolean, updates: Boolean) {}; override fun openTerminal(title: String?, command: String?) {}; override fun updateProfile(p: ServerProfile) {}
    }
    private class Host(scope: CoroutineScope) : DeckHost {
        override val toasts = Toasts(scope); override val visible = false; override var intent: PageIntent? by mutableStateOf(null)
        override fun go(page: PageId, intent: PageIntent?) {}; override fun ownLog() = listOf("start"); override fun openRestore() {}
    }
    /** Eén pagina op een scherm van [w]x[h] dp. [taps]: teksten die achter elkaar aangetikt worden; na elke tik wordt opnieuw getekend. */
    @OptIn(ExperimentalTestApi::class)
    private fun draw(name: String, w: Int, h: Int, font: Float, taps: List<String>, theme: ThemeId, page: @Composable (ServerLink) -> Unit) = runSkikoComposeUiTest(Size(w * 2f, h * 2f), Density(2f, font)) {
        val job = Job(); val host = Host(CoroutineScope(Dispatchers.Default + job)); val link = Link(fake); mainClock.autoAdvance = false
        setContent { ServerDeckTheme(theme, accentColor(theme.accent, theme), phone = true) { CompositionLocalProvider(LocalHost provides host, LocalBack provides {}) { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { page(link) } } } }
        fun settle(label: String) {
            repeat(8) { mainClock.advanceTimeBy(160); Thread.sleep(6) }
            System.getenv("SD_SHOTS")?.let { d -> val f = File(d, "$label-$w-${(font * 100).toInt()}.png"); f.parentFile.mkdirs(); f.writeBytes(Image.makeFromBitmap(captureToImage().asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        }
        try { settle(name); taps.forEach { t -> onAllNodes((hasText(t) or hasContentDescription(t)) and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick); settle("$name-" + t.lowercase().replace(Regex("[^a-z0-9]+"), "-")) } } finally { job.cancel() }
    }
    private val sizes = listOf(Triple(411, 914, 1f), Triple(320, 640, 1f), Triple(360, 780, 1.5f))
    private fun page(name: String, vararg taps: String, p: @Composable (ServerLink) -> Unit) = sizes.forEach { (w, h, f) -> draw(name, w, h, f, taps.toList(), ThemeId.AMOLED, p) }

    @Test fun system() = page("systeem", "Ports", "Connections", "Firewall", "Timers", "Information", "Programs") { SystemPage(it) }
    @Test fun docker() = page("docker", "Images", "Volumes", "Networks", "Containers") { DockerPage(it) }
    @Test fun services() = page("diensten", "Failed (1)", "Stopped", "All") { ServicesPage(it) }
    @Test fun storage() = page("opslag") { StoragePage(it) }
    @Test fun updates() = page("updates") { UpdatesPage(it) }
    @Test fun backups() = page("backups", "Change") { BackupsPage(it) }
    /** Dit liet de telefoon-app afbreken: een keuzerij kan zelf schuiven en stond in een kop die ook schuift. */
    @Test fun choicesFitInAPageHeader() = page("kop") { Page("System", "Programs", { Segments(listOf("Processor", "Memory", "Name"), 0) {}; OutlineButton("A button that needs room") {} }) {} }
    @Test fun logs() = page("logs", "Warnings", "Errors") { LogsPage(it) }
}
