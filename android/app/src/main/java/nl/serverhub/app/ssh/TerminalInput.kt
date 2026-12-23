package nl.serverhub.app.ssh

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager

/**
 * Vangt het toetsenbord op en geeft elk teken direct door. Er is bewust geen tekstveld: wat al verstuurd is staat op de server,
 * en een tekstveld dat daarmee gelijk moet blijven raakt bij snel typen letters kwijt of verdubbelt ze.
 */
@SuppressLint("ViewConstructor")
class TerminalInput(ctx: Context) : View(ctx) {
    /** Getypte tekst. */
    var onText: (String) -> Unit = {}
    /** Stuurtoets, al vertaald naar de reeks voor de terminal. */
    var onKey: (String) -> Unit = {}
    var onCopy: () -> Unit = {}
    var onPaste: () -> Unit = {}
    var appCursorKeys: () -> Boolean = { false }
    private var accent = 0

    init { isFocusable = true; isFocusableInTouchMode = true; defaultFocusHighlightEnabled = false; importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO; contentDescription = "Terminal keyboard input" }

    private val ime get() = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    fun showKeyboard() { requestFocus(); ime.showSoftInput(this, 0) }
    fun hideKeyboard() { ime.hideSoftInputFromWindow(windowToken, 0) }

    override fun onCheckIsTextEditor() = true
    override fun onCreateInputConnection(info: EditorInfo): InputConnection {
        // "zichtbaar wachtwoord" zet woordvoorspelling en autocorrectie ook uit bij toetsenborden die de andere vlag negeren
        info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        info.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_NONE
        info.initialSelStart = 0; info.initialSelEnd = 0
        return Typed()
    }

    private inner class Typed : BaseInputConnection(this, false) {
        private val typed = ComposedText({ text -> onText(text) }, { n -> repeat(n) { onKey(Keys.BACKSPACE) } })
        override fun setComposingText(text: CharSequence, pos: Int): Boolean { typed.compose(text.toString()); return true }
        override fun commitText(text: CharSequence, pos: Int): Boolean { typed.commit(text.toString()); return true }
        override fun finishComposingText(): Boolean { typed.finish(); return true }
        override fun setComposingRegion(start: Int, end: Int) = true
        override fun deleteSurroundingText(before: Int, after: Int): Boolean { repeat(before) { onKey(Keys.BACKSPACE) }; repeat(after) { onKey(Keys.DEL) }; return true }
        override fun deleteSurroundingTextInCodePoints(before: Int, after: Int) = deleteSurroundingText(before, after)
        override fun performEditorAction(action: Int): Boolean { onKey(Keys.ENTER); return true }
        override fun performContextMenuAction(id: Int): Boolean { if (id == android.R.id.paste) onPaste(); return true }
        override fun sendKeyEvent(e: KeyEvent): Boolean = dispatchKeyEvent(e)
    }

