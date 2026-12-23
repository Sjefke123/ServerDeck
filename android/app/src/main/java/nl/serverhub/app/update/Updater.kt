package nl.serverhub.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import nl.serverhub.app.storage.HubJson
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

@Serializable
data class UpdateInfo(val versionCode: Int, val versionName: String, val apk: String, val sha256: String, val notes: String = "")

/** Zelf-update: haalt `output/update.json` en de APK uit de GitHub-repo (ook privé met token) en installeert pas na controle van SHA-256 en handtekening. */
object Updater {
    fun parse(json: String): UpdateInfo? = runCatching { HubJson.decodeFromString(UpdateInfo.serializer(), json) }.getOrNull()
    /** Oude instellingen (repo "homepage", werkbranch claude/…) worden automatisch naar de huidige bron omgezet. */
    fun normalizeRepo(repo: String): String = if (repo.trim().equals("sjefke123/homepage", true)) "Sjefke123/ServerDeck" else repo.trim()
    fun normalizeBranch(branch: String): String = if (branch.trim().startsWith("claude/") || branch.isBlank()) "main" else branch.trim()

    fun isNewer(info: UpdateInfo, currentCode: Int) = info.versionCode > currentCode

    /** Alleen de tests zetten hier een ander adres neer. */
    internal var api = "https://api.github.com"; internal var raw = "https://raw.githubusercontent.com"

    /** Haalt een bestand op. Lukt het eerste adres van GitHub niet (geen verbinding, of te veel aanvragen), dan nog een keer en daarna het tweede adres. */
    private suspend fun fetch(http: OkHttpClient, repo: String, branch: String, path: String, token: String?): okhttp3.Response {
        val main = req(contentsUrl(repo, branch, path), token)
        val tries = if (token.isNullOrBlank()) listOf(main, Request.Builder().url("$raw/${normalizeRepo(repo)}/${normalizeBranch(branch)}/${path.trimStart('/')}").build(), main) else listOf(main, main)   // een privébron staat niet op het tweede adres
        var first: java.io.IOException? = null; var busy = false
        tries.forEachIndexed { i, q ->
            try {
                val r = http.newCall(q).execute()
                if ((r.code == 403 || r.code == 429 || r.code >= 500 || (busy && !r.isSuccessful)) && i < tries.size - 1) { r.close(); busy = true } else return r
            } catch (e: java.io.IOException) { if (first == null) first = e; if (i < tries.size - 1) kotlinx.coroutines.delay(1500) else throw first!! }
        }
        throw first ?: java.io.IOException("no answer")
    }

    /** Zegt wat er echt aan de hand is; "geen verbinding" helpt niemand als alleen het opzoeken van namen stuk is. */
    fun explain(e: java.io.IOException, online: Boolean, vpn: Boolean): String = when {
        !online -> "This phone has no internet right now. Turn on Wi-Fi or mobile data and try again."
        e is java.net.UnknownHostException && vpn -> "This phone cannot find GitHub while your VPN is on. Turn Tailscale (or your other VPN) off for a moment, or switch off “Use Tailscale DNS” in the Tailscale app, and try again."
        e is java.net.UnknownHostException -> "This phone cannot find GitHub. Check your internet connection, and “Private DNS” in the settings of Android."
        else -> "No connection to GitHub. Check your internet connection and try again."
    }

    private fun contentsUrl(repo: String, branch: String, path: String) =
        "$api/repos/${normalizeRepo(repo)}/contents/${path.trimStart('/')}?ref=${java.net.URLEncoder.encode(normalizeBranch(branch), "UTF-8")}"

    private fun req(url: String, token: String?) = Request.Builder().url(url).header("Accept", "application/vnd.github.raw+json").header("X-GitHub-Api-Version", "2022-11-28")
        .apply { if (!token.isNullOrBlank()) header("Authorization", "Bearer $token") }.build()

    class UpdateException(msg: String) : Exception(msg)

