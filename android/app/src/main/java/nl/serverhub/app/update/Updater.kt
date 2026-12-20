package nl.serverhub.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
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

/** Zelf-update: haalt `output/update.json` en de APK uit de GitHub-repo (ook privé met token) en installeert na SHA-256-controle. */
object Updater {
    fun parse(json: String): UpdateInfo? = runCatching { HubJson.decodeFromString(UpdateInfo.serializer(), json) }.getOrNull()
    /** Oude instellingen (repo "homepage", werkbranch claude/…) worden automatisch naar de huidige bron omgezet. */
    fun normalizeRepo(repo: String): String = if (repo.trim().equals("sjefke123/homepage", true)) "Sjefke123/ServerDeck" else repo.trim()
    fun normalizeBranch(branch: String): String = if (branch.trim().startsWith("claude/") || branch.isBlank()) "main" else branch.trim()

    fun isNewer(info: UpdateInfo, currentCode: Int) = info.versionCode > currentCode

    private fun contentsUrl(repo: String, branch: String, path: String) =
        "https://api.github.com/repos/${normalizeRepo(repo)}/contents/${path.trimStart('/')}?ref=${java.net.URLEncoder.encode(normalizeBranch(branch), "UTF-8")}"

    private fun req(url: String, token: String?) = Request.Builder().url(url).header("Accept", "application/vnd.github.raw+json").header("X-GitHub-Api-Version", "2022-11-28")
        .apply { if (!token.isNullOrBlank()) header("Authorization", "Bearer $token") }.build()

    class UpdateException(msg: String) : Exception(msg)

    suspend fun check(http: OkHttpClient, repo: String, branch: String, token: String?): UpdateInfo = withContext(Dispatchers.IO) {
        try {
            http.newCall(req(contentsUrl(repo, branch, "output/update.json"), token)).execute().use { r ->
                when {
                    r.code == 404 -> throw UpdateException("Niet gevonden (404). Controleer repo en branch (standaard Sjefke123/ServerDeck, main). Is de repo privé? Vul dan een GitHub-token in.")
                    r.code == 401 || r.code == 403 -> throw UpdateException("GitHub weigert toegang (${r.code}). Controleer je token (rechten: Contents lezen) of wacht even bij rate-limit.")
                    !r.isSuccessful -> throw UpdateException("GitHub-fout ${r.code}")
                }
                parse(r.body?.string().orEmpty()) ?: throw UpdateException("update.json is ongeldig")
            }
        } catch (e: UpdateException) { throw e } catch (e: java.io.IOException) { throw UpdateException("Geen verbinding met GitHub: ${e.message}") }
    }

    /** Downloadt de APK naar de cache en controleert de SHA-256. */
    suspend fun download(ctx: Context, http: OkHttpClient, repo: String, branch: String, token: String?, info: UpdateInfo, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "update").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val out = File(dir, "serverhub-update.apk")
        val client = http.newBuilder().readTimeout(120, java.util.concurrent.TimeUnit.SECONDS).build()
        try {
            client.newCall(req(contentsUrl(repo, branch, info.apk), token)).execute().use { r ->
                if (!r.isSuccessful) throw UpdateException("Download mislukt (${r.code})")
                val body = r.body ?: throw UpdateException("Lege download"); val total = body.contentLength().coerceAtLeast(1)
                val md = MessageDigest.getInstance("SHA-256"); var done = 0L
                body.byteStream().use { i -> out.outputStream().use { o -> val buf = ByteArray(32768); while (true) { val n = i.read(buf); if (n < 0) break; o.write(buf, 0, n); md.update(buf, 0, n); done += n; onProgress((done.toFloat() / total).coerceAtMost(1f)) } } }
                val hex = md.digest().joinToString("") { "%02x".format(it) }
                if (!hex.equals(info.sha256, true)) { out.delete(); throw UpdateException("Controlesom klopt niet: download is beschadigd of aangepast. Niet geïnstalleerd.") }
            }
        } catch (e: java.io.IOException) { throw UpdateException("Download onderbroken: ${e.message}") }
        out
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
