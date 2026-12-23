package nl.serverhub.app.switcher

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.HubHost
import nl.serverhub.app.appmanager.AppIcon
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.navigation.openApp
import nl.serverhub.app.ui.rememberActiveProfile
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*

/** Open tabbladen van de ingebouwde browser, terminals, en wat je pas gebruikte. */
@Composable
fun SwitcherScreen(nav: NavHostController, host: HubHost) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val profile by rememberActiveProfile(); val tabs by hub.tabs.tabs.collectAsState(); val terms by hub.ssh.sessions.collectAsState(); val apps by hub.store.apps.flow.collectAsState(initial = emptyList()); val history by hub.store.browserHistory.flow.collectAsState(initial = emptyList())
    var all by remember { mutableStateOf(false) }; val recent = apps.filter { a -> a.profileId == profile?.id && !a.hidden && a.lastOpened > 0 && tabs.none { it.appId == a.id } }.sortedByDescending { it.lastOpened }.take(6)
    fun show(url: String, title: String) { hub.tabs.openUrl(url, title); nav.navigate(Routes.BROWSER) }
    Page("Open", if (tabs.isEmpty() && terms.isEmpty()) null else "They stay here until you close them", { if (tabs.isNotEmpty()) GhostButton("Close all") { all = true } }, gap = 10.dp) {
        if (tabs.isEmpty() && terms.isEmpty()) item("none") { Empty(Icons.Rounded.Tab, "Nothing open", "Apps and terminals you open stay here, so you can switch between them.") { PrimaryButton("Go to apps", Icons.Rounded.Apps) { host.go(PageId.APPS) } } }
        items(tabs.size, { tabs[it].id }) { i -> val t = tabs[i]; val a = apps.firstOrNull { it.id == t.appId }
            Panel(Modifier.fillMaxWidth(), accent = t.id == hub.tabs.activeId, onClick = { hub.tabs.select(t.id); nav.navigate(Routes.BROWSER) }, padding = PaddingValues(start = 14.dp, end = 4.dp, top = 11.dp, bottom = 11.dp)) { Row(verticalAlignment = Alignment.CenterVertically) {
                if (a != null) AppIcon(a, 40.dp) else LetterTile(t.title.ifBlank { t.url.substringAfter("://") }, 40.dp); Spacer(Modifier.width(13.dp)); Column(Modifier.weight(1f)) { Title(a?.name ?: t.title.ifBlank { t.url }); Small(t.title.takeIf { a != null && it.isNotBlank() && it != a.name } ?: t.url.substringAfter("://").trimEnd('/'), maxLines = 1) }; IconBtn(Icons.Rounded.Close, "Close") { hub.tabs.close(t.id) } } } }
        items(terms.size, { terms[it].id }) { i -> val t = terms[i]
            Panel(Modifier.fillMaxWidth(), onClick = { hub.ssh.active = t.id; nav.navigate(Routes.SSH) }, padding = PaddingValues(start = 14.dp, end = 4.dp, top = 11.dp, bottom = 11.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.Terminal, null, Modifier.size(40.dp).padding(7.dp), tint = deck.accent); Spacer(Modifier.width(13.dp)); Column(Modifier.weight(1f)) { Title(hub.ssh.titles[t.id] ?: "Terminal"); Small(t.target.label, maxLines = 1) }; IconBtn(Icons.Rounded.Close, "Close") { hub.ssh.close(t.id) } } } }
        if (recent.isNotEmpty()) { item("r") { Section("Recently opened") }; item("recent") { Panel(Modifier.fillMaxWidth(), padding = PaddingValues(6.dp)) { recent.forEach { a -> RowItem(onClick = { openApp(hub, nav, a, host.toasts) }) { AppIcon(a, 32.dp); Spacer(Modifier.width(13.dp)); Text(a.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis); Small(Fmt.ago(a.lastOpened)) } } } } }
        if (history.isNotEmpty()) { item("h") { Section("Visited pages") { GhostButton("Clear") { scope.launch { hub.store.browserHistory.set(emptyList()) } } } }; item("history") { Panel(Modifier.fillMaxWidth(), padding = PaddingValues(6.dp)) { history.takeLast(12).reversed().forEach { x -> RowItem(onClick = { show(x.url, x.title) }) { Column(Modifier.weight(1f)) { Text(x.title.ifBlank { x.url }, maxLines = 1, overflow = TextOverflow.Ellipsis); Small(x.url.substringAfter("://"), maxLines = 1) }; Spacer(Modifier.width(10.dp)); Small(Fmt.ago(x.time)) } } } } }
    }
    if (all) ConfirmDialog("Close all ${tabs.size} tabs?", "Text you typed but did not save in these apps is lost. You stay logged in.", "Close all", true, onYes = { hub.tabs.closeAll() }, onDismiss = { all = false })
}
