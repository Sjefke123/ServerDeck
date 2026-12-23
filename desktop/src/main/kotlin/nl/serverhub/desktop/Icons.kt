package nl.serverhub.desktop

import nl.serverhub.ui.*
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


/** Volgorde: eigen plaatje, zelf gekozen pictogram, merklogo, logo van de website, letter. */
@Composable
fun AppIcon(app: AppEntry, conn: Conn?, size: Dp) {
    val icons = LocalApp.current.icons; val brand = remember(app.brand, app.name) { brandOf(app) }; val online = conn?.apps?.online?.get(app.id) == true
    LaunchedEffect(app.id, online) { icons.load(app, brand == null && online) { runCatching { conn?.let { c -> val u = c.apps.resolve(app); val x = java.net.URI(u); WebProbe.probe(x.host, if (x.port > 0) x.port else if (x.scheme == "https") 443 else 80)?.let { it.url to it.html } } }.getOrNull() } }
    val img = icons.cached(app.id); val chosen = IconCatalog.chosen(app)
    if (chosen != null && !icons.hasOwn(app.id)) { SymbolTile(chosen, app.name, size); return }
    if (img != null) Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.26f)).background(if (icons.hasOwn(app.id)) Color.Transparent else deck.cardHover)) { Image(img, app.name, Modifier.fillMaxSize().padding(if (icons.hasOwn(app.id)) 0.dp else size * 0.16f), contentScale = if (icons.hasOwn(app.id)) ContentScale.Crop else ContentScale.Fit, filterQuality = FilterQuality.High) }
    else if (brand != null) BrandTile(brand, size) else LetterTile(app.name, size)
}
