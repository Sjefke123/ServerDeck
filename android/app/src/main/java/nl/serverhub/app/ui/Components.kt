package nl.serverhub.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import nl.serverhub.ui.*

/** Vraagt één regel tekst. */
@Composable
fun InputDialog(title: String, label: String, initial: String = "", confirmLabel: String = "OK", onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var v by remember { mutableStateOf(initial) }; val ok = v.isNotBlank(); fun go() { if (ok) { onDismiss(); onConfirm(v.trim()) } }
    DeckDialog(title, onDismiss, buttons = { OutlineButton("Cancel", onClick = onDismiss); PrimaryButton(confirmLabel, enabled = ok, onClick = ::go) }) { Field(label, v, { v = it }, onEnter = ::go) }
}

/** Keuzeveld met een lijstje. */
@Composable
fun Choice(label: String, value: String, icon: ImageVector?, options: List<String>, onPick: (Int) -> Unit) = Column { var open by remember { mutableStateOf(false) }
    Text(label, style = MaterialTheme.typography.labelMedium, color = deck.muted); Spacer(Modifier.height(6.dp)); Box { OutlineButton(value, icon) { open = true }; DeckMenu(open, { open = false }) { options.forEachIndexed { i, o -> MenuRow(o, checked = o == value) { onPick(i); open = false } } } }
}
