package nl.serverhub.app.serverapi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.serverhub.app.storage.HubJson
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Client voor de SERVER HUB API (server/ in deze repo). Alle aanroepen zijn suspend en gooien [ApiException]. */
class HubApi(baseUrl: String, private val token: String, val http: OkHttpClient, private val json: Json = HubJson) : HubBackend {
    val base: String = baseUrl.trimEnd('/')
    private val JSON = "application/json".toMediaType()

    private fun req(path: String) = Request.Builder().url(base + path).header("Authorization", "Bearer $token").header("User-Agent", "ServerHub-Android")

    private suspend fun exec(r: Request): String = withContext(Dispatchers.IO) {
        try {
            http.newCall(r).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw ApiException(resp.code, errorFor(resp.code, body))
                body
            }
        } catch (e: ApiException) { throw e }
        catch (e: UnknownHostException) { throw ApiException(-1, "Host niet gevonden (${e.message}). Controleer het serveradres.") }
        catch (e: ConnectException) { throw ApiException(-1, "Verbinding geweigerd of server onbereikbaar. Draait de SERVER HUB API en klopt de poort?") }
        catch (e: SocketTimeoutException) { throw ApiException(-1, "Time-out: de server reageert niet (firewall/VPN/Tailscale actief?).") }
        catch (e: SSLException) { throw ApiException(-1, "TLS-fout: ${e.message}. Certificaat niet vertrouwd; controleer HTTPS of keur de vingerafdruk goed.") }
        catch (e: IOException) { throw ApiException(-1, "Netwerkfout: ${e.message}") }
    }

    private fun errorFor(code: Int, body: String): String = when (code) {
        401 -> "Niet geautoriseerd: token ongeldig of verlopen."
        403 -> "Geen toestemming voor deze actie (server-side beperkt)."
        404 -> "Niet gevonden op de server."
        else -> runCatching { json.parseToJsonElement(body).let { (it as? kotlinx.serialization.json.JsonObject)?.get("detail")?.toString()?.trim('"') } }.getOrNull()
            ?: "Serverfout $code"
    }

    private suspend fun <T> get(path: String, s: KSerializer<T>): T = json.decodeFromString(s, exec(req(path).get().build()))
    private suspend fun <T> post(path: String, s: KSerializer<T>, body: String = "{}"): T =
        json.decodeFromString(s, exec(req(path).post(body.toRequestBody(JSON)).build()))

    suspend fun health(): Health = withContext(Dispatchers.IO) {
        // /api/health is publiek; niet-authenticerend zodat we ook "bereikbaar maar token fout" kunnen onderscheiden
        val r = Request.Builder().url("$base/api/health").get().build()
        try { http.newCall(r).execute().use { json.decodeFromString(Health.serializer(), it.body?.string().orEmpty()) } }
        catch (e: Exception) { throw ApiException(-1, e.message ?: "onbereikbaar") }
    }

    override suspend fun system() = get("/api/system", SystemInfo.serializer())
    override suspend fun processes(limit: Int) = get("/api/processes?limit=$limit", ListSerializer(ProcInfo.serializer()))
    override suspend fun services() = get("/api/services", ListSerializer(ServiceInfo.serializer()))
    override suspend fun serviceAction(name: String, action: String) = post("/api/services/${enc(name)}/$action", ActionResult.serializer())
    override suspend fun serviceLogs(name: String, lines: Int) = get("/api/services/${enc(name)}/logs?lines=$lines", LogsResult.serializer())

    override suspend fun docker() = get("/api/docker", DockerOverview.serializer())
    override suspend fun dockerAction(id: String, action: String) = post("/api/docker/containers/${enc(id)}/$action", ActionResult.serializer())
    override suspend fun dockerLogs(id: String, lines: Int) = get("/api/docker/containers/${enc(id)}/logs?lines=$lines", LogsResult.serializer())
    override suspend fun dockerInspect(id: String) = get("/api/docker/containers/${enc(id)}/inspect", InspectResult.serializer())
    override suspend fun dockerImages() = get("/api/docker/images", ListSerializer(ImageInfo.serializer()))
    override suspend fun dockerVolumes() = get("/api/docker/volumes", ListSerializer(VolumeInfo.serializer()))

    override suspend fun power(action: String, confirm: String) = post("/api/power/$action", ActionResult.serializer(), buildJsonObject { put("confirm", confirm) }.toString())
    override suspend fun updates() = get("/api/updates", UpdatesInfo.serializer())
    override suspend fun discover() = get("/api/discover", DiscoverResult.serializer())
    override suspend fun audit(limit: Int) = get("/api/audit?limit=$limit", ListSerializer(AuditEntry.serializer()))

    override suspend fun backups() = get("/api/backups", BackupOverview.serializer())
    override suspend fun runBackup() = post("/api/backups/run", ActionResult.serializer())

    // --- Bestanden ---
    override suspend fun fileRoots() = get("/api/files/roots", ListSerializer(FileRoot.serializer()))
    override suspend fun list(root: String, path: String) = get("/api/files/list?root=${enc(root)}&path=${enc(path)}", FileListing.serializer())
    override suspend fun search(root: String, path: String, q: String) = get("/api/files/search?root=${enc(root)}&path=${enc(path)}&q=${enc(q)}", ListSerializer(FileEntry.serializer()))
    override suspend fun mkdir(root: String, path: String) = post("/api/files/mkdir", ActionResult.serializer(), op(root, path))
    override suspend fun delete(root: String, path: String) = post("/api/files/delete", ActionResult.serializer(), op(root, path))
    override suspend fun rename(root: String, path: String, newName: String) = post("/api/files/rename", ActionResult.serializer(), op(root, path, "new_name" to newName))
    override suspend fun copy(root: String, path: String, destDir: String) = post("/api/files/copy", ActionResult.serializer(), op(root, path, "dest" to destDir))
    override suspend fun move(root: String, path: String, destDir: String) = post("/api/files/move", ActionResult.serializer(), op(root, path, "dest" to destDir))

    private fun op(root: String, path: String, vararg extra: Pair<String, String>): String =
        buildJsonObject { put("root", root); put("path", path); extra.forEach { (k, v) -> put(k, v) } }.toString()

    override suspend fun download(root: String, path: String, out: File): Long = withContext(Dispatchers.IO) {
        val r = req("/api/files/download?root=${enc(root)}&path=${enc(path)}").get().build()
        http.newCall(r).execute().use { resp ->
            if (!resp.isSuccessful) throw ApiException(resp.code, errorFor(resp.code, resp.body?.string().orEmpty()))
            resp.body!!.byteStream().use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        }
        out.length()
    }

    override suspend fun upload(root: String, dir: String, fileName: String, file: File): ActionResult {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("root", root).addFormDataPart("path", dir)
            .addFormDataPart("file", fileName, file.asRequestBody("application/octet-stream".toMediaType())).build()
        return json.decodeFromString(ActionResult.serializer(), exec(req("/api/files/upload").post(body).build()))
    }

    /** WebSocket voor realtime metrics. Token gaat in het eerste bericht, niet in de URL. */
    fun openMetrics(listener: (SystemInfo) -> Unit, onEnd: (String?) -> Unit): WebSocket {
        val wsUrl = base.replaceFirst("http", "ws") + "/ws/metrics"
        return http.newWebSocket(Request.Builder().url(wsUrl).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(buildJsonObject { put("token", token) }.toString()) }
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { json.decodeFromString(WsMessage.serializer(), text) }.getOrNull()?.data?.let(listener)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = onEnd(t.message)
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = onEnd(reason.ifBlank { null })
        })
    }

    private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")
}
