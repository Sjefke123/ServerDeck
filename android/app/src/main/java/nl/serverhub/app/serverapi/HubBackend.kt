package nl.serverhub.app.serverapi

import java.io.File

/**
 * Alles wat ServerDeck van de server nodig heeft. Twee implementaties:
 *  - [nl.serverhub.app.ssh.SshBackend]: agentloos via SSH (IP + gebruiker + wachtwoord/sleutel, niets te installeren)
 *  - [HubApi]: optionele server-API-service (server/ in deze repo)
 */
interface HubBackend {
    suspend fun system(): SystemInfo
    suspend fun processes(limit: Int = 15): List<ProcInfo>
    suspend fun services(): List<ServiceInfo>
    suspend fun serviceAction(name: String, action: String): ActionResult
    suspend fun serviceLogs(name: String, lines: Int = 200): LogsResult
    suspend fun docker(): DockerOverview
    suspend fun dockerAction(id: String, action: String): ActionResult
    suspend fun dockerLogs(id: String, lines: Int = 200): LogsResult
    suspend fun dockerInspect(id: String): InspectResult
    suspend fun dockerImages(): List<ImageInfo>
    suspend fun dockerVolumes(): List<VolumeInfo>
    suspend fun power(action: String, confirm: String): ActionResult
    suspend fun updates(): UpdatesInfo
    suspend fun discover(): DiscoverResult
    suspend fun audit(limit: Int = 100): List<AuditEntry>
    suspend fun backups(): BackupOverview
    suspend fun runBackup(): ActionResult
    suspend fun fileRoots(): List<FileRoot>
    suspend fun list(root: String, path: String): FileListing
    suspend fun search(root: String, path: String, q: String): List<FileEntry>
    suspend fun mkdir(root: String, path: String): ActionResult
    suspend fun delete(root: String, path: String): ActionResult
    suspend fun rename(root: String, path: String, newName: String): ActionResult
    suspend fun copy(root: String, path: String, destDir: String): ActionResult
    suspend fun move(root: String, path: String, destDir: String): ActionResult
    suspend fun download(root: String, path: String, out: File): Long
    suspend fun storage(): StorageInfo = throw ApiException(501, "Not supported in this mode")
    suspend fun dirUsage(path: String): List<DirUsage> = throw ApiException(501, "Not supported in this mode")
    suspend fun versions(): VersionsInfo = throw ApiException(501, "Not supported in this mode")
    /** apt update + upgrade (niet-interactief). Geeft het einde van het log terug. */
    suspend fun upgradeServer(withContainers: Boolean): ActionResult = throw ApiException(501, "Not supported in this mode")
    /** Haalt de nieuwste image op en maakt de container opnieuw aan (via Docker Compose als die het beheert). */
    suspend fun upgradeStatus(): UpgradeStatus = throw ApiException(501, "Not supported in this mode")
    suspend fun updateContainer(name: String): ActionResult = throw ApiException(501, "Not supported in this mode")
    suspend fun ports(): List<PortInfo> = throw ApiException(501, "Not supported in this mode")
    suspend fun connections(): List<ConnectionInfo> = throw ApiException(501, "Not supported in this mode")
    suspend fun firewall(): FirewallInfo = throw ApiException(501, "Not supported in this mode")
    suspend fun killProcess(pid: Int, force: Boolean): ActionResult = throw ApiException(501, "Not supported in this mode")
    suspend fun dockerNetworks(): List<NetworkInfo> = throw ApiException(501, "Not supported in this mode")
    suspend fun dockerStats(): List<ContainerStats> = throw ApiException(501, "Not supported in this mode")
    suspend fun dockerRemoveImage(id: String): ActionResult = throw ApiException(501, "Not supported in this mode")
    suspend fun journal(lines: Int = 300, errorsOnly: Int = 7): LogsResult = throw ApiException(501, "Not supported in this mode")
    /** Uur (0-23) van de dagelijkse geplande back-up, of null als er geen is. */
    suspend fun backupSchedule(): Int? = throw ApiException(501, "Not supported in this mode")
    suspend fun setBackupSchedule(hour: Int?): ActionResult = throw ApiException(501, "Not supported in this mode")
    suspend fun upload(root: String, dir: String, fileName: String, file: File): ActionResult
}
