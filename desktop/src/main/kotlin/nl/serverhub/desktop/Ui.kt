package nl.serverhub.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.text.DecimalFormat

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Err(val message: String) : Load<Nothing>
}

class Loader<T>(private val scope: CoroutineScope, private val block: suspend () -> T) {
    var state by mutableStateOf<Load<T>>(Load.Loading); private set
    fun reload(silent: Boolean = false) {
        if (!silent) state = Load.Loading
        scope.launch { state = try { Load.Ok(block()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { nl.serverhub.app.diagnostics.ErrorSink.log("load", e.message); Load.Err(e.message ?: e.javaClass.simpleName) } }
    }
}

@Composable
fun <T> rememberLoader(vararg keys: Any?, block: suspend () -> T): Loader<T> {
    val scope = rememberCoroutineScope()
    val l = remember(*keys) { Loader(scope, block) }
    LaunchedEffect(l) { l.reload() }
    return l
}

@Composable
fun <T> Loader<T>.Show(content: @Composable (T) -> Unit) {
    when (val s = state) {
        is Load.Loading -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is Load.Err -> ErrorBox(s.message) { reload() }
        is Load.Ok -> content(s.value)
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, accent: Boolean = false, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    val border = BorderStroke(1.dp, if (accent) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outlineVariant)
    val inner: @Composable ColumnScope.() -> Unit = { Column(Modifier.padding(16.dp), content = content) }
    if (onClick != null) Card(onClick = onClick, modifier = modifier, shape = shape, colors = colors, border = border, content = inner)
    else Card(modifier = modifier, shape = shape, colors = colors, border = border, content = inner)
}

@Composable
fun ErrorBox(msg: String, onRetry: (() -> Unit)? = null) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f), border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) { Text(msg, Modifier.weight(1f)); if (onRetry != null) TextButton(onRetry) { Text("Retry") } }
    }
}

@Composable
fun InfoBox(msg: String) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))) {
        Text(msg, Modifier.padding(12.dp))
    }
}

@Composable fun Section(title: String) { Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp)) }

@Composable fun KV(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) { Text(k, Modifier.weight(0.4f), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(v, Modifier.weight(0.6f), fontWeight = FontWeight.Medium) }
}

@Composable fun Dot(c: Color, size: Int = 10) { Box(Modifier.size(size.dp).background(c, androidx.compose.foundation.shape.CircleShape)) }

@Composable
fun Gauge(percent: Double, label: String, size: Int = 96) {
    val p = (percent / 100).toFloat().coerceIn(0f, 1f)
    val c = when { percent >= 90 -> Bad; percent >= 75 -> Warn; else -> MaterialTheme.colorScheme.primary }
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val sw = this.size.minDimension * 0.12f
            drawArc(track, 135f, 270f, false, Offset(sw / 2, sw / 2), Size(this.size.width - sw, this.size.height - sw), style = Stroke(sw, cap = StrokeCap.Round))
            drawArc(c, 135f, 270f * p, false, Offset(sw / 2, sw / 2), Size(this.size.width - sw, this.size.height - sw), style = Stroke(sw, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("${percent.toInt()}%", fontWeight = FontWeight.Bold, fontSize = 18.sp); Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
fun LineChart(values: List<Double>, modifier: Modifier = Modifier, max: Double? = null) {
    if (values.size < 2) return
    val m = (max ?: (values.maxOrNull() ?: 1.0)).coerceAtLeast(1e-6)
    val color = MaterialTheme.colorScheme.primary; val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.fillMaxWidth().height(70.dp)) {
        val w = size.width; val h = size.height
        for (i in 0..2) drawLine(grid, Offset(0f, h * i / 2f), Offset(w, h * i / 2f), 1f)
        val step = w / (values.size - 1); val path = Path(); val fill = Path()
        values.forEachIndexed { i, v -> val x = i * step; val y = h - (h * (v / m).toFloat().coerceIn(0f, 1f)); if (i == 0) { path.moveTo(x, y); fill.moveTo(x, h); fill.lineTo(x, y) } else { path.lineTo(x, y); fill.lineTo(x, y) } }
        fill.lineTo(w, h); fill.close()
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.3f), Color.Transparent))); drawPath(path, color, style = Stroke(3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun Bar(percent: Double, modifier: Modifier = Modifier) {
    LinearProgressIndicator(progress = { (percent / 100).toFloat().coerceIn(0f, 1f) }, modifier.fillMaxWidth().height(8.dp),
        color = if (percent >= 90) Bad else if (percent >= 75) Warn else MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String = "Confirm", danger: Boolean = false, onYes: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton({ onYes(); onDismiss() }) { Text(confirm, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

@Composable
fun LogDialog(title: String, lines: List<String>, onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text(title) }, modifier = Modifier.widthIn(min = 640.dp), text = {
        androidx.compose.foundation.layout.Box(Modifier.heightIn(max = 460.dp)) {
            androidx.compose.foundation.lazy.LazyColumn { items(lines.size) { Text(lines[it], fontFamily = FontFamily.Monospace, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Clip) } }
        }
    }, confirmButton = { TextButton(onClose) { Text("Close") } })
}

object Fmt {
    fun bytes(b: Long): String {
        if (b < 1024) return "$b B"
        val u = arrayOf("KB", "MB", "GB", "TB", "PB"); var v = b.toDouble(); var i = -1
        while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
        return DecimalFormat(if (v >= 100) "0" else "0.0").format(v) + " " + u[i]
    }
    fun rate(bps: Double) = bytes(bps.toLong()) + "/s"
    fun uptime(s: Long): String { val d = s / 86400; val h = (s % 86400) / 3600; val m = (s % 3600) / 60; return if (d > 0) "${d}d ${h}h" else if (h > 0) "${h}h ${m}m" else "${m}m" }
    fun ago(t: Long): String { val s = (System.currentTimeMillis() - t) / 1000; return when { t <= 0 -> "never"; s < 60 -> "just now"; s < 3600 -> "${s / 60} min ago"; s < 86400 -> "${s / 3600} h ago"; else -> "${s / 86400} d ago" } }
}
