package nl.serverhub.app.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*

/** Wat ServerDeck op je servers heeft gedaan; wordt alleen op dit toestel bewaard. */
@Composable
fun AuditScreen(back: () -> Unit) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val all by hub.store.audit.flow.collectAsState(initial = emptyList()); val l = all.reversed(); var clear by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalBack provides back) { Page("What was done", "Restarts, updates, deleted files and other important actions", { if (l.isNotEmpty()) GhostButton("Clear") { clear = true } }, gap = 2.dp) {
        if (l.isEmpty()) item { Empty(Icons.Rounded.History, "Nothing yet", "When you restart, update or delete something on a server, it is listed here.") }
        items(l.size) { i -> val a = l[i]; RowItem { Icon(if (a.ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, if (a.ok) "Succeeded" else "Failed", Modifier.size(20.dp), tint = if (a.ok) deck.ok else deck.bad); Spacer(Modifier.width(14.dp)); Column(Modifier.weight(1f)) { Text("${a.action} ${a.target}".trim(), maxLines = 2); if (a.detail.isNotBlank()) Small(a.detail, maxLines = 3); Small(Fmt.date((a.time * 1000).toLong()), color = deck.faint) } } }
    } }
    if (clear) ConfirmDialog("Clear this list?", "Only the list on this phone is emptied.", "Clear", onYes = { scope.launch { hub.store.audit.set(emptyList()) } }, onDismiss = { clear = false })
}
