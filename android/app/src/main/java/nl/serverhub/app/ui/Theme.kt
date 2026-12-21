package nl.serverhub.app.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import nl.serverhub.app.model.ThemeMode

val Emerald = Color(0xFF00FF88)

object Palette {
    val ok = Color(0xFF00E676)
    val warn = Color(0xFFFFB300)
    val bad = Color(0xFFFF5252)
    val info = Color(0xFF40C4FF)
}

fun parseAccent(hex: String): Color = runCatching {
    val h = hex.trim().removePrefix("#")
    Color(("FF$h").toLong(16).toInt())
}.getOrDefault(Emerald)

/** Donkerder variant van de accentkleur voor voldoende contrast op lichte achtergrond. */
private fun darken(c: Color, f: Float = 0.55f) = Color(c.red * f, c.green * f, c.blue * f, 1f)

/** Kleurenthema's: achtergrond, oppervlak, variant, accent en of het licht of donker is. */
data class ThemePreset(val dark: Boolean, val bg: Long, val surface: Long, val variant: Long, val accent: String, val text: Long, val serif: Boolean = false)
object ThemePresets {
    val all: Map<ThemeMode, ThemePreset> = mapOf(
        // Warm, rustig en "met de hand gemaakt": terracotta accent, crème/houtskool, serif-koppen
        ThemeMode.CLAUDE_DARK to ThemePreset(true, 0xFF1F1E1D, 0xFF262624, 0xFF30302E, "D97757", 0xFFF0EEE6, serif = true),
        ThemeMode.CLAUDE_LIGHT to ThemePreset(false, 0xFFF5F4EE, 0xFFFAF9F5, 0xFFECE9DF, "C15F3C", 0xFF2B2A27, serif = true),
        ThemeMode.OCEAN to ThemePreset(true, 0xFF06121F, 0xFF0B1B2D, 0xFF12283F, "4FC3F7", 0xFFE3F1FA),
        ThemeMode.SUNSET to ThemePreset(true, 0xFF150B1E, 0xFF1E1230, 0xFF2B1A44, "FF8A65", 0xFFF6E9F0),
        ThemeMode.FOREST to ThemePreset(true, 0xFF08140D, 0xFF0F2016, 0xFF17301F, "9CCC65", 0xFFE6F2E4),
        ThemeMode.ROSE to ThemePreset(true, 0xFF1A0A12, 0xFF26111C, 0xFF361827, "FF80AB", 0xFFFBE7EF),
        ThemeMode.PAPER to ThemePreset(false, 0xFFFAF6EE, 0xFFFFFFFF, 0xFFEFE7D6, "7A5C2E", 0xFF2A2118),
    )
}

class HubExtras(val animations: Boolean, val accent: Color, val amoled: Boolean)
val LocalHubExtras = staticCompositionLocalOf { HubExtras(true, Emerald, true) }

