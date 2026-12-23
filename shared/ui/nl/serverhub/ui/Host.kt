package nl.serverhub.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.serverapi.*
import java.io.File

/** Alle pagina's van een server; op beide apparaten hetzelfde. */
enum class PageId(val label: String, val icon: ImageVector, val group: String) {
    DASH("Dashboard", Icons.Rounded.SpaceDashboard, ""), APPS("Apps", Icons.Rounded.Apps, ""),
    DOCKER("Docker", Icons.Rounded.ViewInAr, "Server"), SERVICES("Services", Icons.Rounded.MiscellaneousServices, "Server"), SYSTEM("System", Icons.Rounded.Memory, "Server"), STORAGE("Storage", Icons.Rounded.Storage, "Server"), FILES("Files", Icons.Rounded.Folder, "Server"), TERMINAL("Terminal", Icons.Rounded.Terminal, "Server"),
    UPDATES("Updates", Icons.Rounded.SystemUpdateAlt, "Maintenance"), BACKUPS("Backups", Icons.Rounded.Backup, "Maintenance"), LOGS("Logs", Icons.Rounded.ReceiptLong, "Maintenance"),
}

/** Openstaande opdracht voor een pagina, bv. "toon het log van deze container". */
sealed interface PageIntent {
    data class ShowLog(val source: LogSource) : PageIntent
    data class OpenFolder(val path: String) : PageIntent
    data class FindService(val name: String) : PageIntent
    data class FindContainer(val name: String) : PageIntent
}

/** Wat de gedeelde schermen van de app zelf nodig hebben. */
interface DeckHost {
    val toasts: Toasts
    /** false = venster verborgen of app op de achtergrond: dan niet blijven verversen. */
    val visible: Boolean
    var intent: PageIntent?
    fun go(page: PageId, intent: PageIntent? = null)
    /** Eigen logboek van ServerDeck. */
    fun ownLog(): List<String>
    /** Naar de herstelpunten van ServerDeck zelf. */
    fun openRestore()
}
val LocalHost = staticCompositionLocalOf<DeckHost> { error("Geen app") }

/** Eén verbonden server. */
interface ServerLink {
    val profile: ServerProfile
    val backend: HubBackend
    val system: SystemInfo?
    val docker: DockerOverview?
    val services: List<ServiceInfo>?
    /** [slow]: ook containers, diensten en back-up opnieuw ophalen; [updates]: ook meteen opnieuw tellen welke updates er wachten. */
    fun refresh(slow: Boolean = false, updates: Boolean = false)
    fun openTerminal(title: String? = null, command: String? = null)
    fun updateProfile(p: ServerProfile)
    /** De serverupdate loopt nu op de server: meld het als hij klaar is. */
    fun upgradeStarted() {}
}

/** Laat de gebruiker een plek kiezen en schrijft het bestand daarheen. */
fun interface FileSaver { fun save(name: String, busy: (Boolean) -> Unit, write: suspend (File) -> Unit) }
