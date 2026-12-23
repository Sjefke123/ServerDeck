package nl.serverhub.app.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.BuildConfig
import nl.serverhub.app.appmanager.AppIconStore
import nl.serverhub.app.browser.AutofillStatus
import nl.serverhub.app.model.AppSettings
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.notifications.MonitorWorker
import nl.serverhub.app.security.BiometricGate
import nl.serverhub.app.ui.Choice
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.app.update.UpdateCard
import nl.serverhub.ui.*

private val REFRESH = listOf(5, 10, 15, 30, 60, 120)
private val BACKGROUND = listOf(0, 15, 30, 60, 120, 360)
private val START = listOf("home" to "Home", "apps" to "Apps", "server" to "Server")
private fun seconds(n: Int) = if (n % 60 == 0) (if (n == 60) "Every minute" else "Every ${n / 60} minutes") else "Every $n seconds"
private fun minutes(n: Int) = when { n <= 0 -> "Off"; n % 60 != 0 -> "Every $n minutes"; n == 60 -> "Every hour"; else -> "Every ${n / 60} hours" }

@Composable
fun SettingsScreen(nav: NavHostController, back: () -> Unit) {
    val hub = rememberHub(); val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val toasts = LocalHost.current.toasts; val loaded by hub.store.settings.flow.collectAsState(initial = null); val s = loaded ?: return Loading()
    val hosts by hub.store.knownHosts.flow.collectAsState(initial = emptyList()); val certs by hub.store.trustedCerts.flow.collectAsState(initial = emptyMap()); var confirm by remember { mutableStateOf<Ask?>(null) }
    fun set(f: (AppSettings) -> AppSettings) { scope.launch { hub.store.settings.update(f) } }
    fun clean(done: String, f: suspend () -> Unit) { scope.launch { f(); toasts.show(done) } }

    CompositionLocalProvider(LocalBack provides back) { Page("Settings") {
        item("update") { UpdateCard(s, ::set) }

        item("h1") { Section("Appearance") }
        item("look") { Panel(Modifier.fillMaxWidth()) { Looks(s, ::set); Line(); SwitchRow("Animations", s.animations) { on -> set { it.copy(animations = on) } }; Line(); TextSize(s.terminalFontSize) { n -> set { it.copy(terminalFontSize = n) } } } }

        item("h2") { Section("Security") }
        item("safe") { Panel(Modifier.fillMaxWidth()) {
            SwitchRow("Lock ServerDeck", s.biometricLock, "Asks for your fingerprint, face or screen lock when you open the app, and after 30 seconds in the background.") { on ->
                val act = ctx as? FragmentActivity
                if (!on) set { it.copy(biometricLock = false) } else if (act == null || !BiometricGate.available(act)) toasts.show("First set up a screen lock on this phone.", true)
                else BiometricGate.prompt(act, "Confirm to turn on the lock") { ok, err -> if (ok) set { it.copy(biometricLock = true) } else if (err != null) toasts.show(err, true) } }
            Small("Passwords, tokens and SSH keys are always stored encrypted, with a key that never leaves this phone.")
            if (hosts.isNotEmpty() || certs.isNotEmpty()) Line()
            if (hosts.isNotEmpty()) { Text("Trusted servers", fontWeight = FontWeight.Medium); Small("ServerDeck checks this key on every connection and blocks a server that suddenly shows another one.")
                hosts.groupBy { it.hostPort }.forEach { (h, l) -> TrustRow(h, l.map { it.fingerprintSha256 }) { confirm = Ask("Forget the key of $h?", "The next time you connect, ServerDeck asks again whether you trust this server. Do this if you reinstalled the server.", "Forget") { hub.ssh.forgetHost(h) } } } }
            if (certs.isNotEmpty()) { Spacer(Modifier.height(10.dp)); Text("Certificates of your apps", fontWeight = FontWeight.Medium); Small("These apps signed their own certificate. ServerDeck compared each one with your server, through SSH.")
                certs.forEach { (k, v) -> TrustRow(k.substringAfter('|'), listOf(v)) { confirm = Ask("Forget this certificate?", "ServerDeck checks it with your server again the next time you open the app.", "Forget") { hub.store.trustedCerts.update { it - k } } } } }
        } }

        item("h3") { Section("Watching your server") }
        item("watch") { Panel(Modifier.fillMaxWidth()) { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Choice("Refresh while the app is open", seconds(s.monitorIntervalSec), Icons.Rounded.Refresh, REFRESH.map(::seconds)) { i -> set { it.copy(monitorIntervalSec = REFRESH[i]) } }
            Column { Choice("Check in the background", minutes(s.backgroundCheckMinutes), Icons.Rounded.NotificationsActive, BACKGROUND.map(::minutes)) { i -> set { it.copy(backgroundCheckMinutes = BACKGROUND[i]) }; MonitorWorker.schedule(ctx, BACKGROUND[i]) }; Spacer(Modifier.height(6.dp)); Small("For notifications when the app is closed. Android waits a little longer when the battery is low.") }
            Choice("Start with", START.firstOrNull { it.first == s.startPage }?.second ?: "Home", Icons.Rounded.Home, START.map { it.second }) { i -> set { it.copy(startPage = START[i].first) } }
            SwitchRow("Show the last known data when offline", s.offlineCache) { on -> set { it.copy(offlineCache = on) } }
        } } }

        item("h4") { Section("Built-in browser") }
        item("browser") { BrowserCard(s, ::set) }

        item("h5") { Section("Clean up") }
        item("clean") { Panel(Modifier.fillMaxWidth(), padding = PaddingValues(8.dp)) {
            CleanRow(Icons.Rounded.CleaningServices, "Clear the browser cache") { hub.tabs.clearCacheOnly(); toasts.show("Browser cache cleared") }
            CleanRow(Icons.Rounded.Image, "Get app logos again") { AppIconStore.clear(ctx); toasts.show("Logos are fetched again. Your own pictures stay.") }
            CleanRow(Icons.Rounded.Logout, "Log out of all web apps") { confirm = Ask("Log out of all web apps?", "You have to log in again in every app you open in the built-in browser.", "Log out") { hub.tabs.clearCacheAndSessions(); toasts.show("Logged out everywhere") } }
            CleanRow(Icons.Rounded.History, "Clear the browser history") { clean("Browser history cleared") { hub.store.browserHistory.set(emptyList()) } }
            CleanRow(Icons.Rounded.DeleteSweep, "Clear notifications and logs") { clean("Notifications and logs cleared") { hub.store.notifHistory.set(emptyList()); hub.store.errorLog.set(emptyList()); hub.store.connHistory.set(emptyList()) } }
            CleanRow(Icons.Rounded.DeleteForever, "Erase everything on this phone", true) { confirm = Ask("Erase everything?", "All servers, apps, passwords, restore points and settings of ServerDeck on this phone are deleted. Nothing changes on your servers.", "Erase everything", "erase") { hub.eraseAll(); nav.navigate(Routes.WELCOME) { popUpTo(0) } } }
        } }
        item("privacy") { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { Small("ServerDeck collects nothing about you. It only talks to your own servers, to GitHub for updates, and to your own Google account if you sign in.", color = deck.faint); Small("ServerDeck ${BuildConfig.VERSION_NAME} · Fonts: Inter, JetBrains Mono and Source Serif 4 (Open Font License). App logos: Simple Icons (CC0); the brands belong to their owners.", color = deck.faint) } }
    } }
    confirm?.let { c -> ConfirmDialog(c.title, c.text, c.button, true, c.type, onYes = { scope.launch { c.run() } }, onDismiss = { confirm = null }) }
}
private class Ask(val title: String, val text: String, val button: String, val type: String? = null, val run: suspend () -> Unit)

