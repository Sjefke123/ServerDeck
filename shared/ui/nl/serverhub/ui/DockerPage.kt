package nl.serverhub.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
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
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import nl.serverhub.app.docker.ImageUpdates
import nl.serverhub.app.serverapi.*
import nl.serverhub.app.ssh.SshParsers
import nl.serverhub.app.storage.HubJson

private data class Ask(val title: String, val text: String, val button: String, val danger: Boolean = false, val done: String? = null, val run: suspend () -> String?)

@Composable
fun DockerPage(conn: ServerLink) {
    val app = LocalHost.current; var tab by remember { mutableStateOf(0) }; var ask by remember { mutableStateOf<Ask?>(null) }; val scope = rememberCoroutineScope(); val busy = remember { mutableStateMapOf<String, Boolean>() }
    var version by remember { mutableStateOf(0) }
    fun perform(key: String, a: Ask) { busy[key] = true; scope.act(app.toasts, a.done, { busy.remove(key); version++; conn.refresh(true) }) { a.run() } }
    val tabs: @Composable RowScope.() -> Unit = { Segments(listOf("Containers", "Images", "Volumes", "Networks"), tab) { tab = it } }
    when (tab) { 0 -> Containers(conn, version, busy, tabs, { ask = it }, ::perform); 1 -> Images(conn, version, tabs) { ask = it }; 2 -> Volumes(conn, version, tabs) { ask = it }; else -> Networks(conn, version, tabs, { ask = it }) { k, a -> perform(k, a) } }
    ask?.let { a -> ConfirmDialog(a.title, a.text, a.button, a.danger, onYes = { perform("ask", a) }, onDismiss = { ask = null }) }
}

