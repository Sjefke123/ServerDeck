package nl.serverhub.desktop

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Ok = Color(0xFF00C853); val Warn = Color(0xFFFFB300); val Bad = Color(0xFFFF5252)

@Composable
fun ServerDeckTheme(theme: String, content: @Composable () -> Unit) {
    val scheme = if (theme == "amoled") darkColorScheme(
        primary = Color(0xFF10B981), onPrimary = Color.Black, primaryContainer = Color(0x3310B981), onPrimaryContainer = Color(0xFF34D399), secondaryContainer = Color(0xFF12352A), onSecondaryContainer = Color(0xFF6EE7B7),
        background = Color.Black, onBackground = Color(0xFFEDEFEE), surface = Color(0xFF0B0D0C), onSurface = Color(0xFFEDEFEE),
        surfaceVariant = Color(0xFF151917), onSurfaceVariant = Color(0xFF98A29D), surfaceContainer = Color(0xFF0E1110), surfaceContainerHigh = Color(0xFF151917),
        surfaceContainerHighest = Color(0xFF1E2421), outline = Color(0xFF3A433F), outlineVariant = Color(0xFF222925), error = Bad,
    ) else if (theme == "warm") darkColorScheme(
        primary = Color(0xFFD97757), onPrimary = Color.Black, primaryContainer = Color(0x33D97757), onPrimaryContainer = Color(0xFFD97757),
        background = Color(0xFF1F1E1D), onBackground = Color(0xFFF0EEE6), surface = Color(0xFF262624), onSurface = Color(0xFFF0EEE6),
        surfaceVariant = Color(0xFF30302E), onSurfaceVariant = Color(0xFFA5A39B), surfaceContainer = Color(0xFF2A2927), surfaceContainerHigh = Color(0xFF30302E),
        surfaceContainerHighest = Color(0xFF383836), outline = Color(0xFF4A4946), outlineVariant = Color(0xFF3A3937), error = Bad,
    ) else lightColorScheme(
        primary = Color(0xFFC15F3C), onPrimary = Color.White, primaryContainer = Color(0x2EC15F3C), onPrimaryContainer = Color(0xFF7A3520),
        background = Color(0xFFF5F4EE), onBackground = Color(0xFF2B2A27), surface = Color(0xFFFAF9F5), onSurface = Color(0xFF2B2A27),
        surfaceVariant = Color(0xFFECE9DF), onSurfaceVariant = Color(0xFF6E6C65), surfaceContainer = Color(0xFFF0EEE6), surfaceContainerHigh = Color(0xFFECE9DF),
        surfaceContainerHighest = Color(0xFFE4E1D5), outline = Color(0xFFB8B5AA), outlineVariant = Color(0xFFD9D6CB), error = Color(0xFFB3261E),
    )
    val serif = FontFamily.Serif
    MaterialTheme(colorScheme = scheme, typography = Typography(
        headlineMedium = TextStyle(fontFamily = serif, fontWeight = FontWeight.Medium, fontSize = 26.sp),
        titleLarge = TextStyle(fontFamily = serif, fontWeight = FontWeight.Medium, fontSize = 20.sp),
        titleMedium = TextStyle(fontFamily = serif, fontWeight = FontWeight.Medium, fontSize = 16.sp),
    ), shapes = Shapes(medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(18.dp)), content = content)
}
