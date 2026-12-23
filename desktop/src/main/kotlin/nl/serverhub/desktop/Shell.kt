package nl.serverhub.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import nl.serverhub.app.appmanager.Brands

@Composable
fun AppRoot(app: AppState) = CompositionLocalProvider(LocalApp provides app) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val narrow = app.prefs.narrow || maxWidth < 1000.dp
            Row(Modifier.fillMaxSize()) {
                Sidebar(app, narrow); Box(Modifier.width(1.dp).fillMaxHeight().background(deck.line))
                Box(Modifier.weight(1f).fillMaxHeight()) { Content(app) }
            }
        }
        ToastHost(app.toasts, Modifier.align(Alignment.BottomEnd))
        if (app.palette) Palette(app) { app.palette = false }
        app.trust?.let { TrustDialog(app, it) }
    }
}

@Composable
private fun Content(app: AppState) {
    val c = app.active
    if (app.screen == Screen.SERVER && c != null) Column(Modifier.fillMaxSize()) {
        val m = c.monitor
        if (m.online == false) Box(Modifier.padding(start = 28.dp, end = 28.dp, top = 16.dp)) { ErrorBox((if (m.lastSeen > 0) "Connection lost. " else "") + (m.error ?: "The server cannot be reached.") + (if (m.lastSeen > 0) " Trying again by itself." else "")) { m.retry() } }
        key(c.profile.id) { Crossfade(app.page, Modifier.weight(1f), tween(110)) { p ->
            when (p) {
                PageId.DASH -> DashboardPage(c); PageId.APPS -> AppsPage(c); PageId.DOCKER -> DockerPage(c); PageId.SERVICES -> ServicesPage(c); PageId.SYSTEM -> SystemPage(c); PageId.STORAGE -> StoragePage(c)
                PageId.FILES -> FilesPage(c); PageId.TERMINAL -> TerminalPage(c); PageId.UPDATES -> UpdatesPage(c); PageId.BACKUPS -> BackupsPage(c); PageId.LOGS -> LogsPage(c)
            }
        } }
    } else when (app.screen) {
        Screen.SETTINGS -> SettingsPage(app); Screen.CONNECT -> ConnectPage(app); Screen.NOTIFICATIONS -> NotificationsPage(app); else -> ServersPage(app)
    }
}

@Composable
private fun Sidebar(app: AppState, narrow: Boolean) {
    val c = app.active
    Column(Modifier.width(if (narrow) 68.dp else 226.dp).fillMaxHeight().background(deck.sidebar).padding(horizontal = 10.dp, vertical = 12.dp)) {
        ServerSwitcher(app, narrow); Spacer(Modifier.height(10.dp))
        if (!narrow) SearchTrigger { app.palette = true } else Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { IconBtn(Icons.Rounded.Search, "Search (Ctrl+K)") { app.palette = true } }
        Spacer(Modifier.height(8.dp))
        val scroll = rememberScrollState()
        Column(Modifier.weight(1f).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (c != null) PageId.entries.groupBy { it.group }.forEach { (g, pages) ->
                if (g.isNotEmpty()) { if (narrow) Box(Modifier.padding(vertical = 6.dp, horizontal = 14.dp).fillMaxWidth().height(1.dp).background(deck.line)) else Text(g.uppercase(), Modifier.padding(start = 10.dp, top = 14.dp, bottom = 5.dp), color = deck.faint, style = MaterialTheme.typography.labelSmall) }
                pages.forEach { p ->
                    val badge = when (p) { PageId.UPDATES -> c.monitor.updates?.count?.takeIf { it > 0 }; PageId.DOCKER -> c.monitor.problems.count { it.page == p }.takeIf { it > 0 }; PageId.SERVICES -> c.monitor.services?.count { it.active == "failed" }?.takeIf { it > 0 }; else -> null }
                    NavItem(p.icon, p.label, app.screen == Screen.SERVER && app.page == p, narrow, badge, if (p == PageId.UPDATES) deck.info else deck.bad) { app.go(p) }
                }
            } else NavItem(Icons.Rounded.Dns, "Servers", app.screen == Screen.SERVERS || app.screen == Screen.CONNECT, narrow) { app.screen = if (app.profiles.isEmpty()) Screen.CONNECT else Screen.SERVERS }
        }
        Spacer(Modifier.height(6.dp))
        if (app.updater.available != null) NavItem(Icons.Rounded.NewReleases, "Update ServerDeck", false, narrow, tint = deck.accent) { app.screen = Screen.SETTINGS }
        NavItem(Icons.Rounded.Notifications, "Notifications", app.screen == Screen.NOTIFICATIONS, narrow, app.unread.takeIf { it > 0 }) { app.screen = Screen.NOTIFICATIONS }
        NavItem(Icons.Rounded.Settings, "Settings", app.screen == Screen.SETTINGS, narrow) { app.screen = Screen.SETTINGS }
    }
}

