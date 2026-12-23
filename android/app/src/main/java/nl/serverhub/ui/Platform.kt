package nl.serverhub.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// Wat op de telefoon anders is dan op de computer. Dezelfde namen bestaan in de computer-app.
object DeckFonts {
    lateinit var assets: android.content.res.AssetManager
    private fun f(name: String, w: FontWeight) = Font("fonts/$name.ttf", assets, w)
    val sans by lazy { FontFamily(f("Inter-400", FontWeight.Normal), f("Inter-500", FontWeight.Medium), f("Inter-600", FontWeight.SemiBold), f("Inter-700", FontWeight.Bold)) }
    val mono by lazy { FontFamily(f("Mono-400", FontWeight.Normal), f("Mono-700", FontWeight.Bold)) }
    val serif by lazy { FontFamily(f("Serif-600", FontWeight.SemiBold)) }
}
const val DEVICE = "phone"; const val TAP = "Tap"
val sansFont: FontFamily get() = DeckFonts.sans
val monoFont: FontFamily get() = DeckFonts.mono
val serifFont: FontFamily get() = DeckFonts.serif
val plainTextStyle: PlatformTextStyle = PlatformTextStyle(includeFontPadding = false)

/** Zweefhulp bestaat niet op een aanraakscherm; de knoppen hebben zelf al een beschrijving voor schermlezers. */
@Composable fun Tip(text: String, content: @Composable () -> Unit) = content()
@Composable fun ListScrollBar(state: LazyListState, modifier: Modifier) {}

/** Schrijft eerst naar een tijdelijk bestand en kopieert dat naar de plek die de gebruiker koos. */
@Composable
fun rememberFileSaver(app: DeckHost): FileSaver {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Pair<(Boolean) -> Unit, suspend (File) -> Unit>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        val (busy, write) = job ?: return@rememberLauncherForActivityResult; job = null
        if (uri == null) return@rememberLauncherForActivityResult
        busy(true)
        scope.launch {
            val tmp = File.createTempFile("save", ".tmp", ctx.cacheDir)
            try {
                write(tmp); withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri)!!.use { o -> tmp.inputStream().use { it.copyTo(o) } } }; app.toasts.show("Saved")
            } catch (e: CancellationException) { throw e } catch (e: Exception) { app.toasts.error(e) } finally { tmp.delete(); busy(false) }
        }
    }
    return remember(app) { FileSaver { name, busy, write -> job = busy to write; launcher.launch(name) } }
}
