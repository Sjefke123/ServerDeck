package nl.serverhub.app

import android.content.Context
import android.net.http.SslCertificate
import android.net.http.SslError
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import nl.serverhub.app.backup.RestorePoints
import nl.serverhub.app.browser.Certificates
import nl.serverhub.app.model.AppEntry
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.model.ThemeMode
import nl.serverhub.app.security.SecretStore
import nl.serverhub.app.update.UpdateInfo
import nl.serverhub.app.update.Updater
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Wat alleen op een echt toestel te testen is: de Android Keystore, pakketcontrole en certificaten. */
@RunWith(AndroidJUnit4::class)
class DeviceTests {
    private val ctx: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val hub: HubApp get() = ctx.hub
    private val server = ServerProfile(id = "p1", name = "Test", sshHost = "192.0.2.7", sshUser = "ik")

    @Before fun leeg() = runBlocking { hub.restorePoints.clear(); hub.store.clear(); hub.secrets.clearAll() }

    /** Alles kwijt: een herstelpunt van een lege app mag niet voor het laatste echte punt gaan. */
    @Test fun leegHerstelpuntWordtNietAangeboden() = runBlocking {
        hub.store.profiles.set(listOf(server)); hub.restorePoints.create("manual"); Thread.sleep(3); val good = hub.restorePoints.list().single()
        hub.store.profiles.set(emptyList()); hub.restorePoints.create("daily"); assertEquals(1, hub.restorePoints.list().size)
        hub.restorePoints.create("manual"); assertEquals(2, hub.restorePoints.list().size); assertEquals(good.time, hub.restorePoints.latestWithServers()?.time)
    }
    @After fun opruimen() = leeg()

    @Test fun wachtwoordStaatNooitLeesbaarOpslag() {
        hub.secrets.put(SecretStore.sshPassword("p1"), "zeer-geheim-woord"); assertEquals("zeer-geheim-woord", hub.secrets.get(SecretStore.sshPassword("p1")))
        ctx.getSharedPreferences("serverhub_secrets", 0).edit().commit()   // wachten tot alles op schijf staat
        val files = File(ctx.applicationInfo.dataDir).walk().filter { it.isFile && it.length() < 5_000_000 }.toList(); assertTrue(files.any { it.name == "serverhub_secrets.xml" })
        assertEquals(emptyList<String>(), files.filter { "zeer-geheim-woord" in read(it) }.map { it.name })
    }

    /** Een tijdelijk bestand kan net opgeruimd zijn; al het andere moet leesbaar zijn. */
    private fun read(f: File): String = try { f.readText(Charsets.ISO_8859_1) } catch (e: java.io.FileNotFoundException) { if (f.exists()) throw e; "" }

    @Test fun herstelpuntBrengtAllesTerug() = runBlocking {
        hub.store.profiles.set(listOf(server)); hub.store.apps.set(listOf(AppEntry(id = "a1", name = "Foto's", url = "http://192.0.2.7:2283", profileId = "p1"))); hub.store.settings.update { it.copy(themeMode = ThemeMode.PAPER, activeProfileId = "p1") }; hub.secrets.put(SecretStore.sshPassword("p1"), "geheim-1")
        hub.restorePoints.create("manual"); val p = hub.restorePoints.list().single()
        assertFalse("een herstelpunt is versleuteld", listOf("geheim-1", "192.0.2.7", "Foto").any { it in p.file.readText(Charsets.ISO_8859_1) })
        hub.store.profiles.set(listOf(server.copy(id = "p2", name = "Ander"))); hub.store.apps.set(emptyList()); hub.store.settings.update { it.copy(themeMode = ThemeMode.AMOLED) }; hub.secrets.clearAll()
        hub.restorePoints.restore(p)
        assertEquals("Test", hub.store.profiles.get().single().name); assertEquals("Foto's", hub.store.apps.get().single().name); assertEquals(ThemeMode.PAPER, hub.store.settings.get().themeMode); assertEquals("geheim-1", hub.secrets.get(SecretStore.sshPassword("p1")))
        assertTrue("de situatie van vóór het terugzetten is ook bewaard", hub.restorePoints.list().any { it.reason == "before-restore" })
    }

    @Test fun beschadigdHerstelpuntVerandertNiets() = runBlocking {
        hub.store.profiles.set(listOf(server)); hub.restorePoints.create("manual"); val p = hub.restorePoints.list().single(); val b = p.file.readBytes(); b[b.size / 2] = (b[b.size / 2] + 1).toByte(); p.file.writeBytes(b)
        val e = runCatching { hub.restorePoints.restore(p) }.exceptionOrNull(); assertEquals("This restore point is damaged.", e?.message); assertEquals(1, hub.store.profiles.get().size)
    }

