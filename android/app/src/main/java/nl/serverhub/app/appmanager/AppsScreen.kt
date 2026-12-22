package nl.serverhub.app.appmanager

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.model.*
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.navigation.openApp
import nl.serverhub.app.ui.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(nav: NavHostController) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val ctx = LocalContext.current
    val profile by rememberActiveProfile()
    val all by hub.store.apps.flow.collectAsState(initial = emptyList())
    val snap by hub.monitor.snapshot.collectAsState()
    var query by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf<AppCategory?>(null) }
    var onlyFav by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(AppCatalog.Sort.MANUAL) }
    var menuFor by remember { mutableStateOf<AppEntry?>(null) }
    var removeFor by remember { mutableStateOf<AppEntry?>(null) }
    var topMenu by remember { mutableStateOf(false) }
    var grid by rememberSaveable { mutableStateOf(true) }
    var msg by remember { mutableStateOf<String?>(null) }
    val mine = all.filter { it.profileId == profile?.id }
    val list = AppCatalog.sort(AppCatalog.filter(mine, query, cat, onlyFav, showHidden), sort)

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(AppCatalog.export(mine).toByteArray()) } }
            .onSuccess { msg = "${mine.size} apps exported." }.onFailure { msg = "Export failed: ${it.message}" }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val txt = ctx.contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) }
                val incoming = AppCatalog.import(txt, profile!!.id)
                var added = 0
                hub.store.apps.update { cur -> val (m, n) = AppCatalog.merge(cur, incoming); added = n; m }
                msg = "$added new apps imported (${incoming.size - added} already existed)."
            }.onFailure { msg = "Import failed: ${it.message}" }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Apps", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            IconButton({ grid = !grid }) { Icon(if (grid) Icons.Rounded.ViewList else Icons.Rounded.GridView, if (grid) "List view" else "Grid view") }
            IconButton({ nav.navigate(Routes.DISCOVER) }) { Icon(Icons.Rounded.Radar, "Discover") }
            IconButton({ nav.navigate(Routes.appEdit("new")) }) { Icon(Icons.Rounded.Add, "Add") }
            Box {
                IconButton({ topMenu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(topMenu, { topMenu = false }) {
                    DropdownMenuItem({ Text(if (showHidden) "Hide hidden apps" else "Show hidden apps") }, { showHidden = !showHidden; topMenu = false })
                    DropdownMenuItem({ Text("Export (JSON)") }, { topMenu = false; exportLauncher.launch("serverhub-apps.json") })
                    DropdownMenuItem({ Text("Import (JSON)") }, { topMenu = false; importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) })
                    DropdownMenuItem({ Text("Scan everything automatically now") }, { topMenu = false; scope.launch { msg = try { AutoDiscovery.run(hub, profile!!).let { n -> if (n == 0) "No new apps found." else "$n new app(s) added." } } catch (e: Exception) { "Scan failed: ${e.message}" } } })
                    DropdownMenuItem({ Text("Choose manually…") }, { topMenu = false; nav.navigate(Routes.DISCOVER) })
                }
            }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), placeholder = { Text("Search apps…") }, singleLine = true,
            leadingIcon = { Icon(Icons.Rounded.Search, null) }, trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Rounded.Close, "Clear") } }, shape = MaterialTheme.shapes.large)
        var sortMenu by remember { mutableStateOf(false) }
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${list.size} apps", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Box {
                TextButton({ sortMenu = true }) { Icon(Icons.Rounded.Sort, null); Spacer(Modifier.width(6.dp)); Text(sort.label) }
                DropdownMenu(sortMenu, { sortMenu = false }) { AppCatalog.Sort.values().forEach { s -> DropdownMenuItem({ Text(s.label) }, { sort = s; sortMenu = false }) } }
            }
        }
        Row(Modifier.weight(1f)) {
            CategoryRail(mine.filter { !it.hidden }, cat, onlyFav, { cat = null; onlyFav = false }, { cat = null; onlyFav = !onlyFav }, { c -> onlyFav = false; cat = if (cat == c) null else c })
            Column(Modifier.weight(1f)) {
        msg?.let { Box(Modifier.padding(horizontal = 16.dp)) { InfoBanner(it) } }
        if (list.isEmpty()) EmptyState(Icons.Rounded.Apps, if (mine.isEmpty()) "No apps yet" else "No results", if (mine.isEmpty()) "Discover apps via Docker or add them manually." else "Adjust your search or filters.", "Discover apps") { nav.navigate(Routes.DISCOVER) }
    val appMenu: @Composable (AppEntry) -> Unit = { a ->
                    Box {
                        IconButton({ menuFor = a }) { Icon(Icons.Rounded.MoreVert, "Options") }
                        DropdownMenu(menuFor?.id == a.id, { menuFor = null }) {
                            DropdownMenuItem({ Text("Edit") }, { menuFor = null; nav.navigate(Routes.appEdit(a.id)) }, leadingIcon = { Icon(Icons.Rounded.Edit, null) })
                            DropdownMenuItem({ Text("Check status") }, { menuFor = null; scope.launch { hub.monitor.refreshNow() } }, leadingIcon = { Icon(Icons.Rounded.MonitorHeart, null) })
                            DropdownMenuItem({ Text(if (a.hidden) "Show" else "Hide") }, { menuFor = null; scope.launch { hub.store.apps.update { l -> l.map { if (it.id == a.id) it.copy(hidden = !it.hidden) else it } } } }, leadingIcon = { Icon(Icons.Rounded.VisibilityOff, null) })
                            DropdownMenuItem({ Text("Up") }, { menuFor = null; scope.launch { move(hub, a, -1) } }, leadingIcon = { Icon(Icons.Rounded.ArrowUpward, null) })
                            DropdownMenuItem({ Text("Down") }, { menuFor = null; scope.launch { move(hub, a, 1) } }, leadingIcon = { Icon(Icons.Rounded.ArrowDownward, null) })
                            DropdownMenuItem({ Text("Shortcut on home screen") }, { menuFor = null; msg = Shortcuts.pin(ctx, a) }, leadingIcon = { Icon(Icons.Rounded.AddHome, null) })
                            DropdownMenuItem({ Text("Remove from catalog") }, { menuFor = null; removeFor = a }, leadingIcon = { Icon(Icons.Rounded.Delete, null) })
                        }
                    }
    }
    val toggleFav: (AppEntry) -> Unit = { a -> scope.launch { hub.store.apps.update { l -> l.map { if (it.id == a.id) it.copy(favorite = !it.favorite) else it } } } }
    val cardFor: @Composable (AppEntry) -> Unit = { a -> AppCard(a, appStatus(snap, a), { openApp(hub, nav, a) }, { toggleFav(a) }, onMenu = { appMenu(a) }) }
    var collapsed by remember { mutableStateOf(setOf<String>()) }
    val folders = list.filter { it.group.isNotBlank() }.groupBy { it.group }.filter { it.value.size >= 2 }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
    val loose = list.filter { it.group.isBlank() || it.group !in folders.keys }
        if (grid) AppGrid(list, favFirst = cat == null && !onlyFav && query.isBlank(), snap = snap, onOpen = { openApp(hub, nav, it) }, onFav = toggleFav, menu = appMenu)
        else LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            folders.forEach { (g, members) ->
                item(key = "folder:$g") {
                    val open = g !in collapsed
                    val up = members.count { appStatus(snap, it) == Status.OK }; val down = members.count { appStatus(snap, it) == Status.BAD }
                    HubCard(onClick = { collapsed = if (open) collapsed + g else collapsed - g }, accentBorder = false, contentPadding = PaddingValues(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (open) Icons.Rounded.FolderOpen else Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) { Text(g, style = MaterialTheme.typography.titleMedium); Text("${members.size} apps" + (if (down > 0) " · $down down" else if (up > 0) " · all reachable" else ""), style = MaterialTheme.typography.labelSmall, color = if (down > 0) Palette.bad else MaterialTheme.colorScheme.onSurfaceVariant) }
                            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
                        }
                    }
                }
                if (g !in collapsed) items(members, key = { it.id }) { a -> Box(Modifier.padding(start = 14.dp)) { cardFor(a) } }
            }
            items(loose, key = { it.id }) { a -> cardFor(a) }
        }
            }
        }
    }
    removeFor?.let { a ->
        ConfirmDialog("Remove from catalog?", "\"${a.name}\" is only removed from ServerDeck. The real application on your server is left untouched.", "Delete", danger = true,
            onConfirm = { scope.launch { hub.store.settings.update { it.copy(ignoredUrls = it.ignoredUrls + a.url) }; hub.store.apps.update { l -> l.filter { it.id != a.id } }; hub.tabs.tabs.value.firstOrNull { it.appId == a.id }?.let { hub.tabs.close(it.id) } } }, onDismiss = { removeFor = null })
    }
    val favKey = all.filter { it.favorite && it.profileId == profile?.id }.map { it.id + it.name }
    LaunchedEffect(favKey) { Shortcuts.publish(ctx, all.filter { it.favorite && it.profileId == profile?.id }) }
}

