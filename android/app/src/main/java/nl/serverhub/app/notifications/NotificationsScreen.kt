package nl.serverhub.app.notifications

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import nl.serverhub.app.model.NotifCategory
import nl.serverhub.app.model.NotifRule
import nl.serverhub.app.monitoring.Alert
import nl.serverhub.app.storage.HubStore
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*

private val LIMITS = setOf(NotifCategory.CPU, NotifCategory.RAM, NotifCategory.DISK)

@Composable
fun NotificationsScreen(back: () -> Unit) {
    val hub = rememberHub(); val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val l by hub.store.notifHistory.flow.collectAsState(initial = emptyList()); val rules by hub.store.notifRules.flow.collectAsState(initial = HubStore.defaultRules()); val settings by hub.store.settings.flow.collectAsState(initial = null); var tab by remember { mutableIntStateOf(0) }
    fun allowed() = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    var ok by remember { mutableStateOf(allowed()) }; val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok = allowed(); if (!ok) runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)) } }
    // gelezen zodra je het scherm weer verlaat, zodat je nu nog ziet wat nieuw is
    DisposableEffect(Unit) { onDispose { hub.appScope.launch { hub.store.notifHistory.update { h -> h.map { it.copy(read = true) } } } } }
    fun save(n: NotifRule) { scope.launch { hub.store.notifRules.update { x -> x.map { if (it.category == n.category) n else it } } } }
    CompositionLocalProvider(LocalBack provides back) { Page("Notifications", null, { if (tab == 0 && l.isNotEmpty()) GhostButton("Clear all") { scope.launch { hub.store.notifHistory.set(emptyList()) } } }, { Segments(listOf("Messages", "When to warn"), tab) { tab = it }; Spacer(Modifier.height(14.dp)) }, gap = if (tab == 0) 2.dp else 12.dp) {
        if (!ok) item("allow") { WarnBox("Android does not allow ServerDeck to show notifications.") { GhostButton("Allow") { if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) } } }
        if (tab == 0) {
            if (l.isEmpty()) item("none") { Empty(Icons.Rounded.NotificationsNone, "No notifications", "You get a message here when a server goes offline, a disk fills up, or something stops working.") }
            val s = l.sortedByDescending { it.time }; items(s.size, { s[it].id }) { i -> val n = s[i]; val good = n.title.contains("back online", true)
                RowItem { Icon(if (good) Icons.Rounded.CheckCircle else if (n.high) Icons.Rounded.ErrorOutline else Icons.Rounded.WarningAmber, null, Modifier.size(22.dp), tint = if (good) deck.ok else if (n.high) deck.bad else deck.warn); Spacer(Modifier.width(14.dp)); Column(Modifier.weight(1f)) { Text(n.title, fontWeight = if (n.read) FontWeight.Normal else FontWeight.SemiBold); Muted(n.text, style = MaterialTheme.typography.bodySmall); Small(Fmt.ago(n.time), color = deck.faint) }; if (!n.read) Dot(deck.accent) } }
        } else {
            item("how") { val m = settings?.backgroundCheckMinutes ?: 15; Muted(if (m > 0) "ServerDeck looks every ${m} minutes in the background and tells you once when something changes." else "Checking in the background is off. Turn it on in Settings to get notifications when the app is closed.") }
            item("rules") { Panel(Modifier.fillMaxWidth()) { rules.forEachIndexed { i, r -> if (i > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp), color = deck.line); SwitchRow(r.category.label, r.enabled) { save(r.copy(enabled = it)) }
                if (r.enabled) { if (r.category in LIMITS) { var v by remember(r.threshold) { mutableFloatStateOf(r.threshold.toFloat()) }; Row(verticalAlignment = Alignment.CenterVertically) { Small("From ${v.toInt()}%", Modifier.width(76.dp)); Slider(v, { v = it }, Modifier.weight(1f), valueRange = 50f..99f, onValueChangeFinished = { save(r.copy(threshold = v.toInt())) }) } }; CheckRow("Important: also with sound", r.highPriority) { save(r.copy(highPriority = it)) } } } } }
            item("test") { OutlineButton("Send a test notification", Icons.Rounded.NotificationsActive) { scope.launch { hub.notifier.post(Alert(NotifCategory.SERVER, "Test notification", "Notifications work on this phone.", false)) } } }
        }
    } }
}
