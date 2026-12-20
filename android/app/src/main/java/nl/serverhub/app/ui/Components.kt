package nl.serverhub.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DecimalFormat

enum class Status { OK, WARN, BAD, UNKNOWN }

@Composable
fun statusColor(s: Status): Color = when (s) {
    Status.OK -> Palette.ok; Status.WARN -> Palette.warn; Status.BAD -> Palette.bad; Status.UNKNOWN -> MaterialTheme.colorScheme.outline
}

@Composable
fun StatusDot(status: Status, modifier: Modifier = Modifier, size: Int = 10) {
    val c by animateColorAsState(statusColor(status), label = "dot")
    Box(modifier.size(size.dp).clip(CircleShape).background(c))
}

@Composable
fun HubCard(
    modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, accentBorder: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(16.dp), content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    val grad = Brush.verticalGradient(listOf(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.surfaceContainer))
    val glow = if (accentBorder) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f) else Color.Transparent
    val colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    val border = BorderStroke(1.dp, if (accentBorder) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant)
    val inner: @Composable ColumnScope.() -> Unit = { Column(Modifier.background(grad).background(Brush.horizontalGradient(listOf(glow, Color.Transparent))).padding(contentPadding), content = content) }
    if (onClick != null) Card(onClick = onClick, modifier = modifier, shape = shape, colors = colors, border = border, content = inner)
    else Card(modifier = modifier, shape = shape, colors = colors, border = border, content = inner)
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
fun ErrorBanner(message: String, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.ErrorOutline, null, tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(10.dp))
            Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (onRetry != null) TextButton(onRetry) { Text("Opnieuw") }
        }
    }
}

@Composable
fun InfoBanner(message: String, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Info, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp)); Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
fun EmptyState(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, text: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f))
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (actionLabel != null && onAction != null) { Spacer(Modifier.height(16.dp)); Button(onAction) { Text(actionLabel) } }
    }
}

/** Animated ring gauge 0..100. */
@Composable
fun RingGauge(percent: Double, label: String, modifier: Modifier = Modifier, size: Int = 84, color: Color? = null) {
    val anim = LocalHubExtras.current.animations
    val p by animateFloatAsState((percent / 100.0).toFloat().coerceIn(0f, 1f), if (anim) tween(700, easing = FastOutSlowInEasing) else snap(), label = "ring")
    val c = color ?: when { percent >= 90 -> Palette.bad; percent >= 75 -> Palette.warn; else -> MaterialTheme.colorScheme.primary }
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val sw = this.size.minDimension * 0.12f
            drawArc(track, 135f, 270f, false, topLeft = Offset(sw / 2, sw / 2), size = Size(this.size.width - sw, this.size.height - sw), style = Stroke(sw, cap = StrokeCap.Round))
            drawArc(c, 135f, 270f * p, false, topLeft = Offset(sw / 2, sw / 2), size = Size(this.size.width - sw, this.size.height - sw), style = Stroke(sw, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${percent.toInt()}%", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Eenvoudige lijngrafiek met vulling; values in [0, max]. */
@Composable
fun LineChart(values: List<Double>, modifier: Modifier = Modifier, max: Double? = null, color: Color = MaterialTheme.colorScheme.primary) {
    val m = (max ?: (values.maxOrNull() ?: 1.0)).coerceAtLeast(1e-6)
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.fillMaxWidth().height(70.dp)) {
        val w = size.width; val h = size.height
        for (i in 0..2) drawLine(grid, Offset(0f, h * i / 2f), Offset(w, h * i / 2f), 1f)
        if (values.size < 2) return@Canvas
        val step = w / (values.size - 1)
        val path = Path(); val fill = Path()
        values.forEachIndexed { i, v ->
            val x = i * step; val y = h - (h * (v / m).toFloat().coerceIn(0f, 1f))
            if (i == 0) { path.moveTo(x, y); fill.moveTo(x, h); fill.lineTo(x, y) } else { path.lineTo(x, y); fill.lineTo(x, y) }
        }
        fill.lineTo(w, h); fill.close()
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), Color.Transparent)))
        drawPath(path, color, style = Stroke(3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun HubTextField(
    value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    password: Boolean = false, singleLine: Boolean = true, keyboard: KeyboardType = KeyboardType.Text, placeholder: String? = null,
    enabled: Boolean = true, supporting: String? = null, isError: Boolean = false,
) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, onValueChange, modifier.fillMaxWidth(), enabled = enabled, label = { Text(label) }, singleLine = singleLine, isError = isError,
        placeholder = placeholder?.let { { Text(it) } }, supportingText = supporting?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard),
        visualTransformation = if (password && !show) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (password) ({ IconButton({ show = !show }) { Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Toon/verberg") } }) else null,
        shape = RoundedCornerShape(14.dp),
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirmLabel: String = "Bevestigen", danger: Boolean = false, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton({ onConfirm(); onDismiss() }) { Text(confirmLabel, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) } },
        dismissButton = { TextButton(onDismiss) { Text("Annuleren") } })
}

@Composable
fun InputDialog(title: String, label: String, initial: String = "", confirmLabel: String = "OK", onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var v by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { HubTextField(v, { v = it }, label) },
        confirmButton = { TextButton({ onConfirm(v.trim()); onDismiss() }, enabled = v.isNotBlank()) { Text(confirmLabel) } },
        dismissButton = { TextButton(onDismiss) { Text("Annuleren") } })
}

@Composable
fun PillChip(text: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected, onClick, label = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) }, shape = RoundedCornerShape(50))
}

@Composable
fun KeyValueRow(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(k, Modifier.weight(0.42f), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(v, Modifier.weight(0.58f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun LoadingBox(modifier: Modifier = Modifier) { Box(modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }

object Fmt {
    fun bytes(b: Long): String {
        if (b < 1024) return "$b B"
        val u = arrayOf("KB", "MB", "GB", "TB", "PB"); var v = b.toDouble(); var i = -1
        while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
        return DecimalFormat(if (v >= 100) "0" else "0.0").format(v) + " " + u[i]
    }
    fun rate(bps: Double) = bytes(bps.toLong()) + "/s"
    fun uptime(s: Long): String {
        val d = s / 86400; val h = (s % 86400) / 3600; val m = (s % 3600) / 60
        return if (d > 0) "${d}d ${h}u" else if (h > 0) "${h}u ${m}m" else "${m}m"
    }
    fun ago(t: Long, now: Long = System.currentTimeMillis()): String {
        val s = (now - t) / 1000
        return when { t <= 0 -> "nooit"; s < 60 -> "zojuist"; s < 3600 -> "${s / 60} min geleden"; s < 86400 -> "${s / 3600} u geleden"; else -> "${s / 86400} d geleden" }
    }
    fun time(t: Long): String = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale("nl", "NL")).format(java.util.Date(t))
}
