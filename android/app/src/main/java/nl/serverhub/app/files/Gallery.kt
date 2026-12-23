package nl.serverhub.app.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import nl.serverhub.app.serverapi.FileEntry
import nl.serverhub.app.serverapi.HubBackend
import java.io.File
import java.security.MessageDigest

private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")
fun isImage(name: String) = name.substringAfterLast('.', "").lowercase() in IMAGE_EXT

/** Miniaturen en grote weergave van foto's op de server (via SFTP), met schijf- en geheugencache. */
object PhotoCache {
    private val gate = Semaphore(3)
    private val mem = LruCache<String, Bitmap>(60)

    private fun key(root: String, e: FileEntry): String =
        MessageDigest.getInstance("SHA-1").digest("v2|$root|${e.path}|${e.mtime}|${e.size}".toByteArray()).joinToString("") { "%02x".format(it) }

    /** @param maxSide langste zijde in pixels (256 = miniatuur, 2048 = volledig scherm) */
    suspend fun load(ctx: Context, api: HubBackend, root: String, e: FileEntry, maxSide: Int): Bitmap? = withContext(Dispatchers.IO) {
        val k = key(root, e) + "_$maxSide"
        mem.get(k)?.let { return@withContext it }
        val disk = File(ctx.cacheDir, "photos").apply { mkdirs() }
        val cached = File(disk, "$k.jpg")
        if (cached.exists()) { BitmapFactory.decodeFile(cached.path)?.let { mem.put(k, it); return@withContext it }; cached.delete() }   // beschadigd: opnieuw ophalen
        if (e.size > 60_000_000) return@withContext null
        gate.withPermit {
            val tmp = File(disk, "$k.src")
            try {
                api.download(root, e.path, tmp)
                val out = show(tmp, e.name, maxSide) ?: return@withContext null
                val half = File(disk, "$k.new"); half.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 85, it) }; half.renameTo(cached)
                mem.put(k, out); out
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null } finally { tmp.delete() }
        }
    }

    /** Een fotobestand, rechtop en niet groter dan [maxSide]; null als het geen (leesbare) foto is. */
    fun show(f: File, name: String, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(f.path, it) }
        var sample = 1; while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })?.let { upright(it, f, name) } ?: return null
        val scale = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
        return if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true) else bmp
    }

    /** Telefoons slaan een staande foto liggend op met een aantekening erbij; die wordt hier toegepast. (HEIC doet dat zelf al.) */
    private fun upright(b: Bitmap, f: File, name: String): Bitmap {
        if (name.substringAfterLast('.').lowercase() in setOf("heic", "heif")) return b
        val m = android.graphics.Matrix()
        when (runCatching { android.media.ExifInterface(f.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)) {
            2 -> m.postScale(-1f, 1f); 3 -> m.postRotate(180f); 4 -> m.postScale(1f, -1f); 5 -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            6 -> m.postRotate(90f); 7 -> { m.postRotate(-90f); m.postScale(-1f, 1f) }; 8 -> m.postRotate(-90f); else -> return b
        }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }
}

@Composable
fun GalleryView(api: HubBackend, root: String, images: List<FileEntry>) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf<Int?>(null) }
    if (images.isEmpty()) { nl.serverhub.ui.Empty(Icons.Rounded.PhotoLibrary, "No photos here", "This folder has no photos to show."); return }
    LazyVerticalGrid(GridCells.Adaptive(104.dp), contentPadding = PaddingValues(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(images, key = { _, e -> e.path }) { i, e ->
            var failed by remember(e.path) { mutableStateOf(false) }
            val bmp by produceState<Bitmap?>(null, e.path) { value = PhotoCache.load(ctx, api, root, e, 256); failed = value == null }
            Box(Modifier.aspectRatio(1f).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable { open = i }, contentAlignment = Alignment.Center) {
                bmp?.let { Image(it.asImageBitmap(), e.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: if (failed) Icon(Icons.Rounded.BrokenImage, "${e.name} cannot be shown", tint = nl.serverhub.ui.deck.faint) else CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
    }
    open?.let { start -> PhotoViewer(api, root, images, start) { open = null } }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun PhotoViewer(api: HubBackend, root: String, images: List<FileEntry>, start: Int, onShare: ((FileEntry) -> Unit)? = null, onClose: () -> Unit) {
    val ctx = LocalContext.current
    if (images.isEmpty()) { LaunchedEffect(Unit) { onClose() }; return }   // de laatste foto is intussen weg
    val pager = rememberPagerState(start.coerceIn(images.indices)) { images.size }; val current = images[pager.currentPage.coerceIn(images.indices)]
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
                val e = images.getOrNull(page) ?: return@HorizontalPager; var failed by remember(e.path) { mutableStateOf(false) }
                val bmp by produceState<Bitmap?>(null, e.path) { value = PhotoCache.load(ctx, api, root, e, 2048) ?: PhotoCache.load(ctx, api, root, e, 256); failed = value == null }
                var scale by remember { mutableFloatStateOf(1f) }; var offX by remember { mutableFloatStateOf(0f) }; var offY by remember { mutableFloatStateOf(0f) }
                val state = rememberTransformableState { zoom, pan, _ -> scale = (scale * zoom).coerceIn(1f, 6f); if (scale > 1f) { offX += pan.x; offY += pan.y } else { offX = 0f; offY = 0f } }
                Box(Modifier.fillMaxSize().transformable(state, canPan = { scale > 1f }).pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (scale > 1f) { scale = 1f; offX = 0f; offY = 0f } else scale = 2.5f }) }, contentAlignment = Alignment.Center) {
                    bmp?.let { Image(it.asImageBitmap(), e.name, Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offX; translationY = offY }, contentScale = ContentScale.Fit) }
                        ?: if (failed) Text("This photo cannot be shown here. Open it in another app.", color = Color.White, modifier = Modifier.padding(32.dp)) else CircularProgressIndicator(color = Color.White)
                }
            }
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${pager.currentPage + 1}/${images.size}  ${current.name}", color = Color.White, modifier = Modifier.weight(1f), maxLines = 1)
                if (onShare != null) IconButton({ onShare(current) }) { Icon(Icons.Rounded.Share, "Share", tint = Color.White) }
                IconButton(onClose) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
            }
        }
    }
}
