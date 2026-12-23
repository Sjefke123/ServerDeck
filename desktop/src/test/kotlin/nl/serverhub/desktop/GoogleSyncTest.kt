package nl.serverhub.desktop

import nl.serverhub.ui.*
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import nl.serverhub.app.backup.*
import nl.serverhub.app.model.*
import java.net.*
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.*

/** Nagebootste Google Drive + token-endpoint op localhost. */
class FakeGoogle : AutoCloseable {
    var content: String? = null; val seen = ArrayList<String>(); var tokenBody = ""
    private val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val url get() = "http://127.0.0.1:${s.address.port}"
    private fun md5() = MessageDigest.getInstance("MD5").digest(content!!.toByteArray()).joinToString("") { "%02x".format(it) }
    init {
        s.createContext("/") { x ->
            val body = String(x.requestBody.readBytes()); val p = x.requestURI.path; val q = x.requestURI.rawQuery.orEmpty(); seen += "${x.requestMethod} $p"
            var code = 200
            val out = when {
                p == "/token" -> { tokenBody = body; "{\"access_token\":\"T\",\"refresh_token\":\"R\"}" }
                x.requestHeaders.getFirst("Authorization") != "Bearer T" -> { code = 401; "{\"error\":{\"message\":\"Invalid Credentials\"}}" }
                p == "/drive/v3/files" -> { assertTrue(q.contains("spaces=appDataFolder")); if (content == null) "{\"files\":[]}" else "{\"files\":[{\"id\":\"f1\",\"md5Checksum\":\"${md5()}\"}]}" }
                p == "/drive/v3/files/f1" -> content!!
                p == "/upload/drive/v3/files" -> { assertTrue(body.contains("appDataFolder")); content = body.substringAfter("octet-stream\r\n\r\n").substringBefore("\r\n--"); "{\"id\":\"f1\",\"md5Checksum\":\"${md5()}\"}" }
                p == "/upload/drive/v3/files/f1" -> { assertEquals("PATCH", x.requestHeaders.getFirst("X-HTTP-Method-Override")); content = body; "{\"id\":\"f1\",\"md5Checksum\":\"${md5()}\"}" }
                else -> { code = 404; "{}" }
            }.toByteArray()
            x.sendResponseHeaders(code, out.size.toLong()); x.responseBody.use { it.write(out) }
        }
        s.start()
    }
    override fun close() = s.stop(0)
}

class GoogleSyncTest {
    private fun store() = DesktopStore(Files.createTempDirectory("sd-sync").toFile())
    private fun engine(st: DesktopStore, g: FakeGoogle, pw: String = "sync-wachtwoord") = SyncEngine(DesktopSyncDevice(st), DriveApi(g.url)).also { st.secretPut(SyncEngine.PASSWORD, pw) }
    private val p = ServerProfile(id = "p1", name = "Thuis", sshHost = "100.1.2.3", sshUser = "sjef")

