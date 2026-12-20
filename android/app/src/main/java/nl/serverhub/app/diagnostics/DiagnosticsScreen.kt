package nl.serverhub.app.diagnostics

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.ui.*
import java.io.File

object Diagnostics {
    suspend fun report(hub: nl.serverhub.app.HubApp): String {
        val p = hub.store.activeProfile()
        val snap = hub.monitor.snapshot.value
        val sb = StringBuilder()
        sb.appendLine("SERVER HUB ${nl.serverhub.app.BuildConfig.VERSION_NAME} diagnostiek")
        sb.appendLine("Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        sb.appendLine("Profiel: ${p?.name ?: "-"} (${p?.connectionType ?: "-"}) modus=${p?.backend ?: "-"}")
        sb.appendLine("Verbinding: ${hub.monitor.conn.value}  fout=${snap.error ?: "geen"}")
        sb.appendLine("Apps: ${hub.store.apps.get().size}, tabs: ${hub.tabs.tabs.value.size}")
        sb.appendLine("\n-- Foutlogboek (geen geheimen) --")
        hub.store.errorLog.get().takeLast(100).forEach { sb.appendLine("${java.util.Date(it.time)} ${it.level}/${it.tag}: ${it.message}") }
        File(hub.filesDir, "last_crash.txt").takeIf { it.exists() }?.let { sb.appendLine("\n-- Laatste crash --\n${it.readText()}") }
        return sb.toString()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(nav: NavHostController) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val ctx = LocalContext.current; val profile by rememberActiveProfile()
    val log by hub.store.errorLog.flow.collectAsState(initial = emptyList())
    val conn by hub.store.connHistory.flow.collectAsState(initial = emptyList())
    var result by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var running by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text("Diagnostiek") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Terug") } }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button({ scope.launch {
                running = true
                val out = mutableListOf<Pair<String, String>>()
                val p = profile
                if (p == null) out += "Profiel" to "GEEN PROFIEL" else {
                    out += "Profiel" to "OK (${p.name})"
                    val b = hub.clients.backend(p)
                    out += "Backend" to if (b == null) "NIET BESCHIKBAAR: inloggegevens ontbreken" else "OK (${p.backend})"
                    if (b != null) {
                        out += "Systeemgegevens" to runCatching { b.system().let { "OK ${it.hostname}, cpu ${"%.0f".format(it.cpuPercent)}%" } }.getOrElse { "MISLUKT: ${it.message}" }
                        out += "Docker" to runCatching { b.docker().let { if (it.available) "OK ${it.containers.size} containers" else "NIET BESCHIKBAAR: ${it.error}" } }.getOrElse { "MISLUKT: ${it.message}" }
                        out += "Services" to runCatching { "OK ${b.services().size}" }.getOrElse { "MISLUKT: ${it.message}" }
                    }
                    out += "AMP" to (hub.clients.amp(p)?.let { runCatching { it.instances().size.let { n -> "OK $n instances" } }.getOrElse { e -> "MISLUKT: ${e.message}" } } ?: "NIET INGESTELD")
                    out += "Immich" to (hub.clients.immich(p)?.let { runCatching { if (it.ping()) "OK" else "geen pong" }.getOrElse { e -> "MISLUKT: ${e.message}" } } ?: "NIET INGESTELD")
                    out += "n8n" to (hub.clients.n8n(p)?.let { runCatching { "OK ${it.workflows().size} workflows" }.getOrElse { e -> "MISLUKT: ${e.message}" } } ?: "NIET INGESTELD")
                }
                result = out; running = false
            } }, Modifier.fillMaxWidth(), enabled = !running) { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text(if (running) "Bezig…" else "Alle verbindingen testen") }
            result.forEach { (k, v) -> HubCard(contentPadding = PaddingValues(12.dp)) { Row { StatusDot(if (v.startsWith("OK")) Status.OK else if (v.startsWith("NIET")) Status.UNKNOWN else Status.BAD); Spacer(Modifier.width(10.dp)); Column { Text(k, style = MaterialTheme.typography.titleMedium); Text(v, style = MaterialTheme.typography.bodyMedium) } } } }
            SectionHeader("Foutlogboek (${log.size})")
            if (log.isEmpty()) Text("Geen fouten gelogd.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            log.takeLast(30).reversed().forEach { Text("${Fmt.time(it.time)} ${it.level}/${it.tag}: ${it.message}", style = MonoStyle) }
            SectionHeader("Verbindingsgeschiedenis")
            conn.takeLast(10).reversed().forEach { Text("${Fmt.time(it.time)} ${if (it.ok) "OK" else "FOUT"} ${it.detail}", style = MonoStyle) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ scope.launch {
                    val txt = Diagnostics.report(hub); val f = File(ctx.cacheDir, "open").apply { mkdirs() }.let { File(it, "serverhub-diagnostiek.txt") }; f.writeText(txt)
                    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Diagnostiek delen"))
                } }) { Icon(Icons.Rounded.Share, null); Spacer(Modifier.width(6.dp)); Text("Exporteren") }
                OutlinedButton({ scope.launch { hub.store.errorLog.set(emptyList()) } }) { Text("Log wissen") }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
