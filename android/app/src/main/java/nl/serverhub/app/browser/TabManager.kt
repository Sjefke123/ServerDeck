package nl.serverhub.app.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.view.View
import android.webkit.*
import androidx.compose.runtime.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import nl.serverhub.app.model.*
import nl.serverhub.app.storage.HubStore
import java.util.UUID

/** Compose-observeerbare staat van één tab. De WebView zelf leeft in [BrowserTab.webView] en blijft bewaard tussen schermen. */
class BrowserTab(val id: String, title: String, url: String, val appId: String?) {
    var title by mutableStateOf(title)
    var url by mutableStateOf(url)
    var progress by mutableIntStateOf(0)
    var loading by mutableStateOf(false)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var lastUsed by mutableLongStateOf(System.currentTimeMillis())
    var webView: WebView? = null
    /** true zodra een pagina daadwerkelijk geladen is (voor sessieherstel: lazy laden) */
    var started = false
}

/** Hooks die het browser-scherm levert (bestandskiezer, fullscreen-video). */
interface BrowserHost {
    fun pickFile(params: WebChromeClient.FileChooserParams, cb: ValueCallback<Array<Uri>>): Boolean
    fun showCustomView(view: View, cb: WebChromeClient.CustomViewCallback)
    fun hideCustomView()
}

class TabManager(private val appCtx: Context, private val store: HubStore, private val scope: CoroutineScope) {
    private val _tabs = MutableStateFlow<List<BrowserTab>>(emptyList())
    val tabs: StateFlow<List<BrowserTab>> = _tabs
    var activeId by mutableStateOf<String?>(null); private set
    var host: BrowserHost? = null
    private var restored = false
    @Volatile var settings: AppSettings = AppSettings()
    @Volatile var basicCredentials: (String) -> Pair<String, String>? = { null }
    @Volatile var appLookup: (String?) -> AppEntry? = { null }

    val active: BrowserTab? get() = _tabs.value.firstOrNull { it.id == activeId }

    /** Herstelt tabs uit de vorige sessie (zonder WebViews te maken: pas bij tonen). */
    fun restore() {
        if (restored) return; restored = true
        scope.launch {
            val saved = store.savedTabs.get()
            if (saved.isEmpty() || _tabs.value.isNotEmpty()) return@launch
            val list = saved.map { BrowserTab(it.id, it.title, it.url, it.appId) }
            _tabs.value = list
            activeId = list.firstOrNull()?.id
        }
    }

    /** Opent een app: bestaande tab van die app wordt hergebruikt (geen onnodig herladen). */
    fun openApp(app: AppEntry): BrowserTab {
        _tabs.value.firstOrNull { it.appId == app.id }?.let { select(it.id); return it }
        return openUrl(app.url, app.name, app.id)
    }

    fun openUrl(url: String, title: String = url, appId: String? = null, newTab: Boolean = true): BrowserTab {
        val norm = normalize(url)
        val existing = if (!newTab) active else null
        if (existing != null) { existing.url = norm; existing.webView?.loadUrl(norm); persist(); return existing }
        val t = BrowserTab(UUID.randomUUID().toString(), title, norm, appId)
        _tabs.value = _tabs.value + t
        activeId = t.id
        persist()
        return t
    }

    fun select(id: String) { activeId = id; _tabs.value.firstOrNull { it.id == id }?.lastUsed = System.currentTimeMillis(); persist() }

    fun close(id: String) {
        val t = _tabs.value.firstOrNull { it.id == id } ?: return
        destroy(t)
        _tabs.value = _tabs.value - t
        if (activeId == id) activeId = _tabs.value.maxByOrNull { it.lastUsed }?.id
        persist()
    }

    fun closeAll() { _tabs.value.forEach(::destroy); _tabs.value = emptyList(); activeId = null; persist() }

    private fun destroy(t: BrowserTab) { t.webView?.let { (it.parent as? android.view.ViewGroup)?.removeView(it); it.stopLoading(); it.destroy() }; t.webView = null }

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