    @Test fun oudeHerstelpuntenWordenOpgeruimd() = runBlocking {
        hub.store.profiles.set(listOf(server)); repeat(RestorePoints.KEEP + 3) { hub.restorePoints.create("daily"); Thread.sleep(3) }; hub.restorePoints.create("manual")
        assertEquals(RestorePoints.KEEP, hub.restorePoints.list().count { it.reason == "daily" }); assertEquals(1, hub.restorePoints.list().count { it.reason == "manual" })
    }

    @Test fun onleesbareWaardeBlijftBewaard() = runBlocking {
        val key = androidx.datastore.preferences.core.stringPreferencesKey("profiles"); val kept = androidx.datastore.preferences.core.stringPreferencesKey("profiles_damaged"); val ds = nl.serverhub.app.storage.dataStoreOf(ctx)
        ds.updateData { p -> p.toMutablePreferences().apply { this[key] = "[{\"id\":" } }
        assertEquals(emptyList<ServerProfile>(), hub.store.profiles.get()); hub.store.profiles.update { it + server }
        var copy: String? = null; ds.updateData { copy = it[kept]; it }; assertEquals("[{\"id\":", copy); assertEquals("Test", hub.store.profiles.get().single().name)
    }

    private val self get() = File(ctx.applicationInfo.sourceDir)
    private fun info(code: Int = BuildConfig.VERSION_CODE) = UpdateInfo(code, "x", "x", "x")
    private fun why(f: File, i: UpdateInfo = info()) = runCatching { Updater.verify(ctx, f, i) }.exceptionOrNull()?.message
    @Test fun alleenEigenUpdateWordtGeaccepteerd() {
        assertNull("de eigen app moet goedgekeurd worden", why(self))
        assertTrue(why(self, info(9999))!!.contains("another version"))
        assertTrue(why(File(InstrumentationRegistry.getInstrumentation().context.applicationInfo.sourceDir))!!.contains("different app"))
        val junk = File(ctx.cacheDir, "junk.apk").apply { writeText("geen app") }; assertTrue(why(junk)!!.contains("not a valid app"))
        // één byte veranderd: de handtekening klopt niet meer
        val b = self.readBytes(); b[b.size / 2] = (b[b.size / 2] + 1).toByte(); val broken = File(ctx.cacheDir, "broken.apk").apply { writeBytes(b) }; assertNotNull("een veranderde app moet geweigerd worden", why(broken))
    }

    @Test fun onbekendCertificaatWordtGeweigerd() = runBlocking {
        hub.store.profiles.set(listOf(server)); hub.store.settings.update { it.copy(activeProfileId = "p1") }
        @Suppress("DEPRECATION") val cert = SslCertificate("CN=nep", "CN=nep", java.util.Date(), java.util.Date(System.currentTimeMillis() + 86_400_000)); val err = SslError(SslError.SSL_UNTRUSTED, cert, "https://192.0.2.7:9443/")
        assertTrue(Certificates(hub).check("https://192.0.2.7:9443/", err) is Certificates.Verdict.Refused); assertTrue(Certificates(hub).check("https://example.org/", err) is Certificates.Verdict.Refused); assertTrue(hub.store.trustedCerts.get().isEmpty())
    }

    @Test fun allesWissenLaatNietsAchter() = runBlocking {
        hub.store.profiles.set(listOf(server)); hub.secrets.put(SecretStore.sshPassword("p1"), "weg-ermee"); hub.restorePoints.create("manual"); hub.eraseAll()
        assertTrue(hub.store.profiles.get().isEmpty()); assertNull(hub.secrets.get(SecretStore.sshPassword("p1"))); assertTrue(hub.restorePoints.list().isEmpty())
    }

    /** Een pagina die vastloopt mag de app niet meenemen. */
    @Test fun vastgelopenPaginaLaatDeAppHeel() {
        val main = InstrumentationRegistry.getInstrumentation(); lateinit var tab: nl.serverhub.app.browser.BrowserTab
        main.runOnMainSync { tab = hub.tabs.openUrl("about:blank"); hub.tabs.webViewFor(tab, ctx).loadUrl("chrome://crash") }
        val until = System.currentTimeMillis() + 30_000; while (!tab.gone && System.currentTimeMillis() < until) Thread.sleep(200)
        assertTrue("de tab hoort te melden dat de pagina gestopt is", tab.gone); assertNull(tab.webView); assertTrue(tab.error!!.contains("Open it again"))
        main.runOnMainSync { hub.tabs.retry(tab); assertFalse(tab.gone); assertNotNull(hub.tabs.webViewFor(tab, ctx)); hub.tabs.closeAll() }
    }

