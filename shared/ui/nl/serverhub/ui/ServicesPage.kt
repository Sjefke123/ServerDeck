package nl.serverhub.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import nl.serverhub.app.serverapi.*

@Composable
fun ServicesPage(conn: ServerLink) {
    val app = LocalHost.current; val phone = isPhone; val scope = rememberCoroutineScope(); val b = conn.backend; val l = rememberLoader(conn) { b.services() }
    var filter by remember { mutableStateOf(0) }; var query by remember { mutableStateOf("") }; var stop by remember { mutableStateOf<ServiceInfo?>(null) }; val busy = remember { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(app.intent) { (app.intent as? PageIntent.FindService)?.let { query = it.name; filter = 3; app.intent = null } }
    LaunchedEffect(conn) { while (true) { delay(15_000); if (app.visible) l.reload(true) } }
    fun act(s: ServiceInfo, a: String, done: String) { busy[s.name] = true; scope.act(app.toasts, done, { busy.remove(s.name); l.reload(true); conn.refresh(true) }) { if (a == "enable" || a == "disable") b.serviceEnable(s.name, a == "enable").message else b.serviceAction(s.name, a).message } }
    val all = l.state.orNull.orEmpty(); val failed = all.count { it.active == "failed" }
    fun inTab(s: ServiceInfo, t: Int) = when (t) { 0 -> s.active == "active" || s.active == "activating" || s.active == "failed"; 1 -> s.active == "failed"; 2 -> s.active == "inactive"; else -> true }
    Page("Services", if (all.isEmpty()) null else "${all.count { it.active == "active" }} running" + if (failed > 0) " · $failed failed" else "", { IconBtn(Icons.Rounded.Refresh, "Refresh") { l.reload() } },
        header = { Row(Modifier.padding(bottom = 12.dp)) { Segments(listOf("Active", if (failed > 0) "Failed ($failed)" else "Failed", "Stopped", "All"), filter) { filter = it } } }, gap = 1.dp, search = { SearchBox(query, { query = it }, it, "Search services") }) {
        show(l) { list ->
            val shown = list.filter { inTab(it, filter) && (query.isBlank() || "${it.name} ${it.description}".contains(query.trim(), true)) }
            if (shown.isEmpty()) item { if (list.isEmpty()) Empty(Icons.Rounded.MiscellaneousServices, "No services", "This server does not use systemd.") else Empty(Icons.Rounded.CheckCircle, "Nothing here", if (filter == 1) "No service has failed." else "Nothing matches your search.") }
            items(shown.size, { shown[it].name }) { i -> val s = shown[i]
                RowItem {
                    Dot(when (s.active) { "active" -> deck.ok; "failed" -> deck.bad; "activating" -> deck.info; else -> deck.faint }); Spacer(Modifier.width(13.dp))
                    Column(Modifier.weight(1f)) { Text(s.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis); Small((if (phone && s.active != "active") (if (s.active == "failed") "Failed · " else if (s.active == "activating") "Starting · " else "Stopped · ") else "") + s.description.ifBlank { "No description" }, maxLines = 1) }
                    if (!phone) Box(Modifier.width(130.dp)) { Small(when { s.enabled == "enabled" -> "Starts with server"; s.enabled == "disabled" -> "Starts by hand"; else -> "" }) }
                    if (!phone) Box(Modifier.width(90.dp)) { Chip(when (s.active) { "active" -> if (s.sub == "exited") "Done" else "Running"; "failed" -> "Failed"; "activating" -> "Starting"; else -> "Stopped" }, when (s.active) { "active" -> deck.ok; "failed" -> deck.bad; "activating" -> deck.info; else -> deck.faint }) }
                    if (busy[s.name] == true) Box(Modifier.size(68.dp, 34.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) } else {
                        if (s.active == "active" && s.sub != "exited") IconBtn(Icons.Rounded.RestartAlt, "Restart") { act(s, "restart", "${s.name} restarted") } else IconBtn(Icons.Rounded.PlayArrow, "Start", tint = deck.ok) { act(s, "start", "${s.name} started") }
                        MenuBtn { close ->
                            MenuRow("Show log", Icons.Rounded.ReceiptLong) { close(); app.go(PageId.LOGS, PageIntent.ShowLog(LogSource.Service(s.name))) }
                            if (s.active == "active") MenuRow("Stop", Icons.Rounded.Stop, admin = true) { close(); stop = s }
                            if (s.enabled == "enabled") MenuRow("Do not start with server", Icons.Rounded.PowerOff, admin = true) { close(); act(s, "disable", "${s.name} no longer starts with the server") } else if (s.enabled == "disabled") MenuRow("Start with server", Icons.Rounded.Power, admin = true) { close(); act(s, "enable", "${s.name} now starts with the server") }
                        }
                    }
                }
            }
        }
    }
    stop?.let { s -> ConfirmDialog("Stop ${s.name}?", (if (s.name in setOf("ssh", "sshd")) "WARNING: this is the service ServerDeck uses to reach your server. If you stop it you can no longer log in from here.\n\n" else "") + "${s.description.ifBlank { "This service" }} stops until you start it again${if (s.enabled == "enabled") " or the server restarts" else ""}. Uses administrator rights.", "Stop", true, if (s.name in setOf("ssh", "sshd", "networking", "NetworkManager", "tailscaled")) "STOP" else null, { act(s, "stop", "${s.name} stopped") }) { stop = null } }
}
