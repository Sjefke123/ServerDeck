package nl.serverhub.app.monitoring

import nl.serverhub.app.serverapi.*

/** Eén momentopname van alles wat ServerDeck bewaakt. Ontbrekende onderdelen zijn null (niet geconfigureerd / niet beschikbaar). */
data class Snapshot(
    val time: Long = 0,
    val serverReachable: Boolean = false,
    val error: String? = null,
    val system: SystemInfo? = null,
    val docker: DockerOverview? = null,
    val services: List<ServiceInfo>? = null,
    val backup: BackupOverview? = null,
    val updates: UpdatesInfo? = null,
    /** De server moet herstarten om updates af te ronden. */
    val reboot: Boolean = false,
    /** appId -> bereikbaar */
    val appHealth: Map<String, Boolean> = emptyMap(),
    val appNames: Map<String, String> = emptyMap(),
    val fromCache: Boolean = false,
)

enum class ConnState { CONNECTING, ONLINE, OFFLINE, NO_PROFILE }
