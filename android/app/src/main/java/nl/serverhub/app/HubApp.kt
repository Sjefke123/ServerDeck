package nl.serverhub.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
    var availableUpdate: nl.serverhub.app.update.UpdateInfo? by androidx.compose.runtime.mutableStateOf(null)
    /** Welk tabblad het Server-scherm moet openen (1 = Updates); wordt na gebruik teruggezet. */
    var pendingServerTab: Int = 0
    lateinit var ssh: nl.serverhub.app.ssh.SshManager; private set

    lateinit var google: nl.serverhub.app.backup.GoogleSync; private set

    override fun onCreate() {
        super.onCreate()
        // Android levert een afgeslankte 'BC'-provider; JSch heeft de volledige nodig (Ed25519, curve25519, chacha20 enz.).
        java.security.Security.removeProvider("BC")
        java.security.Security.insertProviderAt(org.bouncycastle.jce.provider.BouncyCastleProvider(), 1)
        store = HubStore(this)
        secrets = SecretStore(this)
        clients = Clients(store, secrets)
        notifier = Notifier(this, store)
        tabs = TabManager(this, store, appScope)
        monitor = MonitorRepository(this, store, clients, notifier, appScope)
        ssh = nl.serverhub.app.ssh.SshManager(store, secrets, appScope)
        nl.serverhub.app.diagnostics.ErrorSink.sink = { tag, msg -> appScope.launch { store.log("ERROR", tag, msg) } }
        google = nl.serverhub.app.backup.GoogleSync(this).also { it.start() }
        notifier.createChannels()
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
