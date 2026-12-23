package nl.serverhub.app.appmanager

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.serverhub.app.HubApp
import nl.serverhub.app.hub
import nl.serverhub.app.model.AppEntry
import nl.serverhub.ui.IconCatalog
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object AppIconStore {
    private val inflight = ConcurrentHashMap.newKeySet<String>()
    private fun dir(ctx: Context) = File(ctx.filesDir, "icons").apply { mkdirs() }
    fun file(ctx: Context, appId: String) = File(dir(ctx), "$appId.png")
    private fun miss(ctx: Context, appId: String) = File(dir(ctx), "$appId.none")
    fun cached(ctx: Context, appId: String): Bitmap? = file(ctx, appId).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
    /** Eigen foto: kiest de gebruiker zelf; wordt vierkant-ingepast en bewaard als logo van deze app. */
    fun saveFromUri(ctx: Context, appId: String, uri: android.net.Uri): Boolean = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1; while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= 512) sample *= 2
        val bmp = ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }!!
        val side = minOf(bmp.width, bmp.height)
        val square = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
        val out = if (side > 192) Bitmap.createScaledBitmap(square, 192, 192, true) else square
        file(ctx, appId).outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        File(dir(ctx), "$appId.own").writeText("1"); miss(ctx, appId).delete(); true
    }.getOrDefault(false)

    /** Zelf gekozen plaatjes van vóór versie 1.12 herkennen: die werden als 192x192 bewaard, opgehaalde logo's nooit. */
    fun migrate(ctx: Context) {
        val done = File(dir(ctx), "migrated"); if (done.exists()) return
        dir(ctx).listFiles().orEmpty().filter { it.extension == "png" }.forEach { f -> val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o); if (o.outWidth == 192 && o.outHeight == 192) File(dir(ctx), "${f.nameWithoutExtension}.own").writeText("1") }
        done.writeText("1")
    }

    fun remove(ctx: Context, appId: String) { file(ctx, appId).delete(); miss(ctx, appId).delete(); File(dir(ctx), "$appId.own").delete() }

    fun wipe(ctx: Context) { dir(ctx).listFiles()?.filter { it.name != "migrated" }?.forEach { it.delete() } }
    /** Opgehaalde logo's opnieuw laten ophalen; zelf gekozen plaatjes blijven. */
    fun clear(ctx: Context) { val own = dir(ctx).listFiles().orEmpty().filter { it.extension == "own" }.map { it.nameWithoutExtension }.toSet(); dir(ctx).listFiles()?.filter { it.nameWithoutExtension !in own }?.forEach { it.delete() } }

    /** Geeft het opgeslagen logo, of haalt het één keer op (en onthoudt een misser 24 uur). */
    suspend fun ensure(hub: HubApp, app: AppEntry): Bitmap? = withContext(Dispatchers.IO) {
        cached(hub, app.id)?.let { return@withContext it }
        val m = miss(hub, app.id); if (m.exists() && System.currentTimeMillis() - m.lastModified() < 24 * 3600_000L) return@withContext null
        if (!inflight.add(app.id)) return@withContext null
        try {
            val profile = hub.store.profiles.get().firstOrNull { it.id == app.profileId } ?: return@withContext null
            val u = java.net.URI(AppLauncher.resolve(app, profile, hub.clients.hub(profile))); val port = if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80
            val hit = WebProbe.probe(u.host, port) ?: return@withContext null   // nu niet bereikbaar: later nog eens proberen
            for (link in IconLinks.candidates(hit.html, hit.url).take(5)) {
                val bytes = WebProbe.fetch(link) ?: continue
                val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: continue
                if (bmp.width < 16) continue
                val scaled = if (bmp.width > 160) Bitmap.createScaledBitmap(bmp, 160, (160f * bmp.height / bmp.width).toInt().coerceAtLeast(1), true) else bmp
                file(hub, app.id).outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
                m.delete(); return@withContext scaled
            }
            m.writeText("x"); null
        } catch (_: Exception) { null } finally { inflight.remove(app.id) }
    }
    /** Zelf gekozen plaatje (gaat vóór het merklogo). */
    fun isOwn(ctx: Context, appId: String) = File(dir(ctx), "$appId.own").exists()
}

/** Volgorde: eigen plaatje, zelf gekozen pictogram, merklogo, logo van de website, letter. */
@Composable
fun AppIcon(app: AppEntry, size: Dp, modifier: Modifier = Modifier, reload: Int = 0) {
    val ctx = LocalContext.current; val hub = ctx.hub; val own = remember(app.id, reload) { AppIconStore.isOwn(ctx, app.id) }; val brand = remember(app.brand, app.name) { nl.serverhub.ui.brandOf(app) }
    val chosen = IconCatalog.chosen(app); if (!own && chosen != null) { nl.serverhub.ui.SymbolTile(chosen, app.name, size, modifier); return }
    if (!own && brand != null) { nl.serverhub.ui.BrandTile(brand, size, modifier); return }
    val bmp by produceState<Bitmap?>(null, app.id, app.url, reload) { value = AppIconStore.ensure(hub, app) }; val b = bmp
    if (b != null) Box(modifier.size(size).clip(RoundedCornerShape(size * 0.26f)).background(if (own) androidx.compose.ui.graphics.Color.Transparent else nl.serverhub.ui.deck.cardHover)) { Image(b.asImageBitmap(), app.name, Modifier.fillMaxSize().padding(if (own) 0.dp else size * 0.16f), contentScale = if (own) ContentScale.Crop else ContentScale.Fit) }
    else nl.serverhub.ui.LetterTile(app.name, size, modifier)
}
