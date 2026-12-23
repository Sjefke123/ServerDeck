package nl.serverhub.desktop

import nl.serverhub.ui.*
import kotlin.test.*

class TypedTextTest {
    @Test fun normalShiftedAndAltGrCharactersAreSentAsTyped() {
        assertEquals("A", typedText('A', false, false, false, false))
        assertEquals("@", typedText('@', ctrl = true, alt = true, meta = false, mac = false))   // AltGr op Windows
        assertEquals("€", typedText('€', ctrl = true, alt = true, meta = false, mac = false))
        assertEquals("|", typedText('|', ctrl = false, alt = true, meta = false, mac = true))    // Option op de Mac
    }
    @Test fun altIsMetaAndControlKeysAreNotSentTwice() {
        assertEquals("\u001Bb", typedText('b', ctrl = false, alt = true, meta = false, mac = false))
        assertNull(typedText('\u0003', true, false, false, false)); assertNull(typedText('\uFFFF', false, false, false, false)); assertNull(typedText('\n', false, false, false, false))
    }
}
