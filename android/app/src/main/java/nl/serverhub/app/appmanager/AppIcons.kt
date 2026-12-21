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
import nl.serverhub.app.ui.IconCatalog
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Zoekt het echte logo van een app: het icoon dat de website zelf aanbiedt (apple-touch-icon / favicon). */
object IconLinks {
    private val LINK = Regex("<link\\s[^>]*>", RegexOption.IGNORE_CASE)
    private fun attr(tag: String, name: String) = Regex("""\b$name\s*=\s*("([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE).find(tag)?.let { it.groups[2]?.value ?: it.groups[3]?.value ?: it.groups[4]?.value }

    /** Kandidaten, beste eerst: apple-touch-icon, grootste "sizes", daarna overige; svg wordt overgeslagen (Android kan dat niet decoderen). */
    fun candidates(html: String, base: HttpUrl): List<String> {
        data class C(val url: String, val score: Int)
        val found = LINK.findAll(html).mapNotNull { m ->
            val tag = m.value; val rel = attr(tag, "rel")?.lowercase() ?: return@mapNotNull null
            if (!rel.contains("icon")) return@mapNotNull null
            val href = attr(tag, "href") ?: return@mapNotNull null
            if (href.startsWith("data:") || href.substringBefore('?').endsWith(".svg", true) || attr(tag, "type")?.contains("svg", true) == true) return@mapNotNull null
            val url = base.resolve(href)?.toString() ?: return@mapNotNull null
            val size = attr(tag, "sizes")?.substringBefore('x')?.toIntOrNull() ?: 0
            C(url, (if (rel.contains("apple-touch")) 1000 else 0) + size)
        }.sortedByDescending { it.score }.map { it.url }.toList()
        val b = base.newBuilder().encodedPath("/").query(null).fragment(null).build()
        return (found + listOf(b.resolve("/apple-touch-icon.png")!!.toString(), b.resolve("/favicon.ico")!!.toString())).distinct()
    }
}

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
        miss(ctx, appId).delete(); true
    }.getOrDefault(false)

    fun remove(ctx: Context, appId: String) { file(ctx, appId).delete(); miss(ctx, appId).delete() }

    fun clear(ctx: Context) { dir(ctx).listFiles()?.forEach { it.delete() } }

    /** Geeft het opgeslagen logo, of haalt het één keer op (en onthoudt een misser 24 uur). */
    suspend fun ensure(hub: HubApp, app: AppEntry): Bitmap? = withContext(Dispatchers.IO) {
        cached(hub, app.id)?.let { return@withContext it }
        val m = miss(hub, app.id); if (m.exists() && System.currentTimeMillis() - m.lastModified() < 24 * 3600_000L) return@withContext null
        if (!inflight.add(app.id)) return@withContext null
        try {
            val profile = hub.store.profiles.get().firstOrNull { it.id == app.profileId } ?: return@withContext null
            val http = hub.clients.http(profile).newBuilder().callTimeout(6, TimeUnit.SECONDS).followRedirects(true).build()
            val page = runCatching { http.newCall(Request.Builder().url(app.url).get().build()).execute().use { r ->
                (r.request.url) to (r.body?.source()?.let { s -> runCatching { s.request(131072); s.buffer.clone().readUtf8() }.getOrDefault("") }.orEmpty())
            } }.getOrNull()
            val base = page?.first ?: app.url.toHttpUrlOrNull() ?: return@withContext null
            for (u in IconLinks.candidates(page?.second.orEmpty(), base)) {
                val bytes = runCatching { http.newCall(Request.Builder().url(u).get().build()).execute().use { r -> if (r.isSuccessful) r.body?.source()?.let { s -> s.request(600_000); s.buffer.clone().readByteArray() } else null } }.getOrNull() ?: continue
                val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: continue
                if (bmp.width < 16) continue
                val scaled = if (bmp.width > 160) Bitmap.createScaledBitmap(bmp, 160, (160f * bmp.height / bmp.width).toInt().coerceAtLeast(1), true) else bmp
                file(hub, app.id).outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
                m.delete(); return@withContext scaled
            }
            m.writeText("x"); null
        } finally { inflight.remove(app.id) }
    }
}

/** Toont het echte logo van de app; tot dat er is (of als de site er geen heeft) het gekozen vector-icoon. */
@Composable
fun AppIcon(app: AppEntry, size: Dp, modifier: Modifier = Modifier, pickable: Boolean = false) {
    val ctx = LocalContext.current; val hub = ctx.hub
    var version by remember { mutableIntStateOf(0) }
    val bmp by produceState<Bitmap?>(AppIconStore.cached(ctx, app.id), app.id, app.url, version) { value = AppIconStore.cached(ctx, app.id) ?: AppIconStore.ensure(hub, app) }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && AppIconStore.saveFromUri(ctx, app.id, uri)) version++
    }
    val canPick = pickable && bmp == null
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .then(if (canPick) Modifier.clickable { picker.launch("image/*") } else Modifier), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), app.name, Modifier.fillMaxSize().padding(size * 0.12f), contentScale = ContentScale.Fit)
        else Icon(IconCatalog.get(app.icon), null, Modifier.size(size * 0.55f), tint = MaterialTheme.colorScheme.primary)
        if (canPick) Box(Modifier.align(Alignment.BottomEnd).size(size * 0.38f).clip(androidx.compose.foundation.shape.CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
            Icon(androidx.compose.material.icons.Icons.Rounded.AddAPhoto, "Add photo", Modifier.size(size * 0.24f), tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}
