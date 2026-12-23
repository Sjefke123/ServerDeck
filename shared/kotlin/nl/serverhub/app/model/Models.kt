package nl.serverhub.app.model

import kotlinx.serialization.Serializable
import java.util.UUID

enum class ConnectionType(val label: String) { LAN("LAN / local IP"), TAILSCALE("Tailscale"), DOMAIN("Own domain name") }

/** Eén serverprofiel. Geheimen (token, wachtwoorden) staan NIET hier maar in SecretStore. */
@Serializable
data class ServerProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    /** Basis-URL van de server-API, bv. https://host:8443 */
    val apiUrl: String = "",
    val backend: Backend = Backend.SSH,
    val sshKeyId: String = "",
    /** Extra toegestane mappen voor bestandsbeheer (naast de thuismap), komma-gescheiden absolute paden. */
    val fileRoots: String = "",
    val backupDir: String = "",
    val backupCommand: String = "",
    /** Optionele startpagina/homepage van de server (bv. dashboard). */
    val homeUrl: String = "",
    val connectionType: ConnectionType = ConnectionType.TAILSCALE,
    /** SHA-256 (hex) van het servercertificaat dat de gebruiker expliciet heeft vertrouwd (self-signed). */
    val pinnedCertSha256: String? = null,
    val sshHost: String = "",
    val sshPort: Int = 22,
    val sshUser: String = "",
) {
    /** Adres om aan de gebruiker te tonen. */
    fun address(): String = if (backend == Backend.SSH) (sshHost.ifBlank { "(no host)" } + ":" + sshPort) else apiUrl
}

enum class Backend(val label: String) { SSH("Direct via SSH (nothing to install on the server)"), API("server API service (optional)") }

enum class AppCategory(val label: String) {
    PHOTOS("Photos"), GAMING("Gaming"), AI("AI"), AUTOMATION("Automation"), DEVELOPMENT("Development"),
    SERVER("Server management"), FILES("Files"), MONITORING("Monitoring"),
    MEDIA("Media"), SECURITY("Security"), NETWORK("Network"), PRODUCTIVITY("Productivity"), OTHER("Other")
}

enum class BrowserMode(val label: String) { INTERNAL("In ServerDeck"), CUSTOM_TAB("Custom Tab"), EXTERNAL("External browser") }
enum class AppAuthMode(val label: String) { NONE("None"), SESSION("Log in inside the app (cookies)"), BASIC("HTTP Basic") }

@Serializable
data class AppEntry(
    val id: String = UUID.randomUUID().toString(),
    val profileId: String,
    val name: String,
    val url: String,
    val port: Int? = null,
    /** Naam van een ingebouwd icoon (zie ui/Icons.kt) */
    val icon: String = "apps",
    val description: String = "",
    val category: AppCategory = AppCategory.OTHER,
    val favorite: Boolean = false,
    val order: Int = 0,
    val hidden: Boolean = false,
    val browserMode: BrowserMode = BrowserMode.INTERNAL,
    /** Pad voor health-check, bv. "/api/server/ping". Leeg = alleen root-URL. */
    val healthPath: String = "",
    val authMode: AppAuthMode = AppAuthMode.NONE,
    val basicUser: String = "",
    val monitoring: Boolean = true,
    /** manual | docker | config */
    val source: String = "manual",
    val lastOpened: Long = 0L,
    /** Map/groep waar de app bij hoort, bv. het Compose-project "immich". Leeg = los. */
    val group: String = "",
    /** Containernaam op de server; leeg als het geen container is. */
    val container: String = "",
    /** "adres:poort" op de server zelf. Gevuld = openen via de beveiligde SSH-verbinding, omdat dit apparaat er niet rechtstreeks bij kan. */
    val tunnel: String = "",
    /** Sleutel van het merklogo in brands.txt. */
    val brand: String = "",
) {
    fun healthUrl(): String = url.trimEnd('/') + (if (healthPath.isBlank()) "" else "/" + healthPath.trimStart('/'))
}

enum class ThemeMode(val label: String) {
    CLAUDE_DARK("Warm Dark"), CLAUDE_LIGHT("Warm Light"), SYSTEM("Automatic"), DARK("Dark"), LIGHT("Light"), AMOLED("AMOLED black"),
    OCEAN("Ocean"), SUNSET("Sunset"), FOREST("Forest"), ROSE("Rose night"), PAPER("Paper")
}

@Serializable
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.AMOLED,
    val accentHex: String = "10B981",
    val animations: Boolean = true,
    val biometricLock: Boolean = false,
    val offlineCache: Boolean = true,
    val monitorIntervalSec: Int = 30,
    val backgroundCheckMinutes: Int = 15,
    val browserJavaScript: Boolean = true,
    val browserThirdPartyCookies: Boolean = false,
    val activeProfileId: String = "",
    val onboardingDone: Boolean = false,
    val startPage: String = "home",
    val terminalFontSize: Int = 12,
    val updateRepo: String = "Sjefke123/ServerDeck",
    val updateBranch: String = "main",
    /** URL's die de gebruiker bewust uit de catalogus verwijderde; automatisch scannen voegt ze niet opnieuw toe. */
    val ignoredUrls: List<String> = emptyList(),
)

enum class WidgetType(val label: String) {
    CPU("CPU"), RAM("RAM"), STORAGE("Storage"), NETWORK("Network"), UPTIME("Uptime"), DOCKER("Docker"), BACKUPS("Backups"),
    NOTIFICATIONS("Notifications"), RECENT("Recently opened"), APP("App/container"), CHART("Live chart")
}

@Serializable
data class WidgetConfig(val type: WidgetType, val enabled: Boolean = true, val order: Int = 0, val wide: Boolean = false,
    /** Alleen bij type APP: een app uit de catalogus, of een containernaam. */
    val appId: String? = null, val container: String? = null) {
    val key: String get() = type.name + ":" + (appId ?: container ?: "")
}

enum class NotifCategory(val label: String, val channel: String) {
    SERVER("Server online/offline", "server"), CPU("CPU too high", "resources"), RAM("RAM too high", "resources"),
    DISK("Storage almost full", "resources"), DOCKER("Docker container stopped", "apps"), BACKUP("Backup failed", "backup"), SERVICE("Service problems", "apps"),
    MAINTENANCE("Maintenance", "server")
}

@Serializable
data class NotifRule(
    val category: NotifCategory,
    val enabled: Boolean = true,
    /** Drempel in % (CPU/RAM/DISK); anders genegeerd */
    val threshold: Int = 90,
    val highPriority: Boolean = true,
)

@Serializable
data class NotifRecord(
    val id: String = UUID.randomUUID().toString(),
    val time: Long,
    val category: NotifCategory,
    val title: String,
    val text: String,
    val high: Boolean = false,
    val read: Boolean = false,
)

@Serializable
data class LogEntry(val time: Long, val level: String, val tag: String, val message: String)

@Serializable
data class ConnectionEvent(val time: Long, val profileId: String, val ok: Boolean, val detail: String)

@Serializable
data class BrowserHistoryItem(val time: Long, val title: String, val url: String)

@Serializable
data class SavedTab(val id: String, val title: String, val url: String, val appId: String? = null)

@Serializable
data class SshKey(val id: String = UUID.randomUUID().toString(), val name: String, val publicKey: String)

/** Door de gebruiker goedgekeurde SSH-hostkey: host:port -> fingerprint */
@Serializable
data class KnownHost(val hostPort: String, val type: String, val fingerprintSha256: String)
