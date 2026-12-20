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
)
@Serializable data class DockerOverview(val available: Boolean = false, val error: String = "", val containers: List<ContainerInfo> = emptyList())
@Serializable data class ImageInfo(val id: String = "", val repository: String = "", val tag: String = "", val size: String = "", val created: String = "")
@Serializable data class VolumeInfo(val name: String = "", val driver: String = "", val mountpoint: String = "")
@Serializable data class InspectResult(val json: String = "")

@Serializable data class UpdatesInfo(val count: Int = 0, val packages: List<String> = emptyList(), @SerialName("checked_at") val checkedAt: Double = 0.0, val security: Int = 0)

@Serializable data class FileRoot(val name: String, val path: String = "")
@Serializable
data class FileEntry(
    val name: String, val path: String, @SerialName("is_dir") val isDir: Boolean = false,
    val size: Long = 0, val mtime: Double = 0.0,
)
@Serializable data class FileListing(val root: String = "", val path: String = "", val entries: List<FileEntry> = emptyList())
@Serializable data class DiscoveredApp(
    val name: String, val url: String = "", val port: Int? = null, val source: String = "docker", val image: String = "",
    val integration: String = "", val description: String = "", val category: String = "",
)
@Serializable data class DiscoverResult(val apps: List<DiscoveredApp> = emptyList(), val host: String = "")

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

class ApiException(val code: Int, message: String) : Exception(message)
