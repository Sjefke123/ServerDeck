package nl.serverhub.desktop

import nl.serverhub.ui.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import nl.serverhub.app.backup.*
import nl.serverhub.app.model.AppSettings
import nl.serverhub.app.storage.HubJson
import java.net.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Koppelt de opslag van de computer-app aan het gedeelde sync-formaat van de telefoon. */
class DesktopSyncDevice(private val store: DesktopStore) : SyncDevice {
    private fun isLocalKey(keyId: String) = keyId.isNotBlank() && store.secretGet("ssh_key:$keyId") == null
    override suspend fun collect(): ConfigSnapshot {
        val ps = store.profiles()
        val secrets = HashMap<String, String>()
        ps.forEach { p ->
            store.secretGet("pw:${p.id}")?.takeIf { !isLocalKey(p.sshKeyId) }?.let { secrets["ssh_pw:${p.id}"] = it }
            if (p.sshKeyId.isNotBlank()) listOf("ssh_key:", "ssh_kp:").forEach { k -> store.secretGet(k + p.sshKeyId)?.let { secrets[k + p.sshKeyId] = it } }
        }
        // een sleutelbestand bestaat alleen op deze computer; het pad heeft elders geen betekenis
        return ConfigSnapshot(settings = AppSettings(), profiles = ps.map { if (isLocalKey(it.sshKeyId)) it.copy(sshKeyId = "") else it }, apps = ps.flatMap { store.apps(it.id) },
            widgets = emptyList(), notifRules = emptyList(), knownHosts = store.knownHosts(), secrets = secrets)
    }
    override suspend fun apply(snap: ConfigSnapshot) {
        val local = store.profiles().associateBy { it.id }
        val keep = snap.profiles.map { it.id }.toSet()
        local.keys.filter { it !in keep }.forEach { store.deleteProfile(it) }
        store.setProfiles(snap.profiles.map { p -> val mine = local[p.id]?.sshKeyId.orEmpty(); if (p.sshKeyId.isBlank() && isLocalKey(mine)) p.copy(sshKeyId = mine) else p })
        snap.profiles.forEach { p -> store.saveApps(p.id, snap.apps.filter { it.profileId == p.id }) }
        store.setKnownHosts(snap.knownHosts)
        snap.secrets.forEach { (k, v) -> when { k.startsWith("ssh_pw:") -> store.secretPut("pw:" + k.removePrefix("ssh_pw:"), v); k.startsWith("ssh_key:") || k.startsWith("ssh_kp:") -> store.secretPut(k, v) } }
    }
    /** Widgets, instellingen, meldingen en overige geheimen van de telefoon blijven behouden. */
    override fun mergeForUpload(mine: ConfigSnapshot, remote: ConfigSnapshot?): ConfigSnapshot {
        val now = System.currentTimeMillis(); if (remote == null) return mine.copy(createdAt = now)
        val ids = mine.profiles.map { it.id }.toSet(); val removed = remote.profiles.map { it.id }.filter { it !in ids }.toSet()
        val secrets = remote.secrets.filterKeys { k -> k.substringAfter(':') !in removed } + mine.secrets
        return remote.copy(createdAt = now, profiles = mine.profiles, apps = mine.apps, knownHosts = mine.knownHosts, secrets = secrets)
    }
    override fun getState(key: String) = store.secretGet(key)
    override fun putState(key: String, value: String?) = store.secretPut(key, value)
}

/** OAuth voor computer-apps: systeembrowser, terugkeer op 127.0.0.1 en PKCE. */
class GoogleAuth(private val store: DesktopStore, private val tokenUrl: String = "https://oauth2.googleapis.com/token", private val open: (URI) -> Unit = { if (!openUrl(it.toString())) error("Could not open your browser.") }) {
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun random(n: Int) = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(n).also(SecureRandom()::nextBytes))
    private fun post(params: Map<String, String>): JsonObject {
        val c = URL(tokenUrl).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 20_000; c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        c.outputStream.use { it.write(params.entries.joinToString("&") { (k, v) -> "$k=${enc(v)}" }.toByteArray()) }
        val ok = c.responseCode in 200..299
        val o = HubJson.parseToJsonElement((if (ok) c.inputStream else c.errorStream).use { String(it.readBytes()) }).jsonObject
        if (!ok) { val err = o["error"]?.jsonPrimitive?.content; if (err == "invalid_grant") store.secretPut(REFRESH, null); throw IllegalStateException(if (err == "invalid_grant") "Your Google sign-in has expired. Sign in again." else "Google sign-in failed: ${o["error_description"]?.jsonPrimitive?.content ?: err}") }
        return o
    }
    private fun client() = mapOf("client_id" to (store.secretGet(ID) ?: error("Google sign-in is not set up yet.")), "client_secret" to store.secretGet(SECRET).orEmpty())
    val signedIn get() = store.secretGet(REFRESH) != null

    suspend fun signIn() = withContext(Dispatchers.IO) {
        val verifier = random(48); val state = random(24); val code = CompletableDeferred<String>()
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/") { x ->
            val q = x.requestURI.rawQuery.orEmpty().split('&').filter { '=' in it }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            val good = q["state"] == state && q["code"] != null
            val body = (if (good) "ServerDeck is connected. You can close this tab." else "Sign-in was not completed. Go back to ServerDeck.").toByteArray()
            x.responseHeaders.add("Content-Type", "text/plain; charset=utf-8"); x.sendResponseHeaders(if (good) 200 else 400, body.size.toLong()); x.responseBody.use { it.write(body) }
            if (good) code.complete(q["code"]!!) else if (q["state"] == state) code.completeExceptionally(IllegalStateException("Google sign-in was cancelled."))
        }
        server.start()
        try {
            val redirect = "http://127.0.0.1:${server.address.port}"
            open(URI("https://accounts.google.com/o/oauth2/v2/auth?client_id=${enc(client()["client_id"]!!)}&redirect_uri=${enc(redirect)}&response_type=code&scope=${enc(DriveApi.SCOPE)}&code_challenge=$challenge&code_challenge_method=S256&state=$state&access_type=offline&prompt=consent"))
            val c = withTimeoutOrNull(300_000) { code.await() } ?: error("Google sign-in took too long. Try again.")
            val r = post(client() + mapOf("code" to c, "code_verifier" to verifier, "grant_type" to "authorization_code", "redirect_uri" to redirect))
            store.secretPut(REFRESH, r["refresh_token"]?.jsonPrimitive?.content ?: error("Google gave no lasting access. Try again."))
        } finally { server.stop(1) }
    }
    suspend fun token(): String = withContext(Dispatchers.IO) { post(client() + mapOf("refresh_token" to (store.secretGet(REFRESH) ?: error("Sign in to Google first.")), "grant_type" to "refresh_token"))["access_token"]!!.jsonPrimitive.content }
    companion object { const val ID = "gsync_client_id"; const val SECRET = "gsync_client_secret"; const val REFRESH = "gsync_refresh" }
}

