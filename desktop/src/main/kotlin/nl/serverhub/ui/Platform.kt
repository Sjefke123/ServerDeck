package nl.serverhub.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import nl.serverhub.desktop.pickFile

// Wat op de computer anders is dan op de telefoon. Dezelfde namen bestaan in de Android-app.
const val DEVICE = "computer"; const val TAP = "Click"
val sansFont: FontFamily by lazy { FontFamily(Font("fonts/Inter-400.ttf", FontWeight.Normal), Font("fonts/Inter-500.ttf", FontWeight.Medium), Font("fonts/Inter-600.ttf", FontWeight.SemiBold), Font("fonts/Inter-700.ttf", FontWeight.Bold)) }
val monoFont: FontFamily by lazy { FontFamily(Font("fonts/Mono-400.ttf", FontWeight.Normal), Font("fonts/Mono-700.ttf", FontWeight.Bold)) }
val serifFont: FontFamily by lazy { FontFamily(Font("fonts/Serif-600.ttf", FontWeight.SemiBold)) }
val plainTextStyle: PlatformTextStyle = PlatformTextStyle(null, null)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Tip(text: String, content: @Composable () -> Unit) = if (text.isBlank()) content() else TooltipArea({
    Box(Modifier.background(deck.text, RoundedCornerShape(8.dp)).padding(horizontal = 9.dp, vertical = 5.dp)) { Text(text, color = if (deck.dark) Color(0xFF0A0D0B) else Color.White, style = MaterialTheme.typography.labelMedium) }
}, delayMillis = 450, content = content)

@Composable fun ScrollBar(adapter: ScrollbarAdapter, modifier: Modifier) = VerticalScrollbar(adapter, modifier.fillMaxHeight().padding(end = 3.dp, top = 2.dp, bottom = 2.dp), style = ScrollbarStyle(40.dp, 7.dp, CircleShape, 200, deck.lineStrong.copy(alpha = 0.6f), deck.muted))
@Composable fun ListScrollBar(state: LazyListState, modifier: Modifier) = ScrollBar(rememberScrollbarAdapter(state), modifier)

@Composable
fun rememberFileSaver(app: DeckHost): FileSaver { val scope = rememberCoroutineScope(); return remember(app) { FileSaver { name, busy, write ->
    val f = pickFile("Save as", true, name) ?: return@FileSaver
    busy(true); scope.launch { try { write(f); app.toasts.show("Saved as ${f.name}") } catch (e: CancellationException) { throw e } catch (e: Exception) { app.toasts.error(e) } finally { busy(false) } }
} } }
