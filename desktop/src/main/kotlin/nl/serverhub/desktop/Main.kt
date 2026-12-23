package nl.serverhub.desktop

import nl.serverhub.ui.*
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.diagnostics.ErrorSink
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

fun main(args: Array<String>) {
    // gebruikt door de updater om te controleren of een nieuwe versie kan starten
    if ("--version" in args) { println(Updates.version); return }
    // sneller opstarten klaarzetten: van buitenaf (Debian-pakket) of als onderdeel daarvan
    if ("--prepare" in args) kotlin.system.exitProcess(if (!FastStart.needed() || kotlinx.coroutines.runBlocking { FastStart.make() }) 0 else 1)
    if ("--learn" in args) { FastStart.learn(); kotlin.system.exitProcess(0) }
    // Voor de automatische proef: installeer de nieuwste versie opnieuw via dezelfde weg als de knop
    if ("--reinstall" in args) kotlinx.coroutines.runBlocking {
        val s = DesktopStore(); val r = Updates.latest() ?: error("No release for this system")
        check(Updates.builtByGitHub(r.sha256)) { "No proof that GitHub built this file" }
        Updates.installAndRestart(Updates.download(r, File(s.dir, "update")), s, r.version)
    }
    val show = mutableStateOf(0)
    if (!SingleInstance.acquire(DesktopStore().dir) { show.value++ }) return
    app(show)
}

private fun app(show: State<Int>) = application {
    var run by remember { mutableStateOf(0) }; val scope = rememberCoroutineScope(); val tray = rememberTrayState(); val icon = painterResource("icon.png"); val trayOk = isTraySupported
    key(run) {
        val app = remember {
            val store = DesktopStore(); val log = AppLog(store.dir).also { l -> l.installCrashHandler(); ErrorSink.sink = { tag, m -> l.add("ERROR", tag, m) } }
            AppState(store, log, scope, { t, m -> SystemNotice.show(t, m) { tray.sendNotification(Notification(t, m, Notification.Type.Warning)) } }, trayOk) { run++ }
        }
        LaunchedEffect(app) {
            app.resume(); launch { app.updater.check(silent = true, mayAutoInstall = true) }
            launch { var told: String? = null; delay(10_000); while (true) { val say = try { withContext(Dispatchers.IO) { app.google.background() } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { app.log.add("WARN", "google", e.message ?: "Sync failed"); null }; if (say != null && say != told) app.toasts.show(say); told = say ?: told; delay(15 * 60_000L) } }
            launch { delay(20_000); if (FastStart.needed()) { val ok = runCatching { FastStart.make() }; app.log.add(if (ok.getOrNull() == true) "INFO" else "WARN", "start", if (ok.getOrNull() == true) "Prepared a faster start" else "Could not prepare a faster start${ok.exceptionOrNull()?.let { ": ${it.message}" } ?: ""}") } }
            while (true) { withContext(Dispatchers.IO) { runCatching { RestorePoints(app.store.dir).daily() }.onFailure { app.log.add("WARN", "backup", "Daily restore point failed: ${it.message}") } }; delay(6 * 3600_000L); app.updater.check(silent = true) }
        }
        LaunchedEffect(show.value) { if (show.value > 0) app.windowVisible = true }
        fun quit() { app.closeAll(); exitApplication() }
        if (trayOk && app.prefs.tray) Tray(icon, tray, "ServerDeck", onAction = { app.windowVisible = true }, menu = { Item("Open ServerDeck") { app.windowVisible = true }; app.conns.values.forEach { c -> Item(c.profile.name + if (c.monitor.online == false) " (offline)" else "") { app.windowVisible = true; app.select(c.profile.id) } }; Separator(); Item("Quit") { quit() } })
        val win = rememberSavedWindow(app.store)
        Window(onCloseRequest = { win.save(); if (app.prefs.tray && trayOk) app.windowVisible = false else quit() }, visible = app.windowVisible, title = "ServerDeck", icon = icon, state = win.state, onPreviewKeyEvent = { shortcut(app, it) }) {
            LaunchedEffect(Unit) { window.minimumSize = java.awt.Dimension(820, 560) }
            LaunchedEffect(app.windowVisible, show.value) { if (app.windowVisible) { window.toFront(); app.active?.monitor?.refresh() } }
            DisposableEffect(window) { val l = object : java.awt.event.WindowAdapter() { override fun windowGainedFocus(e: java.awt.event.WindowEvent?) { app.focused = true; app.active?.monitor?.refresh() }; override fun windowLostFocus(e: java.awt.event.WindowEvent?) { app.focused = false } }; window.addWindowFocusListener(l); onDispose { window.removeWindowFocusListener(l) } }
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density * (if (app.prefs.compact) 0.87f else 1f), d.fontScale)) { ThemeId.of(app.prefs.theme).let { t -> ServerDeckTheme(t, accentColor(app.prefs.accent, t)) { DeckMenus { AppRoot(app) } } } }
        }
    }
}

