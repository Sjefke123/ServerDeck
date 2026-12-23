package nl.serverhub.app.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import nl.serverhub.app.model.ThemeMode
import nl.serverhub.ui.PLAIN
import nl.serverhub.ui.ServerDeckTheme
import nl.serverhub.ui.ThemeId
import nl.serverhub.ui.monoFont

val Emerald = Color(0xFF10B981)

fun parseAccent(hex: String): Color = runCatching { Color(("FF" + hex.trim().removePrefix("#")).toLong(16).toInt()) }.getOrDefault(Emerald)

/** Kleurenschema van een themakeuze; [ThemeMode.SYSTEM] volgt de telefoon. */
fun themeOf(mode: ThemeMode, systemDark: Boolean): ThemeId = when (mode) {
    ThemeMode.SYSTEM -> if (systemDark) ThemeId.AMOLED else ThemeId.LIGHT
    ThemeMode.AMOLED -> ThemeId.AMOLED; ThemeMode.DARK -> ThemeId.DARK; ThemeMode.LIGHT -> ThemeId.LIGHT; ThemeMode.CLAUDE_DARK -> ThemeId.WARM; ThemeMode.CLAUDE_LIGHT, ThemeMode.PAPER -> ThemeId.PAPER
    ThemeMode.OCEAN -> ThemeId.MIDNIGHT; ThemeMode.SUNSET -> ThemeId.SUNSET; ThemeMode.FOREST -> ThemeId.FOREST; ThemeMode.ROSE -> ThemeId.ROSE
}
/** Felle accentkleuren zijn op een lichte achtergrond onleesbaar: dan een donkerder tint. */
fun readable(c: Color, dark: Boolean): Color { var x = c; var n = 0; while (!dark && x.luminance() > 0.2f && n++ < 12) x = Color(x.red * 0.88f, x.green * 0.88f, x.blue * 0.88f); while (dark && x.luminance() < 0.12f && n++ < 12) x = Color(x.red + (1 - x.red) * 0.12f, x.green + (1 - x.green) * 0.12f, x.blue + (1 - x.blue) * 0.12f); return x }

/** Vaste accentkleuren hebben een eigen, goed leesbare tint voor lichte thema's. */
fun hexOf(name: String): String { val c = nl.serverhub.ui.ACCENTS.getValue(name).first.toArgb(); return "%06X".format(c and 0xFFFFFF) }
fun accentOn(hex: String, t: ThemeId): Color = nl.serverhub.ui.ACCENTS.keys.firstOrNull { hexOf(it).equals(hex, true) }?.let { nl.serverhub.ui.accentColor(it, t) } ?: readable(parseAccent(hex), t.dark)

val LocalAnimations = staticCompositionLocalOf { true }

@Composable
fun ServerHubTheme(mode: ThemeMode, accentHex: String, animations: Boolean, content: @Composable () -> Unit) {
    val id = themeOf(mode, isSystemInDarkTheme()); val view = LocalView.current
    if (!view.isInEditMode) SideEffect {
        val w = (view.context as? Activity)?.window ?: return@SideEffect
        w.statusBarColor = Color.Transparent.toArgb(); w.navigationBarColor = Color.Transparent.toArgb()
        WindowCompat.getInsetsController(w, view).apply { isAppearanceLightStatusBars = !id.dark; isAppearanceLightNavigationBars = !id.dark }
    }
    ServerDeckTheme(id, accentOn(accentHex, id), phone = true) { CompositionLocalProvider(LocalAnimations provides animations, content = content) }
}

val MonoStyle: TextStyle get() = TextStyle(fontFamily = monoFont, fontSize = 12.sp, lineHeight = 17.sp, fontFeatureSettings = PLAIN)