@Composable private fun Line() = HorizontalDivider(Modifier.padding(vertical = 10.dp), color = deck.line)
@Composable private fun TrustRow(name: String, prints: List<String>, forget: () -> Unit) = Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.VerifiedUser, null, Modifier.size(18.dp), tint = deck.ok); Spacer(Modifier.width(11.dp)); Column(Modifier.weight(1f)) { Text(name); prints.forEach { Code(it, color = deck.faint) } }; GhostButton("Forget", danger = true, onClick = forget) }
@Composable private fun CleanRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, danger: Boolean = false, onClick: () -> Unit) = RowItem(onClick = onClick) { Icon(icon, null, Modifier.size(20.dp), tint = if (danger) deck.bad else deck.muted); Spacer(Modifier.width(14.dp)); Text(text, Modifier.weight(1f), color = if (danger) deck.bad else deck.text) }
@Composable private fun TextSize(size: Int, set: (Int) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Text size in the terminal"); Small("$size points") }; IconBtn(Icons.Rounded.TextDecrease, "Smaller", size > 7) { set(size - 1) }; IconBtn(Icons.Rounded.TextIncrease, "Larger", size < 24) { set(size + 1) } }

@Composable
private fun BrowserCard(s: AppSettings, set: ((AppSettings) -> AppSettings) -> Unit) = Panel(Modifier.fillMaxWidth()) {
    val ctx = LocalContext.current; val toasts = LocalHost.current.toasts; var fill by remember { mutableStateOf(AutofillStatus.read(ctx)) }; val life = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(life) { val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) fill = AutofillStatus.read(ctx) }; life.addObserver(o); onDispose { life.removeObserver(o) } }
    val on = fill.enabledForApp && fill.servicePackage != null
    Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.Password, null, Modifier.size(24.dp), tint = if (on) deck.ok else deck.warn); Spacer(Modifier.width(13.dp)); Column(Modifier.weight(1f)) { Title("Password manager"); Small(if (on) "${fill.serviceName} fills in your logins" else "None chosen") } }
    Spacer(Modifier.height(10.dp)); Muted(fill.advice()); Spacer(Modifier.height(12.dp))
    OutlineButton(if (on) "Choose another one" else "Choose Proton Pass, Bitwarden…", Icons.Rounded.Key) { runCatching { ctx.startActivity(Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:${ctx.packageName}"))) }.onFailure { toasts.show("Open the Android settings, then Passwords and autofill.", true) } }
    Spacer(Modifier.height(10.dp)); Small("Browser extensions do not exist inside Android apps. Do you need one? Open the page in Firefox from the menu of the browser." + (fill.webView?.let { " Browser engine: $it." } ?: "")); Line()
    SwitchRow("JavaScript", s.browserJavaScript, "Almost every web app needs this.") { v -> set { it.copy(browserJavaScript = v) } }
    SwitchRow("Cookies of other websites", s.browserThirdPartyCookies, "Only needed if logging in keeps failing.") { v -> set { it.copy(browserThirdPartyCookies = v) } }
    Small("A change counts for tabs you open from now on.")
}
