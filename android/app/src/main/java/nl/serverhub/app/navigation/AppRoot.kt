package nl.serverhub.app.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.*
import nl.serverhub.app.dashboard.HomeScreen
import nl.serverhub.app.appmanager.*
import nl.serverhub.app.backup.BackupScreen
import nl.serverhub.app.browser.BrowserScreen
import nl.serverhub.app.diagnostics.DiagnosticsScreen
import nl.serverhub.app.files.FilesScreen
import nl.serverhub.app.hub
import nl.serverhub.app.notifications.NotificationsScreen
import nl.serverhub.app.server.ServerScreen
import nl.serverhub.app.settings.*
import nl.serverhub.app.ssh.SshScreen
import nl.serverhub.app.switcher.SwitcherScreen
import nl.serverhub.app.model.AppSettings
import kotlinx.coroutines.launch

private data class Tab(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

@Composable
fun AppRoot(pendingRoute: String?, consume: () -> Unit) {
    val hub = LocalContext.current.hub
    val nav = rememberNavController()
    val settings by hub.store.settings.flow.collectAsState(initial = AppSettings())
    val profiles by hub.store.profiles.flow.collectAsState(initial = null)
    val tabs by hub.tabs.tabs.collectAsState()
    val backEntry by nav.currentBackStackEntryAsState()
    val route = backEntry?.destination?.route
    val ready = profiles != null
    if (!ready) return
    LaunchedEffect(Unit) {
        if (hub.availableUpdate == null) runCatching {
            val i = nl.serverhub.app.update.Updater.check(hub.clients.plainHttp(), settings.updateRepo, settings.updateBranch, hub.secrets.get("github_token"))
            if (nl.serverhub.app.update.Updater.isNewer(i, nl.serverhub.app.BuildConfig.VERSION_CODE)) hub.availableUpdate = i
        }
    }
    nl.serverhub.app.update.UpdateDialog()

    val start = if (!settings.onboardingDone && profiles!!.isEmpty()) Routes.WELCOME else when (settings.startPage) { "apps" -> Routes.APPS; "server" -> Routes.SERVER; else -> Routes.HOME }

    LaunchedEffect(pendingRoute) {
        val r = pendingRoute ?: return@LaunchedEffect
        if (r.startsWith("openapp/")) {
            val id = r.removePrefix("openapp/")
            hub.store.apps.get().firstOrNull { it.id == id }?.let { openApp(hub, nav, it) }
        } else if (r in setOf(Routes.NOTIFICATIONS, Routes.HOME, Routes.SERVER, Routes.APPS)) nav.navigate(r) { launchSingleTop = true }
        consume()
    }

    val bottom = listOf(
        Tab(Routes.HOME, "Home", Icons.Rounded.Dashboard), Tab(Routes.APPS, "Apps", Icons.Rounded.Apps),
        Tab(Routes.SERVER, "Server", Icons.Rounded.Dns), Tab(Routes.SWITCHER, "Tabs", Icons.Rounded.Tab), Tab(Routes.MORE, "More", Icons.Rounded.MoreHoriz),
    )
    val showBar = route in bottom.map { it.route } + listOf(Routes.FILES, Routes.SSH, Routes.BACKUP, Routes.NOTIFICATIONS, Routes.SETTINGS, Routes.DIAGNOSTICS)

    // Back-knop: vanuit een hoofdtab terug naar Home; vanuit Home laat het systeem de app sluiten
    BackHandler(enabled = route in listOf(Routes.APPS, Routes.SERVER, Routes.SWITCHER, Routes.MORE)) {
        nav.navigate(Routes.HOME) { popUpTo(Routes.HOME) { inclusive = false }; launchSingleTop = true }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (showBar) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                bottom.forEach { t ->
                    val selected = backEntry?.destination?.hierarchy?.any { it.route == t.route } == true ||
                        (t.route == Routes.MORE && route in listOf(Routes.FILES, Routes.SSH, Routes.BACKUP, Routes.NOTIFICATIONS, Routes.SETTINGS, Routes.DIAGNOSTICS))
                    NavigationBarItem(selected, onClick = {
                        nav.navigate(t.route) { popUpTo(nav.graph.findStartDestination().id) { saveState = false }; launchSingleTop = true }
                    }, icon = {
                        if (t.route == Routes.SWITCHER && tabs.isNotEmpty()) BadgedBox({ Badge { Text("${tabs.size}") } }) { Icon(t.icon, t.label) } else Icon(t.icon, t.label)
                    }, label = { Text(t.label, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            }
        },
    ) { pad ->
        val anim = settings.animations
        NavHost(
            nav, startDestination = start, modifier = Modifier.padding(if (route == Routes.BROWSER || route == Routes.WIZARD || route == Routes.WELCOME) PaddingValues() else pad),
            enterTransition = { if (anim) fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 12 } else EnterTransition.None },
            exitTransition = { if (anim) fadeOut(tween(150)) else ExitTransition.None },
            popEnterTransition = { if (anim) fadeIn(tween(220)) else EnterTransition.None },
            popExitTransition = { if (anim) fadeOut(tween(150)) + slideOutHorizontally(tween(220)) { it / 12 } else ExitTransition.None },
        ) {
            composable(Routes.WELCOME) { nl.serverhub.app.settings.WelcomeScreen(nav) }
            composable(Routes.HOME) { HomeScreen(nav) }
            composable(Routes.APPS) { AppsScreen(nav) }
            composable(Routes.SERVER) { ServerScreen(nav) }
            composable(Routes.SWITCHER) { SwitcherScreen(nav) }
            composable(Routes.MORE) { MoreScreen(nav) }
            composable(Routes.BROWSER) { BrowserScreen(nav) }
            composable(Routes.FILES) { FilesScreen(nav) }
            composable(Routes.SSH) { SshScreen(nav) }
            composable(Routes.BACKUP) { BackupScreen(nav) }
            composable(Routes.NOTIFICATIONS) { NotificationsScreen(nav) }
            composable(Routes.SETTINGS) { SettingsScreen(nav) }
            composable(Routes.DIAGNOSTICS) { DiagnosticsScreen(nav) }
            composable(Routes.PROFILES) { ProfilesScreen(nav) }
            composable(Routes.PROFILE_EDIT) { ProfileEditScreen(nav, it.arguments?.getString("id") ?: "new", wizard = false) }
            composable(Routes.WIZARD) { ProfileEditScreen(nav, "new", wizard = true) }
            composable(Routes.APP_EDIT) { AppEditScreen(nav, it.arguments?.getString("id") ?: "new") }
            composable(Routes.DISCOVER) { DiscoverScreen(nav) }
            composable(Routes.WIDGETS) { WidgetSettingsScreen(nav) }
            composable(Routes.AUDIT) { AuditScreen(nav) }
        }
    }
}

/** Opent een app volgens zijn browsermodus. */
fun openApp(hub: nl.serverhub.app.HubApp, nav: NavHostController, app: nl.serverhub.app.model.AppEntry) {
    hub.appScope.launch { hub.store.apps.update { l -> l.map { if (it.id == app.id) it.copy(lastOpened = System.currentTimeMillis()) else it } } }
    when (app.browserMode) {
        nl.serverhub.app.model.BrowserMode.INTERNAL -> { hub.tabs.openApp(app); nav.navigate(Routes.BROWSER) { launchSingleTop = true } }
        nl.serverhub.app.model.BrowserMode.CUSTOM_TAB -> runCatching {
            androidx.browser.customtabs.CustomTabsIntent.Builder().build().apply { intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }.launchUrl(hub, android.net.Uri.parse(app.url))
        }
        nl.serverhub.app.model.BrowserMode.EXTERNAL -> runCatching {
            hub.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(app.url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
