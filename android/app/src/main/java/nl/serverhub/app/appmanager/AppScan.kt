package nl.serverhub.app.appmanager

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import nl.serverhub.app.HubApp
import nl.serverhub.app.diagnostics.ErrorSink
import nl.serverhub.app.model.AppEntry
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.model.WidgetConfig
import nl.serverhub.app.model.WidgetType

/** Zoekt apps op de achtergrond; van scherm wisselen onderbreekt niets. */
class AppScan(private val hub: HubApp) {
    data class State(val running: Boolean = false, val progress: AppScanner.Progress = AppScanner.Progress(0, 0, 0), val summary: String? = null, val failed: Boolean = false, val details: String = "")
    val state = MutableStateFlow(State())
    private val prefs = hub.getSharedPreferences("scan", 0); private var job: Job? = null
    fun lastScan(profileId: String) = prefs.getLong("at:$profileId", 0L)

    /** Bij het openen: alleen zoeken als het lang geleden is of als een nieuwere versie meer kan herkennen. */
    fun once(p: ServerProfile) { if (System.currentTimeMillis() - lastScan(p.id) > 24 * 3600_000L || prefs.getInt("v:${p.id}", 0) != VERSION) start(p, quiet = true) }
    fun cancel() { job?.cancel() }

    fun start(p: ServerProfile, quiet: Boolean = false) {
        if (state.value.running) return
        state.value = State(running = true)
        job = hub.appScope.launch {
            try {
                val backend = hub.clients.hub(p) ?: error("The login of this server is not saved.")
                val ignored = if (quiet) hub.store.settings.get().ignoredUrls else emptyList()   // zelf verwijderd: niet stiekem terugzetten
                val fresh = ArrayList<AppEntry>()
                val r = AppScanner(backend, p).scan({ pr -> state.value = state.value.copy(progress = pr) }) { found ->
                    val keep = found.filter { f -> ignored.none { AppCatalog.sameAddress(it, f.url) } }; var n = 0
                    hub.store.apps.update { cur -> val (m, k) = AppCatalog.merge(cur, keep); n = k; val ids = cur.map { it.id }.toSet(); synchronized(fresh) { fresh += m.filter { it.id !in ids } }; AppCatalog.recategorize(m) }
                    n
                }
                if (fresh.isNotEmpty()) hub.store.widgets.update { w -> var o = w.maxOfOrNull { it.order } ?: 0; w + fresh.map { WidgetConfig(WidgetType.APP, true, ++o, false, appId = it.id) } }
                prefs.edit().putLong("at:${p.id}", System.currentTimeMillis()).putInt("v:${p.id}", VERSION).apply()
                state.value = State(summary = r.summary("phone").takeUnless { quiet && r.added == 0 }, details = "ServerDeck ${nl.serverhub.app.BuildConfig.VERSION_NAME}, Android\n${r.details}")
                hub.monitor.refreshNow()
            } catch (e: TimeoutCancellationException) { state.value = State(failed = true, summary = "The server took too long to answer. Try again.") }
            catch (e: CancellationException) { state.value = State(summary = "Search stopped. The apps found so far are kept."); throw e }
            catch (e: Exception) { ErrorSink.log("scan", e.message); state.value = State(failed = !quiet, summary = if (quiet) null else "Searching for apps did not work: ${e.message}") }
        }
    }
    fun dismiss() { state.value = state.value.copy(summary = null) }
    private companion object { const val VERSION = 2 }
}
