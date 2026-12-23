package nl.serverhub.app.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.HubApp
import nl.serverhub.app.HubHost
import nl.serverhub.app.HubLink
import nl.serverhub.app.appmanager.AppEditScreen
import nl.serverhub.app.appmanager.AppLauncher
import nl.serverhub.app.appmanager.AppsScreen
import nl.serverhub.app.backup.ConfigScreen
import nl.serverhub.app.browser.BrowserScreen
import nl.serverhub.app.dashboard.HomeScreen
import nl.serverhub.app.diagnostics.DiagnosticsScreen
import nl.serverhub.app.files.FilesScreen
import nl.serverhub.app.model.AppEntry
import nl.serverhub.app.model.BrowserMode
import nl.serverhub.app.monitoring.ConnState
import nl.serverhub.app.notifications.NotificationsScreen
import nl.serverhub.app.server.HistoryScreen
import nl.serverhub.app.server.ServerScreen
import nl.serverhub.app.settings.*
import nl.serverhub.app.ssh.SshScreen
import nl.serverhub.app.switcher.SwitcherScreen
import nl.serverhub.app.ui.LocalAnimations
import nl.serverhub.app.ui.rememberActiveProfile
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.app.update.UpdateDialog
import nl.serverhub.ui.*

private class NavTab(val route: String, val label: String, val icon: ImageVector)
private val TABS = listOf(NavTab(Routes.HOME, "Home", Icons.Rounded.SpaceDashboard), NavTab(Routes.APPS, "Apps", Icons.Rounded.Apps), NavTab(Routes.SERVER, "Server", Icons.Rounded.Dns), NavTab(Routes.SWITCHER, "Open", Icons.Rounded.Tab), NavTab(Routes.MORE, "More", Icons.Rounded.MoreHoriz))
/** Schermen zonder navigatiebalk: daar telt elke centimeter, of er is nog geen server. */
private val FULL = setOf(Routes.BROWSER, Routes.SSH, Routes.WELCOME, Routes.WIZARD)
private fun parentTab(route: String?): String? = when (route) { null, in FULL -> null; Routes.HOME, Routes.NOTIFICATIONS -> Routes.HOME; Routes.APPS, Routes.APP_EDIT -> Routes.APPS; Routes.SERVER, Routes.PAGE, Routes.HISTORY, Routes.FILES -> Routes.SERVER; Routes.SWITCHER -> Routes.SWITCHER; else -> Routes.MORE }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppRoot(pendingRoute: String?, consume: () -> Unit) {
    val hub = rememberHub(); val nav = rememberNavController(); val scope = rememberCoroutineScope(); val host = remember { HubHost(hub, scope) }.also { it.nav = nav }
    val settings by hub.store.settings.flow.collectAsState(initial = null); val profiles by hub.store.profiles.flow.collectAsState(initial = null); val tabs by hub.tabs.tabs.collectAsState()
    val s = settings ?: return; val known = profiles ?: return   // pas tekenen als de opslag gelezen is: anders flitst het welkomstscherm
    LaunchedEffect(s) { hub.tabs.settings = s }
    LaunchedEffect(Unit) { hub.updater.check(quiet = true) }
    val start = rememberSaveable { if (!s.onboardingDone && known.isEmpty()) Routes.WELCOME else when (s.startPage) { "apps" -> Routes.APPS; "server" -> Routes.SERVER; else -> Routes.HOME } }
    val entry by nav.currentBackStackEntryAsState(); val route = entry?.destination?.route; val tab = parentTab(route)
    LaunchedEffect(pendingRoute) {
        val r = pendingRoute ?: return@LaunchedEffect
        if (r.startsWith("openapp/")) hub.store.apps.get().firstOrNull { it.id == r.removePrefix("openapp/") }?.let { openApp(hub, nav, it, host.toasts) }
        else if (r in setOf(Routes.NOTIFICATIONS, Routes.HOME, Routes.SERVER, Routes.APPS) || r.startsWith("page/")) nav.navigate(r) { launchSingleTop = true }
        consume()
    }
    fun open(t: NavTab) = nav.navigate(t.route) {
        // Home is altijd het laatste scherm. Is Apps of Server je startpagina, dan staat Home nog niet onderop; zonder dit bleef Terug heen en weer springen.
        val homeBelow = t.route != Routes.HOME && runCatching { nav.getBackStackEntry(Routes.HOME) }.isSuccess
        if (homeBelow) popUpTo(Routes.HOME) else popUpTo(nav.graph.id) { inclusive = true }; launchSingleTop = true
    }
    // Terug-knop: vanaf een hoofdtab naar Home; vanaf Home sluit het systeem de app
    BackHandler(route in setOf(Routes.APPS, Routes.SERVER, Routes.SWITCHER, Routes.MORE)) { open(TABS[0]) }

    CompositionLocalProvider(LocalHost provides host) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // breed scherm (tablet, liggend, opengevouwen): balk links, inhoud mag de ruimte gebruiken
            val rail = maxWidth >= 600.dp; val wide = maxWidth >= 840.dp && maxHeight >= 480.dp; val short = maxHeight < 420.dp
            Row(Modifier.fillMaxSize()) {
                if (rail && tab != null) Rail(tab, tabs.size, short, ::open)
                CompositionLocalProvider(LocalPhone provides !wide) {
                    Scaffold(Modifier.weight(1f), containerColor = MaterialTheme.colorScheme.background, contentWindowInsets = if (rail && tab != null) WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End) else WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top + WindowInsetsSides.Bottom),
                        bottomBar = { if (!rail && tab != null && !WindowInsets.isImeVisible) Bar(tab, tabs.size, ::open) }) { pad ->
                        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)) {
                            Screens(nav, start, host)
                            ToastHost(host.toasts, Modifier.align(Alignment.BottomCenter))
                        }
                    }
                }
            }
        }
        if (s.onboardingDone || known.isNotEmpty()) UpdateDialog()   // niet over het welkomstscherm heen
    }
}