private suspend fun move(hub: nl.serverhub.app.HubApp, a: AppEntry, dir: Int) {
    hub.store.apps.update { all ->
        val sorted = all.filter { it.profileId == a.profileId }.sortedWith(compareBy({ it.order }, { it.name.lowercase() }))
        val i = sorted.indexOfFirst { it.id == a.id }; val j = i + dir
        if (i < 0 || j !in sorted.indices) return@update all
        val renum = sorted.toMutableList().apply { add(j, removeAt(i)) }.mapIndexed { idx, e -> e.id to idx }.toMap()
        all.map { if (renum.containsKey(it.id)) it.copy(order = renum[it.id]!!) else it }
    }
}

/** Android-snelkoppelingen (lange druk op icoon + vastzetten op startscherm). */
object Shortcuts {
    private fun build(ctx: android.content.Context, a: AppEntry) =
        androidx.core.content.pm.ShortcutInfoCompat.Builder(ctx, a.id).setShortLabel(a.name.take(24)).setLongLabel(a.name)
            .setIcon(androidx.core.graphics.drawable.IconCompat.createWithResource(ctx, nl.serverhub.app.R.mipmap.ic_launcher))
            .setIntent(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("serverhub://app/${a.id}"), ctx, nl.serverhub.app.MainActivity::class.java)).build()

    fun publish(ctx: android.content.Context, favs: List<AppEntry>) = runCatching {
        androidx.core.content.pm.ShortcutManagerCompat.setDynamicShortcuts(ctx, favs.take(4).map { build(ctx, it) })
    }

    fun pin(ctx: android.content.Context, a: AppEntry): String {
        if (!androidx.core.content.pm.ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)) return "Your launcher does not support pinning shortcuts."
        return if (androidx.core.content.pm.ShortcutManagerCompat.requestPinShortcut(ctx, build(ctx, a), null)) "Confirm the shortcut in your launcher's window." else "Shortcut could not be created."
    }
}

