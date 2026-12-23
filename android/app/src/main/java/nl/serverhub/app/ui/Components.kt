package nl.serverhub.app.ui

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import nl.serverhub.ui.*

// Dunne laag over de gedeelde bouwstenen, zodat alle schermen er hetzelfde uitzien.
enum class Status { OK, WARN, BAD, UNKNOWN }
@Composable fun statusColor(s: Status): Color = when (s) { Status.OK -> deck.ok; Status.WARN -> deck.warn; Status.BAD -> deck.bad; Status.UNKNOWN -> deck.faint }
@Composable fun StatusDot(status: Status, modifier: Modifier = Modifier, size: Int = 9) = Dot(statusColor(status), size.dp, modifier)

@Composable fun HubCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, accentBorder: Boolean = false, contentPadding: PaddingValues = PaddingValues(16.dp), content: @Composable ColumnScope.() -> Unit) = Panel(modifier.fillMaxWidth(), accentBorder, onClick, contentPadding, content)
@Composable fun SectionHeader(title: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) = Section(title, modifier) { action?.invoke() }
@Composable fun ErrorBanner(message: String, onRetry: (() -> Unit)? = null) = ErrorBox(message, onRetry)
@Composable fun InfoBanner(message: String) = InfoBox(message)
@Composable fun EmptyState(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, text: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) = Empty(icon, title, text) { if (actionLabel != null && onAction != null) PrimaryButton(actionLabel, onClick = onAction) }
@Composable fun PillChip(text: String, selected: Boolean, onClick: () -> Unit) = FilterPill(text, selected, onClick = onClick)
@Composable fun KeyValueRow(k: String, v: String) = KV(k, v)
@Composable fun LoadingBox() = Loading()

@Composable
fun HubTextField(value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier.fillMaxWidth(), password: Boolean = false, singleLine: Boolean = true, keyboard: KeyboardType = KeyboardType.Text, placeholder: String? = null, supporting: String? = null, error: String? = null) =
    Field(label, value, onValueChange, modifier, placeholder.orEmpty(), password, error = error, hint = supporting, singleLine = singleLine, keyboard = if (password) KeyboardType.Password else keyboard)

@Composable
fun InputDialog(title: String, label: String, initial: String = "", confirmLabel: String = "OK", onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var v by remember { mutableStateOf(initial) }; val ok = v.isNotBlank(); fun go() { if (ok) { onDismiss(); onConfirm(v.trim()) } }
    DeckDialog(title, onDismiss, buttons = { OutlineButton("Cancel", onClick = onDismiss); PrimaryButton(confirmLabel, enabled = ok, onClick = ::go) }) { Field(label, v, { v = it }, onEnter = ::go) }
}

/** Kop van een scherm met pijl terug. */
@Composable
fun ScreenHeader(title: String, onBack: (() -> Unit)?, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) = CompositionLocalProvider(LocalBack provides onBack) { PageHeader(title, subtitle, actions) }
@Composable fun Note(text: String, modifier: Modifier = Modifier) = Text(text, modifier, color = deck.muted, style = MaterialTheme.typography.bodySmall)

/** Keuzeveld met een lijstje. */
@Composable
fun Choice(label: String, value: String, icon: ImageVector?, options: List<String>, onPick: (Int) -> Unit) = Column { var open by remember { mutableStateOf(false) }
    Text(label, style = MaterialTheme.typography.labelMedium, color = deck.muted); Spacer(Modifier.height(6.dp)); Box { OutlineButton(value, icon) { open = true }; DeckMenu(open, { open = false }) { options.forEachIndexed { i, o -> MenuRow(o, checked = o == value) { onPick(i); open = false } } } }
}