@Composable
private fun SearchTrigger(onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val hover by src.collectIsHoveredAsState(); val shape = RoundedCornerShape(10.dp)
    Row(Modifier.fillMaxWidth().height(36.dp).clip(shape).background(if (hover) deck.cardHover else deck.field).border(1.dp, deck.line, shape).hoverable(src).pointerHoverIcon(PointerIcon.Hand).clickable(src, null, role = Role.Button, onClick = onClick).padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, null, Modifier.size(17.dp), tint = deck.faint); Spacer(Modifier.width(8.dp)); Text("Search", Modifier.weight(1f), color = deck.faint)
        Text(if (isMac) "⌘K" else "Ctrl K", Modifier.background(deck.line, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 1.dp), color = deck.muted, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun NavItem(icon: ImageVector, label: String, on: Boolean, narrow: Boolean, badge: Int? = null, badgeColor: Color = deck.bad, tint: Color? = null, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val hover by src.collectIsHoveredAsState(); val focus = src.keyboardFocus(); val shape = RoundedCornerShape(10.dp)
    val bg by animateColorAsState(if (on) deck.accentSoft else if (hover) deck.cardHover else Color.Transparent, tween(110)); val fg = tint ?: if (on) deck.accentText else if (hover) deck.text else deck.muted
    val body: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().height(36.dp).clip(shape).background(bg).then(if (focus) Modifier.border(1.dp, deck.accent, shape) else Modifier).hoverable(src).pointerHoverIcon(PointerIcon.Hand).clickable(src, null, role = Role.Tab, onClick = onClick).padding(horizontal = if (narrow) 0.dp else 11.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (narrow) Arrangement.Center else Arrangement.Start) {
            if (narrow) Box { Icon(icon, label, Modifier.size(20.dp), tint = fg); if (badge != null) Dot(badgeColor, 7.dp, Modifier.align(Alignment.TopEnd).offset(3.dp, (-2).dp)) }
            else { Icon(icon, null, Modifier.size(18.dp), tint = fg); Spacer(Modifier.width(11.dp)); Text(label, Modifier.weight(1f), color = if (on || tint != null) fg else if (hover) deck.text else deck.text.copy(alpha = 0.82f), fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (badge != null) Text(if (badge > 99) "99+" else "$badge", Modifier.background(deck.soft(badgeColor), CircleShape).padding(horizontal = 7.dp, vertical = 1.dp), color = badgeColor, style = MaterialTheme.typography.labelSmall) }
        }
    }
    if (narrow) Tip(label, body) else body()
}

@Composable fun OsIcon(os: String, size: androidx.compose.ui.unit.Dp) { val b = remember(os) { Brands.os(os) }; if (b != null && os.isNotBlank()) BrandTile(b, size) else Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.26f)).background(deck.accentSoft), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Dns, null, Modifier.size(size * 0.55f), tint = deck.accent) } }
@Composable fun statusColor(c: Conn?): Color = when (c?.monitor?.online) { true -> if (c.monitor.problems.any { it.severe }) deck.warn else deck.ok; false -> deck.bad; null -> deck.faint }

