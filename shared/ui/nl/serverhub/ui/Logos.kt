package nl.serverhub.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.serverhub.app.appmanager.Brands
import nl.serverhub.app.appmanager.KnownApps
import nl.serverhub.app.model.AppEntry
import java.util.concurrent.ConcurrentHashMap

private val vectors = ConcurrentHashMap<String, ImageVector>()
private fun vector(b: Brands.Brand): ImageVector = vectors.getOrPut(b.key) { ImageVector.Builder(b.key, 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(b.path), fill = SolidColor(Color.White)).build() }

/** Merklogo als app-tegel. */
@Composable
fun BrandTile(b: Brands.Brand, size: Dp, modifier: Modifier = Modifier) {
    val base = Color(0xFF000000.toInt() or b.rgb); val veryDark = b.luminance < 0.16
    // bijna-zwarte merken vallen weg op een zwarte achtergrond: maak de tegel dan iets lichter
    val bg = if (veryDark && deck.dark) Color(0xFF2A2F2D) else base
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.26f)).background(Brush.linearGradient(listOf(bg.lighten(0.10f), bg))), contentAlignment = Alignment.Center) {
        Image(rememberVectorPainter(vector(b)), b.key, Modifier.size(size * 0.56f), colorFilter = ColorFilter.tint(if (b.luminance > 0.72) Color(0xFF111413) else Color.White))
    }
}
private fun Color.lighten(f: Float) = Color(red + (1 - red) * f, green + (1 - green) * f, blue + (1 - blue) * f, alpha)
private val LETTERS = listOf(0xFF0EA5E9, 0xFF8B5CF6, 0xFFF59E0B, 0xFFEC4899, 0xFF14B8A6, 0xFFEF4444, 0xFF6366F1, 0xFF84CC16, 0xFFF97316)
@Composable
fun LetterTile(name: String, size: Dp, modifier: Modifier = Modifier) {
    val c = Color(LETTERS[(name.lowercase().hashCode() and 0x7fffffff) % LETTERS.size])
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.26f)).background(Brush.linearGradient(listOf(c.lighten(0.12f), c))), contentAlignment = Alignment.Center) { Text(name.trim().firstOrNull()?.uppercase() ?: "?", color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.42f).sp) }
}

fun brandOf(a: AppEntry): Brands.Brand? = Brands.get(a.brand) ?: KnownApps.fromTitle(a.name)?.let { Brands.get(it.brand) }
@Composable fun OsIcon(os: String, size: androidx.compose.ui.unit.Dp) { val b = remember(os) { Brands.os(os) }; if (b != null && os.isNotBlank()) BrandTile(b, size) else Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.26f)).background(deck.accentSoft), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Dns, null, Modifier.size(size * 0.55f), tint = deck.accent) } }
@Composable fun ImageIcon(image: String, name: String, size: Dp) { val b = remember(image, name) { (KnownApps.match(image) ?: KnownApps.match(name))?.let { Brands.get(it.brand) } }; if (b != null) BrandTile(b, size) else LetterTile(KnownApps.containerName(name, image, "", ""), size) }
