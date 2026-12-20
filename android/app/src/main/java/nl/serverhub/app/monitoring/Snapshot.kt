package nl.serverhub.app.monitoring

import nl.serverhub.app.amp.AmpInstance
import nl.serverhub.app.immich.ImmichInfo
import nl.serverhub.app.n8n.N8nExecution
import nl.serverhub.app.n8n.N8nWorkflow
import nl.serverhub.app.serverapi.*

/** Eén momentopname van alles wat SERVER HUB bewaakt. Ontbrekende onderdelen zijn null (niet geconfigureerd / niet beschikbaar). */
data class Snapshot(
    val time: Long = 0,
    val serverReachable: Boolean = false,
    val error: String? = null,
    val system: SystemInfo? = null,
    val docker: DockerOverview? = null,
    val services: List<ServiceInfo>? = null,
    val backup: BackupOverview? = null,
    val updates: UpdatesInfo? = null,
    /** appId -> bereikbaar */
    val appHealth: Map<String, Boolean> = emptyMap(),
    val appNames: Map<String, String> = emptyMap(),
    val amp: List<AmpInstance>? = null,
    val ampError: String? = null,
    val immich: ImmichInfo? = null,
    val n8nWorkflows: List<N8nWorkflow>? = null,
    val n8nExecutions: List<N8nExecution>? = null,
    val fromCache: Boolean = false,
)

enum class ConnState { CONNECTING, ONLINE, OFFLINE, NO_PROFILE }
