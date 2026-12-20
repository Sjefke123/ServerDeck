package nl.serverhub.app.browser

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.navigation.NavHostController
import nl.serverhub.app.model.*
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.security.SecretStore
import nl.serverhub.app.ui.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(nav: NavHostController) {
    val hub = rememberHub(); val ctx = LocalContext.current; val tabsMgr = hub.tabs
    val tabs by tabsMgr.tabs.collectAsState()
    val settings by hub.store.settings.flow.collectAsState(initial = AppSettings())
    val apps by hub.store.apps.flow.collectAsState(initial = emptyList())
    val profile by rememberActiveProfile()
    val tab = tabs.firstOrNull { it.id == tabsMgr.activeId }
    var fullscreen by remember { mutableStateOf(false) }
    var customView by remember { mutableStateOf<View?>(null) }
    var customCb by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var menu by remember { mutableStateOf(false) }
    var editUrl by remember { mutableStateOf(false) }
    var newTabDialog by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    var pendingFile by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val cb = pendingFile; pendingFile = null
        cb?.onReceiveValue(if (r.resultCode == Activity.RESULT_OK) android.webkit.WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data) else null)
    }

    DisposableEffect(Unit) {
        tabsMgr.host = object : BrowserHost {
            override fun pickFile(params: WebChromeClient.FileChooserParams, cb: ValueCallback<Array<Uri>>): Boolean {
                pendingFile?.onReceiveValue(null); pendingFile = cb
                return try { picker.launch(params.createIntent()); true } catch (e: Exception) { pendingFile = null; cb.onReceiveValue(null); false }
            }
            override fun showCustomView(view: View, cb: WebChromeClient.CustomViewCallback) { customView = view; customCb = cb; fullscreen = true }
            override fun hideCustomView() { customView = null; customCb?.onCustomViewHidden(); customCb = null }
        }
        onDispose { tabsMgr.host = null }
    }
    LaunchedEffect(settings, apps) {
        tabsMgr.settings = settings
        tabsMgr.basicCredentials = { appId -> apps.firstOrNull { it.id == appId && it.authMode == AppAuthMode.BASIC }?.let { a -> hub.secrets.get(SecretStore.appBasicPassword(a.id))?.let { pw -> a.basicUser to pw } } }
    }
    // Systeembalken verbergen in fullscreen
    DisposableEffect(fullscreen) {
        val w = (ctx as? Activity)?.window
        if (w != null) WindowCompat.getInsetsController(w, w.decorView).apply {
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (fullscreen) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (w != null) WindowCompat.getInsetsController(w, w.decorView).show(WindowInsetsCompat.Type.systemBars()) }
    }

    BackHandler {
        when {
            customView != null -> tabsMgr.host?.hideCustomView()
            fullscreen -> fullscreen = false
            tab?.webView?.canGoBack() == true -> tab.webView!!.goBack()
            else -> nav.popBackStack()
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).then(if (fullscreen) Modifier else Modifier.statusBarsPadding())) {
        if (!fullscreen) {
            // Tab-strip
            LazyRow(contentPadding = PaddingValues(8.dp, 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                items(tabs, key = { it.id }) { t ->
                    val sel = t.id == tab?.id
                    Row(Modifier.clip(RoundedCornerShape(50)).background(if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable { tabsMgr.select(t.id) }.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(t.title.ifBlank { t.url }, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 130.dp), style = MaterialTheme.typography.labelLarge)
                        IconButton({ tabsMgr.close(t.id) }, Modifier.size(28.dp)) { Icon(Icons.Rounded.Close, "Tab sluiten", Modifier.size(16.dp)) }
                    }
                }
                item { IconButton({ newTabDialog = true }) { Icon(Icons.Rounded.Add, "Nieuwe tab") } }
            }
            // URL-balk
            if (tab != null) Row(Modifier.padding(horizontal = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable { editUrl = true }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (tab.url.startsWith("https")) Icons.Rounded.Lock else Icons.Rounded.LockOpen, null, Modifier.size(16.dp), tint = if (tab.url.startsWith("https")) Palette.ok else Palette.warn)
                Spacer(Modifier.width(8.dp)); Text(tab.url, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            }
            if (tab?.loading == true) LinearProgressIndicator(progress = { tab.progress / 100f }, Modifier.fillMaxWidth().height(2.dp))
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tab == null) {
                Column(Modifier.align(Alignment.Center)) {
                    EmptyState(Icons.Rounded.Public, "Geen open tabs", "Open een app vanaf Home of Apps, of voer een URL in.", "Nieuwe tab") { newTabDialog = true }
                    TextButton({ nav.navigate(Routes.HOME) }, Modifier.align(Alignment.CenterHorizontally)) { Text("Naar Home") }
                }
            } else {
                key(tab.id) {
                    val container = remember { FrameLayout(ctx).apply { importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES } }
                    AndroidView({ container }, Modifier.fillMaxSize(), update = { c ->
                        val wv = tabsMgr.webViewFor(tab, ctx)
                        (wv.context as? android.content.MutableContextWrapper)?.baseContext = ctx
                        if (wv.parent !== c) { (wv.parent as? ViewGroup)?.removeView(wv); c.removeAllViews(); c.addView(wv, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) }
                        wv.onResume()
                    })
                    DisposableEffect(tab.id) { onDispose { tab.webView?.let { w -> (w.parent as? ViewGroup)?.removeView(w); (w.context as? android.content.MutableContextWrapper)?.baseContext = ctx.applicationContext; w.onPause() } } }
                }
                tab.error?.let { e ->
                    Column(Modifier.align(Alignment.Center).padding(24.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(20.dp)).padding(16.dp)) {
                        ErrorBanner(e)
                        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ tab.error = null; tab.webView?.reload() }) { Text("Opnieuw") }
                            OutlinedButton({ openExternal(ctx, tab.url) }) { Text("Externe browser") }
                        }
                    }
                }
            }
            customView?.let { v -> AndroidView({ FrameLayout(it).apply { setBackgroundColor(android.graphics.Color.BLACK); addView(v) } }, Modifier.fillMaxSize()) }
        }

        if (!fullscreen) BottomAppBar(containerColor = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.height(56.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
            IconButton({ tab?.webView?.goBack() }, enabled = tab?.canGoBack == true) { Icon(Icons.Rounded.ArrowBack, "Terug") }
            IconButton({ tab?.webView?.goForward() }, enabled = tab?.canGoForward == true) { Icon(Icons.Rounded.ArrowForward, "Vooruit") }
            IconButton({ if (tab?.loading == true) tab.webView?.stopLoading() else tab?.webView?.reload() }, enabled = tab != null) { Icon(if (tab?.loading == true) Icons.Rounded.Close else Icons.Rounded.Refresh, if (tab?.loading == true) "Laden stoppen" else "Vernieuwen") }
            IconButton({ nav.navigate(Routes.HOME) { popUpTo(Routes.HOME) { inclusive = false }; launchSingleTop = true } }) { Icon(Icons.Rounded.Home, "Home") }
            IconButton({ nav.navigate(Routes.SWITCHER) }) { BadgedBox({ Badge { Text("${tabs.size}") } }) { Icon(Icons.Rounded.Tab, "Tabs") } }
            IconButton({ fullscreen = true }, enabled = tab != null) { Icon(Icons.Rounded.Fullscreen, "Volledig scherm") }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Meer") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Openen in externe browser") }, { menu = false; tab?.let { openExternal(ctx, it.url) } }, leadingIcon = { Icon(Icons.Rounded.OpenInBrowser, null) })
                    DropdownMenuItem({ Text("Openen in Firefox (extensies)") }, { menu = false; tab?.let { t -> val i = Intent(Intent.ACTION_VIEW, Uri.parse(t.url)).setPackage("org.mozilla.firefox").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); if (runCatching { ctx.startActivity(i) }.isFailure) info = "Firefox is niet geïnstalleerd" } }, leadingIcon = { Icon(Icons.Rounded.Extension, null) })
                    DropdownMenuItem({ Text("Openen in Custom Tab") }, { menu = false; tab?.let { runCatching { androidx.browser.customtabs.CustomTabsIntent.Builder().build().launchUrl(ctx, Uri.parse(it.url)) } } }, leadingIcon = { Icon(Icons.Rounded.Launch, null) })
                    DropdownMenuItem({ Text("URL kopiëren") }, { menu = false; tab?.let { (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("url", it.url)); info = "URL gekopieerd" } }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) })
                    DropdownMenuItem({ Text("Tab sluiten") }, { menu = false; tab?.let { tabsMgr.close(it.id) } }, leadingIcon = { Icon(Icons.Rounded.Close, null) })
                }
            }
        }
    }
    if (fullscreen && customView == null) FilledTonalIconButton({ fullscreen = false }, Modifier.padding(12.dp).statusBarsPadding()) { Icon(Icons.Rounded.FullscreenExit, "Volledig scherm verlaten") }

    if (editUrl && tab != null) InputDialog("Adres", "URL", tab.url, "Ga", { tabsMgr.openUrl(it, newTab = false) }, { editUrl = false })
    if (newTabDialog) InputDialog("Nieuwe tab", "URL", profile?.homeUrl ?: "", "Openen", { tabsMgr.openUrl(it, it, null, true) }, { newTabDialog = false })
    info?.let { LaunchedEffect(it) { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_SHORT).show(); info = null } }
}

private fun openExternal(ctx: Context, url: String) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
