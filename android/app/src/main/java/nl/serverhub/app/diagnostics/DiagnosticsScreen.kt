package nl.serverhub.app.diagnostics

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.ui.rememberActiveProfile
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*
import java.io.File

object Diagnostics {
    /** Haalt IP-adressen en gebruikersnaam/host uit een rapport, zodat het veilig te delen is. */
    fun redact(text: String, secrets: List<String> = emptyList()): String {
        var t = text.replace(Regex("\\b\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\b"), "x.x.x.x")
        secrets.filter { it.length >= 3 }.forEach { t = t.replace(it, "<redacted>") }
        return t
    }

    /** Kant-en-klaar probleemrapport om aan Claude te geven (zonder wachtwoorden, IP-adressen of gebruikersnaam). */
    suspend fun report(hub: nl.serverhub.app.HubApp, note: String = ""): String {
        val p = hub.store.activeProfile()
        val snap = hub.monitor.snapshot.value
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        val sb = StringBuilder()
        sb.appendLine("ServerDeck problem report")
        sb.appendLine("App: ${nl.serverhub.app.BuildConfig.VERSION_NAME} (build ${nl.serverhub.app.BuildConfig.VERSION_CODE})")
        sb.appendLine("Device: Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        sb.appendLine("Server profile: ${p?.connectionType ?: "-"} / ${p?.backend ?: "-"}   connection=${hub.monitor.conn.value}   last error=${snap.error ?: "none"}")
        sb.appendLine("Apps in catalog: ${hub.store.apps.get().size}, open tabs: ${hub.tabs.tabs.value.size}")
        if (note.isNotBlank()) { sb.appendLine("\nWhat went wrong (user's words):"); sb.appendLine(note.trim()) }
        sb.appendLine("\n-- Recent errors (newest last) --")
        hub.store.errorLog.get().takeLast(40).forEach { sb.appendLine("${fmt.format(java.util.Date(it.time))} ${it.level}/${it.tag}: ${it.message}") }
        sb.appendLine("\n-- Recent server actions (failed ones marked) --")
        hub.store.audit.get().takeLast(15).forEach { sb.appendLine("${fmt.format(java.util.Date((it.time * 1000).toLong()))} ${if (it.ok) "ok  " else "FAIL"} ${it.action} ${it.target} ${it.detail}") }
        File(hub.filesDir, "last_crash.txt").takeIf { it.exists() }?.let { sb.appendLine("\n-- Last crash --\n${it.readText().take(3000)}") }
        return redact(sb.toString(), listOfNotNull(p?.sshUser, p?.sshHost, p?.name).filter { it.isNotBlank() })
    }
}

private class Check(val name: String, val ok: Boolean?, val text: String)

@Composable
fun DiagnosticsScreen(back: () -> Unit) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val ctx = LocalContext.current; val clip = LocalClipboardManager.current; val toasts = LocalHost.current.toasts; val profile by rememberActiveProfile()
    val log by hub.store.errorLog.flow.collectAsState(initial = emptyList()); var checks by remember { mutableStateOf<List<Check>>(emptyList()) }; var running by remember { mutableStateOf(false) }; var note by remember { mutableStateOf("") }

    fun test() { running = true; checks = emptyList(); scope.launch {
        fun add(c: Check) { checks = checks + c }
        suspend fun run(name: String, f: suspend () -> Check) = add(try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) { Check(name, false, friendly(e)) })
        val p = profile; val b = p?.let { hub.clients.backend(it) }
        if (p == null) add(Check("Server", false, "No server added yet")) else if (b == null) add(Check("Login", false, "The login of ${p.name} is not saved")) else {
            run("Connection") { val t = System.nanoTime(); val s = b.system(); Check("Connection", true, "${s.hostname.ifBlank { p.name }} answers in ${(System.nanoTime() - t) / 1_000_000} ms") }
            if (checks.last().ok == true) {
                run("Docker") { val d = b.docker(); Check("Docker", if (d.available) true else null, if (d.available) "${d.containers.size} containers" else d.error.ifNullOrBlank("Not installed")) }
                run("Services") { val l = b.services(); Check("Services", true, "${l.size} services") }
                run("Files") { val roots = hub.clients.hub(p)?.fileRoots().orEmpty(); Check("Files", roots.isNotEmpty(), if (roots.isEmpty()) "No folder can be opened" else "${roots.size} folders") }
            }
        }
        running = false
    } }

    CompositionLocalProvider(LocalBack provides back) { Page("Help and diagnostics") {
        item("test") { Panel(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.NetworkCheck, null, Modifier.size(26.dp), tint = deck.accent); Spacer(Modifier.width(14.dp)); Column(Modifier.weight(1f)) { Title("Test the connection"); Small("Checks the login, Docker, services and files of ${profile?.name ?: "your server"}.") } }
            checks.forEach { c -> Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) { Icon(when (c.ok) { true -> Icons.Rounded.CheckCircle; false -> Icons.Rounded.ErrorOutline; null -> Icons.Rounded.RemoveCircleOutline }, null, Modifier.size(19.dp), tint = when (c.ok) { true -> deck.ok; false -> deck.bad; null -> deck.faint }); Spacer(Modifier.width(12.dp)); Column { Text(c.name); Small(c.text) } } }
            Spacer(Modifier.height(14.dp)); OutlineButton(if (running) "Testing…" else "Start test", Icons.Rounded.PlayArrow, busy = running, onClick = ::test)
        } }
        item("report") { Panel(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.BugReport, null, Modifier.size(26.dp), tint = deck.accent); Spacer(Modifier.width(14.dp)); Column(Modifier.weight(1f)) { Title("Report a problem"); Small("The report holds no passwords, addresses or user names.") } }
            Spacer(Modifier.height(14.dp)); Field("What went wrong?", note, { note = it }, placeholder = "Optional", singleLine = false); Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton("Copy report", Icons.Rounded.ContentCopy) { scope.launch { copyText(clip, Diagnostics.report(hub, note)); toasts.show("Report copied") } }
                OutlineButton("Share", Icons.Rounded.Share) { scope.act(toasts) { val txt = Diagnostics.report(hub, note); withContext(Dispatchers.IO) { val f = File(File(ctx.cacheDir, "open").apply { mkdirs() }, "serverdeck-report.txt"); f.writeText(txt); val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share the report")) }; null } }
            }
        } }
        item("h") { Section("Errors on this phone") { if (log.isNotEmpty()) GhostButton("Clear") { scope.launch { hub.store.errorLog.set(emptyList()) } } } }
        if (log.isEmpty()) item("none") { Muted("No errors. Everything went well.") }
        else item("log") { Panel(Modifier.fillMaxWidth(), padding = PaddingValues(8.dp)) { log.takeLast(60).reversed().forEach { e -> RowItem { Column(Modifier.weight(1f)) { Row { Small(e.tag, Modifier.weight(1f), color = deck.accentText); Small(Fmt.ago(e.time), color = deck.faint) }; Code(e.message, maxLines = 6) } } } } }
    } }
}
private fun String?.ifNullOrBlank(other: String) = if (isNullOrBlank()) other else this
