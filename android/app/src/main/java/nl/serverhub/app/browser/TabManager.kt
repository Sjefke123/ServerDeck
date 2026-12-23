package nl.serverhub.app.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.webkit.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import nl.serverhub.app.HubApp
import nl.serverhub.app.diagnostics.ErrorSink
import nl.serverhub.app.model.*
import nl.serverhub.app.storage.HubStore
import java.util.UUID

/** Vraag van een site om een naam en wachtwoord. */
class LoginAsk(val host: String, val user: String, val wrong: Boolean, val handler: HttpAuthHandler)

/** Compose-observeerbare staat van één tab. De WebView zelf leeft in [BrowserTab.webView] en blijft bewaard tussen schermen. */
class BrowserTab(val id: String, title: String, url: String, val appId: String?) {
    var title by mutableStateOf(title)
    var url by mutableStateOf(url)
    var progress by mutableIntStateOf(0)
    var loading by mutableStateOf(false)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var login by mutableStateOf<LoginAsk?>(null)
    var desktop by mutableStateOf(false)
    var lastUsed by mutableLongStateOf(System.currentTimeMillis())
    var webView: WebView? = null
    /** true zodra een pagina daadwerkelijk geladen is (voor sessieherstel: lazy laden) */
    var started = false
    /** Android heeft de pagina gestopt (vastgelopen of geheugen op). Pas opnieuw openen als de gebruiker dat vraagt. */
    var gone by mutableStateOf(false)
    /** Uitleg bij een geweigerd certificaat; Chromium meldt daarna zelf ook nog een (minder duidelijke) fout. */
    internal var refused = false
}

/** Hooks die het browser-scherm levert (bestandskiezer, fullscreen-video). */
interface BrowserHost {
    fun pickFile(params: WebChromeClient.FileChooserParams, cb: ValueCallback<Array<Uri>>): Boolean
    fun showCustomView(view: View, cb: WebChromeClient.CustomViewCallback)
    fun hideCustomView()
}

class TabManager(private val hub: HubApp, private val store: HubStore, private val scope: CoroutineScope) {
    private val _tabs = MutableStateFlow<List<BrowserTab>>(emptyList())
    val tabs: StateFlow<List<BrowserTab>> = _tabs
    var activeId by mutableStateOf<String?>(null); private set
    var host: BrowserHost? = null
    var toast: (String, Boolean) -> Unit = { _, _ -> }
    private var restored = false
    @Volatile var settings: AppSettings = AppSettings()
    @Volatile var basicCredentials: (String) -> Pair<String, String>? = { null }
    private val certificates = Certificates(hub)
    private val downloads = Downloads(hub) { t, bad -> toast(t, bad) }

    val active: BrowserTab? get() = _tabs.value.firstOrNull { it.id == activeId }

    /** Herstelt tabs uit de vorige sessie (zonder WebViews te maken: pas bij tonen). */
    fun restore() {
        if (restored) return; restored = true
        scope.launch {
            val saved = store.savedTabs.get()
            if (saved.isEmpty() || _tabs.value.isNotEmpty()) return@launch
            val list = saved.map { BrowserTab(it.id, it.title, it.url, it.appId) }
            _tabs.value = list; activeId = list.firstOrNull()?.id
        }
    }

    /** Opent een app: bestaande tab van die app wordt hergebruikt (geen onnodig herladen). */
    fun openApp(app: AppEntry, url: String = app.url): BrowserTab {
        _tabs.value.firstOrNull { it.appId == app.id }?.let { t ->
            // via SSH verandert de poort als de app opnieuw is gestart
            if (origin(t.url) != origin(url) && (".localhost" in t.url || ".localhost" in url)) { t.url = url; t.webView?.loadUrl(url) } else if (t.error != null) retry(t)
            select(t.id); return t
        }
        return openUrl(url, app.name, app.id)
    }
    private fun origin(u: String) = u.substringAfter("://").substringBefore('/')

    fun openUrl(url: String, title: String = url, appId: String? = null, newTab: Boolean = true): BrowserTab {
        val norm = normalize(url)
        val existing = if (!newTab) active else null
        if (existing != null) { existing.url = norm; existing.error = null; existing.webView?.loadUrl(norm); persist(); return existing }
        val t = BrowserTab(UUID.randomUUID().toString(), title, norm, appId)
        _tabs.value = _tabs.value + t; activeId = t.id
        persist()
        return t
    }

    fun select(id: String) { activeId = id; _tabs.value.firstOrNull { it.id == id }?.lastUsed = System.currentTimeMillis(); persist() }

    fun close(id: String) {
        val t = _tabs.value.firstOrNull { it.id == id } ?: return
        destroy(t); _tabs.value = _tabs.value - t
        if (activeId == id) activeId = _tabs.value.maxByOrNull { it.lastUsed }?.id
        persist()
    }

