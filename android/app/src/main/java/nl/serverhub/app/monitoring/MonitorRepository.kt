package nl.serverhub.app.monitoring

import kotlinx.coroutines.sync.withLock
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
    /** Laatste minuten, voor de live grafiek. */
    val live = MutableStateFlow<List<nl.serverhub.app.serverapi.MetricSample>>(emptyList())
    private val round = kotlinx.coroutines.sync.Mutex()
    private var shownProfile: String? = null
    private var slowAt = 0L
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

    fun stop() { scope.launch { flushMetrics() }; job?.cancel(); job = null; ws?.cancel(); ws = null }

    /** Forceer onmiddellijk verversen (pull-to-refresh / na een actie). */
    suspend fun refreshNow(updates: Boolean = false) { if (updates) lastUpdatesAt = 0; runOnce(withSlow = true) }

    private suspend fun loop() {
        var backoff = 2_000L
        while (currentCoroutineContext().isActive) {
            val s = store.settings.get()
            val ok = runOnce(withSlow = false)
            if (ok) { backoff = 2_000L; ensureWs(); }
            else { _conn.value = ConnState.OFFLINE }
            val wait = if (ok) s.monitorIntervalSec * 1000L else backoff.also { backoff = (backoff * 2).coerceAtMost(60_000L) }.coerceAtLeast(s.monitorIntervalSec * 1000L / 2)
            delay(wait)
        }
    }

    private suspend fun runOnce(withSlow: Boolean): Boolean = round.withLock { measure(withSlow) }
    private suspend fun measure(force: Boolean): Boolean {
        val profile = store.activeProfile()
        if (profile == null) { _conn.value = ConnState.NO_PROFILE; return false }
        // andere server gekozen: geen gegevens van de vorige laten staan
        if (shownProfile != profile.id) { flushMetrics(); cachedAt = 0; shownProfile = profile.id; _snapshot.value = Snapshot(); _history.value = emptyList(); live.value = emptyList(); _conn.value = ConnState.CONNECTING; slowAt = 0; lastUpdatesAt = 0; lastConnOk = null }
        val withSlow = force || System.currentTimeMillis() - slowAt > 60_000
        val apps = store.apps.get()
        val wantUpdates = withSlow && System.currentTimeMillis() - lastUpdatesAt > 30 * 60_000L
        val snap = fetcher.fetch(profile, apps, withSlow, wantUpdates).let { s ->
            // Houd de trage onderdelen van de vorige snapshot vast bij een 'snelle' ronde
            val prev = _snapshot.value
            if (s.serverReachable && s.updates != null) lastUpdatesAt = System.currentTimeMillis()
            // na een onderbreking meteen alles opnieuw ophalen, anders ontbreken containers en apps nog een minuut
            if (!s.serverReachable) slowAt = 0 else if (withSlow) slowAt = System.currentTimeMillis()
            if (!withSlow && s.serverReachable) s.copy(docker = prev.docker, services = prev.services, backup = prev.backup, updates = prev.updates, reboot = prev.reboot, appHealth = prev.appHealth, appNames = prev.appNames)
            else if (s.serverReachable && s.updates == null) s.copy(updates = prev.updates) else s
        }
        if (store.activeProfile()?.id != profile.id) return measure(true)   // tijdens het meten is een andere server gekozen
        _snapshot.value = snap
        _conn.value = if (snap.serverReachable) ConnState.ONLINE else ConnState.OFFLINE
        snap.system?.let { pushHistory(it) }
        recordConnection(profile, snap)
        val sample = HistoryMath.sample(System.currentTimeMillis(), if (snap.serverReachable) snap.system else null)
        live.value = (live.value + sample).filter { sample.t - it.t < 10 * 60_000L }.takeLast(200); recordMetric(profile.id, sample)
        if (snap.serverReachable && store.settings.get().offlineCache) cache(profile, snap)
        if (!snap.serverReachable) loadCache(profile)
        notifier.process(profile, snap)
        if (snap.serverReachable && scanned.add(profile.id)) (ctx.applicationContext as nl.serverhub.app.HubApp).scan.once(profile)
        return snap.serverReachable
    }

    /** Per server: na wisselen mogen metingen van de vorige niet bij de nieuwe terechtkomen. */
    private val pending = ArrayList<Pair<String, nl.serverhub.app.serverapi.MetricSample>>()
    private var lastFlush = 0L
    internal suspend fun recordMetric(profileId: String, s: nl.serverhub.app.serverapi.MetricSample) {
        val n = synchronized(pending) { pending += profileId to s; pending.size }
        if (n >= 6 || System.currentTimeMillis() - lastFlush > 120_000) flushMetrics()
    }
    suspend fun flushMetrics() {
        val add = synchronized(pending) { pending.toList().also { pending.clear() } }; if (add.isEmpty()) return
        lastFlush = System.currentTimeMillis()
        val cutoff = lastFlush - 24 * 3600_000L
        store.metrics.update { m -> m + add.groupBy({ it.first }, { it.second }).mapValues { (id, l) -> (m[id].orEmpty() + l).filter { it.t >= cutoff }.takeLast(3000) } }
    }

    private fun pushHistory(s: SystemInfo) { _history.value = (_history.value + s).takeLast(90) }

    private suspend fun recordConnection(p: ServerProfile, snap: Snapshot) {
        if (lastConnOk == snap.serverReachable) return
        lastConnOk = snap.serverReachable
        store.connHistory.update { (it + ConnectionEvent(System.currentTimeMillis(), p.id, snap.serverReachable, snap.error ?: "connected")).takeLast(100) }
        if (!snap.serverReachable) store.log("WARN", "monitor", "Server unreachable: ${snap.error}")
    }

    private var cachedAt = 0L
    private suspend fun cache(p: ServerProfile, snap: Snapshot) {
        val sys = snap.system ?: return; if (System.currentTimeMillis() - cachedAt < 5 * 60_000L) return; cachedAt = System.currentTimeMillis()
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