/** Verbruik en bijwerkstatus, over alle containers. */
@Composable
private fun Containers(conn: ServerLink, version: Int, busy: Map<String, Boolean>, tabs: @Composable RowScope.() -> Unit, confirm: (Ask) -> Unit, perform: (String, Ask) -> Unit) {
    val app = LocalHost.current; val scope = rememberCoroutineScope(); val b = conn.backend
    val l = rememberLoader(conn) { b.docker() }; val stats = rememberLoader(conn) { b.dockerStats().associateBy { it.name } }
    var query by remember { mutableStateOf("") }; var details by remember { mutableStateOf<ContainerInfo?>(null) }; var fresh by remember { mutableStateOf<Map<String, Boolean?>?>(null) }; var checking by remember { mutableStateOf(false) }
    LaunchedEffect(version) { if (version > 0) l.reload(true) }
    LaunchedEffect(conn) { while (true) { delay(if (b.dockerViaSudo) 25_000 else 8_000); if (app.visible) { l.poll(); stats.poll() } } }
    LaunchedEffect(app.intent) { (app.intent as? PageIntent.FindContainer)?.let { query = it.name; app.intent = null } }
    fun check() { checking = true; scope.launch { try { fresh = ImageUpdates.check(b.imageDigests()); val n = fresh!!.values.count { it == true }; app.toasts.show(if (n == 0) "All apps that can be checked are up to date." else "$n ${if (n == 1) "app has" else "apps have"} a newer version.") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { app.toasts.error(e) }; checking = false } }
    val d = l.state.orNull
    Page("Docker", d?.takeIf { it.available }?.let { "${it.containers.count { c -> c.running }} of ${it.containers.size} containers running" }, {
        if (isPhone) { if (checking) Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) } else IconBtn(Icons.Rounded.NewReleases, "Check for new versions", onClick = ::check) } else OutlineButton(if (checking) "Checking…" else "Check for new versions", Icons.Rounded.NewReleases, busy = checking, onClick = ::check)
    }, header = { Row(Modifier.padding(bottom = 14.dp), content = tabs) }, search = { SearchBox(query, { query = it }, it, "Search containers") }) {
        show(l) { o ->
            if (!o.available) { item { Empty(Icons.Rounded.ViewInAr, "Docker is not available", o.error.ifBlank { "Docker is not installed on this server." }) }; return@show }
            val shown = o.containers.filter { query.isBlank() || "${it.name} ${it.image} ${it.project}".contains(query.trim(), true) }
            if (shown.isEmpty()) item { Empty(Icons.Rounded.SearchOff, "No containers", if (query.isBlank()) "There are no containers on this server." else "Nothing matches “$query”.") }
            shown.groupBy { it.project }.toList().sortedWith(compareBy({ it.first.isBlank() }, { it.first.lowercase() })).forEach { (project, list) ->
                item("p:$project") { Panel(Modifier.fillMaxWidth(), padding = PaddingValues(8.dp)) {
                    if (project.isNotBlank() || shown.any { it.project.isNotBlank() }) Row(Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (project.isBlank()) Icons.Rounded.Widgets else Icons.Rounded.Layers, null, Modifier.size(17.dp), tint = deck.accent); Spacer(Modifier.width(9.dp)); Title(project.ifBlank { "Other containers" }, Modifier.weight(1f)); Small("${list.count { it.running }} of ${list.size} running"); Spacer(Modifier.width(6.dp))
                        if (project.isNotBlank()) { if (busy["p:$project"] == true) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else MenuBtn { close ->
                            fun act(a: String, done: String) = Ask("", "", "", done = done) { b.composeAction(project, a).message }
                            MenuRow("Start all", Icons.Rounded.PlayArrow, enabled = list.any { !it.running }) { close(); perform("p:$project", act("start", "$project started")) }
                            MenuRow("Restart all", Icons.Rounded.RestartAlt) { close(); perform("p:$project", act("restart", "$project restarted")) }
                            MenuRow("Stop all", Icons.Rounded.Stop, enabled = list.any { it.running }) { close(); confirm(Ask("Stop everything in $project?", "${list.count { it.running }} containers stop. You can start them again at any time.", "Stop all", true, "$project stopped") { b.composeAction(project, "stop").message }) }
                            MenuRow("Update all", Icons.Rounded.SystemUpdateAlt) { close(); confirm(Ask("Update everything in $project?", "The newest images are downloaded and the running containers are made again. Your data in volumes is kept. This can take several minutes.", "Update", false, "$project is up to date") { b.composeAction(project, "update").message }) }
                        } }
                    }
                    list.sortedWith(compareBy({ !it.running }, { it.name })).forEach { c -> ContainerRow(conn, c, stats.state.orNull?.get(c.name), fresh?.get(c.image), busy[c.id] == true, { details = c }, confirm, perform) }
                } }
            }
        }
    }
    details?.let { c -> ContainerDetails(conn, c) { details = null } }
}

