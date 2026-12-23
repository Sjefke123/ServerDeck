package nl.serverhub.app

import android.app.Application
import android.content.Context
import kotlinx.coroutines.*
import nl.serverhub.app.browser.TabManager
import nl.serverhub.app.monitoring.MonitorRepository
import nl.serverhub.app.notifications.Notifier
import nl.serverhub.app.notifications.MonitorWorker
import nl.serverhub.app.security.SecretStore
import nl.serverhub.app.storage.HubStore

class HubApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var store: HubStore; private set
    lateinit var secrets: SecretStore; private set
    lateinit var clients: Clients; private set
    lateinit var monitor: MonitorRepository; private set
    lateinit var tabs: TabManager; private set
    lateinit var notifier: Notifier; private set
    /** Nieuwste gevonden app-versie (als nieuwer dan de huidige). */
    val availableUpdate: nl.serverhub.app.update.UpdateInfo? get() = updater.available
    /** Staat de app nu op het scherm? */
    @Volatile var foreground = false
    /** Laatste regels van het eigen logboek. */
    @Volatile var recentLog: List<String> = emptyList(); private set
    lateinit var scan: nl.serverhub.app.appmanager.AppScan; private set
    val transfers = nl.serverhub.app.files.Transfers(appScope)
    /** Loopt er iets dat de verbinding nodig heeft, ook als de app niet op het scherm staat? */
    val busy: Boolean get() = ssh.sessions.value.isNotEmpty() || transfers.busy || scan.state.value.running
    lateinit var ssh: nl.serverhub.app.ssh.SshManager; private set

    lateinit var google: nl.serverhub.app.backup.GoogleSync; private set
    lateinit var restorePoints: nl.serverhub.app.backup.RestorePoints; private set
    lateinit var updater: nl.serverhub.app.update.AppUpdater; private set

    /** Zet een complete configuratie terug (import, herstelpunt, Google). De vergrendeling hoort bij dit toestel en blijft zoals hij is. */
    suspend fun applyConfig(s: nl.serverhub.app.backup.ConfigSnapshot) {
        val lock = store.settings.get().biometricLock
        nl.serverhub.app.backup.HubConfigBackup.apply(s.copy(settings = s.settings.copy(biometricLock = lock)), store, secrets)
        clients.invalidate(); appScope.launch { monitor.refreshNow() }
    }

    /** Wist alles wat ServerDeck op dit toestel bewaart. De server zelf blijft zoals hij is. */
    suspend fun eraseAll() {
        withContext(Dispatchers.Main) { tabs.closeAll(); tabs.clearCacheAndSessions(); ssh.closeAll() }
        google.signOut(); secrets.clearAll(); restorePoints.clear(); clients.invalidate(); store.clear(); nl.serverhub.app.appmanager.AppIconStore.wipe(this)
        java.io.File(filesDir, "last_crash.txt").delete(); cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    override fun onCreate() {
        super.onCreate()
        // Android levert een afgeslankte 'BC'-provider; JSch heeft de volledige nodig (Ed25519, curve25519, chacha20 enz.).
        java.security.Security.removeProvider("BC")
        java.security.Security.insertProviderAt(org.bouncycastle.jce.provider.BouncyCastleProvider(), 1)
        nl.serverhub.ui.DeckFonts.assets = assets
        store = HubStore(this)
        secrets = SecretStore(this)
        clients = Clients(store, secrets)
        notifier = Notifier(this, store)
        tabs = TabManager(this, store, appScope)
        monitor = MonitorRepository(this, store, clients, notifier, appScope)
        ssh = nl.serverhub.app.ssh.SshManager(store, secrets, appScope)
        scan = nl.serverhub.app.appmanager.AppScan(this)
        nl.serverhub.app.diagnostics.ErrorSink.sink = { tag, msg -> appScope.launch { store.log("ERROR", tag, msg) } }
        google = nl.serverhub.app.backup.GoogleSync(this).also { it.start() }
        restorePoints = nl.serverhub.app.backup.RestorePoints(this); updater = nl.serverhub.app.update.AppUpdater(this)
        appScope.launch { delay(20_000); runCatching { restorePoints.daily() }.onFailure { store.log("ERROR", "restore-point", it.message ?: "failed") } }
        notifier.createChannels()
        appScope.launch { runCatching { nl.serverhub.app.appmanager.AppIconStore.migrate(this@HubApp) }; store.migrate(); store.errorLog.flow.collect { l -> val f = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US); recentLog = l.map { "${f.format(java.util.Date(it.time))} ${it.level} ${it.tag}: ${it.message}" } } }
        appScope.launch { MonitorWorker.schedule(this@HubApp, store.settings.get().backgroundCheckMinutes) }
        Thread.setDefaultUncaughtExceptionHandler(CrashLogger(this, Thread.getDefaultUncaughtExceptionHandler()))
    }
}

val Context.hub: HubApp get() = applicationContext as HubApp

/** Schrijft crashes (zonder gevoelige data) naar een bestand zodat ze in Diagnostiek verschijnen. */
class CrashLogger(private val ctx: Context, private val next: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(t: Thread, e: Throwable) {
        runCatching { java.io.File(ctx.filesDir, "last_crash.txt").writeText("${System.currentTimeMillis()}\n${e.stackTraceToString().take(6000)}") }
        next?.uncaughtException(t, e)
    }
}