@Composable
fun ServerHubTheme(mode: ThemeMode, accentHex: String, animations: Boolean, content: @Composable () -> Unit) {
    val sysDark = isSystemInDarkTheme()
    val effective = when (mode) { ThemeMode.SYSTEM -> if (sysDark) ThemeMode.DARK else ThemeMode.LIGHT; else -> mode }
    val accent = parseAccent(accentHex)
    val preset = ThemePresets.all[effective]
    val scheme = if (preset != null) presetScheme(preset, accent) else when (effective) {
        ThemeMode.AMOLED -> darkColorScheme(
            primary = accent, onPrimary = Color.Black, primaryContainer = accent.copy(alpha = 0.18f), onPrimaryContainer = accent,
            secondary = accent, onSecondary = Color.Black, tertiary = Palette.info,
            background = Color.Black, onBackground = Color(0xFFE9F4EE),
            surface = Color(0xFF080A09), onSurface = Color(0xFFE9F4EE),
            surfaceVariant = Color(0xFF121614), onSurfaceVariant = Color(0xFF9DB0A6),
            surfaceContainer = Color(0xFF0D100E), surfaceContainerHigh = Color(0xFF151916), surfaceContainerHighest = Color(0xFF1B201D),
            outline = Color(0xFF2B332F), outlineVariant = Color(0xFF1C221F), error = Palette.bad,
        )
        ThemeMode.DARK -> darkColorScheme(
            primary = accent, onPrimary = Color.Black, primaryContainer = accent.copy(alpha = 0.2f), onPrimaryContainer = accent,
            background = Color(0xFF0F1513), onBackground = Color(0xFFE3EEE8),
            surface = Color(0xFF151C19), onSurface = Color(0xFFE3EEE8),
            surfaceVariant = Color(0xFF1E2824), onSurfaceVariant = Color(0xFFA5B7AE),
            surfaceContainer = Color(0xFF19211E), surfaceContainerHigh = Color(0xFF202A26), surfaceContainerHighest = Color(0xFF28332E),
            outline = Color(0xFF3A4742), outlineVariant = Color(0xFF2A3430), error = Palette.bad,
        )
        else -> lightColorScheme(
            primary = darken(accent), onPrimary = Color.White, primaryContainer = accent.copy(alpha = 0.3f), onPrimaryContainer = darken(accent, 0.3f),
            background = Color(0xFFF3F8F5), onBackground = Color(0xFF101713),
            surface = Color.White, onSurface = Color(0xFF101713),
            surfaceVariant = Color(0xFFE4EEE8), onSurfaceVariant = Color(0xFF45534B),
            surfaceContainer = Color(0xFFEAF2EE), surfaceContainerHigh = Color(0xFFE2ECE6), surfaceContainerHighest = Color(0xFFD9E5DE),
            outline = Color(0xFF8AA096), outlineVariant = Color(0xFFC6D5CC), error = Color(0xFFB3261E),
        )
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val w = (view.context as? Activity)?.window ?: return@SideEffect
            w.statusBarColor = Color.Transparent.toArgb(); w.navigationBarColor = Color.Transparent.toArgb()
            WindowCompat.getInsetsController(w, view).apply {
                isAppearanceLightStatusBars = effective == ThemeMode.LIGHT || preset?.dark == false; isAppearanceLightNavigationBars = effective == ThemeMode.LIGHT || preset?.dark == false
            }
        }
    }
    val head = if (preset?.serif == true) FontFamily.Serif else FontFamily.Default
    val typography = Typography(
        headlineLarge = TextStyle(fontFamily = head, fontWeight = FontWeight.Medium, fontSize = 30.sp, letterSpacing = (-0.5).sp),
        headlineMedium = TextStyle(fontFamily = head, fontWeight = FontWeight.Medium, fontSize = 24.sp, letterSpacing = (-0.3).sp),
        titleLarge = TextStyle(fontFamily = head, fontWeight = FontWeight.Medium, fontSize = 20.sp),
        titleMedium = TextStyle(fontFamily = head, fontWeight = FontWeight.Medium, fontSize = 16.sp),
        bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp), bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
        labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp), labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 0.5.sp),
    )
    CompositionLocalProvider(LocalHubExtras provides HubExtras(animations, accent, effective == ThemeMode.AMOLED)) {
        MaterialTheme(colorScheme = scheme, typography = typography, shapes = Shapes(
            small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp)
        ), content = content)
    }
}

val MonoStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp)

private fun presetScheme(p: ThemePreset, accent: Color): androidx.compose.material3.ColorScheme {
    val bg = Color(p.bg); val surf = Color(p.surface); val variant = Color(p.variant); val text = Color(p.text)
    fun mix(a: Color, b: Color, t: Float) = Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t, 1f)
    val sub = mix(text, bg, 0.45f); val outline = mix(variant, text, 0.18f)
    return if (p.dark) darkColorScheme(
        primary = accent, onPrimary = Color.Black, primaryContainer = accent.copy(alpha = 0.2f), onPrimaryContainer = accent, secondary = accent, onSecondary = Color.Black, tertiary = Palette.info,
        background = bg, onBackground = text, surface = surf, onSurface = text, surfaceVariant = variant, onSurfaceVariant = sub,
        surfaceContainer = mix(bg, variant, 0.55f), surfaceContainerHigh = variant, surfaceContainerHighest = mix(variant, text, 0.08f), outline = outline, outlineVariant = mix(variant, bg, 0.4f), error = Palette.bad)
    else lightColorScheme(
        primary = accent, onPrimary = Color.White, primaryContainer = accent.copy(alpha = 0.18f), onPrimaryContainer = darken(accent, 0.5f), secondary = accent, tertiary = Color(0xFF1E6FA8),
        background = bg, onBackground = text, surface = surf, onSurface = text, surfaceVariant = variant, onSurfaceVariant = sub,
        surfaceContainer = mix(bg, variant, 0.5f), surfaceContainerHigh = variant, surfaceContainerHighest = mix(variant, text, 0.1f), outline = outline, outlineVariant = mix(variant, text, 0.1f), error = Color(0xFFB3261E))
}
