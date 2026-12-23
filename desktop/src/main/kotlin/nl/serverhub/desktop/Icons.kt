package nl.serverhub.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import nl.serverhub.app.appmanager.Brands
import nl.serverhub.app.appmanager.IconLinks
import nl.serverhub.app.appmanager.KnownApps
import nl.serverhub.app.appmanager.WebProbe
import nl.serverhub.app.model.AppEntry
import java.io.File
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

/** Eigen plaatjes en opgehaalde website-logo's, in ~/.serverdeck/icons. */
class IconStore(private val dir: File) {
    private val memory = mutableStateMapOf<String, ImageBitmap>(); private val tried = ConcurrentHashMap.newKeySet<String>(); private val slots = Semaphore(4)
    private fun own(id: String) = File(dir, "$id.own.png"); private fun site(id: String) = File(dir, "$id.site.png")
    private fun decode(b: ByteArray): ImageBitmap? = runCatching { org.jetbrains.skia.Image.makeFromEncoded(b).toComposeImageBitmap() }.getOrNull()
    private fun png(b: ByteArray): ByteArray? = runCatching { org.jetbrains.skia.Image.makeFromEncoded(b).takeIf { it.width >= 16 && it.height >= 16 }?.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)?.bytes }.getOrNull()
    fun cached(id: String): ImageBitmap? = memory[id]
    fun hasOwn(id: String) = own(id).exists()

    /** Eigen plaatje > website-logo. [fetch] geeft (adres, html) van de app, of null als hij niet bereikbaar is. */
    suspend fun load(app: AppEntry, needSite: Boolean, fetch: suspend () -> Pair<String, String>?) {
        if (memory.containsKey(app.id)) return
        val found = withContext(Dispatchers.IO) { listOf(own(app.id), site(app.id)).firstOrNull { it.exists() && (needSite || it == own(app.id)) }?.let { decode(it.readBytes()) } }
        if (found != null) { memory[app.id] = found; return }
        if (!needSite || !tried.add(app.id)) return
        slots.withPermit {
            val (url, html) = fetch() ?: return
            for (c in IconLinks.candidates(html, url).take(5)) {
                val data = WebProbe.fetch(c)?.let(::png) ?: continue; val img = decode(data) ?: continue
                withContext(Dispatchers.IO) { dir.mkdirs(); site(app.id).writeBytes(data) }; memory[app.id] = img; return
            }
        }
    }
    fun setOwn(id: String, f: File): Boolean { val data = runCatching { png(f.readBytes()) }.getOrNull() ?: return false; dir.mkdirs(); own(id).writeBytes(data); memory[id] = decode(data) ?: return false; return true }
    fun clear(id: String) { own(id).delete(); site(id).delete(); memory.remove(id); tried.remove(id) }
}

fun brandOf(a: AppEntry): Brands.Brand? = Brands.get(a.brand) ?: KnownApps.fromTitle(a.name)?.let { Brands.get(it.brand) }

/** Volgorde: eigen plaatje, merklogo, logo van de website, letter. */
@Composable
fun AppIcon(app: AppEntry, conn: Conn?, size: Dp) {
    val icons = LocalApp.current.icons; val brand = remember(app.brand, app.name) { brandOf(app) }; val online = conn?.apps?.online?.get(app.id) == true
    LaunchedEffect(app.id, online) { icons.load(app, brand == null && online) { runCatching { conn?.let { c -> val u = c.apps.resolve(app); val x = java.net.URI(u); WebProbe.probe(x.host, if (x.port > 0) x.port else if (x.scheme == "https") 443 else 80)?.let { it.url to it.html } } }.getOrNull() } }
    val img = icons.cached(app.id)
    if (img != null) Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.26f)).background(if (icons.hasOwn(app.id)) Color.Transparent else deck.cardHover)) { Image(img, app.name, Modifier.fillMaxSize().padding(if (icons.hasOwn(app.id)) 0.dp else size * 0.16f), contentScale = if (icons.hasOwn(app.id)) ContentScale.Crop else ContentScale.Fit, filterQuality = FilterQuality.High) }
    else if (brand != null) BrandTile(brand, size) else LetterTile(app.name, size)
}
@Composable fun ImageIcon(image: String, name: String, size: Dp) { val b = remember(image, name) { (KnownApps.match(image) ?: KnownApps.match(name))?.let { Brands.get(it.brand) } }; if (b != null) BrandTile(b, size) else LetterTile(KnownApps.containerName(name, image, "", ""), size) }
