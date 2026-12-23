package nl.serverhub.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsPage(app: AppState) {
    val p = app.prefs; val scope = rememberCoroutineScope(); val clip = LocalClipboardManager.current
    Page("Settings", null) {
        item { AppUpdatePanel(app.updater) }
        item { Section("Appearance") }
        item { Panel(Modifier.fillMaxWidth()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { ThemeId.entries.forEach { t -> ThemeTile(t, p.theme == t.key, p.accent) { p.theme = t.key } } }
            Spacer(Modifier.height(18.dp)); Text("Accent colour", color = deck.muted, style = MaterialTheme.typography.labelMedium); Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { val current = p.accent.ifBlank { ThemeId.of(p.theme).accent }; ACCENTS.forEach { (name, c) -> val color = if (deck.dark) c.first else c.second; Tip(name.replaceFirstChar { it.uppercase() }) { Box(Modifier.size(30.dp).clip(CircleShape).background(color).border(if (name == current) 3.dp else 0.dp, if (name == current) deck.text else Color.Transparent, CircleShape).pointerHoverIcon(PointerIcon.Hand).clickable { p.accent = if (name == ThemeId.of(p.theme).accent) "" else name }, contentAlignment = Alignment.Center) { if (name == current) Icon(Icons.Rounded.Check, name, Modifier.size(16.dp), tint = Color.Black.copy(alpha = 0.75f)) } } } }
            Spacer(Modifier.height(10.dp)); SwitchRow("Compact mode", p.compact, "Everything a bit smaller, so more fits on the screen.") { p.compact = it }; SwitchRow("Narrow sidebar", p.narrow, "Only icons on the left.") { p.narrow = it }
        } }
        item { Section("Behaviour") }
        item { Panel(Modifier.fillMaxWidth()) {
            SwitchRow("Connect when ServerDeck starts", p.autoConnect, "Opens the last server you used, if its password is saved.") { p.autoConnect = it }
            SwitchRow("Show notifications", p.notify, "When a server goes offline, a disk fills up, a service or container stops, or a backup fails.") { p.notify = it }
            SwitchRow("Keep running in the system tray", p.tray && app.trayAvailable, if (app.trayAvailable) "Closing the window then keeps watching your servers, using very little." else "This desktop does not show tray icons.", app.trayAvailable) { p.tray = it }
        } }
        item { Section("Security") }; item { SecurityCard(app) }
        item { Section("Sync and restore") }
        item { GooglePanel(app) { app.restartFresh() } }
        item { RestoreCard(app) }
        item { Section("Shortcuts") }
        item { Panel(Modifier.fillMaxWidth()) { val m = if (isMac) "⌘" else "Ctrl+"; listOf("${m}K" to "Search everything", "${m}1 to ${m}0" to "Go to a page", "${m}F" to "Search your apps", "${m}," to "Settings", "F5" to "Refresh", "${if (isMac) "⌘" else "Ctrl+Shift+"}C / V" to "Copy and paste in the terminal", "${m}+ and ${m}-" to "Text size in the terminal").forEach { (k, t) -> Row(Modifier.padding(vertical = 4.dp)) { Code(k, Modifier.width(190.dp), deck.accentText); Muted(t) } } } }
        item { Section("Help") }
        item { Panel(Modifier.fillMaxWidth()) { Muted("If something does not work, copy this report and send it along. It contains no passwords."); Spacer(Modifier.height(12.dp)); Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlineButton("Copy report", Icons.Rounded.ContentCopy) { copyText(clip, report(app)); app.toasts.show("Report copied") }; OutlineButton("Project page", Icons.Rounded.OpenInNew) { openUrl("https://github.com/Sjefke123/ServerDeck") }
            OutlineButton("Open data folder", Icons.Rounded.FolderOpen) { scope.launch(Dispatchers.IO) { runCatching { if (isMac || System.getProperty("os.name").startsWith("Windows")) java.awt.Desktop.getDesktop().open(app.store.dir) else ProcessBuilder("xdg-open", app.store.dir.path).start() } } } }
            Spacer(Modifier.height(10.dp)); Small("Fonts: Inter, JetBrains Mono and Source Serif 4 (Open Font License). App logos: Simple Icons (CC0); the brands belong to their owners.") } }
    }
}

