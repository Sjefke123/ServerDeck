package nl.serverhub.app.appmanager

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.HubApp
import nl.serverhub.app.HubHost
import nl.serverhub.app.dashboard.AppMatch
import nl.serverhub.app.model.AppCategory
import nl.serverhub.app.model.AppEntry
import nl.serverhub.app.monitoring.Snapshot
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.navigation.openApp
import nl.serverhub.app.serverapi.LogSource
import nl.serverhub.app.ui.rememberActiveProfile
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*

@Composable
fun AppsScreen(nav: NavHostController, host: HubHost) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val ctx = LocalContext.current; val clip = LocalClipboardManager.current; val profile by rememberActiveProfile(); val all by hub.store.apps.flow.collectAsState(initial = null); val snap by hub.monitor.snapshot.collectAsState(); val scan by hub.scan.state.collectAsState()
    var query by remember { mutableStateOf("") }; var cat by remember { mutableStateOf<AppCategory?>(null) }; var fav by remember { mutableStateOf(false) }; var hidden by remember { mutableStateOf(false) }; var sort by remember { mutableStateOf(AppCatalog.Sort.CATEGORY) }; var remove by remember { mutableStateOf<AppEntry?>(null) }; var test by remember { mutableStateOf<Pair<AppEntry, List<String>>?>(null) }; var details by remember { mutableStateOf(false) }
    val mine = all.orEmpty().filter { it.profileId == profile?.id }; val list = AppCatalog.sort(AppCatalog.filter(mine, query, cat, fav, hidden).filter { it.hidden == hidden }, sort).sortedByDescending { it.favorite }
    fun change(a: AppEntry, f: (AppEntry) -> AppEntry) { scope.launch { hub.store.apps.update { l -> l.map { if (it.id == a.id) f(it) else it } } } }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(AppCatalog.export(mine).toByteArray()) } }.onSuccess { host.toasts.show("${mine.size} apps saved") }.onFailure { host.toasts.error(it) } }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> val p = profile; if (uri != null && p != null) scope.act(host.toasts) { val inc = AppCatalog.import(ctx.contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) }, p.id); var n = 0; hub.store.apps.update { cur -> val (m, k) = AppCatalog.merge(cur, inc); n = k; m }; "$n apps added" } }
    LaunchedEffect(mine.filter { it.favorite }.map { it.id + it.name }) { Shortcuts.publish(ctx, mine.filter { it.favorite }) }
    BoxWithConstraints(Modifier.fillMaxSize()) { val cols = columnsFor(maxWidth - sidePadding * 2, 290.dp)
        Page("Apps", when { scan.running -> "Searching… ${scan.progress.done} of ${scan.progress.total} checked"; mine.isEmpty() -> null; else -> "${mine.count { !it.hidden }} apps" }, {
            if (scan.running) IconBtn(Icons.Rounded.Close, "Stop searching") { hub.scan.cancel() } else IconBtn(Icons.Rounded.Radar, "Search your server for apps", tint = deck.accent) { profile?.let { hub.scan.start(it) } }
            MenuBtn(Icons.Rounded.MoreVert) { close -> MenuRow("Add an app yourself", Icons.Rounded.Add) { close(); nav.navigate(Routes.appEdit("new")) }; MenuRow(if (hidden) "Back to all apps" else "Show hidden apps", Icons.Rounded.VisibilityOff) { close(); hidden = !hidden }; HorizontalDivider(color = deck.line); AppCatalog.Sort.entries.forEach { s -> MenuRow("Sort: ${s.label.lowercase()}", checked = sort == s) { sort = s; close() } }; HorizontalDivider(color = deck.line); MenuRow("Export list", Icons.Rounded.Upload) { close(); export.launch("serverdeck-apps.json") }; MenuRow("Import list", Icons.Rounded.Download) { close(); import.launch(arrayOf("*/*")) } }
        }, header = {
            if (scan.running) { LinearProgressIndicator({ if (scan.progress.total == 0) 0f else scan.progress.done.toFloat() / scan.progress.total }, Modifier.fillMaxWidth(), color = deck.accent, trackColor = deck.line, drawStopIndicator = {}); Spacer(Modifier.height(10.dp)) }
            if (mine.isNotEmpty()) { SearchBox(query, { query = it }, Modifier.fillMaxWidth(), "Search apps"); Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterPill("All", cat == null && !fav) { cat = null; fav = false }; if (mine.any { it.favorite }) FilterPill("Favourites", fav, Icons.Rounded.Star) { fav = !fav; cat = null }
                mine.filter { it.hidden == hidden }.groupingBy { it.category }.eachCount().toSortedMap().forEach { (c, n) -> FilterPill(c.label, cat == c, IconCatalog.get(AppCatalog.iconFor(c)), n) { cat = if (cat == c) null else c; fav = false } } } }
        }, gap = 10.dp) {
            scan.summary?.takeIf { !scan.running }?.let { t -> item("scan") { val a: @Composable RowScope.() -> Unit = { if (scan.details.isNotBlank()) GhostButton("Details") { details = true }; IconBtn(Icons.Rounded.Close, "Hide", size = 34.dp) { hub.scan.dismiss() } }; if (scan.failed) WarnBox(t, a) else InfoBox(t, a) } }
            if (all == null) item { Loading() } else if (list.isEmpty() && !scan.running) item { if (mine.isEmpty()) Empty(Icons.Rounded.Apps, "No apps yet", "ServerDeck looks for containers and websites on your server and adds them here.") { PrimaryButton("Search server", Icons.Rounded.Radar) { profile?.let { hub.scan.start(it) } } } else Empty(Icons.Rounded.SearchOff, if (hidden) "No hidden apps" else "Nothing found", if (hidden) "Apps you hide end up here." else "No app matches this search or filter.") }
            grid(list, cols, { it.id }, 10.dp) { a -> AppCard(a, snap, { openApp(hub, nav, a, host.toasts) }, { change(a) { it.copy(favorite = !it.favorite) } }) { close -> val c = AppMatch.container(a, snap.docker?.containers.orEmpty()); val p = profile
                fun docker(action: String, done: String) { close(); scope.act(host.toasts, done) { hub.clients.hub(p!!)!!.dockerAction(c!!.id, action); hub.monitor.refreshNow(); null } }
                if (c != null) { if (c.running) { MenuRow("Restart", Icons.Rounded.RestartAlt) { docker("restart", "${a.name} restarted") }; MenuRow("Stop", Icons.Rounded.Stop) { docker("stop", "${a.name} stopped") } } else MenuRow("Start", Icons.Rounded.PlayArrow) { docker("start", "${a.name} started") }; MenuRow("Show log", Icons.Rounded.ReceiptLong) { close(); host.go(PageId.LOGS, PageIntent.ShowLog(LogSource.Container(c.id, c.name))) }; HorizontalDivider(color = deck.line) }
                MenuRow("Test connection", Icons.Rounded.NetworkCheck) { close(); test = a to listOf("Testing…"); scope.launch { val r = if (a.tunnel.isNotBlank() && p != null) runCatching { val u = java.net.URI(AppLauncher.resolve(a, p, hub.clients.hub(p))); listOf("✓ This app is opened through your SSH connection") + WebProbe.diagnose("${u.scheme}://127.0.0.1:${u.port}").drop(1) }.getOrElse { listOf("✗ ${friendly(it)}") } else WebProbe.diagnose(a.url); if (test?.first?.id == a.id) test = a to r } }
                MenuRow("Edit", Icons.Rounded.Edit) { close(); nav.navigate(Routes.appEdit(a.id)) }; MenuRow("Put on home screen", Icons.Rounded.AddToHomeScreen) { close(); host.toasts.show(Shortcuts.pin(ctx, a)) }; MenuRow("Copy address", Icons.Rounded.ContentCopy) { close(); copyText(clip, a.url); host.toasts.show("Address copied") }
                MenuRow(if (a.hidden) "Show again" else "Hide", if (a.hidden) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff) { close(); change(a) { it.copy(hidden = !it.hidden) } }; if (sort == AppCatalog.Sort.MANUAL) { MenuRow("Move up", Icons.Rounded.ArrowUpward) { close(); scope.launch { move(hub, a, -1) } }; MenuRow("Move down", Icons.Rounded.ArrowDownward) { close(); scope.launch { move(hub, a, 1) } } }; MenuRow("Remove from list", Icons.Rounded.DeleteOutline, danger = true) { close(); remove = a }
            } }
        }
    }
    test?.let { (a, l) -> DeckDialog("Connection test: ${a.name}", { test = null }, buttons = { PrimaryButton("Close") { test = null } }) { l.forEach { t -> Row(verticalAlignment = Alignment.CenterVertically) { val ok = t.startsWith("✓"); if (ok || t.startsWith("✗")) Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel, null, Modifier.size(19.dp), tint = if (ok) deck.ok else deck.bad) else CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(11.dp)); Text(t.trimStart('✓', '✗', ' ')) } } } }
    if (details) DeckDialog("What was found", { details = false }, buttons = { OutlineButton("Copy", Icons.Rounded.ContentCopy) { copyText(clip, scan.details); host.toasts.show("Copied") }; PrimaryButton("Close") { details = false } }) { Box { Code(scan.details, maxLines = 400) } }
    remove?.let { a -> ConfirmDialog("Remove ${a.name} from this list?", "The app itself keeps running on your server.", "Remove", true, onYes = { scope.launch { hub.store.settings.update { it.copy(ignoredUrls = (it.ignoredUrls + a.url).distinct()) }; hub.store.apps.update { l -> l.filter { it.id != a.id } }; hub.store.widgets.update { l -> l.filter { it.appId != a.id } }; AppIconStore.remove(ctx, a.id); hub.tabs.tabs.value.firstOrNull { it.appId == a.id }?.let { hub.tabs.close(it.id) } } }, onDismiss = { remove = null }) }
}

