package nl.serverhub.app.backup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import nl.serverhub.app.storage.HubJson
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

data class RemoteFile(val id: String, val md5: String)
class DriveException(val code: Int, message: String) : Exception(message)

/**
 * Eén bestand in de verborgen app-map (appDataFolder) van de Google Drive van de gebruiker.
 * De scope drive.appdata geeft geen toegang tot andere bestanden in Drive.
 */
class DriveApi(private val base: String = "https://www.googleapis.com") {
    companion object { const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"; const val FILE = "serverdeck.sync"; private const val FIELDS = "id,md5Checksum" }

    private fun call(token: String, method: String, path: String, type: String? = null, body: String? = null): String {
        val c = URL(base + path).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 20_000
            // HttpURLConnection kent geen PATCH; Google accepteert deze header
            c.requestMethod = if (method == "PATCH") "POST" else method
            if (method == "PATCH") c.setRequestProperty("X-HTTP-Method-Override", "PATCH")
            c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", type); c.outputStream.use { it.write(body.toByteArray()) } }
            val code = c.responseCode
            if (code !in 200..299) {
                val err = c.errorStream?.use { String(it.readBytes()) }.orEmpty()
                val msg = runCatching { HubJson.parseToJsonElement(err).jsonObject["error"]!!.jsonObject["message"]!!.jsonPrimitive.content }.getOrNull()
                throw DriveException(code, "Google Drive: ${msg ?: "error $code"}")
            }
            return c.inputStream.use { String(it.readBytes()) }
        } finally { c.disconnect() }
    }
    private fun file(o: JsonObject) = RemoteFile(o["id"]!!.jsonPrimitive.content, o["md5Checksum"]?.jsonPrimitive?.content.orEmpty())

    suspend fun find(token: String): RemoteFile? = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode("name='$FILE' and trashed=false", "UTF-8")
        val r = call(token, "GET", "/drive/v3/files?spaces=appDataFolder&orderBy=${URLEncoder.encode("modifiedTime desc", "UTF-8")}&pageSize=1&fields=files($FIELDS)&q=$q")
        HubJson.parseToJsonElement(r).jsonObject["files"]?.jsonArray?.firstOrNull()?.jsonObject?.let(::file)
    }
    suspend fun read(token: String, id: String): String = withContext(Dispatchers.IO) { call(token, "GET", "/drive/v3/files/$id?alt=media") }
    suspend fun write(token: String, id: String?, content: String): RemoteFile = withContext(Dispatchers.IO) {
        val r = if (id != null) call(token, "PATCH", "/upload/drive/v3/files/$id?uploadType=media&fields=$FIELDS", "application/octet-stream", content)
        else {
            val b = "serverdeck-boundary-7f3a"
            call(token, "POST", "/upload/drive/v3/files?uploadType=multipart&fields=$FIELDS", "multipart/related; boundary=$b",
                "--$b\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n{\"name\":\"$FILE\",\"parents\":[\"appDataFolder\"]}\r\n--$b\r\nContent-Type: application/octet-stream\r\n\r\n$content\r\n--$b--\r\n")
        }
        file(HubJson.parseToJsonElement(r).jsonObject)
    }
    suspend fun delete(token: String, id: String) { withContext(Dispatchers.IO) { call(token, "DELETE", "/drive/v3/files/$id") } }
}

/** Wat het synchroniseren van het apparaat nodig heeft (Android en desktop vullen dit elk zelf in). */
interface SyncDevice {
    suspend fun collect(): ConfigSnapshot
    suspend fun apply(snap: ConfigSnapshot)
    /** Behoudt gegevens die dit apparaat niet kent (de computer heeft bv. geen widgets). */
    fun mergeForUpload(mine: ConfigSnapshot, remote: ConfigSnapshot?): ConfigSnapshot = mine
    fun getState(key: String): String?
    fun putState(key: String, value: String?)
}