@Composable
private fun ContainerRow(conn: ServerLink, c: ContainerInfo, s: ContainerStats?, newer: Boolean?, busy: Boolean, onDetails: () -> Unit, confirm: (Ask) -> Unit, perform: (String, Ask) -> Unit) {
    val app = LocalHost.current; val b = conn.backend; val (img, tag) = remember(c.image) { SshParsers.splitImage(c.image) }
    val phone = isPhone
    val (text, color) = when { c.state == "restarting" -> "Restarting" to deck.bad; c.health == "unhealthy" -> "Problem" to deck.warn; c.health == "starting" -> "Starting" to deck.info; c.state == "paused" -> "Paused" to deck.warn; c.running -> "Running" to deck.ok; else -> "Stopped" to deck.faint }
    RowItem(onClick = onDetails) {
        ImageIcon(c.image, c.service.ifBlank { c.name }, 34.dp); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) { Row(verticalAlignment = Alignment.CenterVertically) { Text(c.name, Modifier.weight(1f, fill = false), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis); if (newer == true) { Spacer(Modifier.width(8.dp)); Chip(if (phone) "New" else "New version", deck.info) } }; if (phone) Row(verticalAlignment = Alignment.CenterVertically) { Dot(color, 7.dp); Spacer(Modifier.width(6.dp)); Small(text + (if (s != null && c.running) " · CPU ${s.cpu}" else "") + " · ${img.substringAfterLast('/')}:$tag", maxLines = 1) } else Small("${img.substringAfterLast('/')}:$tag", maxLines = 1) }
        if (!phone && s != null && c.running) Row(Modifier.width(150.dp)) { Column(Modifier.weight(1f)) { Small("CPU", color = deck.faint); Small(s.cpu, color = deck.text) }; Column(Modifier.weight(1f)) { Small("Memory", color = deck.faint); Small(s.mem.substringBefore('/').trim().let { if (it == "0B") "–" else Fmt.docker(it) }, color = deck.text, maxLines = 1) } }
        if (!phone) Box(Modifier.width(96.dp)) { Tip(c.status) { Chip(text, color) } }
        if (busy) Box(Modifier.width(68.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp) } else {
            if (c.state == "paused") IconBtn(Icons.Rounded.PlayArrow, "Continue", tint = deck.ok) { perform(c.id, Ask("", "", "", done = "${c.name} continues") { b.dockerAction(c.id, "unpause").message }) }
            else if (c.running || c.state == "restarting") IconBtn(Icons.Rounded.Stop, "Stop") { confirm(Ask("Stop ${c.name}?", "The app is not available until you start it again.", "Stop", true, "${c.name} stopped") { b.dockerAction(c.id, "stop").message }) }
            else IconBtn(Icons.Rounded.PlayArrow, "Start", tint = deck.ok) { perform(c.id, Ask("", "", "", done = "${c.name} started") { b.dockerAction(c.id, "start").message }) }
            MenuBtn { close ->
                MenuRow("Restart", Icons.Rounded.RestartAlt, enabled = c.running) { close(); perform(c.id, Ask("", "", "", done = "${c.name} restarted") { b.dockerAction(c.id, "restart").message }) }
                MenuRow("Show log", Icons.Rounded.ReceiptLong) { close(); app.go(PageId.LOGS, PageIntent.ShowLog(LogSource.Container(c.id, c.name))) }
                MenuRow("Open a console inside", Icons.Rounded.Terminal, enabled = c.running) { close(); conn.openTerminal(c.name, consoleCommand(c.name)); app.go(PageId.TERMINAL) }
                MenuRow("Details", Icons.Rounded.Info) { close(); onDetails() }
                MenuRow("Update", Icons.Rounded.SystemUpdateAlt) { close(); confirm(Ask("Update ${c.name}?", "The newest image is downloaded and the container is made again. Your data in volumes is kept.", "Update", false) { b.updateContainer(c.id).message }) }
                if (!c.running) MenuRow("Remove container", Icons.Rounded.DeleteOutline, danger = true) { close(); confirm(Ask("Remove ${c.name}?", "The container is removed from your server. Its volumes (your data) are kept, but settings that are not in a Compose file are lost.", "Remove", true) { b.dockerRemove(c.id).message }) }
            }
        }
    }
}

