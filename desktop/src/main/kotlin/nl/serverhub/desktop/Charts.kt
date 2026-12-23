package nl.serverhub.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Kleine lijn zonder assen, voor in een kaart. */
@Composable
fun Sparkline(values: List<Double>, max: Double? = null, color: Color = deck.accent, height: Dp = 34.dp) = Canvas(Modifier.fillMaxWidth().height(height)) {
    if (values.size < 2) return@Canvas
    val m = (max ?: values.max()).coerceAtLeast(1e-6); val step = size.width / (values.size - 1); val line = Path(); val fill = Path(); val pad = 2f
    values.forEachIndexed { i, v -> val x = i * step; val y = pad + (size.height - 2 * pad) * (1f - (v / m).toFloat().coerceIn(0f, 1f)); if (i == 0) { line.moveTo(x, y); fill.moveTo(x, size.height); fill.lineTo(x, y) } else { line.lineTo(x, y); fill.lineTo(x, y) } }
    fill.lineTo(size.width, size.height); fill.close()
    drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), Color.Transparent))); drawPath(line, color, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

data class Series(val name: String, val values: List<Double?>, val color: Color)

/** Grafiek met assen; ga er met de muis overheen voor de precieze waarde. [times] hoort bij de punten; null in een reeks = geen gegevens. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TimeChart(times: List<Long>, series: List<Series>, max: Double?, format: (Double) -> String, modifier: Modifier = Modifier, height: Dp = 190.dp) {
    if (times.size < 2) { Box(modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) { Muted("Collecting data…") }; return }
    val top = max ?: nice(series.flatMap { it.values.filterNotNull() }.maxOrNull() ?: 1.0)
    var hover by remember { mutableStateOf<Float?>(null) }; var width by remember { mutableStateOf(1) }; val line = deck.line; val strong = deck.lineStrong; val card = deck.card
    val from = times.first(); val span = (times.last() - from).coerceAtLeast(1)
    Row(modifier.fillMaxWidth()) {
        Column(Modifier.width(62.dp).height(height).padding(end = 8.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) { listOf(top, top / 2, 0.0).forEach { Text(format(it), color = deck.faint, style = MaterialTheme.typography.labelSmall, maxLines = 1) } }
        Column(Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth().height(height).onSizeChanged { width = it.width.coerceAtLeast(1) }
                .onPointerEvent(PointerEventType.Move) { hover = it.changes.first().position.x }.onPointerEvent(PointerEventType.Exit) { hover = null }) {
                val at = hover?.let { h -> val t = from + span * (h / width).coerceIn(0f, 1f); times.indices.minByOrNull { kotlin.math.abs(times[it] - t) } }
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width; val h = size.height
                    fun x(i: Int) = w * ((times[i] - from).toFloat() / span)
                    fun y(v: Double) = h * (1f - (v / top).toFloat().coerceIn(0f, 1f))
                    for (i in 0..4) drawLine(line, Offset(0f, h * i / 4), Offset(w, h * i / 4), 1f)
                    series.forEachIndexed { n, s ->
                        val path = Path(); val fill = Path(); var open = false; var startX = 0f; var lastX = 0f
                        fun closeFill() { if (open) { fill.lineTo(lastX, h); fill.lineTo(startX, h); fill.close(); open = false } }
                        s.values.forEachIndexed { i, v -> if (v == null || i >= times.size) { closeFill(); return@forEachIndexed }; val px = x(i); val py = y(v); if (!open) { path.moveTo(px, py); fill.moveTo(px, h); fill.lineTo(px, py); startX = px; open = true } else { path.lineTo(px, py); fill.lineTo(px, py) }; lastX = px }
                        closeFill()
                        if (n == 0) drawPath(fill, Brush.verticalGradient(listOf(s.color.copy(alpha = 0.24f), Color.Transparent)))
                        drawPath(path, s.color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                    if (at != null) { drawLine(strong, Offset(x(at), 0f), Offset(x(at), h), 1.dp.toPx()); series.forEach { s -> s.values.getOrNull(at)?.let { v -> drawCircle(card, 5.dp.toPx(), Offset(x(at), y(v))); drawCircle(s.color, 3.5.dp.toPx(), Offset(x(at), y(v))) } } }
                }
                if (at != null) {
                    val px = with(LocalDensity.current) { (width * ((times[at] - from).toFloat() / span)).toDp() }; val w = with(LocalDensity.current) { width.toDp() }; val shape = RoundedCornerShape(9.dp)
                    Column(Modifier.offset(x = if (px > w / 2) (px - 172.dp).coerceAtLeast(0.dp) else px + 12.dp, y = 8.dp).width(160.dp).background(deck.cardHover, shape).border(1.dp, deck.lineStrong, shape).padding(10.dp, 7.dp)) {
                        Text(Fmt.date(times[at]), color = deck.muted, style = MaterialTheme.typography.labelSmall)
                        series.forEach { s -> Row(verticalAlignment = Alignment.CenterVertically) { Dot(s.color, 7.dp); Spacer(Modifier.width(7.dp)); Text(s.name, Modifier.weight(1f), color = deck.muted, style = MaterialTheme.typography.labelMedium); Text(s.values.getOrNull(at)?.let(format) ?: "–", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium) } }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) { listOf(from, from + span / 2, times.last()).forEach { Text(Fmt.time(it), color = deck.faint, style = MaterialTheme.typography.labelSmall) } }
        }
    }
}
private fun nice(v: Double): Double { if (v <= 0) return 1.0; val p = Math.pow(10.0, Math.floor(Math.log10(v))); return listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * p >= v } * p }

@Composable
fun Ring(percent: Double, size: Dp = 74.dp, label: String? = null, color: Color = levelColor(percent)) {
    val track = deck.line
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) { val sw = this.size.minDimension * 0.1f; val o = Offset(sw / 2, sw / 2); val s = Size(this.size.width - sw, this.size.height - sw); drawArc(track, -90f, 360f, false, o, s, style = Stroke(sw)); drawArc(color, -90f, 360f * (percent / 100).toFloat().coerceIn(0f, 1f), false, o, s, style = Stroke(sw, cap = StrokeCap.Round)) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(Fmt.percent(percent), fontWeight = FontWeight.SemiBold, fontSize = (size.value * 0.2f).sp); if (label != null) Text(label, color = deck.muted, style = MaterialTheme.typography.labelSmall) }
    }
}
