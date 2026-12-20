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

class HubExtras(val animations: Boolean, val accent: Color, val amoled: Boolean)
val LocalHubExtras = staticCompositionLocalOf { HubExtras(true, Emerald, true) }

@Composable
fun ServerHubTheme(mode: ThemeMode, accentHex: String, animations: Boolean, content: @Composable () -> Unit) {
    val sysDark = isSystemInDarkTheme()
    val effective = when (mode) { ThemeMode.SYSTEM -> if (sysDark) ThemeMode.DARK else ThemeMode.LIGHT; else -> mode }
    val accent = parseAccent(accentHex)
    val scheme = when (effective) {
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
                isAppearanceLightStatusBars = effective == ThemeMode.LIGHT; isAppearanceLightNavigationBars = effective == ThemeMode.LIGHT
            }
        }
    }
    val typography = Typography(
        headlineLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 30.sp, letterSpacing = (-0.5).sp),
        headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 24.sp, letterSpacing = (-0.3).sp),
        titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
        titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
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