    /**
     * Toetsen van een echt toetsenbord (USB, bluetooth) verwerken we zelf, voordat het schermtoetsenbord ze krijgt. Dat geeft een letter
     * soms pas terug als de volgende er al staan: "echo" kwam dan aan als "choe".
     */
    override fun onKeyPreIme(code: Int, e: KeyEvent): Boolean = when {
        e.isSystem -> super.onKeyPreIme(code, e)
        e.action == KeyEvent.ACTION_DOWN && onKeyDown(code, e) -> { held += code; true }
        e.action == KeyEvent.ACTION_UP && held.remove(code) -> true
        else -> super.onKeyPreIme(code, e)
    }
    private val held = HashSet<Int>()

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (e.isSystem) return super.onKeyDown(code, e)
        if (e.isCtrlPressed && e.isShiftPressed) { if (code == KeyEvent.KEYCODE_C) { onCopy(); return true }; if (code == KeyEvent.KEYCODE_V) { onPaste(); return true } }
        sequence(code, e)?.let { onKey(it); return true }
        if (e.isCtrlPressed && !e.isAltPressed) { val c = e.getUnicodeChar(0); if (c != 0) Keys.ctrl(c.toChar())?.let { onKey(it) }; return true }
        var c = e.getUnicodeChar(if (e.isAltPressed) e.metaState and KeyEvent.META_ALT_MASK.inv() else e.metaState)
        if (e.isAltPressed) { val right = e.getUnicodeChar(e.metaState); if (e.metaState and KeyEvent.META_ALT_RIGHT_ON != 0 && right != 0) c = right else if (c != 0) { onKey("\u001B" + String(Character.toChars(c))); return true } }   // rechter Alt = AltGr, linker = Meta
        if (c == 0) return super.onKeyDown(code, e)
        // dode toets: accent onthouden en met de volgende letter samenvoegen
        if (c and KeyCharacterMap.COMBINING_ACCENT != 0) { accent = c and KeyCharacterMap.COMBINING_ACCENT_MASK; return true }
        if (accent != 0) { val both = KeyCharacterMap.getDeadChar(accent, c); if (both != 0) c = both; accent = 0 }
        onText(String(Character.toChars(c))); return true
    }
    @Deprecated("Alleen nog door oude toetsenborden gebruikt") override fun onKeyMultiple(code: Int, count: Int, e: KeyEvent): Boolean { @Suppress("DEPRECATION") val t = e.characters ?: return super.onKeyMultiple(code, count, e); onText(t); return true }

    private fun sequence(code: Int, e: KeyEvent): String? {
        val mod = 1 + (if (e.isShiftPressed) 1 else 0) + (if (e.isAltPressed) 2 else 0) + (if (e.isCtrlPressed) 4 else 0); val app = appCursorKeys()
        fun arrow(c: Char) = if (mod > 1) "\u001B[1;$mod$c" else Keys.arrow(c, app)
        return when (code) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> Keys.ENTER; KeyEvent.KEYCODE_DEL -> if (e.isAltPressed) "\u001B\u007F" else if (e.isCtrlPressed) "\u0017" else Keys.BACKSPACE
            KeyEvent.KEYCODE_FORWARD_DEL -> Keys.DEL; KeyEvent.KEYCODE_TAB -> if (e.isShiftPressed) Keys.SHIFT_TAB else Keys.TAB; KeyEvent.KEYCODE_ESCAPE -> Keys.ESC; KeyEvent.KEYCODE_INSERT -> "\u001B[2~"
            KeyEvent.KEYCODE_DPAD_UP -> arrow('A'); KeyEvent.KEYCODE_DPAD_DOWN -> arrow('B'); KeyEvent.KEYCODE_DPAD_RIGHT -> arrow('C'); KeyEvent.KEYCODE_DPAD_LEFT -> arrow('D')
            KeyEvent.KEYCODE_MOVE_HOME -> Keys.home(app); KeyEvent.KEYCODE_MOVE_END -> Keys.end(app); KeyEvent.KEYCODE_PAGE_UP -> Keys.PGUP; KeyEvent.KEYCODE_PAGE_DOWN -> Keys.PGDN
            in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> FUNCTION[code - KeyEvent.KEYCODE_F1]
            else -> null
        }
    }
    private companion object { val FUNCTION = arrayOf("\u001BOP", "\u001BOQ", "\u001BOR", "\u001BOS", "\u001B[15~", "\u001B[17~", "\u001B[18~", "\u001B[19~", "\u001B[20~", "\u001B[21~", "\u001B[23~", "\u001B[24~") }
}

/**
 * Sommige toetsenborden bouwen een woord eerst op en veranderen het nog. Wat al verstuurd is wordt vergeleken met de nieuwe versie:
 * alleen het verschil gaat naar de server, met backspaces waar iets weg moet.
 */
class ComposedText(private val send: (String) -> Unit, private val erase: (Int) -> Unit) {
    private var sent = ""
    private fun change(to: String) {
        val same = sent.commonPrefixWith(to); val gone = sent.codePointCount(same.length, sent.length)
        if (gone > 0) erase(gone); if (to.length > same.length) send(to.substring(same.length))
    }
    fun compose(text: String) { change(text); sent = text }
    fun commit(text: String) { change(text); sent = "" }
    fun finish() { sent = "" }
}
