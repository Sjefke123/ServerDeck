package nl.serverhub.app.browser

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.HubApp
import nl.serverhub.app.serverapi.Tls
import nl.serverhub.ui.friendly
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Downloads uit webapps naar de map Downloads van de telefoon. */
class Downloads(private val hub: HubApp, private val say: (String, Boolean) -> Unit) {
    fun start(view: WebView, url: String, ua: String?, disposition: String?, mime: String?) {
        if (Build.VERSION.SDK_INT < 29 && hub.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            ((view.context as? android.content.MutableContextWrapper)?.baseContext as? android.app.Activity)?.requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 2); say("Allow ServerDeck to save files, then try again.", true); return
        }
        if (url.startsWith("blob:")) { blob(view, url, mime); return }
        if (url.startsWith("data:")) { val head = url.substringAfter("data:").substringBefore(','); val body = url.substringAfter(','); save(guess(head.substringBefore(';'), null)) { (if (head.endsWith(";base64")) Base64.decode(Uri.decode(body), Base64.DEFAULT) else Uri.decode(body).toByteArray()).inputStream() }; return }
        val name = nameOf(url, disposition, mime) ?: URLUtil.guessFileName(url, disposition, mime); val u = Uri.parse(url); val host = u.host.orEmpty(); val port = if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80
        hub.appScope.launch {
            val pin = hub.store.trustedCerts.get().let { m -> m["$host:$port"] ?: hub.store.activeProfile()?.let { p -> hub.clients.hub(p)?.forwardedTo(port)?.let { m["${p.id}|$it"] } } }
            // Het downloadprogramma van Android kent geen tunnels (*.localhost) en geen eigen certificaten: dan halen we het bestand zelf op.
            if (host.endsWith(".localhost") || pin != null) own(url, ua, name, pin) else withContext(Dispatchers.Main) { system(url, ua, mime, name) }
        }
    }

    private fun system(url: String, ua: String?, mime: String?, name: String) = runCatching {
        val r = DownloadManager.Request(Uri.parse(url)); r.setMimeType(mime); CookieManager.getInstance().getCookie(url)?.let { r.addRequestHeader("Cookie", it) }; ua?.let { r.addRequestHeader("User-Agent", it) }
        r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED); r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
        (hub.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(r); say("Downloading $name", false)
    }.onFailure { say("Download failed: ${friendly(it)}", true) }

    private fun own(url: String, ua: String?, name: String, pin: String?) {
        val http = Tls.client(pin, 120).newBuilder().dns(object : okhttp3.Dns { override fun lookup(hostname: String): List<InetAddress> = if (hostname.endsWith(".localhost")) listOf(InetAddress.getByName("127.0.0.1")) else okhttp3.Dns.SYSTEM.lookup(hostname) }).build()
        hub.appScope.launch(Dispatchers.Main) { say("Downloading $name", false) }
        save(name) {
            val r = http.newCall(Request.Builder().url(url).apply { CookieManager.getInstance().getCookie(url)?.let { header("Cookie", it) }; ua?.let { header("User-Agent", it) } }.build()).execute()
            if (!r.isSuccessful) { r.close(); error("the app answers with error ${r.code}") }; r.body!!.byteStream()
        }
    }

    /** Bestand dat de pagina zelf heeft gemaakt (zoals een export). De pagina geeft het terug met een code die maar één keer geldig is. */
    private val waiting = ConcurrentHashMap<String, String>()
    val bridge = Bridge()
    inner class Bridge {
        @JavascriptInterface fun save(ticket: String, name: String?, type: String?, base64: String) { val mime = waiting.remove(ticket) ?: return; this@Downloads.save(name?.takeIf { it.isNotBlank() }?.let(::clean) ?: guess(type?.takeIf { it.isNotBlank() } ?: mime, null)) { Base64.decode(base64, Base64.DEFAULT).inputStream() } }
        @JavascriptInterface fun failed(ticket: String) { if (waiting.remove(ticket) != null) hub.appScope.launch(Dispatchers.Main) { say("This file cannot be saved.", true) } }
    }
    private fun blob(view: WebView, url: String, mime: String?) {
        val t = UUID.randomUUID().toString(); waiting[t] = mime ?: "application/octet-stream"; val q = org.json.JSONObject.quote(url)
        view.evaluateJavascript("(async()=>{try{const a=[...document.querySelectorAll('a[download]')].find(x=>x.href===$q);const b=await(await fetch($q)).blob();const r=new FileReader();r.onload=()=>$BRIDGE.save('$t',a?a.download:'',b.type,r.result.split(',')[1]||'');r.onerror=()=>$BRIDGE.failed('$t');r.readAsDataURL(b)}catch(e){$BRIDGE.failed('$t')}})()", null)
    }

    private fun guess(mime: String, disposition: String?) = URLUtil.guessFileName("https://localhost/download", disposition, mime.ifBlank { "text/plain" })

    private fun save(name: String, open: () -> InputStream) { hub.appScope.launch(Dispatchers.IO) {
        val done = runCatching { val s = open(); s.use { write(name, it) } }
        withContext(Dispatchers.Main) { done.fold({ say("$it is in your Downloads folder", false) }, { say("Download failed: ${friendly(it)}", true) }) }
    } }

    private fun write(name: String, input: InputStream): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val r = hub.contentResolver; val v = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.IS_PENDING, 1) }
            val u = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: error("no access to Downloads")
            try { r.openOutputStream(u)!!.use { input.copyTo(it) }; r.update(u, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) } catch (e: Exception) { r.delete(u, null, null); throw e }
            return name
        }
        @Suppress("DEPRECATION") val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
        var f = File(dir, name); var n = 1; while (f.exists()) f = File(dir, name.substringBeforeLast('.') + " (${n++})" + if ('.' in name) "." + name.substringAfterLast('.') else "")
        f.outputStream().use { input.copyTo(it) }; return f.name
    }
    companion object {
        const val BRIDGE = "ServerDeckDownload"
        /** Nooit een pad: alleen de naam zelf, zonder tekens die Android niet toestaat. */
        fun clean(n: String) = n.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[\\x00-\\x1f<>:\"|?*]"), "_").trim('.', ' ').let { if (it.length <= 120) it else { val ext = it.substringAfterLast('.', "").take(12); it.take(119 - ext.length) + "." + ext } }.trim('.', ' ').ifBlank { "download" }
        /**
         * De naam die de webapp zelf opgeeft. Android maakt van rapport.txt anders rapport.bin zodra de app geen bestandstype noemt,
         * en leest namen met letters als é niet. Null als de naam nergens uit blijkt.
         */
        fun nameOf(url: String, disposition: String?, mime: String?): String? {
            val d = disposition.orEmpty()
            fun decode(s: String, set: String) = runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), set) }.getOrNull()
            Regex("(?i)(?:^|[;\\s])filename\\*\\s*=\\s*\"?([\\w-]+)'[^']*'([^;\"]+)").find(d)?.let { m -> decode(m.groupValues[2].trim(), m.groupValues[1])?.takeIf { it.isNotBlank() }?.let { return clean(it) } }
            Regex("(?i)(?:^|[;\\s])filename\\s*=\\s*(?:\"((?:\\\\.|[^\"\\\\])*)\"|([^;\\s]+))").find(d)?.let { m -> val n = m.groupValues[1].replace(Regex("\\\\(.)"), "$1").ifEmpty { m.groupValues[2] }; if (n.isNotBlank()) return clean(if ('%' in n) decode(n, "UTF-8") ?: n else n) }
            val last = decode(url.substringBefore('#').substringBefore('?').substringAfter("://").substringAfter('/', "").substringAfterLast('/'), "UTF-8").orEmpty()
            val unknown = mime.isNullOrBlank() || mime.substringBefore(';').trim().lowercase() in setOf("application/octet-stream", "binary/octet-stream", "application/force-download", "application/x-download")
            return if (unknown && Regex(".+\\.[A-Za-z0-9]{1,8}").matches(last)) clean(last) else null
        }
    }
}