    @Test fun newDeviceGetsEverythingBackAndDriveSeesOnlyCiphertext() = runBlocking {
        FakeGoogle().use { g ->
            val a = store(); a.saveProfile(p); a.secretPut("pw:p1", "Geheim123"); a.saveApps("p1", listOf(AppEntry(profileId = "p1", name = "Immich", url = "http://x:2283")))
            assertEquals(SyncResult.UPLOADED, engine(a, g).sync("T")); assertFalse(g.content!!.contains("Geheim123") || g.content!!.contains("100.1.2.3"))
            assertEquals(SyncResult.UP_TO_DATE, SyncEngine(DesktopSyncDevice(a), DriveApi(g.url)).sync("T"))
            val b = store(); assertEquals(SyncResult.RESTORED, engine(b, g).sync("T"))
            assertEquals(listOf(p), b.profiles()); assertEquals("Geheim123", b.secretGet("pw:p1")); assertEquals("Immich", b.apps("p1").single().name)
            assertEquals(SyncResult.UP_TO_DATE, SyncEngine(DesktopSyncDevice(b), DriveApi(g.url)).sync("T"))
            // wijziging op b komt aan op a
            b.saveProfile(p.copy(name = "Thuisserver")); assertEquals(SyncResult.UPLOADED, SyncEngine(DesktopSyncDevice(b), DriveApi(g.url)).sync("T"))
            val before = a.profiles(); assertEquals(SyncResult.NEWER, SyncEngine(DesktopSyncDevice(a), DriveApi(g.url)).sync("T", allowRestore = false)); assertEquals(before, a.profiles(), "op de achtergrond nooit iets vervangen")
            assertEquals(SyncResult.RESTORED, SyncEngine(DesktopSyncDevice(a), DriveApi(g.url)).sync("T")); assertEquals("Thuisserver", a.profiles().single().name)
        }
    }
    @Test fun wrongPasswordNeverOverwritesTheSavedData() = runBlocking<Unit> {
        FakeGoogle().use { g ->
            val a = store(); a.saveProfile(p); engine(a, g).sync("T"); val before = g.content
            val b = store(); b.saveProfile(p.copy(id = "x")); val e = engine(b, g, "ander-wachtwoord")
            assertEquals(SyncResult.CONFLICT, e.sync("T"))
            assertFailsWith<IllegalArgumentException> { e.sync("T", SyncChoice.USE_DEVICE) }; assertFailsWith<IllegalArgumentException> { e.sync("T", SyncChoice.USE_GOOGLE) }
            assertEquals(before, g.content); assertEquals("x", b.profiles().single().id)
        }
    }
    @Test fun phoneOnlyDataSurvivesAComputerUpload() = runBlocking {
        FakeGoogle().use { g ->
            val phone = ConfigSnapshot(settings = AppSettings(accentHex = "00FF88"), profiles = listOf(p.copy(sshKeyId = "k1")), apps = emptyList(), widgets = listOf(WidgetConfig(WidgetType.CPU)), notifRules = emptyList(), secrets = mapOf("ssh_key:k1" to "PRIVATE", "hub_token:p1" to "tok"))
            g.content = SnapshotCodec.encode(phone, "sync-wachtwoord".toCharArray())
            val c = store(); val e = engine(c, g); assertEquals(SyncResult.RESTORED, e.sync("T")); assertEquals("PRIVATE", c.secretGet("ssh_key:k1"))
            c.saveProfile(c.profiles().single().copy(name = "Nieuw")); assertEquals(SyncResult.UPLOADED, e.sync("T"))
            val r = SnapshotCodec.decode(g.content!!, "sync-wachtwoord".toCharArray())
            assertEquals("Nieuw", r.profiles.single().name); assertEquals("00FF88", r.settings.accentHex); assertEquals(1, r.widgets.size); assertEquals("tok", r.secrets["hub_token:p1"]); assertEquals("PRIVATE", r.secrets["ssh_key:k1"])
        }
    }
    @Test fun changesOnBothSidesOrAWipedDeviceAskFirst() {
        assertEquals(SyncResult.CONFLICT, SyncEngine.decide("m2", "m1", "h2", "h1", false)); assertEquals(SyncResult.CONFLICT, SyncEngine.decide("m1", null, "h", null, false))
        assertEquals(SyncResult.CONFLICT, SyncEngine.decide("m1", "m1", "leeg", "h1", true)); assertEquals(SyncResult.RESTORED, SyncEngine.decide("m1", null, "h", null, true))
        assertEquals(SyncResult.UP_TO_DATE, SyncEngine.decide(null, null, "h", null, true))
    }
    @Test fun signInUsesPkceAndRejectsAForgedState() = runBlocking {
        FakeGoogle().use { g ->
            val s = store(); s.secretPut(GoogleAuth.ID, "cid"); s.secretPut(GoogleAuth.SECRET, "sec")
            var forged = 0
            val auth = GoogleAuth(s, g.url + "/token") { uri ->
                val q = uri.rawQuery.split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
                assertEquals("S256", q["code_challenge_method"]); assertEquals(DriveApi.SCOPE, q["scope"])
                Thread {
                    forged = (URL(q["redirect_uri"] + "/?code=evil&state=fout").openConnection() as HttpURLConnection).responseCode
                    (URL(q["redirect_uri"] + "/?code=goed&state=${q["state"]}").openConnection() as HttpURLConnection).responseCode
                }.start()
            }
            auth.signIn(); assertEquals(400, forged); assertTrue(auth.signedIn); assertTrue(g.tokenBody.contains("code=goed") && g.tokenBody.contains("code_verifier=")); assertEquals("T", auth.token())
        }
    }
    @Test fun expiredTokenGivesAReadableError() = runBlocking<Unit> {
        FakeGoogle().use { g -> val e = assertFailsWith<DriveException> { engine(store(), g).sync("verlopen") }; assertEquals(401, e.code); assertTrue(e.message!!.contains("Invalid Credentials")) }
    }
}
