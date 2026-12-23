package nl.serverhub.app.serverapi

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable data class Health(val status: String = "", val version: String = "", val hostname: String = "")

@Serializable data class MemInfo(val total: Long = 0, val used: Long = 0, val percent: Double = 0.0)
@Serializable data class DiskInfo(val mount: String = "", val total: Long = 0, val used: Long = 0, val percent: Double = 0.0)
@Serializable data class NetInfo(
    @SerialName("rx_bytes") val rxBytes: Long = 0, @SerialName("tx_bytes") val txBytes: Long = 0,
    @SerialName("rx_rate") val rxRate: Double = 0.0, @SerialName("tx_rate") val txRate: Double = 0.0,
)

@Serializable
data class SystemInfo(
    val hostname: String = "", val os: String = "", val kernel: String = "",
    @SerialName("uptime_s") val uptimeS: Long = 0,
    @SerialName("cpu_percent") val cpuPercent: Double = 0.0,
    @SerialName("cpu_count") val cpuCount: Int = 0,
    val load: List<Double> = emptyList(),
    val mem: MemInfo = MemInfo(), val swap: MemInfo = MemInfo(),
    val disks: List<DiskInfo> = emptyList(), val net: NetInfo = NetInfo(),
    @SerialName("temperature_c") val temperatureC: Double? = null,
    @SerialName("services_running") val servicesRunning: Int = 0,
    @SerialName("docker_running") val dockerRunning: Int? = null,
    @SerialName("docker_total") val dockerTotal: Int? = null,
    val timestamp: Double = 0.0,
)

@Serializable data class ProcInfo(val pid: Int = 0, val name: String = "", val user: String = "", val cpu: Double = 0.0, val mem: Double = 0.0)

@Serializable data class ServiceInfo(val name: String, val description: String = "", val active: String = "", val sub: String = "", val enabled: String = "")

@Serializable data class ActionResult(val ok: Boolean = false, val message: String = "")
@Serializable data class LogsResult(val lines: List<String> = emptyList())

@Serializable
data class ContainerInfo(
    val id: String = "", val name: String = "", val image: String = "", val state: String = "", val status: String = "",
    val ports: String = "", val created: String = "",
    /** Docker Compose-project waar deze container bij hoort (leeg = los). */
    val project: String = "",
    /** Naam van de dienst binnen het Compose-project, bv. "immich-server". */
    val service: String = "",
) {
    val running: Boolean get() = state.equals("running", true)
    /** healthy | unhealthy | starting | "" */
    val health: String get() = when { status.contains("(unhealthy)") -> "unhealthy"; status.contains("(healthy)") -> "healthy"; status.contains("health: starting") -> "starting"; else -> "" }
}
@Serializable data class DockerOverview(val available: Boolean = false, val error: String = "", val containers: List<ContainerInfo> = emptyList())
@Serializable data class ImageInfo(val id: String = "", val repository: String = "", val tag: String = "", val size: String = "", val created: String = "")
@Serializable data class VolumeInfo(val name: String = "", val driver: String = "", val mountpoint: String = "")
@Serializable data class InspectResult(val json: String = "")

@Serializable data class UpdatesInfo(val count: Int = 0, val packages: List<String> = emptyList(), @SerialName("checked_at") val checkedAt: Double = 0.0, val security: Int = 0)

@Serializable data class FileRoot(val name: String, val path: String = "", val info: String = "", val percent: Double = -1.0)
@Serializable
data class FileEntry(
    val name: String, val path: String, @SerialName("is_dir") val isDir: Boolean = false,
    val size: Long = 0, val mtime: Double = 0.0,
    val link: Boolean = false, val perms: String = "",
)
@Serializable data class FileListing(val root: String = "", val path: String = "", val entries: List<FileEntry> = emptyList())
@Serializable data class DiscoveredApp(
    val name: String, val url: String = "", val port: Int? = null, val source: String = "docker", val image: String = "",
    val integration: String = "", val description: String = "", val category: String = "", val group: String = "",
    /** Containernaam op de server (leeg = geen container). */
    val container: String = "",
    /** Adres op de server zelf ("127.0.0.1:8085"), om de app via SSH te kunnen openen. */
    val target: String = "",
    /** De poort luistert alleen op de server zelf; van buitenaf is hij nooit te bereiken. */
    val localOnly: Boolean = false,
    val brand: String = "",
)
@Serializable data class DiscoverResult(val apps: List<DiscoveredApp> = emptyList(), val host: String = "", val note: String = "")

@Serializable data class BackupItem(val name: String, val size: Long = 0, val mtime: Double = 0.0)
@Serializable
data class BackupStatus(
    val state: String = "unknown", // ok | failed | running | never | unknown
    @SerialName("last_run") val lastRun: Double = 0.0, @SerialName("last_ok") val lastOk: Double = 0.0,
    val message: String = "", val configured: Boolean = false,
)
@Serializable data class BackupOverview(val dir: String = "", val items: List<BackupItem> = emptyList(), val status: BackupStatus = BackupStatus(), @SerialName("can_run") val canRun: Boolean = false)

@Serializable data class AuditEntry(val time: Double = 0.0, val action: String = "", val target: String = "", val ok: Boolean = true, val detail: String = "", val client: String = "")
@Serializable data class WsMessage(val type: String = "", val data: SystemInfo? = null)

