package nl.serverhub.app.browser

import android.app.Activity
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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.model.AppAuthMode
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.security.SecretStore
import nl.serverhub.app.ui.rememberActiveProfile
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrowserScreen(nav: NavHostController) {
    val hub = rememberHub(); val ctx = LocalContext.current; val host = LocalHost.current; val mgr = hub.tabs; val clip = LocalClipboardManager.current; val tabs by mgr.tabs.collectAsState(); val apps by hub.store.apps.flow.collectAsState(initial = emptyList()); val profile by rememberActiveProfile()
    val tab = tabs.firstOrNull { it.id == mgr.activeId }; var full by remember { mutableStateOf(false) }; var custom by remember { mutableStateOf<View?>(null) }; var customCb by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }; var address by remember { mutableStateOf<Boolean?>(null) }; var pending by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> val cb = pending; pending = null; cb?.onReceiveValue(if (r.resultCode == Activity.RESULT_OK) WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data) else null) }
    fun leave() { if (!nav.popBackStack()) nav.navigate(Routes.HOME) }

    DisposableEffect(Unit) {
        mgr.toast = { text, bad -> host.toasts.show(text, bad) }
        mgr.host = object : BrowserHost {
            override fun pickFile(params: WebChromeClient.FileChooserParams, cb: ValueCallback<Array<Uri>>): Boolean {
                pending?.onReceiveValue(null); pending = cb
                return try { picker.launch(params.createIntent()); true } catch (e: Exception) { pending = null; cb.onReceiveValue(null); false }
            }
            override fun showCustomView(view: View, cb: WebChromeClient.CustomViewCallback) { custom = view; customCb = cb }
            override fun hideCustomView() { custom = null; customCb?.onCustomViewHidden(); customCb = null }
        }
        onDispose { mgr.host = null }
    }
    LaunchedEffect(apps) { mgr.basicCredentials = { id -> apps.firstOrNull { it.id == id && it.authMode == AppAuthMode.BASIC }?.let { a -> hub.secrets.get(SecretStore.appBasicPassword(a.id))?.let { a.basicUser to it } } } }
    val hide = full || custom != null
    DisposableEffect(hide) {
        val w = (ctx as? Activity)?.window; val c = w?.let { WindowCompat.getInsetsController(it, it.decorView) }
        c?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; if (hide) c?.hide(WindowInsetsCompat.Type.systemBars()) else c?.show(WindowInsetsCompat.Type.systemBars())
        onDispose { c?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    BackHandler { when { custom != null -> mgr.host?.hideCustomView(); full -> full = false; tab?.webView?.canGoBack() == true -> tab.webView!!.goBack(); else -> leave() } }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (!hide) Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Icons.Rounded.Close, "Back to ServerDeck", tint = deck.text) { leave() }
            if (tab == null) Title("Browser", Modifier.weight(1f)) else AddressBar(tab, apps.firstOrNull { it.id == tab.appId }?.name, Modifier.weight(1f)) { address = false }
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(9.dp)).clickable(onClickLabel = "Show open tabs") { nav.navigate(Routes.SWITCHER) }, contentAlignment = Alignment.Center) { Box(Modifier.size(21.dp).border(1.6.dp, deck.muted, RoundedCornerShape(6.dp)).semantics { contentDescription = "${tabs.size} tabs" }, contentAlignment = Alignment.Center) { Text("${tabs.size}", style = MaterialTheme.typography.labelSmall, color = deck.muted, maxLines = 1) } }
            MenuBtn(Icons.Rounded.MoreVert) { close ->
                MenuRow("New tab", Icons.Rounded.Add) { close(); address = true }
                if (tab != null) {
                    MenuRow("Computer version of this page", checked = tab.desktop) { close(); mgr.setDesktop(tab, !tab.desktop) }; HorizontalDivider(color = deck.line)
                    MenuRow("Open in your own browser", Icons.Rounded.OpenInBrowser) { close(); if (!openExternal(ctx, tab.url)) host.toasts.show("No browser found on this phone.", true) }
                    MenuRow("Open in Firefox (with extensions)", Icons.Rounded.Extension) { close(); if (!openExternal(ctx, tab.url, "org.mozilla.firefox")) host.toasts.show("Firefox is not installed.", true) }
                    MenuRow("Open in a Chrome tab", Icons.Rounded.Launch) { close(); runCatching { androidx.browser.customtabs.CustomTabsIntent.Builder().build().launchUrl(ctx, Uri.parse(tab.url)) }.onFailure { host.toasts.show("No browser found on this phone.", true) } }
                    MenuRow("Copy address", Icons.Rounded.ContentCopy) { close(); copyText(clip, tab.url); host.toasts.show("Address copied") }; HorizontalDivider(color = deck.line)
                    MenuRow("Close tab", Icons.Rounded.Close) { close(); mgr.close(tab.id); if (mgr.tabs.value.isEmpty()) leave() }
                }
            }
        }
        if (!hide) Box(Modifier.fillMaxWidth().height(2.dp)) { if (tab?.loading == true) LinearProgressIndicator({ tab.progress / 100f }, Modifier.fillMaxSize(), color = deck.accent, trackColor = deck.line, drawStopIndicator = {}) else HorizontalDivider(color = deck.line) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tab == null) Empty(Icons.Rounded.Public, "No open tabs", "Open one of your apps, or enter an address yourself.") { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { OutlineButton("Enter an address") { address = true }; PrimaryButton("Go to apps", Icons.Rounded.Apps) { host.go(PageId.APPS) } } }
            else {
                if (!tab.gone) key(tab.id) {
                    val box = remember { FrameLayout(ctx).apply { importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES } }
                    AndroidView({ box }, Modifier.fillMaxSize(), update = { c ->
                        val wv = mgr.webViewFor(tab, ctx); (wv.context as? android.content.MutableContextWrapper)?.baseContext = ctx
                        if (wv.parent !== c) { (wv.parent as? ViewGroup)?.removeView(wv); c.removeAllViews(); c.addView(wv, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) }
                        wv.onResume()
                    })
                    DisposableEffect(tab.id) { onDispose { tab.webView?.let { w -> (w.parent as? ViewGroup)?.removeView(w); (w.context as? android.content.MutableContextWrapper)?.baseContext = ctx.applicationContext; w.onPause() } } }
                }
                tab.error?.let { e -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { Empty(Icons.Rounded.CloudOff, "This page does not open", e) { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { OutlineButton("Own browser", Icons.Rounded.OpenInBrowser) { openExternal(ctx, tab.url) }; PrimaryButton("Try again", Icons.Rounded.Refresh) { mgr.retry(tab) } } } } }
            }
            custom?.let { v -> AndroidView({ FrameLayout(it).apply { setBackgroundColor(android.graphics.Color.BLACK); (v.parent as? ViewGroup)?.removeView(v); addView(v) } }, Modifier.fillMaxSize()) }
            if (full && custom == null) Box(Modifier.align(Alignment.TopEnd).padding(10.dp).clip(RoundedCornerShape(10.dp)).background(deck.card.copy(alpha = 0.85f))) { IconBtn(Icons.Rounded.FullscreenExit, "Leave full screen", tint = deck.text) { full = false } }
        }
        if (!hide && !WindowInsets.isImeVisible) { HorizontalDivider(color = deck.line); Row(Modifier.fillMaxWidth().background(deck.sidebar).padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconBtn(Icons.Rounded.ArrowBack, "Back", tab?.canGoBack == true, size = 46.dp) { tab?.webView?.goBack() }; IconBtn(Icons.Rounded.ArrowForward, "Forward", tab?.canGoForward == true, size = 46.dp) { tab?.webView?.goForward() }
            IconBtn(if (tab?.loading == true) Icons.Rounded.Close else Icons.Rounded.Refresh, if (tab?.loading == true) "Stop loading" else "Refresh", tab != null, size = 46.dp) { if (tab?.loading == true) tab.webView?.stopLoading() else tab?.let(mgr::retry) }
            IconBtn(Icons.Rounded.Home, "Home", size = 46.dp) { nav.navigate(Routes.HOME) { popUpTo(Routes.HOME) { inclusive = false }; launchSingleTop = true } }; IconBtn(Icons.Rounded.Fullscreen, "Full screen", tab != null, size = 46.dp) { full = true }
        } }
    }
    address?.let { new -> var v by remember { mutableStateOf(if (new) profile?.homeUrl.orEmpty() else tab?.url.orEmpty()) }; fun go() { if (v.isNotBlank()) { address = null; mgr.openUrl(v, v, null, newTab = new) } }
        DeckDialog(if (new) "New tab" else "Go to an address", { address = null }, buttons = { OutlineButton("Cancel") { address = null }; PrimaryButton("Open", onClick = ::go) }) { Field("Address", v, { v = it }, placeholder = "https://", keyboard = KeyboardType.Uri, onEnter = ::go) } }
    tab?.login?.let { a -> LoginDialog(tab, a) }
}

