package nl.serverhub.app.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Colorize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import nl.serverhub.app.model.AppSettings
import nl.serverhub.app.model.ThemeMode
import nl.serverhub.app.ui.accentOn
import nl.serverhub.app.ui.hexOf
import nl.serverhub.app.ui.parseAccent
import nl.serverhub.app.ui.themeOf
import nl.serverhub.ui.*

private val MODES = listOf(ThemeMode.AMOLED, ThemeMode.OCEAN, ThemeMode.CLAUDE_DARK, ThemeMode.LIGHT, ThemeMode.PAPER, ThemeMode.DARK, ThemeMode.SUNSET, ThemeMode.FOREST, ThemeMode.ROSE)

/** Thema en accentkleur kiezen; de hele app verandert meteen mee. */
@Composable
fun Looks(s: AppSettings, set: ((AppSettings) -> AppSettings) -> Unit) = Column {
    val sys = isSystemInDarkTheme(); val now = themeOf(s.themeMode, sys); var custom by remember { mutableStateOf(false) }
    // eigen accentkleur blijft bij het wisselen van thema; de standaardkleur gaat met het thema mee
    fun pick(m: ThemeMode) = set { x -> val old = themeOf(x.themeMode, sys); x.copy(themeMode = m, accentHex = if (x.accentHex.equals(hexOf(old.accent), true)) hexOf(themeOf(m, sys).accent) else x.accentHex) }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) { items(MODES) { m -> val t = themeOf(m, sys); ThemeTile(t, s.themeMode != ThemeMode.SYSTEM && t == now, accentOn(if (t == now) s.accentHex else hexOf(t.accent), t)) { pick(m) } } }
    Spacer(Modifier.height(10.dp)); SwitchRow("Same as the phone", s.themeMode == ThemeMode.SYSTEM, "Light by day and dark by night, if your phone does that.") { on -> pick(if (on) ThemeMode.SYSTEM else if (sys) ThemeMode.AMOLED else ThemeMode.LIGHT) }
    Spacer(Modifier.height(10.dp)); Text("Accent colour", color = deck.muted, style = MaterialTheme.typography.labelMedium); Spacer(Modifier.height(9.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val own = ACCENTS.keys.none { hexOf(it).equals(s.accentHex, true) }
        ACCENTS.keys.forEach { n -> val hex = hexOf(n); Swatch(n, accentOn(hex, now), hex.equals(s.accentHex, true)) { set { it.copy(accentHex = hex) } } }
        Swatch("Own colour", if (own) accentOn(s.accentHex, now) else deck.line, own, if (own) null else Icons.Rounded.Colorize) { custom = true }
    }
    if (custom) { var hex by remember { mutableStateOf(s.accentHex) }; val ok = hex.length == 6
        DeckDialog("Own colour", { custom = false }, buttons = { OutlineButton("Cancel") { custom = false }; PrimaryButton("Use this colour", enabled = ok) { custom = false; set { it.copy(accentHex = hex) } } }) {
            Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(48.dp).background(if (ok) parseAccent(hex) else deck.line, CircleShape)); Spacer(Modifier.width(16.dp)); Field("Colour code", hex, { v -> hex = v.uppercase().filter { it in "0123456789ABCDEF" }.take(6) }, Modifier.weight(1f), "10B981", mono = true) } } }
}

@Composable
private fun Swatch(name: String, c: Color, on: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) = Box(Modifier.size(42.dp).clip(CircleShape).background(c).then(if (on) Modifier.border(3.dp, deck.text, CircleShape) else Modifier).clickable(onClick = onClick).semantics { contentDescription = name }, contentAlignment = Alignment.Center) { if (on) Icon(Icons.Rounded.Check, null, Modifier.size(19.dp), tint = deck.onAccent) else if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = deck.muted) }
