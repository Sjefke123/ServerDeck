package nl.serverhub.desktop

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

val Sans by lazy { FontFamily(Font("fonts/Inter-400.ttf", FontWeight.Normal), Font("fonts/Inter-500.ttf", FontWeight.Medium), Font("fonts/Inter-600.ttf", FontWeight.SemiBold), Font("fonts/Inter-700.ttf", FontWeight.Bold)) }
val Mono by lazy { FontFamily(Font("fonts/Mono-400.ttf", FontWeight.Normal), Font("fonts/Mono-700.ttf", FontWeight.Bold)) }
/** Zonder ligaturen: "--" en "//" moeten er precies zo staan als ze zijn. */
const val PLAIN = "\"calt\" 0, \"liga\" 0"
private val Serif by lazy { FontFamily(Font("fonts/Serif-600.ttf", FontWeight.SemiBold)) }

/** Kleuren die Material niet kent. */
@Immutable
data class DeckColors(
    val dark: Boolean, val sidebar: Color, val card: Color, val cardHover: Color, val line: Color, val lineStrong: Color, val field: Color,
    val text: Color, val muted: Color, val faint: Color, val accent: Color, val accentText: Color, val onAccent: Color,
    val ok: Color, val warn: Color, val bad: Color, val info: Color, val terminal: Color,
) {
    val accentSoft get() = accent.copy(alpha = if (dark) 0.14f else 0.12f)
    fun soft(c: Color) = c.copy(alpha = if (dark) 0.15f else 0.13f)
}
val LocalDeck = staticCompositionLocalOf<DeckColors> { error("Geen thema") }
val deck: DeckColors @Composable get() = LocalDeck.current

enum class ThemeId(val key: String, val label: String, val accent: String) {
    AMOLED("amoled", "AMOLED black", "emerald"), MIDNIGHT("midnight", "Midnight", "blue"), WARM("warm", "Warm dark", "terracotta"), LIGHT("light", "Light", "emerald"), PAPER("paper", "Warm light", "terracotta");
    companion object { fun of(key: String) = entries.firstOrNull { it.key == key } ?: AMOLED }
}
/** naam -> (kleur op donker, kleur op licht) */
val ACCENTS: Map<String, Pair<Color, Color>> = linkedMapOf(
    "emerald" to (Color(0xFF10B981) to Color(0xFF047857)), "blue" to (Color(0xFF60A5FA) to Color(0xFF2563EB)), "violet" to (Color(0xFFA78BFA) to Color(0xFF7C3AED)),
    "pink" to (Color(0xFFF472B6) to Color(0xFFDB2777)), "terracotta" to (Color(0xFFE08963) to Color(0xFFB4532F)), "amber" to (Color(0xFFFBBF24) to Color(0xFFB45309)), "cyan" to (Color(0xFF22D3EE) to Color(0xFF0E7490)),
)