    /** Geeft de WebView van de tab terug en maakt hem aan indien nodig. Moet op de main thread worden aangeroepen. */
    @SuppressLint("SetJavaScriptEnabled")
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
            userAgentString = userAgentString + " ServerHub/1.0"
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
        wv.setDownloadListener { url, ua, cd, mime, _ -> download(url, ua, cd, mime) }
        tab.webView = wv
        if (!tab.started) { tab.started = true; wv.loadUrl(tab.url) }
        return wv
    }

    private fun client(tab: BrowserTab) = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val u = request.url
            return when (u.scheme?.lowercase()) {
                "http", "https" -> {
                    // Apps met Custom-Tab-modus openen externe domeinen niet in de WebView
                    false
                }
                "mailto", "tel", "sms", "geo", "intent" -> {
                    runCatching { appCtx.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    true
                }
                else -> true // blokkeer file:, javascript:, content: enz.
            }
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            tab.loading = true; tab.error = null; tab.url = url; sync(tab, view)
        }

        override fun onPageFinished(view: WebView, url: String) {
            tab.loading = false; tab.url = url; tab.title = view.title?.takeIf { it.isNotBlank() } ?: tab.title
            sync(tab, view); persist()
            scope.launch { addHistory(tab.title, url) }
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) { sync(tab, view) }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) { tab.error = "Kan pagina niet laden: ${error.description} (code ${error.errorCode})"; tab.loading = false }
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, resp: WebResourceResponse) {
            if (request.isForMainFrame && resp.statusCode >= 500) tab.error = "Server meldt fout ${resp.statusCode}"
        }

        /** Géén bypass: ongeldig certificaat = verbinding weigeren en dit tonen. */
        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
            handler.cancel()
            tab.error = "Onveilige verbinding geweigerd (certificaat ongeldig of niet vertrouwd: ${sslReason(error)}). Gebruik een geldig HTTPS-certificaat of http op een vertrouwd LAN."
            tab.loading = false
        }

        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
            val cred = basicCredentials(tab.appId ?: "")
            if (cred != null) handler.proceed(cred.first, cred.second) else handler.cancel()
        }
    }

    private fun sslReason(e: android.net.http.SslError) = when (e.primaryError) {
        android.net.http.SslError.SSL_EXPIRED -> "verlopen"; android.net.http.SslError.SSL_UNTRUSTED -> "niet vertrouwd"
        android.net.http.SslError.SSL_IDMISMATCH -> "hostnaam komt niet overeen"; android.net.http.SslError.SSL_NOTYETVALID -> "nog niet geldig"; else -> "onbekend"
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
        store.browserHistory.update { h ->
            if (h.lastOrNull()?.url == url) h else (h + BrowserHistoryItem(System.currentTimeMillis(), title, url)).takeLast(300)
        }
    }

    private fun download(url: String, ua: String?, cd: String?, mime: String?) {
        runCatching {
            val req = android.app.DownloadManager.Request(Uri.parse(url))
            req.setMimeType(mime)
            CookieManager.getInstance().getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
            ua?.let { req.addRequestHeader("User-Agent", it) }
            req.setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            req.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, URLUtil.guessFileName(url, cd, mime))
            (appCtx.getSystemService(Context.DOWNLOAD_SERVICE) as android.app.DownloadManager).enqueue(req)
            android.widget.Toast.makeText(appCtx, "Download gestart", android.widget.Toast.LENGTH_SHORT).show()
        }.onFailure { android.widget.Toast.makeText(appCtx, "Download mislukt: ${it.message}", android.widget.Toast.LENGTH_LONG).show() }
    }

    companion object {
        /** Maakt van gebruikersinvoer een geldige URL; zonder schema wordt https gekozen (veilige standaard). */
        fun normalize(input: String): String {
            val t = input.trim()
            if (t.isEmpty()) return "about:blank"
            if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(t)) return t
            return "https://$t"
        }
    }
}
