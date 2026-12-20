package nl.serverhub.app.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.model.AppSettings
import nl.serverhub.app.model.ThemeMode
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.ui.*

private val ACCENT_CHOICES = listOf("00FF88", "00E5FF", "7C4DFF", "FF4081", "FFD600", "FF6D00")

/** Eerste scherm: kies je stijl. Het thema past zich direct aan. */
@Composable
fun WelcomeScreen(nav: NavHostController) {
    val hub = rememberHub(); val scope = rememberCoroutineScope()
    val s by hub.store.settings.flow.collectAsState(initial = AppSettings())
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp)) {
        Spacer(Modifier.height(24.dp))
        Text("ServerDeck", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
        Text("Je server, veilig binnen handbereik.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(28.dp))
        Text("Kies je stijl", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(12.dp))
        listOf(ThemeMode.AMOLED to "Echt zwart: mooi en zuinig op OLED", ThemeMode.DARK to "Donkergrijs", ThemeMode.LIGHT to "Licht", ThemeMode.OCEAN to "Diepblauw met ijsblauw accent", ThemeMode.SUNSET to "Paars met warm oranje", ThemeMode.FOREST to "Donkergroen met lichtgroen", ThemeMode.ROSE to "Donkerroze met roze accent", ThemeMode.PAPER to "Warm papierlicht", ThemeMode.SYSTEM to "Volgt je telefoon").forEach { (m, sub) ->
            val sel = s.themeMode == m
            HubCard(Modifier.padding(vertical = 5.dp), onClick = { scope.launch { hub.store.settings.update { it.copy(themeMode = m, accentHex = ThemePresets.all[m]?.accent ?: it.accentHex) } } }, accentBorder = sel) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ThemePresets.all[m]?.let { p -> Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Color(p.bg)).border(2.dp, parseAccent(p.accent), RoundedCornerShape(10.dp))); Spacer(Modifier.width(12.dp)) }
                    Column(Modifier.weight(1f)) { Text(m.label, style = MaterialTheme.typography.titleMedium); Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (sel) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
        Spacer(Modifier.height(20.dp)); Text("Accentkleur", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ACCENT_CHOICES.forEach { hex ->
                Box(Modifier.size(40.dp).clip(CircleShape).background(parseAccent(hex)).clickable { scope.launch { hub.store.settings.update { it.copy(accentHex = hex) } } }, contentAlignment = Alignment.Center) {
                    if (s.accentHex.equals(hex, true)) Icon(Icons.Rounded.Check, null, tint = Color.Black)
                }
            }
        }
        Spacer(Modifier.height(32.dp))
        Button({ nav.navigate(Routes.WIZARD) { popUpTo(Routes.WELCOME) { inclusive = true } } }, Modifier.fillMaxWidth().height(52.dp)) { Text("Doorgaan") }
        Text("Je kunt dit later altijd wijzigen onder Meer → Instellingen.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
}
