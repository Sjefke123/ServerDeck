package nl.serverhub.app.docker

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import nl.serverhub.app.ssh.SshParsers
import nl.serverhub.app.storage.HubJson
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Kijkt bij het register (Docker Hub, ghcr.io, ...) of er een nieuwere versie van een image is, zonder iets te downloaden. */
object ImageUpdates {
    data class Ref(val registry: String, val repository: String, val tag: String)
    private const val ACCEPT = "application/vnd.oci.image.index.v1+json, application/vnd.docker.distribution.manifest.list.v2+json, application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.v2+json"

    /** Null als er niets te vergelijken valt (vastgezette digest of ongeldige naam). */
    fun parse(image: String): Ref? {
        if (image.isBlank() || image.contains('@') || image.startsWith("sha256:")) return null
        val (name, tag) = SshParsers.splitImage(image); val first = name.substringBefore('/')
        val custom = name.contains('/') && (first.contains('.') || first.contains(':') || first == "localhost")
        val registry = if (!custom || first == "docker.io" || first == "index.docker.io") "registry-1.docker.io" else first
        val path = if (custom) name.substringAfter('/') else name
        val repo = if (registry == "registry-1.docker.io" && !path.contains('/')) "library/$path" else path
        if (!Regex("[a-z0-9][a-z0-9._/-]*").matches(repo) || !Regex("[A-Za-z0-9_][A-Za-z0-9._-]*").matches(tag) || !Regex("[A-Za-z0-9.:-]+").matches(registry)) return null
        return Ref(registry, repo, tag)
    }

    /** `Bearer realm="https://auth.docker.io/token",service="registry.docker.io",scope="..."` */
    fun challenge(header: String): Map<String, String> = if (!header.startsWith("Bearer", true)) emptyMap() else Regex("(\\w+)=\"([^\"]*)\"").findAll(header).associate { it.groupValues[1].lowercase() to it.groupValues[2] }

    private fun open(url: String, method: String, token: String?): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method; connectTimeout = 8000; readTimeout = 12_000; setRequestProperty("Accept", ACCEPT); token?.let { setRequestProperty("Authorization", "Bearer $it") }
    }

    private fun digest(ref: Ref, base: String): String? {
        val url = "$base/v2/${ref.repository}/manifests/${ref.tag}"
        var c = open(url, "HEAD", null); var code = c.responseCode
        if (code == 401) {
            val ch = challenge(c.getHeaderField("WWW-Authenticate").orEmpty()); c.disconnect()
            val realm = ch["realm"]?.takeIf { it.startsWith("https://") || base.startsWith("http://") } ?: return null
            val q = listOfNotNull(ch["service"]?.let { "service=" + URLEncoder.encode(it, "UTF-8") }, "scope=" + URLEncoder.encode(ch["scope"] ?: "repository:${ref.repository}:pull", "UTF-8")).joinToString("&")
            val t = open("$realm?$q", "GET", null); if (t.responseCode != 200) return null
            val o = HubJson.parseToJsonElement(t.inputStream.use { String(it.readBytes()) }).jsonObject; t.disconnect()
            val token = ((o["token"] ?: o["access_token"]) as? JsonPrimitive)?.contentOrNull ?: return null
            c = open(url, "HEAD", token); code = c.responseCode
        }
        return (if (code == 200) c.getHeaderField("Docker-Content-Digest") else null).also { c.disconnect() }
    }

    /** image -> true (nieuwere versie), false (actueel) of null (niet te bepalen, bv. zelfgebouwd of besloten register). */
    suspend fun check(local: Map<String, List<String>>, base: (Ref) -> String = { "https://${it.registry}" }): Map<String, Boolean?> = coroutineScope {
        val slots = Semaphore(6)
        local.map { (image, have) -> async { slots.withPermit { withContext(Dispatchers.IO) {
            val ref = parse(image); val now = if (ref == null || have.isEmpty()) null else runCatching { digest(ref, base(ref)) }.getOrNull()
            image to now?.let { it !in have }
        } } } }.awaitAll().toMap()
    }
}
