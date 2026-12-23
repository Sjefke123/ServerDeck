package nl.serverhub.app.serverapi

import java.io.File

/**
 * Alles wat ServerDeck van de server nodig heeft. Twee implementaties:
 *  - [nl.serverhub.app.ssh.SshBackend]: agentloos via SSH (IP + gebruiker + wachtwoord/sleutel, niets te installeren)
 *  - [HubApi]: optionele server-API-service (server/ in deze repo)
 */
interface HubBackend {
    /** Docker gaat via sudo: ververs dan minder vaak, want elke opdracht komt in het serverlog. */
    val dockerViaSudo: Boolean get() = false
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
    suspend fun ports(): List<PortInfo> = unsupported()
    suspend fun connections(): List<ConnectionInfo> = unsupported()
    suspend fun firewall(): FirewallInfo = unsupported()
    suspend fun killProcess(pid: Int, force: Boolean): ActionResult = unsupported()
    suspend fun systemDetails(): SystemDetails = unsupported()
    suspend fun timers(): List<TimerInfo> = unsupported()
    /** Bij het opstarten van de server mee starten, of juist niet. */
    suspend fun serviceEnable(name: String, enable: Boolean): ActionResult = unsupported()

    suspend fun dockerNetworks(): List<NetworkInfo> = unsupported()
    suspend fun dockerStats(): List<ContainerStats> = unsupported()
    suspend fun dockerRemoveImage(id: String): ActionResult = unsupported()
    /** Verwijdert images die door geen enkele container gebruikt worden. */
    suspend fun dockerPruneImages(): ActionResult = unsupported()
    suspend fun dockerPull(image: String): ActionResult = unsupported()
    /** Alleen gestopte containers; volumes blijven bestaan. */
    suspend fun dockerRemove(id: String): ActionResult = unsupported()
    suspend fun dockerRemoveVolume(name: String): ActionResult = unsupported()
    suspend fun dockerCreateNetwork(name: String): ActionResult = unsupported()
    suspend fun dockerRemoveNetwork(name: String): ActionResult = unsupported()
    /** start | stop | restart | update voor een heel Compose-project. */
    suspend fun composeAction(project: String, action: String): ActionResult = unsupported()
    /** image-verwijzing -> digests zoals die nu op de server staan (om te vergelijken met de nieuwste versie). */
    suspend fun imageDigests(): Map<String, List<String>> = unsupported()

    suspend fun journal(lines: Int = 300, errorsOnly: Int = 7): LogsResult = unsupported()
    /** Logregels zodra ze verschijnen, tot de verzamelaar stopt. */
    fun follow(source: LogSource): kotlinx.coroutines.flow.Flow<String> = unsupported()

    /** Uur (0-23) van de dagelijkse geplande back-up, of null als er geen is. */
    suspend fun backupSchedule(): Int? = unsupported()
    suspend fun setBackupSchedule(hour: Int?): ActionResult = unsupported()
    /** De ingebouwde back-up zoals die op de server is ingesteld, of null. */
    suspend fun backupPlan(): BackupPlan? = unsupported()
    suspend fun saveBackupPlan(plan: BackupPlan): ActionResult = unsupported()
    /** Zet de ingebouwde back-up uit; gemaakte back-ups blijven staan. */
    suspend fun removeBackupPlan(): ActionResult = unsupported()
    suspend fun downloadBackup(fileName: String, out: File): Long = unsupported()
    /** Controleert een back-upbestand op beschadiging. */
    suspend fun verifyBackup(fileName: String): ActionResult = unsupported()
    /** Pakt een back-up uit in [targetDir]; "/" zet alles terug op de oorspronkelijke plek. */
    suspend fun restoreBackup(fileName: String, targetDir: String): ActionResult = unsupported()
    /** Mappen die op deze server zinvol zijn om te bewaren, met grootte. */
    suspend fun backupSuggestions(): List<DirUsage> = unsupported()

    suspend fun readText(root: String, path: String): TextFile = unsupported()
    suspend fun writeText(root: String, path: String, file: TextFile, newText: String): TextFile = unsupported()
    /** Hele map als .tar.gz. */
    suspend fun downloadFolder(root: String, path: String, out: File): Long = unsupported()
    suspend fun upload(root: String, dir: String, fileName: String, file: File): ActionResult
    /** Met voortgang in bytes. */
    suspend fun upload(root: String, dir: String, fileName: String, file: File, progress: (Long) -> Unit): ActionResult = upload(root, dir, fileName, file)
    suspend fun download(root: String, path: String, out: File, progress: (Long) -> Unit): Long = download(root, path, out)

    /** Maakt een poort van de server bereikbaar op 127.0.0.1 van dit apparaat, via de bestaande SSH-verbinding. Geeft de lokale poort. */
    suspend fun forward(remoteHost: String, remotePort: Int): Int = unsupported()
    /** "adres:poort" op de server achter een poort van [forward], of null als die niet van ons is. */
    fun forwardedTo(localPort: Int): String? = null
}

private fun unsupported(): Nothing = throw ApiException(501, "Not supported in this mode")

sealed interface LogSource {
    /** [priority] 7 = alles, 4 = waarschuwingen en erger, 3 = fouten. */
    data class Journal(val priority: Int = 7) : LogSource
    data class Service(val name: String) : LogSource
    data class Container(val id: String, val name: String = id) : LogSource
    data class LogFile(val path: String) : LogSource
}
