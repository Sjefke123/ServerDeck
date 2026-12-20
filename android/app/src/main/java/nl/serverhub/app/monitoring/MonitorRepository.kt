package nl.serverhub.app.monitoring

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import nl.serverhub.app.Clients
import nl.serverhub.app.model.ConnectionEvent
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.notifications.Notifier
import nl.serverhub.app.serverapi.SystemInfo
import nl.serverhub.app.storage.HubJson
import nl.serverhub.app.storage.HubStore
import okhttp3.WebSocket

/**
 * Centrale, live monitoring: WebSocket voor realtime systeemmetrics (met automatische reconnect + terugval op polling)
 * en periodiek poll van Docker/services/back-ups/app-health/integraties.
 */
class MonitorRepository(
    private val ctx: Context, private val store: HubStore, private val clients: Clients,
    private val notifier: Notifier, private val scope: CoroutineScope,
) {
    private val fetcher = SnapshotFetcher(clients)
    private val _snapshot = MutableStateFlow(Snapshot())
    val snapshot: StateFlow<Snapshot> = _snapshot
    private val _conn = MutableStateFlow(ConnState.CONNECTING)
    val conn: StateFlow<ConnState> = _conn
    /** Laatste 90 metingen, voor grafieken. */
    private val _history = MutableStateFlow<List<SystemInfo>>(emptyList())
    val history: StateFlow<List<SystemInfo>> = _history

    private var job: Job? = null
    private var ws: WebSocket? = null
    private var lastWsAt = 0L
    private var lastConnOk: Boolean? = null
    private val scanned = HashSet<String>()
    private var lastUpdatesAt = 0L

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch { loop() }
    }

    fun stop() { scope.launch { store.activeProfile()?.let { flushMetrics(it.id) } }; job?.cancel(); job = null; ws?.cancel(); ws = null }

    /** Forceer onmiddellijk verversen (pull-to-refresh / na een actie). */
    suspend fun refreshNow() { runOnce(withSlow = true) }

    private suspend fun loop() {
        var backoff = 2_000L
        var tick = 0
        while (currentCoroutineContext().isActive) {
            val s = store.settings.get()
            val ok = runOnce(withSlow = tick % 4 == 0)
            tick++
            if (ok) { backoff = 2_000L; ensureWs(); }
            else { _conn.value = ConnState.OFFLINE }
            val wait = if (ok) s.monitorIntervalSec * 1000L else backoff.also { backoff = (backoff * 2).coerceAtMost(60_000L) }.coerceAtLeast(s.monitorIntervalSec * 1000L / 2)
            delay(wait)
        }
    }

    private suspend fun runOnce(withSlow: Boolean): Boolean {
        val profile = store.activeProfile()
        if (profile == null) { _conn.value = ConnState.NO_PROFILE; return false }
        val apps = store.apps.get()
        val wantUpdates = withSlow && System.currentTimeMillis() - lastUpdatesAt > 30 * 60_000L
        val snap = fetcher.fetch(profile, apps, withSlow, wantUpdates).let { s ->
            // Houd de trage onderdelen van de vorige snapshot vast bij een 'snelle' ronde
            val prev = _snapshot.value
            if (s.serverReachable && s.updates != null) lastUpdatesAt = System.currentTimeMillis()
            if (!withSlow && s.serverReachable) s.copy(docker = prev.docker, services = prev.services, backup = prev.backup, updates = prev.updates)
            else if (s.serverReachable && s.updates == null) s.copy(updates = prev.updates) else s
        }
        _snapshot.value = snap
        _conn.value = if (snap.serverReachable) ConnState.ONLINE else ConnState.OFFLINE
        snap.system?.let { pushHistory(it) }
        recordConnection(profile, snap)
        recordMetric(profile.id, HistoryMath.sample(System.currentTimeMillis(), if (snap.serverReachable) snap.system else null))
        if (snap.serverReachable && store.settings.get().offlineCache) cache(profile, snap)
        if (!snap.serverReachable) loadCache(profile)
        notifier.process(snap)
        if (snap.serverReachable && profile.backend == nl.serverhub.app.model.Backend.SSH && scanned.add(profile.id)) scope.launch { runCatching { nl.serverhub.app.appmanager.AutoDiscovery.run(ctx.applicationContext as nl.serverhub.app.HubApp, profile) } }
        return snap.serverReachable
    }

    private val pending = ArrayList<nl.serverhub.app.serverapi.MetricSample>()
    private var lastFlush = 0L
    private suspend fun recordMetric(profileId: String, s: nl.serverhub.app.serverapi.MetricSample) {
        pending += s
        if (pending.size >= 6 || System.currentTimeMillis() - lastFlush > 120_000) flushMetrics(profileId)
    }
    suspend fun flushMetrics(profileId: String) {
        if (pending.isEmpty()) return
        val add = pending.toList(); pending.clear(); lastFlush = System.currentTimeMillis()
        val cutoff = lastFlush - 24 * 3600_000L
        store.metrics.update { m -> m + (profileId to ((m[profileId].orEmpty() + add).filter { it.t >= cutoff }.takeLast(3000))) }
    }

    private fun pushHistory(s: SystemInfo) { _history.value = (_history.value + s).takeLast(90) }

    private suspend fun recordConnection(p: ServerProfile, snap: Snapshot) {
        if (lastConnOk == snap.serverReachable) return
        lastConnOk = snap.serverReachable
        store.connHistory.update { (it + ConnectionEvent(System.currentTimeMillis(), p.id, snap.serverReachable, snap.error ?: "verbonden")).takeLast(100) }
        if (!snap.serverReachable) store.log("WARN", "monitor", "Server onbereikbaar: ${snap.error}")
    }

    private suspend fun cache(p: ServerProfile, snap: Snapshot) {
        val sys = snap.system ?: return
        store.statusCache.update { it + (p.id to HubJson.encodeToString(CachedStatus.serializer(), CachedStatus(snap.time, sys))) }
    }

    /** Offline modus: toon de laatst bekende systeemgegevens, duidelijk gemarkeerd als 'uit cache'. */
    private suspend fun loadCache(p: ServerProfile) {
        val raw = store.statusCache.get()[p.id] ?: return
        val c = runCatching { HubJson.decodeFromString(CachedStatus.serializer(), raw) }.getOrNull() ?: return
        _snapshot.value = _snapshot.value.copy(system = c.system, time = c.time, fromCache = true)
    }

    private suspend fun ensureWs() {
        if (ws != null && System.currentTimeMillis() - lastWsAt < 30_000) return
        ws?.cancel(); ws = null
        val p = store.activeProfile() ?: return
        val api = clients.api(p).takeIf { p.backend == nl.serverhub.app.model.Backend.API } ?: return
        ws = api.openMetrics({ s ->
            lastWsAt = System.currentTimeMillis()
            _snapshot.update { it.copy(system = s, serverReachable = true, fromCache = false, time = lastWsAt) }
            pushHistory(s)
        }, { _ -> ws = null })
        lastWsAt = System.currentTimeMillis()
    }
}

@kotlinx.serialization.Serializable
data class CachedStatus(val time: Long, val system: SystemInfo)