fun report(app: AppState): String = buildString {
    appendLine("ServerDeck ${Updates.version} · ${System.getProperty("os.name")} ${System.getProperty("os.version")} ${System.getProperty("os.arch")} · Java ${System.getProperty("java.version")} · ${Updates.kind()}")
    app.conns.values.forEachIndexed { i, c -> appendLine("Server ${i + 1}: ${c.monitor.system?.os ?: "?"}, online=${c.monitor.online}, docker=${c.monitor.docker?.available}, apps=${c.apps.apps.size}${c.monitor.error?.let { ", error=$it" } ?: ""}"); if (c.apps.details.isNotBlank()) appendLine(c.apps.details) }
    appendLine("--- last log lines"); app.log.lines(60).forEach { appendLine(it) }
}

@Composable
private fun ThemeTile(t: ThemeId, on: Boolean, accent: String, onClick: () -> Unit) {
    val c = remember(t, accent) { deckColors(t, accent) }; val shape = RoundedCornerShape(12.dp)
    Column(Modifier.width(138.dp).clip(shape).border(if (on) 2.dp else 1.dp, if (on) deck.accent else deck.line, shape).pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().height(70.dp).background(c.sidebar)) {
            Column(Modifier.width(34.dp).fillMaxHeight().padding(7.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) { repeat(4) { Box(Modifier.fillMaxWidth().height(5.dp).background(if (it == 0) c.accent else c.line, CircleShape)) } }; Box(Modifier.width(1.dp).fillMaxHeight().background(c.line))
            Column(Modifier.weight(1f).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { Box(Modifier.fillMaxWidth(0.6f).height(7.dp).background(c.text, CircleShape)); Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { repeat(2) { Box(Modifier.weight(1f).height(32.dp).background(c.card, RoundedCornerShape(5.dp)).border(1.dp, c.line, RoundedCornerShape(5.dp)).padding(5.dp)) { Box(Modifier.fillMaxWidth(0.7f).height(4.dp).background(c.accent, CircleShape)) } } } }
        }
        Row(Modifier.fillMaxWidth().background(deck.card).padding(horizontal = 11.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Text(t.label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium); if (on) Icon(Icons.Rounded.CheckCircle, null, Modifier.size(15.dp), tint = deck.accent) }
    }
}

@Composable
private fun SecurityCard(app: AppState) {
    val v = app.store.vault; var safe by remember { mutableStateOf(v.protected) }; var can by remember { mutableStateOf(safe) }; var busy by remember { mutableStateOf(false) }; val scope = rememberCoroutineScope(); var keys by remember { mutableStateOf(app.store.knownHosts()) }; var forget by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { if (!can) can = withContext(Dispatchers.IO) { runCatching { v.available }.getOrDefault(false) } }
    Panel(Modifier.fillMaxWidth()) {
        SwitchRow("Protect saved passwords with ${v.name}", safe, if (can) "Passwords are always stored encrypted. With this on, the key is kept by your system, so a copy of the ServerDeck folder is useless to others." else "Passwords are stored encrypted, in a file only you can read. No keyring was found on this system (on Linux: install libsecret-tools or secret-tool).", can && !busy) { on ->
            busy = true; scope.launch { try { withContext(Dispatchers.IO) { if (on) v.protect() else v.unprotect() }; safe = v.protected; app.toasts.show(if (safe) "Your passwords are now protected by ${v.name}." else "The key is stored in the ServerDeck folder again.") } catch (e: Exception) { app.toasts.error(e) }; busy = false } }
        Spacer(Modifier.height(10.dp)); Text("Trusted servers", fontWeight = FontWeight.Medium); Small("ServerDeck checks these keys on every connection and blocks a server that suddenly shows another key.")
        keys.groupBy { it.hostPort }.forEach { (h, l) -> RowItem { Icon(Icons.Rounded.VerifiedUser, null, Modifier.size(17.dp), tint = deck.ok); Spacer(Modifier.width(11.dp)); Column(Modifier.weight(1f)) { Text(h); l.forEach { Code(it.fingerprintSha256, color = deck.faint) } }; GhostButton("Forget", danger = true) { forget = h } } }
    }
    forget?.let { h -> ConfirmDialog("Forget the key of $h?", "The next time you connect, ServerDeck asks again whether you trust this server. Do this if you reinstalled the server.", "Forget", true, onYes = { app.store.setKnownHosts(app.store.knownHosts().filterNot { it.hostPort == h }); keys = app.store.knownHosts() }, onDismiss = { forget = null }) }
}

@Composable
private fun RestoreCard(app: AppState) {
    val scope = rememberCoroutineScope(); val points = remember { RestorePoints(app.store.dir) }; var list by remember { mutableStateOf(points.list()) }; var restore by remember { mutableStateOf<RestorePoint?>(null) }; var all by remember { mutableStateOf(false) }
    fun io(done: String, f: () -> Unit) = scope.act(app.toasts, done, { list = points.list() }) { withContext(Dispatchers.IO) { f() }; null }
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.SettingsBackupRestore, null, Modifier.size(26.dp), tint = deck.accent); Spacer(Modifier.width(14.dp)); Column(Modifier.weight(1f)) { Title("Restore points"); Small("Your servers, apps and settings. Made every day and before every update; the last 10 of each kind are kept.") }; OutlineButton("Make one now", Icons.Rounded.Add) { io("Restore point made") { points.create("manual") ?: error("There is nothing to save yet.") } } }
        Spacer(Modifier.height(8.dp))
        list.take(if (all) 40 else 4).forEach { r -> RowItem { Column(Modifier.weight(1f)) { Text(Fmt.date(r.time)); Small("${when (r.reason) { "manual" -> "Made by you"; "daily" -> "Daily"; "before-update" -> "Before an update"; "before-restore" -> "Before restoring"; else -> r.reason }} · ${Fmt.bytes(r.size)}") }
            GhostButton("Check") { io("This restore point is intact") { points.read(r.file) } }; GhostButton("Export") { pickFile("Export restore point", true, "serverdeck-${r.file.name}")?.let { f -> io("Exported. It holds your encrypted passwords and possibly their key: keep it private.") { r.file.copyTo(f, true) } } }; GhostButton("Restore") { restore = r } } }
        Row { if (list.size > 4) GhostButton(if (all) "Show fewer" else "Show all ${list.size}") { all = !all }; GhostButton("Restore from a file…") { pickFile("Choose a restore point")?.let { restore = RestorePoint(it, it.lastModified(), "file", it.length()) } } }
    }
    restore?.let { r -> ConfirmDialog("Go back to ${Fmt.date(r.time)}?", "Your current servers, apps and settings in ServerDeck are replaced. The current situation is saved first, so you can always go back. Nothing changes on your servers.", "Restore", true, onYes = { scope.launch { try { withContext(Dispatchers.IO) { points.restore(r.file) }; app.restartFresh() } catch (e: Exception) { app.toasts.error(e) } } }, onDismiss = { restore = null }) }
}

