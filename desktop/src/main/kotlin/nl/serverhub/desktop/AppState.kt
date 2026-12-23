package nl.serverhub.desktop

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.model.NotifRecord
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.monitoring.Alert
import nl.serverhub.app.ssh.SshState

enum class PageId(val label: String, val icon: ImageVector, val group: String) {
    DASH("Dashboard", Icons.Rounded.SpaceDashboard, ""), APPS("Apps", Icons.Rounded.Apps, ""),
    DOCKER("Docker", Icons.Rounded.ViewInAr, "Server"), SERVICES("Services", Icons.Rounded.MiscellaneousServices, "Server"), SYSTEM("System", Icons.Rounded.Memory, "Server"), STORAGE("Storage", Icons.Rounded.Storage, "Server"), FILES("Files", Icons.Rounded.Folder, "Server"), TERMINAL("Terminal", Icons.Rounded.Terminal, "Server"),
    UPDATES("Updates", Icons.Rounded.SystemUpdateAlt, "Maintenance"), BACKUPS("Backups", Icons.Rounded.Backup, "Maintenance"), LOGS("Logs", Icons.Rounded.ReceiptLong, "Maintenance"),
}
enum class Screen { SERVER, SERVERS, CONNECT, SETTINGS, NOTIFICATIONS }

val LocalApp = staticCompositionLocalOf<AppState> { error("Geen app") }

/** Instellingen van de app, meteen bewaard. */
class Prefs(private val store: DesktopStore) {
    private fun bool(key: String, def: Boolean) = object : MutableState<Boolean> { private val s = mutableStateOf(store.setting(key, def.toString()) == "true"); override var value: Boolean get() = s.value; set(v) { s.value = v; store.setSetting(key, v.toString()) }; override fun component1() = value; override fun component2(): (Boolean) -> Unit = { value = it } }
    private fun text(key: String, def: String) = object : MutableState<String> { private val s = mutableStateOf(store.setting(key, def)); override var value: String get() = s.value; set(v) { s.value = v; store.setSetting(key, v) }; override fun component1() = value; override fun component2(): (String) -> Unit = { value = it } }
    init { if (store.setting("theme", "").isBlank()) store.setSetting("theme", initialTheme(store)) }   // vastleggen: anders verandert het zodra er een server is
    var theme by text("theme", "amoled"); var accent by text("accent", ""); var compact by bool("compact", false); var narrow by bool("narrowSidebar", false)
    var tray by bool("tray", false); var notify by bool("notify", true); var autoConnect by bool("autoConnect", true)
    var terminalSize by text("terminalSize", "14"); var dashHidden by text("dashHidden", ""); var dashChart by text("dashChart", "0"); var filesHidden by bool("filesHidden", false)
}
/** Nieuwe installaties: AMOLED met emerald. Wie de app al gebruikte houdt zijn eigen thema. */
fun initialTheme(store: DesktopStore): String = store.setting("theme", "").ifBlank {
    when { store.setting("dark", "") == "false" -> "light"; store.setting("dark", "") == "true" || store.profiles().isNotEmpty() -> "warm"; else -> "amoled" }
}

/** Alles wat de vensters delen. */
class AppState(val store: DesktopStore, val log: AppLog, val scope: CoroutineScope, private val notifySystem: (String, String) -> Unit = { _, _ -> }, val trayAvailable: Boolean = false, private val onRestart: () -> Unit = {}) {
    val prefs = Prefs(store); val toasts = Toasts(scope); val updater = AppUpdater(store, scope, log); val icons = IconStore(java.io.File(store.dir, "icons"))
    var profiles by mutableStateOf(store.profiles()); private set
    val conns = mutableStateMapOf<String, Conn>(); var activeId by mutableStateOf<String?>(null); private set
    val active: Conn? get() = activeId?.let { conns[it] }
    var screen by mutableStateOf(if (profiles.isEmpty()) Screen.CONNECT else Screen.SERVERS); var page by mutableStateOf(PageId.DASH)
    /** Server die nu geopend wordt (voor de voortgang), en de vraag om een nieuwe server te vertrouwen. */
    val connecting = mutableStateListOf<String>(); var trust by mutableStateOf<Trust?>(null); var editing by mutableStateOf<ServerProfile?>(null)
    val failures = mutableStateMapOf<String, String>()
    data class Trust(val profile: ServerProfile, val password: String?, val remember: Boolean?, val state: SshState.UnknownHost)
    var windowVisible by mutableStateOf(true); var focused by mutableStateOf(true); var palette by mutableStateOf(false); var searchApps by mutableStateOf(0)
    var notifications by mutableStateOf(store.notifications()); private set
    val unread get() = notifications.count { !it.read }
    /** Openstaande opdracht voor een pagina, bv. "toon het log van deze container". */
    var intent by mutableStateOf<Intent?>(null)
    sealed interface Intent { data class ShowLog(val source: nl.serverhub.app.serverapi.LogSource) : Intent; data class OpenFolder(val path: String) : Intent; data class FindService(val name: String) : Intent; data class FindContainer(val name: String) : Intent }