/** Inhoud van een pairing-QR: {"v":1,"name":"..","url":"https://..","token":"..","pin":"AB:CD.."} */
@Serializable data class PairingPayload(val v: Int = 1, val name: String = "", val url: String, val token: String, val pin: String? = null)

@Serializable data class BlockDevice(val name: String, val depth: Int = 0, val size: Long = 0, val type: String = "", val model: String = "", val fstype: String = "", val mountpoint: String = "", val rotational: Boolean? = null)
@Serializable data class FsEntry(val device: String, val type: String, val mount: String, val total: Long, val used: Long, val percent: Double)
@Serializable data class DockerUsage(val type: String, val count: String = "", val size: String = "", val reclaimable: String = "")
/** Een ZFS-pool (echte grootte uit `zpool list`; losse datasets rapporteren elk de vrije ruimte van de héle pool). */
@Serializable data class PoolInfo(val name: String, val size: Long, val alloc: Long, val health: String = "") { val percent: Double get() = if (size > 0) alloc * 100.0 / size else 0.0 }
@Serializable data class StorageInfo(val devices: List<BlockDevice> = emptyList(), val filesystems: List<FsEntry> = emptyList(), val docker: List<DockerUsage> = emptyList(), val pools: List<PoolInfo> = emptyList())

object StorageMath {
    /** Totaal over alle schijven. ZFS-datasets tellen NIET mee (hun "grootte" bevat steeds de hele pool); de pools zelf wel. */
    fun totals(fs: List<FsEntry>, pools: List<PoolInfo>): Pair<Long, Long> {
        val plain = fs.filter { it.type != "zfs" }
        val zfsFallback = if (pools.isEmpty()) fs.filter { it.type == "zfs" } else emptyList()   // geen zpool beschikbaar: ruwe schatting per pool
        val perPool = zfsFallback.groupBy { it.device.substringBefore('/') }.map { (_, ds) -> val used = ds.sumOf { it.used }; (used + ds.maxOf { it.total - it.used }) to used }
        val total = plain.sumOf { it.total } + pools.sumOf { it.size } + perPool.sumOf { it.first }
        val used = plain.sumOf { it.used } + pools.sumOf { it.alloc } + perPool.sumOf { it.second }
        return total to used
    }
}
@Serializable data class DirUsage(val path: String, val size: Long)

@Serializable data class PkgUpgrade(val name: String, val from: String = "", val to: String = "", val security: Boolean = false)
@Serializable data class ContainerVersion(val name: String, val image: String, val tag: String, val state: String = "", val imageAge: String = "")
@Serializable data class VersionsInfo(val os: String = "", val kernel: String = "", val docker: String = "", val compose: String = "", val containers: List<ContainerVersion> = emptyList(), val upgrades: List<PkgUpgrade> = emptyList())

/** Eén meetpunt voor de tijdlijn (up/down + belasting). */
@Serializable data class MetricSample(val t: Long, val up: Boolean, val cpu: Double = 0.0, val ram: Double = 0.0, val disk: Double = 0.0, val rx: Double = 0.0, val tx: Double = 0.0)

/** Voortgang van een server-update die los van de telefoon op de server draait. state: none | running | ok | failed */
@Serializable data class UpgradeStatus(val state: String = "none", val code: Int = 0, val log: List<String> = emptyList(), val rebootRequired: Boolean = false)

@Serializable data class PortInfo(val port: Int, val proto: String, val address: String, val process: String = "") {
    /** Alleen op de server zelf bereikbaar. */
    val localOnly: Boolean get() = address.startsWith("127.") || address == "[::1]" || address == "::1" || address == "[0:0:0:0:0:0:0:1]"
}
@Serializable data class ConnectionInfo(val local: String, val peer: String, val process: String = "")
@Serializable data class FirewallInfo(val tool: String = "", val active: Boolean? = null, val rules: List<String> = emptyList(), val note: String = "")
@Serializable data class NetworkInfo(val name: String, val driver: String = "", val scope: String = "", val id: String = "")
@Serializable data class ContainerStats(val name: String, val cpu: String = "", val mem: String = "", val memPercent: String = "", val net: String = "", val block: String = "")

/** Ingebouwde server-back-up. Staat op de server zelf, dus telefoon en computer zien dezelfde instellingen. */
@Serializable
data class BackupPlan(
    /** Absolute mappen op de server. */
    val folders: List<String> = emptyList(),
    val dest: String = "", val keep: Int = 7,
    /** Met beheerdersrechten: nodig voor Docker-volumes en systeemmappen. */
    val admin: Boolean = true,
    val exclude: List<String> = emptyList(),
    /** Containers even bevriezen, zodat databases tijdens het kopiëren niet veranderen. */
    val pauseContainers: Boolean = false,
)

/** Vaste gegevens van de server (veranderen zelden, dus los van [SystemInfo]). */
@Serializable data class SystemDetails(
    val cpuModel: String = "", val arch: String = "", val machine: String = "", val virtualization: String = "", val timezone: String = "", val bootTime: String = "",
    val users: List<String> = emptyList(), val addresses: List<String> = emptyList(), val packages: Int = 0,
)
@Serializable data class TimerInfo(val name: String, val next: String = "", val last: String = "", val runs: String = "")
/** [admin] = alleen met beheerdersrechten te lezen of te schrijven. */
@Serializable data class TextFile(val path: String, val text: String, val size: Long, val mtime: Long, val admin: Boolean = false)

class ApiException(val code: Int, message: String) : Exception(message)