/** Grootte en plek van het venster onthouden. */
private class SavedWindow(val state: WindowState, private val store: DesktopStore) {
    fun save() { val max = state.placement != WindowPlacement.Floating; store.setSetting("window", if (max) store.setting("window", "").substringBefore('|').ifBlank { "1240,820" } + "|max" else "${state.size.width.value.toInt()},${state.size.height.value.toInt()}") }
}
@Composable
private fun rememberSavedWindow(store: DesktopStore): SavedWindow {
    val raw = remember { store.setting("window", "") }; val (w, h) = remember { raw.substringBefore('|').split(',').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 && it[0] in 820..8000 && it[1] in 560..5000 } ?: listOf(1240, 820) }
    // nooit groter dan het scherm: anders vallen de zijbalk en knoppen buiten beeld (kleine laptop, of een groot scherm dat is losgekoppeld)
    val room = remember { runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }.getOrNull() }
    val state = rememberWindowState(if (raw.endsWith("|max")) WindowPlacement.Maximized else WindowPlacement.Floating, position = WindowPosition(androidx.compose.ui.Alignment.Center), size = DpSize(minOf(w, room?.width ?: w).dp, minOf(h, room?.height ?: h).dp)); return remember { SavedWindow(state, store) }
}

private val DIGITS = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine, Key.Zero)
/** Sneltoetsen voor het hele venster. In de terminal blijven Ctrl+letters van de terminal zelf. */
private fun shortcut(app: AppState, e: KeyEvent): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    val terminal = app.screen == Screen.SERVER && app.page == PageId.TERMINAL; val cmd = if (isMac) e.isMetaPressed else e.isCtrlPressed
    if (e.key == Key.F5 && !terminal) { app.active?.monitor?.refresh(true); return false }
    if (!cmd || e.isAltPressed) return false
    if (!e.isShiftPressed) { val i = DIGITS.indexOf(e.key); if (i >= 0 && app.active != null) { app.go(PageId.entries[i]); return true }; if (e.key == Key.Comma) { app.screen = Screen.SETTINGS; return true } }
    if (e.key == Key.K && (!terminal || isMac || e.isShiftPressed)) { app.palette = !app.palette; return true }
    if (e.key == Key.F && !terminal && app.active != null && app.page != PageId.FILES && app.page != PageId.LOGS) { app.go(PageId.APPS); app.searchApps++; return true }
    return false
}

/** Start je ServerDeck een tweede keer (bv. terwijl hij in het systeemvak zit), dan komt het bestaande venster naar voren. */
object SingleInstance {
    private var lock: java.nio.channels.FileLock? = null
    fun acquire(dir: File, onShow: () -> Unit): Boolean {
        val info = File(dir, "instance"); val channel = java.io.RandomAccessFile(File(dir, "instance.lock"), "rw").channel
        lock = runCatching { channel.tryLock() }.getOrNull()
        if (lock == null) {
            channel.close()
            // antwoordt de andere niet, dan gewoon starten
            return runCatching { val (port, token) = info.readText().trim().split(' '); Socket(InetAddress.getLoopbackAddress(), port.toInt()).use { s -> s.soTimeout = 2000; s.getOutputStream().write("$token\n".toByteArray()); s.getInputStream().read() == 'o'.code } }.getOrDefault(false).not()
        }
        runCatching {
            val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress()); val token = java.util.UUID.randomUUID().toString(); info.writeText("${server.localPort} $token")
            Thread({ while (true) runCatching { server.accept().use { s -> s.soTimeout = 2000; if (s.getInputStream().bufferedReader().readLine() == token) { s.getOutputStream().write('o'.code); onShow() } } } }, "single-instance").apply { isDaemon = true; start() }
        }
        return true
    }
}

/** Een ander programma starten, zonder wat onze eigen starter op Linux aan ons meegaf. Met die resten start ServerDeck zelf niet (na een update). */
fun program(cmd: List<String>): ProcessBuilder = ProcessBuilder(cmd).apply { cleanEnvironment(environment(), System.getProperty("skiko.library.path")) }
fun cleanEnvironment(e: MutableMap<String, String>, own: String?) {
    if (e.remove("_JPACKAGE_LAUNCHER") == null) return
    val rest = e["LD_LIBRARY_PATH"].orEmpty().split(':').filter { it.isNotBlank() && it != own }
    if (rest.isEmpty()) e.remove("LD_LIBRARY_PATH") else e["LD_LIBRARY_PATH"] = rest.joinToString(":")
}

/** Melding van het systeem. Op Linux via notify-send: meldingen vanuit het systeemvak werken daar vaak niet. */
object SystemNotice {
    private val linux = System.getProperty("os.name").orEmpty().startsWith("Linux")
    fun show(title: String, text: String, tray: () -> Unit) { if (linux && runCatching { program(listOf("notify-send", "-a", "ServerDeck", "-i", "network-server", "--", title, text)).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start() }.isSuccess) return; runCatching(tray) }
}