@Composable
private fun Bar(current: String, open: Int, go: (NavTab) -> Unit) = Column(Modifier.background(deck.sidebar)) {
    HorizontalDivider(color = deck.line)
    NavigationBar(containerColor = deck.sidebar, tonalElevation = 0.dp, modifier = Modifier.heightIn(max = 104.dp)) { TABS.forEach { t -> NavigationBarItem(t.route == current, { go(t) }, { TabIcon(t, open) }, label = { Text(t.label, maxLines = 1) }, colors = NavigationBarItemDefaults.colors(selectedIconColor = deck.accentText, selectedTextColor = deck.accentText, indicatorColor = deck.accentSoft, unselectedIconColor = deck.muted, unselectedTextColor = deck.muted)) } }
}
@Composable
private fun Rail(current: String, open: Int, short: Boolean, go: (NavTab) -> Unit) = NavigationRail(containerColor = deck.sidebar, windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)) {
    Spacer(Modifier.weight(1f)); TABS.forEach { t -> NavigationRailItem(t.route == current, { go(t) }, { TabIcon(t, open) }, label = if (short) null else ({ Text(t.label, maxLines = 1) }), colors = NavigationRailItemDefaults.colors(selectedIconColor = deck.accentText, selectedTextColor = deck.accentText, indicatorColor = deck.accentSoft, unselectedIconColor = deck.muted, unselectedTextColor = deck.muted)) }; Spacer(Modifier.weight(1f))
}
@Composable private fun TabIcon(t: NavTab, open: Int) = if (t.route == Routes.SWITCHER && open > 0) BadgedBox({ Badge(containerColor = deck.accent, contentColor = deck.onAccent) { Text("$open") } }) { Icon(t.icon, t.label) } else Icon(t.icon, t.label)