    fun closeAll() { _tabs.value.forEach(::destroy); _tabs.value = emptyList(); activeId = null; persist() }

    /** Laadt de pagina opnieuw. Een app die via SSH loopt krijgt zo nodig eerst een nieuwe tunnel. */
    fun retry(t: BrowserTab) {
        t.error = null; if (t.gone) { t.gone = false; return }   // het scherm maakt een nieuwe weergave en laadt de pagina
        val app = t.appId
        if (app == null || ".localhost" !in t.url) { t.webView?.let { if (it.url.isNullOrBlank()) it.loadUrl(t.url) else it.reload() }; return }
        t.loading = true
        scope.launch(Dispatchers.Main) {
            try {
                val a = store.apps.get().firstOrNull { it.id == app }; val p = a?.let { x -> store.profiles.get().firstOrNull { it.id == x.profileId } }
                val fresh = if (a != null && p != null) nl.serverhub.app.appmanager.AppLauncher.resolve(a, p, hub.clients.hub(p), isolate = true) else t.url
                if (origin(fresh) != origin(t.url)) { t.url = fresh; t.webView?.loadUrl(fresh) } else t.webView?.let { if (it.url.isNullOrBlank()) it.loadUrl(t.url) else it.reload() }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { t.loading = false; t.error = nl.serverhub.ui.friendly(e) }
        }
    }

    private fun destroy(t: BrowserTab) { t.login?.handler?.cancel(); t.webView?.let { (it.parent as? android.view.ViewGroup)?.removeView(it); it.stopLoading(); it.destroy() }; t.webView = null }

    fun persist() {
        val snapshot = _tabs.value.map { SavedTab(it.id, it.title, it.url, it.appId) }
        scope.launch { store.savedTabs.set(snapshot) }
        CookieManager.getInstance().flush()
    }

    fun clearCacheAndSessions() {
        _tabs.value.forEach { it.webView?.clearCache(true); it.webView?.clearHistory() }
        CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    }

    fun clearCacheOnly() { _tabs.value.forEach { it.webView?.clearCache(true) } }

    /** Sommige beheerpagina's laten op een telefoon maar de helft zien. */
    fun setDesktop(t: BrowserTab, on: Boolean) { t.desktop = on; t.webView?.let { it.settings.userAgentString = agent(it, on); it.settings.useWideViewPort = true; it.reload() } }
    private fun agent(v: WebView, desktop: Boolean): String { val std = WebSettings.getDefaultUserAgent(v.context); return if (!desktop) "$std ServerDeck/1.0" else "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/${Regex("Chrome/([\\d.]+)").find(std)?.groupValues?.get(1) ?: "120.0.0.0"} Safari/537.36" }

    /** Geeft de WebView van de tab terug en maakt hem aan indien nodig. Moet op de main thread worden aangeroepen. */
    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    fun webViewFor(tab: BrowserTab, activityContext: Context): WebView {
        tab.webView?.let { return it }
        val wv = WebView(android.content.MutableContextWrapper(activityContext))
        wv.settings.apply {
            javaScriptEnabled = settings.browserJavaScript
            domStorageEnabled = true
            allowFileAccess = false; allowContentAccess = false
            @Suppress("DEPRECATION") run { allowFileAccessFromFileURLs = false; allowUniversalAccessFromFileURLs = false }
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = true
            setSupportMultipleWindows(false)
            builtInZoomControls = true; displayZoomControls = false
            useWideViewPort = true; loadWithOverviewMode = true
            userAgentString = agent(wv, tab.desktop)
            safeBrowsingEnabled = true
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, settings.browserThirdPartyCookies)
        }
        // Wachtwoordmanagers (Proton Pass, Bitwarden, Google…) via het Android-autofill-framework
        wv.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
        wv.webViewClient = client(tab)
        wv.webChromeClient = chrome(tab)
        wv.addJavascriptInterface(downloads.bridge, Downloads.BRIDGE)
        wv.setDownloadListener { url, ua, cd, mime, _ -> downloads.start(wv, url, ua, cd, mime) }
        tab.webView = wv
        if (!tab.started) { tab.started = true; if (tab.appId != null && ".localhost" in tab.url) retry(tab) else wv.loadUrl(tab.url) }
        return wv
    }

    private fun client(tab: BrowserTab) = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val u = request.url
            return when (u.scheme?.lowercase()) {
                "http", "https" -> false
                "mailto", "tel", "sms", "geo", "intent" -> {
                    runCatching { hub.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    true
                }
                else -> true // blokkeer file:, javascript:, content: enz.
            }
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            tab.loading = true; tab.error = null; tab.refused = false; tab.url = url; sync(tab, view)
        }