    fun reloadProfiles() { profiles = store.profiles() }
    fun go(p: PageId, i: Intent? = null) { intent = i; page = p; screen = if (active != null) Screen.SERVER else Screen.SERVERS; active?.monitor?.refresh() }
    fun select(id: String) { if (conns.containsKey(id)) { activeId = id; screen = Screen.SERVER; store.setSetting("lastServer", id); conns[id]?.monitor?.refresh() } else profiles.firstOrNull { it.id == id }?.let { open(it) } }

    private fun speed(id: String): ServerMonitor.Speed = when { !windowVisible -> ServerMonitor.Speed.IDLE; id == activeId && screen == Screen.SERVER && page == PageId.DASH && focused -> ServerMonitor.Speed.LIVE; id == activeId || screen == Screen.SERVERS -> ServerMonitor.Speed.NORMAL; else -> ServerMonitor.Speed.IDLE }

    /** Opent een bewaarde server; zonder opgeslagen wachtwoord eerst het inlogscherm. */
    fun open(p: ServerProfile, quiet: Boolean = false) {
        val pw = runCatching { store.secretGet("pw:${p.id}") }.getOrNull()
        if (pw == null && p.sshKeyId.isBlank()) { if (!quiet) { editing = p; screen = Screen.CONNECT }; return }
        connect(p, pw, null, quiet = quiet)
    }
    /** [remember]: null = opgeslagen wachtwoord ongemoeid laten. */
    fun connect(p: ServerProfile, password: String?, remember: Boolean?, trustFingerprint: String? = null, quiet: Boolean = false, onError: (String) -> Unit = {}) {
        if (p.id in connecting) return
        connecting.add(p.id); failures.remove(p.id)
        scope.launch {
            val c = Conn(p, password?.ifEmpty { null }, store, { speed(p.id) }, ::alert)
            val st = try { withContext(Dispatchers.IO) { c.exec.connect(trustFingerprint) } } catch (e: Exception) { SshState.Failed(friendly(e)) }
            connecting.remove(p.id)
            when (st) {
                is SshState.Connected -> {
                    store.saveProfile(p); if (remember != null) store.secretPut("pw:${p.id}", if (remember) password?.ifEmpty { null } else null)
                    reloadProfiles(); conns.remove(p.id)?.close(); conns[p.id] = c; c.monitor.start(); editing = null
                    if (!quiet || activeId == null) { activeId = p.id; screen = Screen.SERVER; page = PageId.DASH; store.setSetting("lastServer", p.id) }
                    c.apps.scanOnce()
                }
                is SshState.UnknownHost -> { c.close(); trust = Trust(p, password, remember, st) }
                is SshState.HostKeyChanged -> { c.close(); val m = "WARNING: ${p.name} now shows a different server key than the one you trusted. This can mean the server was reinstalled, or that someone is intercepting the connection. Connection blocked."; failures[p.id] = m; onError(m) }
                is SshState.Failed -> { c.close(); failures[p.id] = st.message; onError(st.message) }
                else -> c.close()
            }
        }
    }
    fun disconnect(id: String) { conns.remove(id)?.close(); if (activeId == id) { activeId = conns.keys.firstOrNull(); if (activeId == null) screen = if (profiles.isEmpty()) Screen.CONNECT else Screen.SERVERS } }
    fun delete(p: ServerProfile) { disconnect(p.id); store.deleteProfile(p.id); reloadProfiles(); failures.remove(p.id); if (profiles.isEmpty()) screen = Screen.CONNECT }
    /** Na het terugzetten van gegevens begint de app opnieuw met wat er nu op schijf staat. */
    fun restartFresh() { closeAll(); onRestart() }
    fun closeAll() { conns.values.toList().forEach { it.close() }; conns.clear(); activeId = null }

    /** Bij het opstarten: verder waar je gebleven was. */
    fun resume() { if (prefs.autoConnect) (profiles.firstOrNull { it.id == store.setting("lastServer", "") } ?: profiles.singleOrNull())?.let { open(it, quiet = true) } }

    private fun alert(p: ServerProfile, a: Alert) {
        scope.launch {
            val r = NotifRecord(time = System.currentTimeMillis(), category = a.category, title = "${p.name}: ${a.title}", text = a.text, high = a.high)
            notifications = (notifications + r).takeLast(200); store.saveNotifications(notifications); log.add("WARN", "alert", "${r.title} - ${r.text}")
            if (prefs.notify && (!windowVisible || !focused)) notifySystem(r.title, r.text) else if (windowVisible) toasts.show("${r.title}. ${r.text}", a.high)
        }
    }
    fun markRead() { if (unread > 0) { notifications = notifications.map { it.copy(read = true) }; store.saveNotifications(notifications) } }
    fun clearNotifications() { notifications = emptyList(); store.saveNotifications(notifications) }
}
