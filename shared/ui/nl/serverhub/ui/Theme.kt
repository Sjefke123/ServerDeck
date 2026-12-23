package nl.serverhub.ui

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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Zonder ligaturen: "--" en "//" moeten er precies zo staan als ze zijn. */
const val PLAIN = "\"calt\" 0, \"liga\" 0"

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
/** Smal scherm: kolommen vervallen en knoppen krijgen een ruimer raakvlak. */
val LocalPhone = staticCompositionLocalOf { false }
val isPhone: Boolean @Composable get() = LocalPhone.current
val LocalDeck = staticCompositionLocalOf<DeckColors> { error("Geen thema") }
val deck: DeckColors @Composable get() = LocalDeck.current

enum class ThemeId(val key: String, val label: String, val accent: String, val dark: Boolean = true) {
    AMOLED("amoled", "AMOLED black", "emerald"), MIDNIGHT("midnight", "Midnight", "blue"), WARM("warm", "Warm dark", "terracotta"), LIGHT("light", "Light", "emerald", false), PAPER("paper", "Warm light", "terracotta", false),
    // alleen op Android te kiezen
    DARK("dark", "Dark grey", "emerald"), SUNSET("sunset", "Sunset", "amber"), FOREST("forest", "Forest", "emerald"), ROSE("rose", "Rose night", "pink");
    companion object { val DESKTOP = listOf(AMOLED, MIDNIGHT, WARM, LIGHT, PAPER); fun of(key: String) = entries.firstOrNull { it.key == key } ?: AMOLED }
}
/** naam -> (kleur op donker, kleur op licht) */
val ACCENTS: Map<String, Pair<Color, Color>> = linkedMapOf(
    "emerald" to (Color(0xFF10B981) to Color(0xFF047857)), "blue" to (Color(0xFF60A5FA) to Color(0xFF2563EB)), "violet" to (Color(0xFFA78BFA) to Color(0xFF7C3AED)),
    "pink" to (Color(0xFFF472B6) to Color(0xFFDB2777)), "terracotta" to (Color(0xFFE08963) to Color(0xFFB4532F)), "amber" to (Color(0xFFFBBF24) to Color(0xFFB45309)), "cyan" to (Color(0xFF22D3EE) to Color(0xFF0E7490)),
)

fun accentColor(name: String, theme: ThemeId): Color = (ACCENTS[name] ?: ACCENTS.getValue(theme.accent)).let { if (theme.dark) it.first else it.second }
fun deckColors(theme: ThemeId, a: Color): DeckColors {
    val dark = theme.dark; val onA = if (a.luminance() > 0.18f) Color(0xFF04110C) else Color.White   // altijd de best leesbare van de twee
    val ok = if (dark) Color(0xFF34D399) else Color(0xFF047857); val warn = if (dark) Color(0xFFFBBF24) else Color(0xFFB45309); val bad = if (dark) Color(0xFFF87171) else Color(0xFFDC2626); val info = if (dark) Color(0xFF60A5FA) else Color(0xFF2563EB)
    fun c(sidebar: Long, card: Long, hover: Long, line: Long, strong: Long, field: Long, text: Long, muted: Long, faint: Long) =
        DeckColors(dark, Color(sidebar), Color(card), Color(hover), Color(line), Color(strong), Color(field), Color(text), Color(muted), Color(faint), a, a, onA, ok, warn, bad, info, if (dark) Color(0xFF070908) else Color(0xFF16181D))
    return when (theme) {
        ThemeId.AMOLED -> c(0xFF000000, 0xFF0B0D0C, 0xFF121614, 0xFF1B211E, 0xFF2C3531, 0xFF0F1211, 0xFFF1F5F3, 0xFF9CA8A2, 0xFF75817B)
        ThemeId.MIDNIGHT -> c(0xFF0B1020, 0xFF131A2C, 0xFF1A2338, 0xFF232D45, 0xFF35425F, 0xFF0F1628, 0xFFEAF0FA, 0xFF9AA8C3, 0xFF7D8BA6)
        ThemeId.WARM -> c(0xFF1A1918, 0xFF262523, 0xFF2E2C2A, 0xFF383633, 0xFF4C4945, 0xFF201F1D, 0xFFF2EFE8, 0xFFADA89E, 0xFF96938B)
        ThemeId.LIGHT -> c(0xFFFFFFFF, 0xFFFFFFFF, 0xFFF7F9F8, 0xFFE4E8E6, 0xFFCBD2CF, 0xFFF9FAFA, 0xFF101513, 0xFF56625D, 0xFF6B7470)
        ThemeId.DARK -> c(0xFF121413, 0xFF1C1F1E, 0xFF242827, 0xFF2C3130, 0xFF3E4543, 0xFF181B1A, 0xFFEEF1F0, 0xFFA2ABA8, 0xFF87908D)
        ThemeId.SUNSET -> c(0xFF150B1E, 0xFF21132D, 0xFF2B1A39, 0xFF362346, 0xFF4B3460, 0xFF1B1026, 0xFFF6EEFB, 0xFFB7A3C6, 0xFF9381A2)
        ThemeId.FOREST -> c(0xFF08130D, 0xFF102018, 0xFF172B20, 0xFF1F372A, 0xFF2F4E3D, 0xFF0C1912, 0xFFEAF6EF, 0xFF9DB5A7, 0xFF7B9385)
        ThemeId.ROSE -> c(0xFF170A11, 0xFF24121B, 0xFF301924, 0xFF3C212E, 0xFF533143, 0xFF1D0E16, 0xFFFBEEF4, 0xFFC5A3B2, 0xFF9E7E8C)
        ThemeId.PAPER -> c(0xFFFAF8F3, 0xFFFFFEFB, 0xFFF7F3EA, 0xFFE6E0D3, 0xFFD0C8B7, 0xFFFBF9F4, 0xFF2A2723, 0xFF6B655B, 0xFF746F64)
    }
}
private fun background(t: ThemeId) = when (t) { ThemeId.AMOLED -> Color(0xFF000000); ThemeId.MIDNIGHT -> Color(0xFF0E1424); ThemeId.WARM -> Color(0xFF1F1E1C); ThemeId.LIGHT -> Color(0xFFF4F6F5); ThemeId.PAPER -> Color(0xFFF4F0E7); ThemeId.DARK -> Color(0xFF151817); ThemeId.SUNSET -> Color(0xFF180D22); ThemeId.FOREST -> Color(0xFF0A1710); ThemeId.ROSE -> Color(0xFF1A0C13) }