@Composable
private fun AppCard(a: AppEntry, snap: Snapshot, open: () -> Unit, favorite: () -> Unit, menu: @Composable ColumnScope.(() -> Unit) -> Unit) {
    val c = AppMatch.container(a, snap.docker?.containers.orEmpty()); val up = snap.appHealth[a.id]
    val (color, text) = when { c != null && !c.running -> deck.faint to "Stopped"; c?.health == "unhealthy" -> deck.warn to "Has a problem"; c?.health == "starting" -> deck.info to "Starting"; up == true -> deck.ok to "Online"; up == false -> deck.bad to "Not answering"; else -> deck.faint to "Checking…" }
    Panel(Modifier.fillMaxWidth(), onClick = open, padding = PaddingValues(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp)) { Row(verticalAlignment = Alignment.CenterVertically) {
        AppIcon(a, 48.dp); Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) { Text(a.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); Small(AppCatalog.subtitle(a), maxLines = 1); Spacer(Modifier.height(3.dp)); Row(verticalAlignment = Alignment.CenterVertically) { Dot(color, 7.dp); Spacer(Modifier.width(6.dp)); Text(text, color = deck.muted, style = MaterialTheme.typography.labelSmall); if (a.tunnel.isNotBlank()) { Spacer(Modifier.width(8.dp)); Icon(Icons.Rounded.Lock, "Through your SSH connection", Modifier.size(12.dp), tint = deck.faint) } } }
        IconBtn(if (a.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (a.favorite) "Remove from favourites" else "Add to favourites", tint = if (a.favorite) deck.warn else deck.faint, onClick = favorite); MenuBtn(Icons.Rounded.MoreVert, items = menu)
    } }
}

