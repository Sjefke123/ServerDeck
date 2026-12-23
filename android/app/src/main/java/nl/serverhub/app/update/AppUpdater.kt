package nl.serverhub.app.update

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.BuildConfig
import nl.serverhub.app.HubApp
import nl.serverhub.app.diagnostics.ErrorSink
import nl.serverhub.app.model.AppSettings
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*

/** Bijwerken van ServerDeck zelf. Hoort bij de app en niet bij een scherm, zodat een download gewoon doorloopt. */
class AppUpdater(private val hub: HubApp) {
    var available by mutableStateOf<UpdateInfo?>(null); private set
    var checking by mutableStateOf(false); private set
    var progress by mutableStateOf<Float?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    var hint by mutableStateOf<String?>(null); private set
    var checkedAt by mutableLongStateOf(0L); private set
    /** Weggeklikt met "Later": een dag lang niet nog eens vragen, ook niet na een herstart. Op Home en in Settings blijft de versie staan. */
    private val prefs = hub.getSharedPreferences("updates", android.content.Context.MODE_PRIVATE)
    private var later by mutableIntStateOf(if (System.currentTimeMillis() - prefs.getLong("laterAt", 0) in 0 until 24 * 3600_000L) prefs.getInt("later", 0) else 0)
    fun askLater(version: Int) { later = version; prefs.edit().putInt("later", version).putLong("laterAt", System.currentTimeMillis()).apply() }
    fun asked(version: Int) = later == version

    private fun why(e: java.io.IOException): String {
        val cm = hub.getSystemService(android.net.ConnectivityManager::class.java); val c = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        return Updater.explain(e, c != null && c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET), c?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true)
    }
    private fun token() = hub.secrets.get(TOKEN)

    /** [quiet]: bij het openen van de app; hooguit elke 6 uur, en zonder foutmelding als er geen internet is. */
    suspend fun check(quiet: Boolean = false) {
        if (checking || progress != null || (quiet && System.currentTimeMillis() - checkedAt < 6 * 3600_000L)) return
        val s = hub.store.settings.get(); if (s.updateRepo.isBlank()) return
        checking = true; if (!quiet) { error = null; hint = null }
        try { val i = Updater.check(hub.clients.plainHttp(), s.updateRepo, s.updateBranch, token(), ::why); available = i.takeIf { Updater.isNewer(it, BuildConfig.VERSION_CODE) }; checkedAt = System.currentTimeMillis() }
        catch (e: CancellationException) { throw e } catch (e: Exception) { if (!quiet) error = friendly(e); ErrorSink.log("app-update", e.message) }
        checking = false
    }

    fun install() {
        val i = available ?: return; if (progress != null) return
        progress = 0f; error = null; hint = null
        hub.appScope.launch(Dispatchers.Main) {
            try {
                val s = hub.store.settings.get(); val f = Updater.download(hub, hub.clients.plainHttp(), s.updateRepo, s.updateBranch, token(), i) { progress = it }
                withContext(Dispatchers.IO) { Updater.verify(hub, f, i); hub.restorePoints.create("before-update") }
                hint = if (Updater.install(hub, f)) "Downloaded and checked. Android now asks you to confirm." else "Allow ServerDeck to install apps, then come back and tap Update once more."
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = friendly(e); ErrorSink.log("app-update", e.message) }
            progress = null
        }
    }
    companion object { const val TOKEN = "github_token" }
}

/** Vraag zodra er een nieuwere versie is. */
@Composable
fun UpdateDialog() {
    val u = rememberHub().updater; val i = u.available ?: return; if (u.asked(i.versionCode)) return
    DeckDialog("ServerDeck ${i.versionName} is ready", { u.askLater(i.versionCode) }, buttons = { OutlineButton("Later") { u.askLater(i.versionCode) }; PrimaryButton(if (u.progress != null) "Downloading…" else "Update now", busy = u.progress != null) { u.install() } }) {
        Small("You have version ${BuildConfig.VERSION_NAME}. Your servers and settings stay as they are."); Notes(i); Progress(u)
    }
}
@Composable private fun Notes(i: UpdateInfo) { if (i.notes.isNotBlank()) Text(i.notes) }
@Composable private fun Progress(u: AppUpdater) {
    u.progress?.let { p -> LinearProgressIndicator({ p }, Modifier.fillMaxWidth(), color = deck.accent, trackColor = deck.line) }
    u.hint?.let { InfoBox(it) }; u.error?.let { ErrorBox(it) }
}

/** Kaart in de instellingen. */
@Composable
fun UpdateCard(s: AppSettings, set: ((AppSettings) -> AppSettings) -> Unit) {
    val hub = rememberHub(); val u = hub.updater; val scope = rememberCoroutineScope(); var source by remember { mutableStateOf(false) }; val i = u.available
    Panel(Modifier.fillMaxWidth(), accent = i != null) { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.SystemUpdate, null, Modifier.size(26.dp), tint = deck.accent); Spacer(Modifier.width(14.dp)); Column(Modifier.weight(1f)) { Title("ServerDeck ${BuildConfig.VERSION_NAME}"); Small(if (i != null) "Version ${i.versionName} is ready" else if (u.checkedAt > 0) "You have the latest version" else "Updates are checked when you open the app") }; MenuBtn { close -> MenuRow("Where updates come from", Icons.Rounded.Source) { close(); source = true } } }
        if (i != null) Notes(i); Progress(u)
        if (i != null) PrimaryButton(if (u.progress != null) "Downloading…" else "Update now", Icons.Rounded.Download, busy = u.progress != null) { u.install() } else OutlineButton("Check for updates", Icons.Rounded.Refresh, busy = u.checking) { scope.launch { u.check() } }
    } }
    if (source) SourceDialog(s, { source = false }, set)
}

@Composable
private fun SourceDialog(s: AppSettings, onDismiss: () -> Unit, set: ((AppSettings) -> AppSettings) -> Unit) {
    val hub = rememberHub(); val saved = remember { hub.secrets.get(AppUpdater.TOKEN) != null }; var repo by remember { mutableStateOf(s.updateRepo) }; var branch by remember { mutableStateOf(s.updateBranch) }; var token by remember { mutableStateOf("") }; var drop by remember { mutableStateOf(false) }
    val std = AppSettings()
    DeckDialog("Where updates come from", onDismiss, buttons = { GhostButton("Standard") { repo = std.updateRepo; branch = std.updateBranch; drop = true; token = "" }; OutlineButton("Cancel", onClick = onDismiss); PrimaryButton("Save", enabled = repo.count { it == '/' } == 1 && branch.isNotBlank()) { if (token.isNotBlank()) hub.secrets.put(AppUpdater.TOKEN, token.trim()) else if (drop) hub.secrets.remove(AppUpdater.TOKEN); set { it.copy(updateRepo = repo.trim(), updateBranch = branch.trim()) }; onDismiss() } }) {
        Muted("Only change this if you make your own version of ServerDeck. An update is only installed if it is signed by the same maker as this app.")
        Field("GitHub project", repo, { repo = it }, placeholder = std.updateRepo); Field("Branch", branch, { branch = it }, placeholder = std.updateBranch)
        Field("GitHub token (only for a private project)", token, { token = it }, secret = true, hint = if (saved && !drop) "A token is saved. Leave empty to keep it." else "Needs only the permission Contents: read.")
    }
}