    suspend fun check(http: OkHttpClient, repo: String, branch: String, token: String?, why: (java.io.IOException) -> String = { explain(it, true, false) }): UpdateInfo = withContext(Dispatchers.IO) {
        try {
            fetch(http, repo, branch, "output/update.json", token).use { r ->
                when {
                    r.code == 404 -> throw UpdateException("No update information found. Check the source below. A private source also needs a GitHub token.")
                    r.code == 401 -> throw UpdateException("GitHub does not accept the token.")
                    r.code == 403 || r.code == 429 -> throw UpdateException("GitHub gets too many requests from your network right now. Try again in an hour.")
                    !r.isSuccessful -> throw UpdateException("GitHub gives an error (${r.code}). Try again later.")
                }
                parse(r.body?.string().orEmpty()) ?: throw UpdateException("The update information cannot be read.")
            }
        } catch (e: UpdateException) { throw e } catch (e: java.io.IOException) { throw UpdateException(why(e)) }
    }

    /** Downloadt de APK naar de cache en controleert de SHA-256. */
    suspend fun download(ctx: Context, http: OkHttpClient, repo: String, branch: String, token: String?, info: UpdateInfo, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "update").apply { mkdirs() }; val out = File(dir, "serverdeck-${info.versionCode}.apk")
        if (out.exists() && sha256(out).equals(info.sha256, true)) return@withContext out   // al gedownload, bv. omdat eerst toestemming nodig was
        dir.listFiles()?.forEach { it.delete() }
        val client = http.newBuilder().readTimeout(120, java.util.concurrent.TimeUnit.SECONDS).build()
        try {
            fetch(client, repo, branch, info.apk, token).use { r ->
                if (!r.isSuccessful) throw UpdateException("The download failed (${r.code}). Try again later.")
                val body = r.body ?: throw UpdateException("The download is empty."); val total = body.contentLength().coerceAtLeast(1); var done = 0L
                body.byteStream().use { i -> out.outputStream().use { o -> val buf = ByteArray(32768); while (true) { val n = i.read(buf); if (n < 0) break; o.write(buf, 0, n); done += n; onProgress((done.toFloat() / total).coerceAtMost(1f)) } } }
            }
        } catch (e: java.io.IOException) { out.delete(); throw UpdateException("The download was interrupted. Try again.") }
        if (!sha256(out).equals(info.sha256, true)) { out.delete(); throw UpdateException("The download is damaged or was changed. It is not installed.") }
        out
    }
    private fun sha256(f: File): String { val md = MessageDigest.getInstance("SHA-256"); f.inputStream().use { i -> val b = ByteArray(65536); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }; return md.digest().joinToString("") { "%02x".format(it) } }

    /** Alleen installeren wat echt van dezelfde maker komt. Android controleert dit zelf ook; zo krijg je vooraf een duidelijke uitleg. */
    fun verify(ctx: Context, apk: File, info: UpdateInfo) {
        val pm = ctx.packageManager
        @Suppress("DEPRECATION") val flag = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val p = pm.getPackageArchiveInfo(apk.path, flag) ?: throw UpdateException("The download is not a valid app. It is not installed.")
        if (p.packageName != ctx.packageName) throw UpdateException("The download is a different app (${p.packageName}). It is not installed.")
        val theirs = signers(p); val ours = signers(pm.getPackageInfo(ctx.packageName, flag))
        if (theirs.isEmpty() || theirs.none { it in ours }) throw UpdateException("The download is not signed by the maker of this app. It is not installed.")
        val code = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong()
        if (code != info.versionCode.toLong()) throw UpdateException("The download is another version than announced. It is not installed.")
    }
    private fun signers(p: android.content.pm.PackageInfo): Set<String> {
        val l = if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory } else @Suppress("DEPRECATION") p.signatures
        return l.orEmpty().filterNotNull().map { it.toCharsString() }.toSet()
    }

    /** Opent de systeem-installer. Geeft false als eerst toestemming ("onbekende apps installeren") nodig is. */
    fun install(ctx: Context, apk: File): Boolean {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return false
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}
