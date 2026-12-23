package nl.serverhub.desktop

import nl.serverhub.ui.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nl.serverhub.app.model.NotifRule
import nl.serverhub.app.model.NotifCategory
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.monitoring.Alert
import nl.serverhub.app.monitoring.AlertEvaluator
import nl.serverhub.app.monitoring.HistoryMath
import nl.serverhub.app.monitoring.Snapshot
import nl.serverhub.app.serverapi.*

/** Eén plek die een server bevraagt; alle schermen lezen hieruit. Zo wordt er nooit dubbel gevraagd, en in het systeemvak veel minder vaak. */
class ServerMonitor(private val conn: Conn, private val speed: () -> Speed, private val onAlert: (ServerProfile, Alert) -> Unit) {
    enum class Speed(val ms: Long) { LIVE(3_000), NORMAL(12_000), IDLE(60_000) }

    var system by mutableStateOf<SystemInfo?>(null); private set
    /** null = nog bezig met de eerste keer verbinden. */
    var online by mutableStateOf<Boolean?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    var lastSeen by mutableStateOf(0L); private set
    var docker by mutableStateOf<DockerOverview?>(null); private set
    var services by mutableStateOf<List<ServiceInfo>?>(null); private set
    var updates by mutableStateOf<UpdatesInfo?>(null); private set
    var backup by mutableStateOf<BackupStatus?>(null); private set
    var reboot by mutableStateOf(false); private set
    /** Laatste minuten, voor de live grafiek. */
    val live = mutableStateListOf<MetricSample>()
    /** Eén punt per minuut, maximaal 7 dagen; blijft bewaard. */
    val history = mutableStateListOf<MetricSample>()

    val problems: List<Problem> get() = Problems.of(online, error, system, docker, services, updates, backup, reboot)

    private var job: Job? = null; private val wake = Channel<Unit>(Channel.CONFLATED); private var slowAt = 0L; private var updatesAt = 0L; private var minuteAt = 0L; private var savedAt = 0L
    fun start() {
        if (job?.isActive == true) return
        if (history.isEmpty()) history.addAll(conn.store.metrics(conn.profile.id))
        job = conn.scope.launch { while (isActive) { val t = System.currentTimeMillis(); round(); val rest = speed().ms - (System.currentTimeMillis() - t); withTimeoutOrNull(rest.coerceAtLeast(700)) { wake.receive() } } }
    }
    /** Nu verversen, bv. na een actie of als het venster weer zichtbaar wordt. */
    fun refresh(slow: Boolean = false, updates: Boolean = false) { if (slow) slowAt = 0; if (updates) updatesAt = 0; wake.trySend(Unit) }
    fun retry() { conn.scope.launch { conn.exec.connect(); refresh(true) } }

    private suspend fun round() {
        val now = System.currentTimeMillis()
        try { system = conn.backend.system(); online = true; error = null; lastSeen = now } catch (e: CancellationException) { throw e } catch (e: Exception) { online = false; error = friendly(e) }
        val up = online == true; val sample = HistoryMath.sample(now, if (up) system else null)
        live.add(sample); while (live.size > 0 && (now - live.first().t > 10 * 60_000L || live.size > 400)) live.removeAt(0)
        if (now - minuteAt > 55_000) { minuteAt = now; history.add(sample); while (history.isNotEmpty() && now - history.first().t > 7 * 86400_000L) history.removeAt(0); if (now - savedAt > 5 * 60_000L) save() }
        val slow = up && now - slowAt > 60_000
        if (slow) { slowAt = now; slowRound(now) }
        alerts(now, slow)
    }
    private suspend fun slowRound(now: Long) = coroutineScope {
        val b = conn.backend
        val d = async { runCatching { b.docker() }.getOrNull() }; val s = async { runCatching { b.services() }.getOrNull() }; val r = async { runCatching { b.upgradeStatus().rebootRequired }.getOrNull() }; val bk = async { runCatching { b.backups().status }.getOrNull() }
        val u = if (now - updatesAt > 30 * 60_000L) async { runCatching { b.updates() }.getOrNull() } else null
        d.await()?.let { docker = it }; s.await()?.let { services = it }; r.await()?.let { reboot = it }; bk.await()?.let { backup = it }; u?.await()?.let { updates = it; updatesAt = now }
    }
    private fun alerts(now: Long, slow: Boolean) {
        val id = conn.profile.id; val prev = conn.store.alertState(id); val up = online == true
        val r = AlertEvaluator.evaluate(prev, Snapshot(now, up, error, system.takeIf { up }, docker.takeIf { slow }, services.takeIf { slow }, backup?.takeIf { slow }?.let { BackupOverview(status = it) }, updates.takeIf { slow }), NotifCategory.entries.map { NotifRule(it) })
        if (r.newState != prev) conn.store.saveAlertState(id, r.newState)
        // de allereerste keer alleen onthouden hoe het erbij staat, niet alles als nieuws melden
        if (prev.isNotEmpty()) r.alerts.forEach { onAlert(conn.profile, it) }
    }
    fun save() { savedAt = System.currentTimeMillis(); runCatching { conn.store.saveMetrics(conn.profile.id, history.toList()) } }
}