        override fun onPageFinished(view: WebView, url: String) {
            tab.loading = false; tab.url = url; tab.title = view.title?.takeIf { it.isNotBlank() } ?: tab.title
            sync(tab, view); persist()
            if (tab.error == null) scope.launch { addHistory(tab.title, url) }
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) { tab.url = url; sync(tab, view) }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame && !tab.refused) { tab.error = explain(error.errorCode, request.url.host.orEmpty()); tab.loading = false }
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, resp: WebResourceResponse) {
            // alleen als de app zelf niets te zeggen heeft; een eigen foutpagina van de app is duidelijker
            if (request.isForMainFrame && resp.statusCode in 502..504) tab.error = "The app answers with error ${resp.statusCode}. It may still be starting."
        }

        /** Geen bypass: alleen goed als het via SSH aantoonbaar het certificaat van de eigen server is. */
        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
            scope.launch(Dispatchers.Main) {
                val v = try { certificates.check(error.url, error) } catch (e: kotlinx.coroutines.CancellationException) { handler.cancel(); throw e }
                when (v) {
                    is Certificates.Verdict.Trusted -> handler.proceed()
                    is Certificates.Verdict.Refused -> { handler.cancel(); ErrorSink.log("certificate", v.why); if (tab.webView?.url.let { it == null || sameSite(it, error.url) }) { tab.refused = true; tab.error = v.why; tab.loading = false } }
                }
            }
        }

        /** Zonder dit sluit Android de hele app af als één pagina vastloopt of het geheugen op is. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            tab.login = null; destroy(tab); tab.started = false; tab.loading = false; ErrorSink.log("browser", if (detail.didCrash()) "The page crashed" else "Android stopped the page to free memory")
            if (tab.id == activeId) { tab.gone = true; tab.error = if (detail.didCrash()) "This page stopped working. Open it again." else "Your phone ran low on memory, so this page was closed. Open it again." }
            return true
        }

        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
            val cred = basicCredentials(tab.appId ?: ""); val first = handler.useHttpAuthUsernamePassword()
            if (cred != null && first) handler.proceed(cred.first, cred.second) else tab.login = LoginAsk(host, cred?.first.orEmpty(), !first, handler)
        }
    }
    private fun sameSite(a: String, b: String) = origin(a) == origin(b) || a.isBlank()

    private fun explain(code: Int, host: String): String = when (code) {
        WebViewClient.ERROR_HOST_LOOKUP -> "The name $host cannot be found. Is Tailscale or your VPN on?"
        WebViewClient.ERROR_CONNECT -> "The app does not accept a connection. It may be stopped or still starting."
        WebViewClient.ERROR_TIMEOUT -> "There is no answer. Is your server on, and Tailscale or your VPN?"
        WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> "The secure connection cannot be made. This app may use http instead of https."
        else -> "The connection was lost. Try again."
    }

    private fun chrome(tab: BrowserTab) = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) { tab.progress = newProgress }
        override fun onReceivedTitle(view: WebView, title: String?) { if (!title.isNullOrBlank()) tab.title = title }
        override fun onShowFileChooser(w: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean = host?.pickFile(p, cb) ?: run { cb.onReceiveValue(null); false }
        override fun onShowCustomView(view: View, cb: CustomViewCallback) { host?.showCustomView(view, cb) }
        override fun onHideCustomView() { host?.hideCustomView() }
        override fun onPermissionRequest(request: PermissionRequest) { request.deny() }
        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: android.webkit.GeolocationPermissions.Callback) { callback.invoke(origin, false, false) }
    }

    private fun sync(tab: BrowserTab, v: WebView) { tab.canGoBack = v.canGoBack(); tab.canGoForward = v.canGoForward() }

    private suspend fun addHistory(title: String, url: String) {
        if (!url.startsWith("http")) return
        store.browserHistory.update { h -> if (h.lastOrNull()?.url == url) h else (h + BrowserHistoryItem(System.currentTimeMillis(), title, url)).takeLast(300) }
    }

    companion object {
        /** Maakt van gebruikersinvoer een geldige URL. Thuis (IP-adres, naam zonder punt, .local) is https er vaak niet; anders is https de veilige standaard. */
        fun normalize(input: String): String {
            val t = input.trim()
            if (t.isEmpty()) return "about:blank"
            if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(t)) return t
            val host = t.substringBefore('/').substringBefore(':'); val home = host.matches(Regex("(10|127|192\\.168|172\\.(1[6-9]|2\\d|3[01])|100\\.(6[4-9]|[7-9]\\d|1[01]\\d|12[0-7]))\\..*")) || '.' !in host || host.endsWith(".local") || host.endsWith(".lan")
            return (if (home && !t.substringBefore('/').endsWith(":443") && !t.substringBefore('/').endsWith("8443") && !t.substringBefore('/').endsWith(":8006")) "http://" else "https://") + t
        }
    }
}