/** NEWER: in Google staat iets nieuwers, maar het is op verzoek niet teruggezet. */
enum class SyncResult { UP_TO_DATE, UPLOADED, RESTORED, CONFLICT, NEWER }
enum class SyncChoice { AUTO, USE_GOOGLE, USE_DEVICE }

class SyncEngine(private val device: SyncDevice, private val drive: DriveApi = DriveApi()) {
    companion object {
        const val PASSWORD = "gsync_password"; const val MD5 = "gsync_md5"; const val HASH = "gsync_hash"; const val TIME = "gsync_time"

        /** Vingerafdruk van de inhoud, zonder velden die vanzelf veranderen. */
        fun hash(s: ConfigSnapshot): String {
            val n = s.copy(createdAt = 0, apps = s.apps.map { it.copy(lastOpened = 0) }, secrets = s.secrets.toSortedMap())
            return MessageDigest.getInstance("SHA-256").digest(HubJson.encodeToString(ConfigSnapshot.serializer(), n).toByteArray()).joinToString("") { "%02x".format(it) }
        }

        /** Beslist zonder iets te doen. Bij twijfel altijd CONFLICT: nooit ongevraagd gegevens overschrijven. */
        fun decide(remoteMd5: String?, lastMd5: String?, localHash: String, lastHash: String?, localEmpty: Boolean): SyncResult {
            val localChanged = localHash != lastHash
            return when {
                remoteMd5 == null -> if (localEmpty) SyncResult.UP_TO_DATE else SyncResult.UPLOADED
                lastMd5 == null || lastHash == null -> if (localEmpty) SyncResult.RESTORED else SyncResult.CONFLICT
                localEmpty && localChanged -> SyncResult.CONFLICT          // alles lokaal weg: niet ook in Google wissen
                remoteMd5 == lastMd5 -> if (localChanged) SyncResult.UPLOADED else SyncResult.UP_TO_DATE
                else -> if (localChanged) SyncResult.CONFLICT else SyncResult.RESTORED
            }
        }
    }
    private val mutex = Mutex()

    /** [allowRestore] = false: alleen uploaden (bv. terwijl schermen de gegevens in gebruik hebben). */
    suspend fun sync(token: String, choice: SyncChoice = SyncChoice.AUTO, allowRestore: Boolean = true): SyncResult = mutex.withLock {
        val pass = device.getState(PASSWORD)?.toCharArray() ?: throw IllegalStateException("Set a sync password first.")
        val remote = drive.find(token); val mine = device.collect(); val h = hash(mine)
        val action = when (choice) {
            SyncChoice.AUTO -> decide(remote?.md5, device.getState(MD5), h, device.getState(HASH), mine.profiles.isEmpty())
            SyncChoice.USE_GOOGLE -> if (remote == null) SyncResult.UP_TO_DATE else SyncResult.RESTORED
            SyncChoice.USE_DEVICE -> SyncResult.UPLOADED
        }
        when (action) {
            SyncResult.UPLOADED -> {
                // Eerst het bestaande bestand kunnen openen: een verkeerd sync-wachtwoord mag de opgeslagen gegevens nooit overschrijven.
                val old = remote?.let { SnapshotCodec.decode(drive.read(token, it.id), pass) }
                val w = drive.write(token, remote?.id, SnapshotCodec.encode(device.mergeForUpload(mine, old), pass)); done(w.md5, h)
            }
            SyncResult.RESTORED -> {
                if (!allowRestore) return@withLock SyncResult.NEWER
                device.apply(SnapshotCodec.decode(drive.read(token, remote!!.id), pass)); done(remote.md5, hash(device.collect()))
            }
            else -> {}
        }
        action
    }
    private fun done(md5: String, hash: String) { device.putState(MD5, md5); device.putState(HASH, hash); device.putState(TIME, System.currentTimeMillis().toString()) }
    fun forget() { listOf(PASSWORD, MD5, HASH, TIME).forEach { device.putState(it, null) } }
}