    /** Het schermtoetsenbord mag er niet tussen zitten: dan kunnen letters van plaats wisselen. */
    @Test fun echtToetsenbordGaatRechtstreeksNaarDeTerminal() = InstrumentationRegistry.getInstrumentation().runOnMainSync {
        val got = StringBuilder(); val v = nl.serverhub.app.ssh.TerminalInput(hub).apply { onText = { got.append(it) }; onKey = { got.append(it) } }
        val keys = android.view.KeyCharacterMap.load(android.view.KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents("echo Hi".toCharArray())
        keys.forEach { val used = v.dispatchKeyEventPreIme(it); if (!android.view.KeyEvent.isModifierKey(it.keyCode)) assertTrue("$it", used) }
        assertTrue(v.dispatchKeyEventPreIme(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER))); assertEquals("echo Hi\r", got.toString())
        assertFalse(v.dispatchKeyEventPreIme(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK)))
    }

    /** Een kopie die door de computer-app is gemaakt kent geen blokken, regels of thema van de telefoon. */
    @Test fun kopieVanDeComputerLaatHomeHeel() = runBlocking {
        hub.store.settings.update { it.copy(themeMode = nl.serverhub.app.model.ThemeMode.LIGHT) }; val blocks = hub.store.widgets.get()
        hub.applyConfig(nl.serverhub.app.backup.ConfigSnapshot(settings = nl.serverhub.app.model.AppSettings(), profiles = listOf(nl.serverhub.app.model.ServerProfile(name = "Thuis")), apps = emptyList(), widgets = emptyList(), notifRules = emptyList()))
        assertEquals("Thuis", hub.store.profiles.get().single().name); assertEquals(blocks, hub.store.widgets.get()); assertTrue(hub.store.notifRules.get().isNotEmpty())
        assertEquals(nl.serverhub.app.model.ThemeMode.LIGHT, hub.store.settings.get().themeMode); assertTrue(hub.store.settings.get().onboardingDone)
    }

    /** Met Apps als startpagina: Terug gaat naar Home, en vanaf Home uit de app. Dat bleef eerst heen en weer springen. */
    @Test fun terugVerlaatDeAppOokMetEenAndereStartpagina() {
        runBlocking { hub.store.settings.update { it.copy(startPage = "apps", onboardingDone = true) } }
        val main = InstrumentationRegistry.getInstrumentation()
        val act = main.startActivitySync(android.content.Intent(ctx, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        try {
            fun catches(): Boolean { var x = false; main.runOnMainSync { x = act.onBackPressedDispatcher.hasEnabledCallbacks() }; return x }
            fun wait(want: Boolean, what: String) { val until = System.currentTimeMillis() + 20_000; while (catches() != want && System.currentTimeMillis() < until) Thread.sleep(200); assertEquals(what, want, catches()) }
            wait(true, "op Apps gaat Terug naar Home"); main.runOnMainSync { act.onBackPressedDispatcher.onBackPressed() }; wait(false, "op Home mag niets Terug nog tegenhouden")
        } finally { main.runOnMainSync { act.finish() } }
    }

    /** Telefoons slaan een staande foto liggend op, met een aantekening. */
    @Test fun staandeFotoStaatRechtop() = runBlocking {
        val f = File(ctx.cacheDir, "proef.jpg"); f.outputStream().use { android.graphics.Bitmap.createBitmap(80, 40, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        android.media.ExifInterface(f.path).apply { setAttribute(android.media.ExifInterface.TAG_ORIENTATION, "6"); saveAttributes() }
        val b = nl.serverhub.app.files.PhotoCache.show(f, f.name, 256)!!; assertEquals(40 to 80, b.width to b.height)
        f.writeText("geen foto"); assertNull(nl.serverhub.app.files.PhotoCache.show(f, f.name, 256))
    }

    /** Metingen van de vorige server horen niet in de grafiek van de volgende. */
    @Test fun metingenBlijvenBijHunEigenServer() = runBlocking {
        val now = System.currentTimeMillis(); hub.store.metrics.set(emptyMap()); val s = { t: Long -> nl.serverhub.app.serverapi.MetricSample(t, true, 1.0, 1.0) }
        hub.monitor.recordMetric("p1", s(now)); hub.monitor.recordMetric("p2", s(now + 1)); hub.monitor.flushMetrics()
        val m = hub.store.metrics.get(); assertEquals(listOf(now), m["p1"]!!.map { it.t }); assertEquals(listOf(now + 1), m["p2"]!!.map { it.t })
    }
}