@Composable
private fun AddressBar(tab: BrowserTab, app: String?, modifier: Modifier, onClick: () -> Unit) = Row(modifier.clip(RoundedCornerShape(11.dp)).background(deck.field).border(1.dp, deck.line, RoundedCornerShape(11.dp)).clickable(onClickLabel = "Change address", onClick = onClick).padding(horizontal = 11.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    val tunnel = ".localhost" in tab.url; val safe = tunnel || tab.url.startsWith("https://")
    Icon(if (safe) Icons.Rounded.Lock else Icons.Rounded.LockOpen, if (tunnel) "Runs safely through SSH" else if (safe) "Encrypted" else "Not encrypted", Modifier.size(15.dp), tint = if (safe) deck.ok else deck.warn); Spacer(Modifier.width(9.dp))
    Column(Modifier.weight(1f)) { Text(app ?: tab.title.ifBlank { tab.url }, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(if (tunnel) "through SSH" else tab.url.substringAfter("://").trimEnd('/'), style = MaterialTheme.typography.labelSmall, color = deck.faint, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Een site die zelf om een naam en wachtwoord vraagt (HTTP Basic). */
@Composable
private fun LoginDialog(tab: BrowserTab, a: LoginAsk) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); var user by remember(a) { mutableStateOf(a.user) }; var pw by remember(a) { mutableStateOf("") }; var keep by remember(a) { mutableStateOf(true) }
    fun cancel() { tab.login = null; a.handler.cancel() }
    fun go() { if (user.isBlank()) return; tab.login = null; a.handler.proceed(user.trim(), pw); val id = tab.appId; if (keep && id != null) scope.launch { hub.secrets.put(SecretStore.appBasicPassword(id), pw); hub.store.apps.update { l -> l.map { if (it.id == id) it.copy(authMode = AppAuthMode.BASIC, basicUser = user.trim()) else it } } } }
    DeckDialog("Log in", ::cancel, buttons = { OutlineButton("Cancel", onClick = ::cancel); PrimaryButton("Log in", onClick = ::go) }) {
        Muted("${a.host} asks for a name and password."); if (a.wrong) ErrorBox("That name or password is not right."); Field("User name", user, { user = it }); Field("Password", pw, { pw = it }, secret = true, onEnter = ::go)
        if (tab.appId != null) CheckRow("Remember on this phone", keep) { keep = it }
    }
}

private fun openExternal(ctx: Context, url: String, pkg: String? = null) = runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
