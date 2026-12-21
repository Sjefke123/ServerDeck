package nl.serverhub.app.switcher

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import nl.serverhub.app.model.*
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.navigation.openApp
import nl.serverhub.app.ui.*

@Composable
fun SwitcherScreen(nav: NavHostController) {
    val hub = rememberHub(); val profile by rememberActiveProfile()
    val tabs by hub.tabs.tabs.collectAsState()
    val apps by hub.store.apps.flow.collectAsState(initial = emptyList())
    val history by hub.store.browserHistory.flow.collectAsState(initial = emptyList())
    var confirmAll by remember { mutableStateOf(false) }
    val mine = apps.filter { it.profileId == profile?.id && !it.hidden }
    val recent = mine.filter { it.lastOpened > 0 }.sortedByDescending { it.lastOpened }.take(8)
    val favs = mine.filter { it.favorite }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.padding(16.dp, 8.dp, 8.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Open apps & tabs", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            if (tabs.isNotEmpty()) TextButton({ confirmAll = true }) { Text("Close all") }
        }
        LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { OutlinedButton({ nav.navigate(Routes.HOME) { popUpTo(Routes.HOME) { inclusive = false }; launchSingleTop = true } }, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Home, null); Spacer(Modifier.width(8.dp)); Text("Back to homepage") } }
            if (tabs.isEmpty()) item { EmptyState(Icons.Rounded.Tab, "No open tabs", "Open an app; it stays here with its session and navigation state, even after the app restarts.") }
            items(tabs, key = { it.id }) { t ->
                val app = apps.firstOrNull { it.id == t.appId }
                val active = t.id == hub.tabs.activeId
                HubCard(onClick = { hub.tabs.select(t.id); nav.navigate(Routes.BROWSER) }, accentBorder = active) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (app != null) nl.serverhub.app.appmanager.AppIcon(app, 36.dp) else Icon(IconCatalog.get("public"), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp)); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(app?.name ?: t.title.ifBlank { t.url }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(t.url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (t.webView == null) "Restored when opened" else if (t.loading) "Loading…" else "Active · ${Fmt.ago(t.lastUsed)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        IconButton({ hub.tabs.close(t.id) }) { Icon(Icons.Rounded.Close, "Close") }
                    }
                }
            }
            if (favs.isNotEmpty()) { item { SectionHeader("Favorites") }; item { QuickRow(favs) { openApp(hub, nav, it) } } }
            if (recent.isNotEmpty()) { item { SectionHeader("Recently opened") }; item { QuickRow(recent) { openApp(hub, nav, it) } } }
            if (history.isNotEmpty()) {
                item { SectionHeader("Browser history") }
                items(history.takeLast(15).reversed()) { h ->
                    TextButton({ hub.tabs.openUrl(h.url, h.title); nav.navigate(Routes.BROWSER) }, Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
                        Column(Modifier.weight(1f)) { Text(h.title.ifBlank { h.url }, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("${h.url} · ${Fmt.ago(h.time)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        }
    }
    if (confirmAll) ConfirmDialog("Close all tabs?", "Unsaved input in the open apps will be lost. Your logins are kept.", "Close all", true, { hub.tabs.closeAll() }, { confirmAll = false })
}

@Composable
private fun QuickRow(apps: List<AppEntry>, onOpen: (AppEntry) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(apps, key = { it.id }) { a ->
            HubCard(Modifier.width(110.dp), onClick = { onOpen(a) }, contentPadding = PaddingValues(12.dp)) {
                Icon(IconCatalog.get(a.icon), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(6.dp)); Text(a.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