@Composable
private fun ServerSwitcher(app: AppState, narrow: Boolean) {
    var open by remember { mutableStateOf(false) }; val c = app.active; val src = remember { MutableInteractionSource() }; val hover by src.collectIsHoveredAsState(); val shape = RoundedCornerShape(12.dp)
    Box {
        Row(Modifier.fillMaxWidth().height(50.dp).clip(shape).background(if (hover) deck.cardHover else deck.card).border(1.dp, deck.line, shape).hoverable(src).pointerHoverIcon(PointerIcon.Hand).clickable(src, null, role = Role.Button) { open = true }.padding(horizontal = if (narrow) 0.dp else 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (narrow) Arrangement.Center else Arrangement.Start) {
            Box { OsIcon(c?.monitor?.system?.os.orEmpty(), 32.dp); if (c != null) Box(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).size(12.dp).background(deck.card, CircleShape), contentAlignment = Alignment.Center) { Dot(statusColor(c)) } }
            if (!narrow) { Spacer(Modifier.width(10.dp)); Column(Modifier.weight(1f)) { Text(c?.profile?.name ?: "ServerDeck", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Small(c?.profile?.sshHost ?: "Choose a server", maxLines = 1) }; Icon(Icons.Rounded.UnfoldMore, null, Modifier.size(17.dp), tint = deck.faint) }
        }
        DeckMenu(open, { open = false }) {
            app.profiles.forEach { p ->
                val cn = app.conns[p.id]
                DropdownMenuItem({ Column { Text(p.name, fontWeight = FontWeight.Medium); Small(if (cn == null) (if (p.id in app.connecting) "Connecting…" else "Not connected") else if (cn.monitor.online == false) "Offline" else p.sshHost) } }, { open = false; app.select(p.id) },
                    leadingIcon = { OsIcon(cn?.monitor?.system?.os.orEmpty(), 26.dp) }, trailingIcon = { if (cn != null) Dot(statusColor(cn)) })
            }
            if (app.profiles.isNotEmpty()) HorizontalDivider(color = deck.line)
            MenuRow("All servers", Icons.Rounded.GridView) { open = false; app.screen = Screen.SERVERS }
            MenuRow("Add a server", Icons.Rounded.Add) { open = false; app.editing = null; app.screen = Screen.CONNECT }
            if (c != null) MenuRow("Disconnect", Icons.Rounded.LinkOff) { open = false; app.disconnect(c.profile.id) }
        }
    }
}

// ---------- Overal zoeken (Ctrl+K) ----------
private class Command(val title: String, val sub: String, val icon: @Composable () -> Unit, val words: String = "", val run: () -> Unit)

@Composable
private fun Palette(app: AppState, onClose: () -> Unit) {
    var q by remember { mutableStateOf("") }; var sel by remember { mutableStateOf(0) }; val focus = remember { FocusRequester() }; val list = rememberLazyListState()
    fun ic(i: ImageVector): @Composable () -> Unit = { Box(Modifier.size(30.dp).background(deck.line, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) { Icon(i, null, Modifier.size(17.dp), tint = deck.muted) } }
    val c = app.active
    val all = remember(c, app.profiles, c?.apps?.apps, c?.monitor?.docker) { buildList {
        c?.apps?.apps.orEmpty().filter { !it.hidden }.sortedByDescending { it.lastOpened }.forEach { a -> add(Command(a.name, "Open app · ${a.category.label}", { AppIcon(a, c, 30.dp) }, a.url) { c!!.apps.open(a, app.toasts) }) }
        if (c != null) PageId.entries.forEachIndexed { i, p -> add(Command(p.label, "Go to page" + if (i < 10) " · Ctrl+${(i + 1) % 10}" else "", ic(p.icon)) { app.go(p) }) }
        c?.monitor?.docker?.containers.orEmpty().forEach { x -> add(Command(x.name, "Container · ${x.status}", { ImageIcon(x.image, x.name, 30.dp) }, x.image) { app.go(PageId.DOCKER, AppState.Intent.FindContainer(x.name)) }) }
        app.profiles.forEach { p -> add(Command(p.name, "Switch to server · ${p.sshHost}", { OsIcon(app.conns[p.id]?.monitor?.system?.os.orEmpty(), 30.dp) }) { app.select(p.id) }) }
        c?.monitor?.services.orEmpty().filter { it.active != "inactive" }.forEach { s -> add(Command(s.name, "Service · ${s.active}", ic(Icons.Rounded.MiscellaneousServices), s.description) { app.go(PageId.SERVICES, AppState.Intent.FindService(s.name)) }) }
        if (c != null) { add(Command("Search for apps again", "Action", ic(Icons.Rounded.Radar), "scan discover") { app.go(PageId.APPS); c.apps.scan() }); add(Command("New terminal", "Action", ic(Icons.Rounded.Terminal), "ssh shell") { c.openTerminal(); app.go(PageId.TERMINAL) }) }
        add(Command("Settings", "ServerDeck", ic(Icons.Rounded.Settings), "theme appearance") { app.screen = Screen.SETTINGS }); add(Command("Add a server", "ServerDeck", ic(Icons.Rounded.Add)) { app.editing = null; app.screen = Screen.CONNECT })
        add(Command("Check for updates", "ServerDeck", ic(Icons.Rounded.SystemUpdateAlt)) { app.screen = Screen.SETTINGS; app.updater.check() })
    } }
    val hits = remember(q, all) { val words = q.lowercase().split(' ').filter { it.isNotBlank() }; if (words.isEmpty()) all.take(60) else all.filter { x -> val t = "${x.title} ${x.sub} ${x.words}".lowercase(); words.all { it in t } }.sortedBy { x -> val t = x.title.lowercase(); if (t.startsWith(words[0])) 0 else if (words[0] in t) 1 else 2 }.take(60) }
    LaunchedEffect(q) { sel = 0 }; LaunchedEffect(Unit) { focus.requestFocus() }; LaunchedEffect(sel) { if (hits.isNotEmpty()) list.animateScrollToItem((sel - 4).coerceAtLeast(0)) }
    fun run(i: Int) { hits.getOrNull(i)?.let { onClose(); it.run() } }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(16.dp)
        Column(Modifier.width(620.dp).clip(shape).background(deck.card).border(1.dp, deck.lineStrong, shape).padding(10.dp).onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) false else when (e.key) { Key.DirectionDown -> { sel = (sel + 1).coerceAtMost((hits.size - 1).coerceAtLeast(0)); true }; Key.DirectionUp -> { sel = (sel - 1).coerceAtLeast(0); true }; Key.Enter, Key.NumPadEnter -> { run(sel); true }; Key.Escape -> { onClose(); true }; else -> false }
        }) {
            SearchBox(q, { q = it }, Modifier.fillMaxWidth(), "Search apps, containers, services, pages and servers…", focus)
            Spacer(Modifier.height(8.dp))
            if (hits.isEmpty()) Muted("Nothing found for “$q”.", Modifier.padding(20.dp))
            LazyColumn(Modifier.heightIn(max = 420.dp), list) { itemsIndexed(hits) { i, x ->
                RowItem(selected = i == sel, onClick = { run(i) }) { x.icon(); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { Text(x.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis); Small(x.sub, maxLines = 1) }; if (i == sel) Icon(Icons.Rounded.KeyboardReturn, null, Modifier.size(16.dp), tint = deck.faint) }
            } }
        }
    }
}

@Composable
private fun TrustDialog(app: AppState, t: AppState.Trust) = DeckDialog("Is this your server?", { app.trust = null }, 520.dp, buttons = {
    OutlineButton("Cancel") { app.trust = null }
    PrimaryButton("Yes, trust it", Icons.Rounded.VerifiedUser) { app.trust = null; app.connect(t.profile, t.password, t.remember, t.state.fingerprint) }
}) {
    Muted("This is the first time you connect to ${t.state.hostPort}. ServerDeck remembers this key and warns you if it ever changes.")
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(deck.field).border(1.dp, deck.line, RoundedCornerShape(12.dp)).padding(14.dp)) { Small(t.state.type); Spacer(Modifier.height(4.dp)); androidx.compose.foundation.text.selection.SelectionContainer { Code(t.state.fingerprint, maxLines = 2) } }
    Small("On your own network or over Tailscale this is normally safe. To be certain, compare it with the output of this command on the server:  ssh-keygen -lf /etc/ssh/ssh_host_${when { "ecdsa" in t.state.type -> "ecdsa"; "rsa" in t.state.type -> "rsa"; else -> "ed25519" }}_key.pub")
}