/** Eén koppeling voor de hele app, zodat het scherm en de achtergrond nooit tegelijk bezig zijn. */
class DesktopGoogle(store: DesktopStore) {
    val auth = GoogleAuth(store); val engine = SyncEngine(DesktopSyncDevice(store))
    /** Bewaart wijzigingen van deze computer. Zet nooit ongevraagd iets terug terwijl je werkt; geeft dan een zin om te tonen. */
    suspend fun background(): String? {
        if (!auth.signedIn) return null
        return when (engine.sync(auth.token(), allowRestore = false)) {
            SyncResult.NEWER -> "Your Google account has newer servers or apps. Open Settings and choose Sync now."
            SyncResult.CONFLICT -> "This computer and your Google account contain different data. Open Settings to choose which to keep."
            else -> null
        }
    }
}

@Composable
fun GooglePanel(app: AppState, onRestored: () -> Unit) {
    val store = app.store; val auth = app.google.auth; val engine = app.google.engine; val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(auth.signedIn) }; var ask by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; var msg by remember { mutableStateOf<String?>(null) }; var bad by remember { mutableStateOf(false) }; var conflict by remember { mutableStateOf(false) }
    fun run(choice: SyncChoice, login: Boolean = false) {
        busy = true; bad = false
        scope.launch {
            try {
                if (login) auth.signIn()
                val r = engine.sync(auth.token(), choice); on = true
                conflict = r == SyncResult.CONFLICT; if (r == SyncResult.RESTORED) onRestored()
                msg = when (r) { SyncResult.RESTORED -> "Your servers and apps were restored from Google."; SyncResult.UPLOADED -> "Saved to your Google account."; SyncResult.UP_TO_DATE -> "Everything is up to date."; else -> null }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { msg = friendly(e); bad = true; on = auth.signedIn }
            busy = false
        }
    }
    LaunchedEffect(Unit) { if (on) run(SyncChoice.AUTO) }
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CloudSync, null, Modifier.size(26.dp), tint = deck.accent); Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) { Title("Google account"); Small(if (busy) (if (on) "Syncing…" else "Finish signing in in your browser…") else msg ?: if (on) "Your servers, apps and passwords are kept in sync, encrypted with your own sync password." else "Sign in to use the same servers and apps on your phone and computer.", color = if (bad && !busy) deck.bad else deck.muted) }
            Spacer(Modifier.width(12.dp))
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else if (!on) OutlineButton("Sign in", Icons.Rounded.Login) { ask = true }
            else { OutlineButton("Sync now", Icons.Rounded.Sync) { run(SyncChoice.AUTO) }; Spacer(Modifier.width(8.dp)); GhostButton("Sign out") { engine.forget(); store.secretPut(GoogleAuth.REFRESH, null); on = false; msg = "Signed out on this computer." } }
        }
    }
    if (ask) {
        var id by remember { mutableStateOf(store.secretGet(GoogleAuth.ID).orEmpty()) }; var sec by remember { mutableStateOf(store.secretGet(GoogleAuth.SECRET).orEmpty()) }; var p by remember { mutableStateOf("") }; val setup = remember { store.secretGet(GoogleAuth.ID) == null }
        DeckDialog("Sign in with Google", { ask = false }, buttons = { OutlineButton("Cancel") { ask = false }; PrimaryButton("Continue", enabled = p.length >= 8 && id.isNotBlank()) { store.secretPut(GoogleAuth.ID, id.trim()); store.secretPut(GoogleAuth.SECRET, sec.trim()); store.secretPut(SyncEngine.PASSWORD, p); ask = false; run(SyncChoice.AUTO, login = true) } }) {
            if (setup) { Muted("Google requires a one-time setup of your own (free) client ID. The guide shows every step."); GhostButton("Open the guide", Icons.Rounded.OpenInNew) { openUrl("https://github.com/Sjefke123/ServerDeck/blob/main/docs/GOOGLE.md") }; Field("Client ID", id, { id = it }); Field("Client secret", sec, { sec = it }, secret = true) }
            Field("Sync password", p, { p = it }, secret = true, hint = "At least 8 characters. Use the same one on your phone. It cannot be recovered.")
        }
    }
    if (conflict) DeckDialog("Which data do you want to keep?", {}, buttons = { OutlineButton("Use this computer") { conflict = false; run(SyncChoice.USE_DEVICE) }; PrimaryButton("Use Google") { conflict = false; run(SyncChoice.USE_GOOGLE) } }) { Muted("This computer and your Google account contain different data. The one you do not choose is replaced.") }
}