@Composable
private fun Screens(nav: NavHostController, start: String, host: HubHost) {
    val anim = LocalAnimations.current; val back = { nav.popBackStack(); Unit }
    NavHost(nav, start, Modifier.fillMaxSize(), enterTransition = { if (anim) fadeIn(tween(160)) else EnterTransition.None }, exitTransition = { if (anim) fadeOut(tween(110)) else ExitTransition.None }, popEnterTransition = { if (anim) fadeIn(tween(160)) else EnterTransition.None }, popExitTransition = { if (anim) fadeOut(tween(110)) else ExitTransition.None }) {
        composable(Routes.WELCOME) { WelcomeScreen(nav) }; composable(Routes.WIZARD) { ProfileEditScreen(nav, "new", wizard = true) }
        composable(Routes.HOME) { HomeScreen(nav, host) }; composable(Routes.APPS) { AppsScreen(nav, host) }; composable(Routes.SERVER) { ServerScreen(nav) }; composable(Routes.SWITCHER) { SwitcherScreen(nav, host) }; composable(Routes.MORE) { MoreScreen(nav) }
        composable(Routes.PAGE) { e -> val id = runCatching { PageId.valueOf(e.arguments?.getString("id").orEmpty()) }.getOrNull(); WithServer(nav, host) { c -> CompositionLocalProvider(LocalBack provides back) {
            when (id) { PageId.DOCKER -> DockerPage(c); PageId.SERVICES -> ServicesPage(c); PageId.SYSTEM -> SystemPage(c); PageId.STORAGE -> StoragePage(c); PageId.UPDATES -> UpdatesPage(c); PageId.BACKUPS -> BackupsPage(c); PageId.LOGS -> LogsPage(c); else -> {} } } } }
        composable(Routes.HISTORY) { HistoryScreen(back) }; composable(Routes.FILES) { WithServer(nav, host) { FilesScreen(it, host, back) } }; composable(Routes.SSH) { SshScreen(back) }; composable(Routes.BROWSER) { BrowserScreen(nav) }
        composable(Routes.CONFIG) { ConfigScreen(back, host) }; composable(Routes.NOTIFICATIONS) { NotificationsScreen(back) }; composable(Routes.SETTINGS) { SettingsScreen(nav, back) }; composable(Routes.DIAGNOSTICS) { DiagnosticsScreen(back) }; composable(Routes.AUDIT) { AuditScreen(back) }
        composable(Routes.PROFILES) { ProfilesScreen(nav, back) }; composable(Routes.PROFILE_EDIT) { ProfileEditScreen(nav, it.arguments?.getString("id") ?: "new", wizard = false) }; composable(Routes.APP_EDIT) { AppEditScreen(nav, it.arguments?.getString("id") ?: "new", host) }
    }
}

/** Pas tekenen als het serverprofiel geladen is; zonder server of zonder login een duidelijke uitleg. */
@Composable
fun WithServer(nav: NavHostController, host: HubHost, content: @Composable (HubLink) -> Unit) {
    val hub = rememberHub(); val profile by rememberActiveProfile(); val snap = hub.monitor.snapshot.collectAsState(); val conn by hub.monitor.conn.collectAsState(); val p = profile
    if (p == null) { if (conn == ConnState.NO_PROFILE) Empty(Icons.Rounded.Dns, "No server yet", "Add your server first.") { PrimaryButton("Add server", Icons.Rounded.Add) { nav.navigate(Routes.profile("new")) } } else Loading(); return }
    val link = remember(p) { HubLink(hub, p, snap, host) }
    if (!link.ready) Empty(Icons.Rounded.Key, "Log in again", "The password of ${p.name} is not saved on this phone.") { PrimaryButton("Enter password") { nav.navigate(Routes.profile(p.id)) } } else key(p.id) { content(link) }
}

/** Opent een app volgens zijn browsermodus, zo nodig via de SSH-verbinding. */
fun openApp(hub: HubApp, nav: NavHostController, app: AppEntry, toasts: Toasts) {
    hub.appScope.launch {
        hub.store.apps.update { l -> l.map { if (it.id == app.id) it.copy(lastOpened = System.currentTimeMillis()) else it } }
        val url = try { val p = hub.store.profiles.get().firstOrNull { it.id == app.profileId }; if (p == null) app.url else AppLauncher.resolve(app, p, hub.clients.hub(p), isolate = true) } catch (e: Exception) { withContext(Dispatchers.Main) { toasts.error(e) }; return@launch }
        withContext(Dispatchers.Main) {
            // een tunnel bestaat alleen zolang ServerDeck open is, en een andere browser kent de naam niet
            when (if (".localhost" in url) BrowserMode.INTERNAL else app.browserMode) {
                BrowserMode.INTERNAL -> { hub.tabs.openApp(app, url); nav.navigate(Routes.BROWSER) { launchSingleTop = true } }
                BrowserMode.CUSTOM_TAB -> runCatching { androidx.browser.customtabs.CustomTabsIntent.Builder().build().apply { intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }.launchUrl(hub, android.net.Uri.parse(url)) }.onFailure { toasts.show("No browser found on this phone.", true) }
                BrowserMode.EXTERNAL -> runCatching { hub.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { toasts.show("No browser found on this phone.", true) }
            }
        }
    }
}