fun deckColors(theme: ThemeId, accentName: String): DeckColors {
    val dark = theme != ThemeId.LIGHT && theme != ThemeId.PAPER
    val a = (ACCENTS[accentName] ?: ACCENTS.getValue(theme.accent)).let { if (dark) it.first else it.second }
    val onA = if (a.luminance() > 0.35f) Color(0xFF04110C) else Color.White
    val ok = if (dark) Color(0xFF34D399) else Color(0xFF047857); val warn = if (dark) Color(0xFFFBBF24) else Color(0xFFB45309); val bad = if (dark) Color(0xFFF87171) else Color(0xFFDC2626); val info = if (dark) Color(0xFF60A5FA) else Color(0xFF2563EB)
    fun c(sidebar: Long, card: Long, hover: Long, line: Long, strong: Long, field: Long, text: Long, muted: Long, faint: Long) =
        DeckColors(dark, Color(sidebar), Color(card), Color(hover), Color(line), Color(strong), Color(field), Color(text), Color(muted), Color(faint), a, a, onA, ok, warn, bad, info, if (dark) Color(0xFF070908) else Color(0xFF16181D))
    return when (theme) {
        ThemeId.AMOLED -> c(0xFF000000, 0xFF0B0D0C, 0xFF121614, 0xFF1B211E, 0xFF2C3531, 0xFF0F1211, 0xFFF1F5F3, 0xFF9CA8A2, 0xFF69756F)
        ThemeId.MIDNIGHT -> c(0xFF0B1020, 0xFF131A2C, 0xFF1A2338, 0xFF232D45, 0xFF35425F, 0xFF0F1628, 0xFFEAF0FA, 0xFF9AA8C3, 0xFF6B7A98)
        ThemeId.WARM -> c(0xFF1A1918, 0xFF262523, 0xFF2E2C2A, 0xFF383633, 0xFF4C4945, 0xFF201F1D, 0xFFF2EFE8, 0xFFADA89E, 0xFF7E7A72)
        ThemeId.LIGHT -> c(0xFFFFFFFF, 0xFFFFFFFF, 0xFFF7F9F8, 0xFFE4E8E6, 0xFFCBD2CF, 0xFFF9FAFA, 0xFF101513, 0xFF56625D, 0xFF8A9590)
        ThemeId.PAPER -> c(0xFFFAF8F3, 0xFFFFFEFB, 0xFFF7F3EA, 0xFFE6E0D3, 0xFFD0C8B7, 0xFFFBF9F4, 0xFF2A2723, 0xFF6B655B, 0xFF9A9385)
    }
}
private fun background(t: ThemeId) = when (t) { ThemeId.AMOLED -> Color(0xFF000000); ThemeId.MIDNIGHT -> Color(0xFF0E1424); ThemeId.WARM -> Color(0xFF1F1E1C); ThemeId.LIGHT -> Color(0xFFF4F6F5); ThemeId.PAPER -> Color(0xFFF4F0E7) }

@Composable
fun ServerDeckTheme(theme: ThemeId, accent: String = "", content: @Composable () -> Unit) {
    val d = remember(theme, accent) { deckColors(theme, accent) }; val bg = background(theme)
    val soft = d.accentSoft.compositeOver(d.card)
    val scheme = (if (d.dark) darkColorScheme() else lightColorScheme()).copy(
        primary = d.accent, onPrimary = d.onAccent, primaryContainer = soft, onPrimaryContainer = d.accentText, secondaryContainer = soft, onSecondaryContainer = d.accentText, secondary = d.accent, onSecondary = d.onAccent, tertiary = d.info,
        background = bg, onBackground = d.text, surface = d.card, onSurface = d.text, surfaceVariant = d.cardHover, onSurfaceVariant = d.muted,
        surfaceContainerLowest = bg, surfaceContainerLow = d.card, surfaceContainer = d.card, surfaceContainerHigh = d.cardHover, surfaceContainerHighest = d.line, outline = d.lineStrong, outlineVariant = d.line, error = d.bad, onError = Color.White, surfaceTint = Color.Transparent,
        inverseSurface = d.text, inverseOnSurface = bg, scrim = Color.Black,
    )
    val head = if (theme == ThemeId.WARM || theme == ThemeId.PAPER) Serif else Sans
    fun st(size: Double, line: Double, weight: FontWeight = FontWeight.Normal, family: FontFamily = Sans, spacing: Double = 0.0) = TextStyle(fontFamily = family, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.em, platformStyle = PlatformTextStyle(null, null))
    val type = Typography(
        headlineLarge = st(28.0, 34.0, FontWeight.SemiBold, head, -0.02), headlineMedium = st(23.0, 29.0, FontWeight.SemiBold, head, -0.018), headlineSmall = st(19.0, 25.0, FontWeight.SemiBold, head, -0.012),
        titleLarge = st(17.0, 23.0, FontWeight.SemiBold, head, -0.01), titleMedium = st(14.5, 20.0, FontWeight.SemiBold, Sans, -0.005), titleSmall = st(13.0, 18.0, FontWeight.SemiBold),
        bodyLarge = st(14.0, 20.0), bodyMedium = st(13.5, 19.5), bodySmall = st(12.5, 17.5), labelLarge = st(13.0, 18.0, FontWeight.Medium), labelMedium = st(12.0, 16.0, FontWeight.Medium), labelSmall = st(11.0, 15.0, FontWeight.Medium),
    )
    MaterialTheme(scheme, Shapes(extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(20.dp)), type) {
        CompositionLocalProvider(LocalDeck provides d, LocalContentColor provides d.text, LocalTextStyle provides type.bodyMedium, content = content)
    }
}
