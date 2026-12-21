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
        sb.appendLine("ServerDeck ${nl.serverhub.app.BuildConfig.VERSION_NAME} diagnostics")
        sb.appendLine("Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        sb.appendLine("Profile: ${p?.name ?: "-"} (${p?.connectionType ?: "-"}) modus=${p?.backend ?: "-"}")
        sb.appendLine("Connection: ${hub.monitor.conn.value}  error=${snap.error ?: "none"}")
        sb.appendLine("Apps: ${hub.store.apps.get().size}, tabs: ${hub.tabs.tabs.value.size}")
        sb.appendLine("\n-- Error log (no secrets) --")
        hub.store.errorLog.get().takeLast(100).forEach { sb.appendLine("${java.util.Date(it.time)} ${it.level}/${it.tag}: ${it.message}") }
        File(hub.filesDir, "last_crash.txt").takeIf { it.exists() }?.let { sb.appendLine("\n-- Last crash --\n${it.readText()}") }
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
        TopAppBar(title = { Text("Diagnostics") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.ArrowBack, "Back") } }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button({ scope.launch {
                running = true
                val out = mutableListOf<Pair<String, String>>()
                val p = profile
                if (p == null) out += "Profile" to "NO PROFILE" else {
                    out += "Profile" to "OK (${p.name})"
                    val b = hub.clients.backend(p)
                    out += "Backend" to if (b == null) "NOT AVAILABLE: login details missing" else "OK (${p.backend})"
                    if (b != null) {
                        out += "System data" to runCatching { b.system().let { "OK ${it.hostname}, cpu ${"%.0f".format(it.cpuPercent)}%" } }.getOrElse { "FAILED: ${it.message}" }
                        out += "Docker" to runCatching { b.docker().let { if (it.available) "OK ${it.containers.size} containers" else "NOT AVAILABLE: ${it.error}" } }.getOrElse { "FAILED: ${it.message}" }
                        out += "Services" to runCatching { "OK ${b.services().size}" }.getOrElse { "FAILED: ${it.message}" }
                    }
                }
                result = out; running = false
            } }, Modifier.fillMaxWidth(), enabled = !running) { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text(if (running) "Working…" else "Test all connections") }
            result.forEach { (k, v) -> HubCard(contentPadding = PaddingValues(12.dp)) { Row { StatusDot(if (v.startsWith("OK")) Status.OK else if (v.startsWith("NOT")) Status.UNKNOWN else Status.BAD); Spacer(Modifier.width(10.dp)); Column { Text(k, style = MaterialTheme.typography.titleMedium); Text(v, style = MaterialTheme.typography.bodyMedium) } } } }
            SectionHeader("Error log (${log.size})")
            if (log.isEmpty()) Text("No errors logged.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            log.takeLast(30).reversed().forEach { Text("${Fmt.time(it.time)} ${it.level}/${it.tag}: ${it.message}", style = MonoStyle) }
            SectionHeader("Connection history")
            conn.takeLast(10).reversed().forEach { Text("${Fmt.time(it.time)} ${if (it.ok) "OK" else "FOUT"} ${it.detail}", style = MonoStyle) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ scope.launch {
                    val txt = Diagnostics.report(hub); val f = File(ctx.cacheDir, "open").apply { mkdirs() }.let { File(it, "serverhub-diagnostiek.txt") }; f.writeText(txt)
                    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share diagnostics"))
                } }) { Icon(Icons.Rounded.Share, null); Spacer(Modifier.width(6.dp)); Text("Export") }
                OutlinedButton({ scope.launch { hub.store.errorLog.set(emptyList()) } }) { Text("Clear log") }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