@Composable
private fun ContainerDetails(conn: ServerLink, c: ContainerInfo, onClose: () -> Unit) {
    val app = LocalHost.current; var raw by remember { mutableStateOf(false) }
    val l = rememberLoader(conn, c.id) { conn.backend.dockerInspect(c.id).json }
    DeckDialog(c.name, onClose, 720.dp, buttons = { GhostButton(if (raw) "Overview" else "Everything (JSON)") { raw = !raw }; Spacer(Modifier.weight(1f)); OutlineButton("Show log", Icons.Rounded.ReceiptLong) { onClose(); app.go(PageId.LOGS, PageIntent.ShowLog(LogSource.Container(c.id, c.name))) }; PrimaryButton("Close", onClick = onClose) }) {
        Box { l.Show { json -> SelectionContainer {
            if (raw) Code(json, maxLines = 3000) else Column {
                val o = remember(json) { runCatching { (HubJson.parseToJsonElement(json) as JsonArray)[0].jsonObject }.getOrNull() }
                fun s(vararg p: String): String { var e: JsonElement? = o; p.forEach { k -> e = (e as? JsonObject)?.get(k) }; return (e as? JsonPrimitive)?.contentOrNull.orEmpty() }
                KV("Status", c.status); KV("Image", c.image); if (c.project.isNotBlank()) KV("Compose project", c.project); KV("Created", s("Created").take(19).replace('T', ' ')); KV("Restarts by itself", when (s("HostConfig", "RestartPolicy", "Name")) { "", "no" -> "No"; "always" -> "Always"; "unless-stopped" -> "Yes, unless you stop it"; "on-failure" -> "After an error"; else -> s("HostConfig", "RestartPolicy", "Name") }); s("RestartCount").takeIf { it != "0" && it.isNotBlank() }?.let { KV("Times restarted", it) }
                if (c.ports.isNotBlank()) KV("Ports", c.ports.replace(", ", "\n"), true)
                val nets = ((o?.get("NetworkSettings") as? JsonObject)?.get("Networks") as? JsonObject)?.entries.orEmpty(); if (nets.isNotEmpty()) KV("Networks", nets.joinToString("\n") { (k, v) -> k + ((v as? JsonObject)?.get("IPAddress") as? JsonPrimitive)?.contentOrNull.orEmpty().let { if (it.isBlank()) "" else "  $it" } })
                val mounts = (o?.get("Mounts") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                if (mounts.isNotEmpty()) { Section("Data"); mounts.forEach { m -> val f = { k: String -> (m[k] as? JsonPrimitive)?.contentOrNull.orEmpty() }; Column(Modifier.padding(vertical = 4.dp)) { Code(f("Destination")); Small((f("Name").ifBlank { null }?.let { "volume $it" } ?: f("Source")) + if (f("RW") == "false") " (read-only)" else "") } } }
                // alleen de namen: waarden van omgevingsvariabelen zijn vaak wachtwoorden
                val env = ((o?.get("Config") as? JsonObject)?.get("Env") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.substringBefore('=') }
                if (env.isNotEmpty()) { Section("Settings (names only)"); Small(env.sorted().joinToString("   ")) }
            }
        } } }
    }
}

@Composable
private fun Images(conn: ServerLink, version: Int, tabs: @Composable RowScope.() -> Unit, ask: (Ask) -> Unit) {
    val b = conn.backend; val l = rememberLoader(conn, version) { val used = b.docker().containers.map { SshParsers.splitImage(it.image).let { (n, t) -> "$n:$t" } }.toSet(); b.dockerImages().map { it to ("${it.repository}:${it.tag}" in used) } }; var pull by remember { mutableStateOf(false) }; var name by remember { mutableStateOf("") }
    Page("Docker", "Images are the packages your containers are made from", { OutlineButton("Download image", Icons.Rounded.Download) { pull = true }; OutlineButton("Remove unused", Icons.Rounded.CleaningServices) { ask(Ask("Remove all unused images?", "Images that no container uses are removed to free up space. They can be downloaded again later.", "Remove", true) { b.dockerPruneImages().message }) } }, header = { Row(Modifier.padding(bottom = 14.dp), content = tabs) }, gap = 2.dp) {
        show(l) { list -> if (list.isEmpty()) item { Empty(Icons.Rounded.Inventory2, "No images", "Docker is not installed, or there are no images.") }
            items(list.size, { "${list[it].first.id}${list[it].first.repository}${list[it].first.tag}" }) { i -> val (x, used) = list[i]; RowItem { ImageIcon(x.repository, x.repository.substringAfterLast('/'), 32.dp); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { Text(if (x.repository == "<none>") "Old version without a name" else "${x.repository}:${x.tag}", fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis); Small("${x.size} · ${x.created}") }; if (used) Chip("In use", deck.ok) else GhostButton("Remove", danger = true) { ask(Ask("Remove this image?", "${x.repository}:${x.tag}\nDocker refuses if a container still uses it.", "Remove", true, "Image removed") { b.dockerRemoveImage(x.id).message }) } } } }
    }
    if (pull) { fun go() { val n = name.trim(); if (n.isNotEmpty()) { pull = false; ask(Ask("Download $n?", "Only download images from makers you trust.", "Download") { b.dockerPull(n).message }) } }; DeckDialog("Download an image", { pull = false }, buttons = { OutlineButton("Cancel") { pull = false }; PrimaryButton("Continue", enabled = name.isNotBlank(), onClick = ::go) }) { Field("Image", name, { name = it }, placeholder = "for example nginx:latest or ghcr.io/user/app:1.2", onEnter = ::go) } }
}

@Composable
private fun Volumes(conn: ServerLink, version: Int, tabs: @Composable RowScope.() -> Unit, ask: (Ask) -> Unit) {
    val b = conn.backend; val l = rememberLoader(conn, version) { b.dockerVolumes() }
    Page("Docker", "Volumes hold the data of your containers", header = { Row(Modifier.padding(bottom = 14.dp), content = tabs) }, gap = 2.dp) { show(l) { list -> if (list.isEmpty()) item { Empty(Icons.Rounded.Storage, "No volumes", "Your containers do not use Docker volumes, or Docker is not installed.") }
        items(list.size, { list[it].name }) { i -> val v = list[i]; RowItem { Icon(Icons.Rounded.Storage, null, Modifier.size(20.dp), tint = deck.accent); Spacer(Modifier.width(13.dp)); Column(Modifier.weight(1f)) { Text(v.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis); Small(v.mountpoint, maxLines = 1) }; GhostButton("Remove", danger = true) { ask(Ask("Delete all data in this volume?", "${v.name}\n\nThis cannot be undone. Docker refuses if a container still uses the volume.", "Delete data", true) { b.dockerRemoveVolume(v.name).message }) } } } } }
}

@Composable
private fun Networks(conn: ServerLink, version: Int, tabs: @Composable RowScope.() -> Unit, ask: (Ask) -> Unit, perform: (String, Ask) -> Unit) {
    val b = conn.backend; val l = rememberLoader(conn, version) { b.dockerNetworks() }; var add by remember { mutableStateOf(false) }; var name by remember { mutableStateOf("") }
    Page("Docker", "Networks let containers talk to each other", { OutlineButton("New network", Icons.Rounded.Add) { add = true } }, header = { Row(Modifier.padding(bottom = 14.dp), content = tabs) }, gap = 2.dp) { show(l) { list ->
        items(list.size, { list[it].id + list[it].name }) { i -> val n = list[i]; RowItem { Icon(Icons.Rounded.Hub, null, Modifier.size(20.dp), tint = deck.accent); Spacer(Modifier.width(13.dp)); Column(Modifier.weight(1f)) { Text(n.name, fontWeight = FontWeight.Medium); Small("${n.driver} · ${n.scope}") }; if (n.name in setOf("bridge", "host", "none")) Chip("Built in") else GhostButton("Remove", danger = true) { ask(Ask("Remove network ${n.name}?", "Docker refuses if a container still uses it.", "Remove", true) { b.dockerRemoveNetwork(n.name).message }) } } } } }
    if (add) { fun go() { val n = name.trim(); if (n.isNotEmpty()) { add = false; name = ""; perform("net", Ask("", "", "", done = "Network $n made") { b.dockerCreateNetwork(n).message }) } }; DeckDialog("New network", { add = false }, buttons = { OutlineButton("Cancel") { add = false }; PrimaryButton("Create", enabled = name.isNotBlank(), onClick = ::go) }) { Field("Name", name, { name = it }, placeholder = "for example proxy", onEnter = ::go) } }
}

/** Zonder toegang tot Docker via `sudo`; die vraagt dan in de terminal zelf om het wachtwoord. */
fun consoleCommand(container: String) = "D=docker; docker ps >/dev/null 2>&1 || D='sudo docker'; \$D exec -it ${SshParsers.shq(container)} sh -c 'command -v bash >/dev/null && exec bash || exec sh'"