private suspend fun move(hub: HubApp, a: AppEntry, dir: Int) = hub.store.apps.update { all ->
    val sorted = all.filter { it.profileId == a.profileId }.sortedWith(compareBy({ it.order }, { it.name.lowercase() })); val i = sorted.indexOfFirst { it.id == a.id }; val j = i + dir
    if (i < 0 || j !in sorted.indices) return@update all
    val order = sorted.toMutableList().apply { add(j, removeAt(i)) }.mapIndexed { n, e -> e.id to n }.toMap(); all.map { x -> order[x.id]?.let { x.copy(order = it) } ?: x }
}

/** Android-snelkoppelingen (lange druk op het app-icoon, en vastzetten op het startscherm) met het logo van de app zelf. */
object Shortcuts {
    private fun icon(ctx: Context, a: AppEntry): IconCompat { val bmp = AppIconStore.cached(ctx, a.id)?.takeIf { AppIconStore.isOwn(ctx, a.id) || nl.serverhub.ui.brandOf(a) == null }; return if (bmp != null) IconCompat.createWithBitmap(bmp) else BrandBitmap.of(a)?.let { IconCompat.createWithBitmap(it) } ?: IconCompat.createWithResource(ctx, nl.serverhub.app.R.mipmap.ic_launcher) }
    private fun build(ctx: Context, a: AppEntry) = ShortcutInfoCompat.Builder(ctx, a.id).setShortLabel(a.name.take(24)).setLongLabel(a.name).setIcon(icon(ctx, a)).setIntent(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("serverhub://app/${a.id}"), ctx, nl.serverhub.app.MainActivity::class.java)).build()
    fun publish(ctx: Context, favs: List<AppEntry>) { runCatching { ShortcutManagerCompat.setDynamicShortcuts(ctx, favs.take(4).map { build(ctx, it) }) } }
    fun pin(ctx: Context, a: AppEntry): String = if (!ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)) "Your launcher does not support this." else if (ShortcutManagerCompat.requestPinShortcut(ctx, build(ctx, a), null)) "Confirm it in the window of your launcher." else "The shortcut could not be made."
}
/** Merklogo als plaatje, voor snelkoppelingen buiten de app. */
object BrandBitmap {
    fun of(a: AppEntry, size: Int = 192): android.graphics.Bitmap? { val b = brandOf(a) ?: return null
        val path = androidx.core.graphics.PathParser.createPathFromPathData(b.path) ?: return null; val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(bmp); val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.color = if (b.luminance < 0.16) 0xFF2A2F2D.toInt() else 0xFF000000.toInt() or b.rgb; c.drawRoundRect(0f, 0f, size.toFloat(), size.toFloat(), size * 0.26f, size * 0.26f, p); p.color = if (b.luminance > 0.72) 0xFF111413.toInt() else android.graphics.Color.WHITE
        c.translate(size * 0.22f, size * 0.22f); c.scale(size * 0.56f / 24, size * 0.56f / 24); c.drawPath(path, p); return bmp }
}
