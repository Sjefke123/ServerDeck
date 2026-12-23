package nl.serverhub.desktop

import nl.serverhub.ui.*
import nl.serverhub.app.model.ServerProfile
import java.nio.file.Files
import kotlin.test.*

class StoreTest {
    private fun store() = DesktopStore(Files.createTempDirectory("sd-test").toFile())

    @Test fun secretsRoundTripAndAreNotStoredInPlainText() {
        val s = store(); s.secretPut("pw:a", "Geheim-Wachtwoord-123")
        assertEquals("Geheim-Wachtwoord-123", s.secretGet("pw:a"))
        assertFalse(s.dir.resolve("secrets.json").readText().contains("Geheim"), "wachtwoord staat leesbaar op schijf")
        s.secretPut("pw:a", null); assertNull(s.secretGet("pw:a"))
    }
    @Test fun secretsSurviveANewStoreInstance() {
        val s = store(); s.secretPut("k", "waarde"); assertEquals("waarde", DesktopStore(s.dir).secretGet("k"))
    }
    @Test fun profilesAreSavedUpdatedAndDeleted() {
        val s = store(); val p = ServerProfile(name = "Thuis", sshHost = "100.1.2.3", sshUser = "sjef")
        s.saveProfile(p); s.saveProfile(p.copy(name = "Thuisserver")); assertEquals(listOf("Thuisserver"), s.profiles().map { it.name })
        s.secretPut("pw:${p.id}", "x"); s.deleteProfile(p.id); assertTrue(s.profiles().isEmpty()); assertNull(s.secretGet("pw:${p.id}"))
    }
    @Test fun settingsAndCorruptFilesFallBackToDefaults() {
        val s = store(); assertEquals("true", s.setting("dark", "true")); s.setSetting("dark", "false"); assertEquals("false", s.setting("dark", "true"))
        s.dir.resolve("profiles.json").writeText("{kapot"); assertTrue(s.profiles().isEmpty())
    }
}