@Composable
fun ServerDeckTheme(theme: ThemeId, accent: Color, phone: Boolean = false, content: @Composable () -> Unit) {
    val d = remember(theme, accent) { deckColors(theme, accent) }; val bg = background(theme)
    val soft = d.accentSoft.compositeOver(d.card)
    val scheme = (if (d.dark) darkColorScheme() else lightColorScheme()).copy(
        primary = d.accent, onPrimary = d.onAccent, primaryContainer = soft, onPrimaryContainer = d.accentText, secondaryContainer = soft, onSecondaryContainer = d.accentText, secondary = d.accent, onSecondary = d.onAccent, tertiary = d.info,
        background = bg, onBackground = d.text, surface = d.card, onSurface = d.text, surfaceVariant = d.cardHover, onSurfaceVariant = d.muted,
        surfaceContainerLowest = bg, surfaceContainerLow = d.card, surfaceContainer = d.card, surfaceContainerHigh = d.cardHover, surfaceContainerHighest = d.line, outline = d.lineStrong, outlineVariant = d.line, error = d.bad, onError = Color.White, surfaceTint = Color.Transparent,
        inverseSurface = d.text, inverseOnSurface = bg, scrim = Color.Black,
    )
    val sans = sansFont; val head = if (theme == ThemeId.WARM || theme == ThemeId.PAPER) serifFont else sans
    val k = if (phone) 1.06 else 1.0
    fun st(size: Double, line: Double, weight: FontWeight = FontWeight.Normal, family: FontFamily = sans, spacing: Double = 0.0) = TextStyle(fontFamily = family, fontWeight = weight, fontSize = (size * k).sp, lineHeight = (line * k).sp, letterSpacing = spacing.em, platformStyle = plainTextStyle)
    val type = Typography(
        headlineLarge = st(28.0, 34.0, FontWeight.SemiBold, head, -0.02), headlineMedium = st(23.0, 29.0, FontWeight.SemiBold, head, -0.018), headlineSmall = st(19.0, 25.0, FontWeight.SemiBold, head, -0.012),
        titleLarge = st(17.0, 23.0, FontWeight.SemiBold, head, -0.01), titleMedium = st(14.5, 20.0, FontWeight.SemiBold, sans, -0.005), titleSmall = st(13.0, 18.0, FontWeight.SemiBold),
        bodyLarge = st(14.0, 20.0), bodyMedium = st(13.5, 19.5), bodySmall = st(12.5, 17.5), labelLarge = st(13.0, 18.0, FontWeight.Medium), labelMedium = st(12.0, 16.0, FontWeight.Medium), labelSmall = st(11.0, 15.0, FontWeight.Medium),
    )
    MaterialTheme(scheme, Shapes(extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(20.dp)), type) {
        CompositionLocalProvider(LocalDeck provides d, LocalPhone provides phone, LocalContentColor provides d.text, LocalTextStyle provides type.bodyMedium, content = content)
    }
}