/** Linker kolom: Alles, Favorieten en alleen de categorieën waar apps in zitten (met icoon en aantal). */
@Composable
private fun CategoryRail(apps: List<AppEntry>, selected: AppCategory?, onlyFav: Boolean, onAll: () -> Unit, onFav: () -> Unit, onCat: (AppCategory) -> Unit) {
    val counts = apps.groupingBy { it.category }.eachCount()
    Column(Modifier.width(66.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(start = 6.dp, top = 4.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        RailItem(Icons.Rounded.Apps, "All", apps.size, selected == null && !onlyFav, onAll)
        RailItem(Icons.Rounded.Star, "Favorites", apps.count { it.favorite }, onlyFav, onFav)
        AppCategory.values().filter { (counts[it] ?: 0) > 0 || it == selected }.forEach { c -> RailItem(IconCatalog.get(AppCatalog.iconFor(c)), shortLabel(c), counts[c] ?: 0, selected == c, { onCat(c) }) }
    }
}

@Composable
private fun RailItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, count: Int, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(width = 52.dp, height = 32.dp).clip(RoundedCornerShape(16.dp)).background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else androidx.compose.ui.graphics.Color.Transparent), contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(22.dp), tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Text("$count", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun shortLabel(c: AppCategory) = when (c) {
    AppCategory.SERVER -> "Server"; AppCategory.MONITORING -> "Monitor"; AppCategory.AUTOMATION -> "Automate"; AppCategory.DEVELOPMENT -> "Dev"
    AppCategory.PRODUCTIVITY -> "Docs"; else -> c.label
}

/** Rasterweergave: tegels, per categorie gegroepeerd (favorieten eerst) als er geen filter actief is. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun AppGrid(
    list: List<AppEntry>, favFirst: Boolean, snap: nl.serverhub.app.monitoring.Snapshot,
    onOpen: (AppEntry) -> Unit, onFav: (AppEntry) -> Unit, menu: @Composable (AppEntry) -> Unit,
) {
    val favs = if (favFirst) list.filter { it.favorite } else emptyList()
    val rest = list.filter { it !in favs }
    val sections: List<Pair<String?, List<AppEntry>>> =
        (if (favs.isNotEmpty()) listOf("Favorites" to favs) else emptyList()) +
        (if (favFirst) rest.groupBy { it.category }.toSortedMap().map { (c, l) -> c.label to l } else listOf(null to rest))
    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        androidx.compose.foundation.lazy.grid.GridCells.Fixed(2), contentPadding = PaddingValues(12.dp, 0.dp, 12.dp, 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        sections.forEach { (title, apps) ->
            if (title != null) item(key = "h:$title", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { SectionHeader(title, Modifier.padding(start = 4.dp)) }
            items(apps.size, key = { i -> (title ?: "") + apps[i].id }) { i -> val a = apps[i]; AppTile(a, appStatus(snap, a), { onOpen(a) }, { onFav(a) }) { menu(a) } }
        }
    }
}
