package nl.serverhub.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import nl.serverhub.app.serverapi.*

@Composable
fun UpdatesPage(conn: ServerLink) {
    val app = LocalHost.current; val phone = isPhone; val scope = rememberCoroutineScope(); val b = conn.backend; val l = rememberLoader(conn) { b.versions() }; val u = rememberLoader(conn) { b.updates() }
    var up by remember { mutableStateOf(UpgradeStatus()) }; var tick by remember { mutableStateOf(0) }; var containers by remember { mutableStateOf(false) }; var starting by remember { mutableStateOf(false) }; var ask by remember { mutableStateOf<String?>(null) }; var all by remember { mutableStateOf(false) }
    LaunchedEffect(conn, tick) { while (true) { val st = runCatching { b.upgradeStatus() }.getOrNull(); if (st == null) { if (up.state == "running") { delay(5000); continue } else break }; if (up.state == "running" && st.state != "running") { u.reload(true); l.reload(true); conn.refresh(true, updates = true) }; up = st; if (st.state != "running") break; delay(2000) } }
    val info = u.state.orNull; val running = up.state == "running"
    Page("Updates", info?.let { if (it.checkedAt > 0) "Package list checked ${Fmt.ago((it.checkedAt * 1000).toLong())}" else null }, { IconBtn(Icons.Rounded.Refresh, "Refresh") { u.reload(); l.reload() } }) {
        item("main") { Panel(Modifier.fillMaxWidth(), accent = info != null && info.count > 0) { u.Show { i ->
            WithActions({ PrimaryButton(if (running) "Updating…" else "Update server", Icons.Rounded.SystemUpdateAlt, enabled = !running, busy = starting || running) { ask = "upgrade" } }) {
                Icon(if (i.count == 0) Icons.Rounded.CheckCircle else Icons.Rounded.SystemUpdateAlt, null, Modifier.size(34.dp), tint = if (i.count == 0) deck.ok else deck.accent); Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) { Text(if (i.count == 0) "Your server is up to date" else "${i.count} ${if (i.count == 1) "update" else "updates"} for your server", style = MaterialTheme.typography.titleLarge); Muted(if (i.security > 0) "${i.security} of them fix security problems" else if (i.count == 0) "All packages have the newest version." else "No security updates among them.") }
            }
            Spacer(Modifier.height(10.dp)); CheckRow("Also update Docker apps", containers, hint = "Downloads newer images and restarts apps made with Docker Compose. Apps you stopped stay stopped.") { containers = it }
        } } }
        if (up.state != "none") item("progress") { Panel(Modifier.fillMaxWidth(), accent = running) {
            Row(verticalAlignment = Alignment.CenterVertically) { if (running) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(if (up.state == "ok") Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null, Modifier.size(20.dp), tint = if (up.state == "ok") deck.ok else deck.bad); Spacer(Modifier.width(11.dp)); Column(Modifier.weight(1f)) { Title(when (up.state) { "running" -> "Updating your server…"; "ok" -> "The last update went well"; else -> if (up.code == 143) "The last update was interrupted" else "The last update failed" }); if (running) Small("You can close ServerDeck; the update keeps running on your server.") else if (up.state == "failed") Small("The lines below show what went wrong.") }; if (up.state == "ok" && up.rebootRequired) OutlineButton("Restart server", Icons.Rounded.RestartAlt) { ask = "reboot" } }
            if (up.log.isNotEmpty() && (running || up.state == "failed" || all)) { Spacer(Modifier.height(12.dp)); up.log.takeLast(if (all) 40 else 12).forEach { Code(it, color = if (LogFilter.matches(it, 2)) deck.bad else deck.muted) } }
            if (!running && up.state == "ok") GhostButton(if (all) "Hide log" else "Show log") { all = !all }
        } }
        show(l) { v ->
            if (v.upgrades.isNotEmpty()) { item { Section("Waiting updates") }; item { Panel(Modifier.fillMaxWidth(), padding = PaddingValues(8.dp)) { v.upgrades.sortedByDescending { it.security }.take(200).forEach { p -> RowItem { if (phone) Column(Modifier.weight(1f)) { Text(p.name, fontWeight = FontWeight.Medium, maxLines = 1); Small("${p.from} → ${p.to}", maxLines = 1) } else Text(p.name, Modifier.weight(1f), fontWeight = FontWeight.Medium, maxLines = 1); if (p.security) Chip("Security", deck.warn, Icons.Rounded.Shield); if (!phone) { Spacer(Modifier.width(12.dp)); Small("${p.from} → ${p.to}", maxLines = 1) } } } } } }
            item { Section("Versions") }; item { Panel(Modifier.fillMaxWidth()) { KV("Operating system", v.os); KV("Kernel", v.kernel); if (v.docker.isNotBlank()) KV("Docker", v.docker); if (v.compose.isNotBlank()) KV("Docker Compose", v.compose) } }
        }
        item { Section("Server") }
        item { Panel(Modifier.fillMaxWidth()) { WithActions({ OutlineButton("Restart", Icons.Rounded.RestartAlt) { ask = "reboot" }; OutlineButton("Shut down", Icons.Rounded.PowerSettingsNew, danger = true) { ask = "shutdown" } }) { Column(Modifier.weight(1f)) { Title("Restart or shut down"); Small("Everything on the server stops for a moment. Uses administrator rights.") } } } }
    }
    when (ask) {
        "upgrade" -> ConfirmDialog("Update your server?", "All waiting updates are installed${if (containers) ", and your Docker apps get their newest version" else ""}. Services can restart for a moment. The update runs on the server itself, so it continues if you close ServerDeck.", "Update", false, onYes = { starting = true; scope.act(app.toasts, null, { starting = false; tick++ }) { b.upgradeServer(containers).message.also { conn.upgradeStarted() } } }, onDismiss = { ask = null })
        "reboot" -> ConfirmDialog("Restart the server?", "All apps on it are unavailable for a few minutes. ServerDeck connects again by itself.", "Restart", true, "RESTART", { scope.act(app.toasts) { b.power("reboot", "REBOOT").message } }, { ask = null })
        "shutdown" -> ConfirmDialog("Shut the server down?", "The server switches off. You can only turn it on again at the machine itself (or with Wake-on-LAN).", "Shut down", true, "SHUTDOWN", { scope.act(app.toasts) { b.power("shutdown", "SHUTDOWN").message } }, { ask = null })
    }
}