@Composable
fun NotificationsPage(app: AppState) {
    DisposableEffect(Unit) { onDispose { app.markRead() } }
    val l = app.notifications.reversed()
    Page("Notifications", if (l.isEmpty()) null else "${l.size} in the last period", { if (l.isNotEmpty()) OutlineButton("Clear all", Icons.Rounded.ClearAll) { app.clearNotifications() } }, gap = 2.dp) {
        if (l.isEmpty()) item { Empty(Icons.Rounded.NotificationsNone, "No notifications", "You get a message here when a server goes offline, a disk fills up, or something stops working.") }
        items(l.size, { l[it].id }) { i -> val n = l[i]; val good = n.title.contains("back online", true); RowItem { Icon(if (good) Icons.Rounded.CheckCircle else if (n.high) Icons.Rounded.ErrorOutline else Icons.Rounded.WarningAmber, null, Modifier.size(20.dp), tint = if (good) deck.ok else if (n.high) deck.bad else deck.warn); Spacer(Modifier.width(14.dp)); Column(Modifier.weight(1f)) { Text(n.title, fontWeight = if (n.read) FontWeight.Normal else FontWeight.SemiBold); Small(n.text) }; Small(Fmt.ago(n.time)); if (!n.read) { Spacer(Modifier.width(10.dp)); Dot(deck.accent) } } }
    }
}
