package nl.serverhub.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import nl.serverhub.app.storage.HubJson
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.system.exitProcess

data class AppRelease(val version: String, val asset: String, val url: String, val sha256: String, val notes: String = "")
enum class InstallKind { WINDOWS, MAC, DEB, PORTABLE, MANUAL }

/** Bijwerken van de computer-app zelf: GitHub Release -> controle (SHA-256) -> installeren -> opnieuw starten. */
object Updates {
    const val PAGE = "https://github.com/Sjefke123/ServerDeck/releases/latest"
    private const val API = "https://api.github.com/repos/Sjefke123/ServerDeck/releases/latest"
    val version: String by lazy { Updates::class.java.getResource("/version.txt")?.readText()?.trim() ?: "0" }
    private val os = System.getProperty("os.name").orEmpty()
    /** Pad van het programma zelf; alleen aanwezig als de app geïnstalleerd is. */
    private val appPath: String? = System.getProperty("jpackage.app-path")

    fun kind(path: String? = appPath, os: String = this.os): InstallKind = when {
        path == null -> InstallKind.MANUAL
        os.startsWith("Windows") -> InstallKind.WINDOWS
        os.startsWith("Mac") -> if (path.contains(".app/Contents/")) InstallKind.MAC else InstallKind.MANUAL
        path.startsWith("/opt/serverdeck/") -> InstallKind.DEB
        File(path).parentFile?.name == "bin" && File(path).parentFile.parentFile?.parentFile?.canWrite() == true -> InstallKind.PORTABLE
        else -> InstallKind.MANUAL
    }
    fun assetNames(kind: InstallKind, arch: String = System.getProperty("os.arch").orEmpty()): List<String> {
        val arm = arch == "aarch64" || arch == "arm64"; val linux = if (arm) "arm64" else "x64"
        return when (kind) {
            InstallKind.WINDOWS -> listOf("ServerDeck-windows-x64.msi")
            // Apple-chip: als die build ontbreekt draait de Intel-versie via Rosetta
            InstallKind.MAC -> if (arm) listOf("ServerDeck-macos-arm64.dmg", "ServerDeck-macos-intel.dmg") else listOf("ServerDeck-macos-intel.dmg")
            InstallKind.DEB -> listOf("ServerDeck-linux-$linux.deb")
            InstallKind.PORTABLE -> listOf("ServerDeck-linux-$linux.tar.gz")
            InstallKind.MANUAL -> listOf("ServerDeck-any-os-java17.jar")
        }
    }
    fun isNewer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }; val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 }); if (c != 0) return c > 0 }
        return false
    }
    /** Null als er voor dit systeem (nog) geen bestand met controlegetal bij de Release staat. */
    fun parse(json: String, names: List<String>): AppRelease? {
        val o = HubJson.parseToJsonElement(json).jsonObject
        val v = o["tag_name"]!!.jsonPrimitive.content.removePrefix("v")
        val assets = o["assets"]!!.jsonArray.map { it.jsonObject }
        val a = names.firstNotNullOfOrNull { n -> assets.firstOrNull { it["name"]?.jsonPrimitive?.content == n } } ?: return null
        val d = a["digest"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:") ?: return null
        return AppRelease(v, a["name"]!!.jsonPrimitive.content, a["browser_download_url"]!!.jsonPrimitive.content, d.lowercase(), o["body"]?.jsonPrimitive?.contentOrNull.orEmpty())
    }
    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 10_000; readTimeout = 30_000 }
    suspend fun latest(): AppRelease? = withContext(Dispatchers.IO) {
        val c = open(API); c.setRequestProperty("Accept", "application/vnd.github+json")
        System.getenv("SERVERDECK_GH_TOKEN")?.let { c.setRequestProperty("Authorization", "Bearer $it") }   // alleen voor de automatische proef
        if (c.responseCode != 200) error("GitHub did not answer (code ${c.responseCode}). Try again later.")
        parse(c.inputStream.use { String(it.readBytes()) }, assetNames(kind()))
    }
    /** Downloadt naar een .part-bestand en gaat verder waar een afgebroken download stopte. */
    suspend fun download(r: AppRelease, dir: File, progress: (Float) -> Unit = {}): File = withContext(Dispatchers.IO) {
        dir.mkdirs(); val target = File(dir, r.asset); val part = File(dir, "${r.asset}.${r.sha256.take(12)}.part")
        dir.listFiles().orEmpty().filter { it.name.endsWith(".part") && it != part }.forEach { it.delete() }
        val md = MessageDigest.getInstance("SHA-256")
        var have = part.length()
        val c = open(r.url); if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
        val code = c.responseCode
        if (code == 416) { /* alles is er al */ }
        else {
            if (code !in 200..299) error("Download failed (code $code). Try again later.")
            val resumed = code == 206 && have > 0
            if (!resumed) have = 0
            val total = c.contentLengthLong.let { if (it > 0) it + have else -1 }; var n = have
            c.inputStream.use { i -> java.io.FileOutputStream(part, resumed).use { o -> val b = ByteArray(1 shl 16); while (true) { ensureActive(); val k = i.read(b); if (k < 0) break; o.write(b, 0, k); n += k; if (total > 0) progress(n.toFloat() / total) } } }
            if (total > 0 && n < total) error("The connection was lost. Press Update again to continue the download.")
        }
        part.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val k = i.read(b); if (k < 0) break; md.update(b, 0, k) } }
        if (md.digest().joinToString("") { "%02x".format(it) } != r.sha256) { part.delete(); error("The download is damaged and was not installed. Try again.") }
        target.delete(); check(part.renameTo(target)) { "Could not save the download" }
        target
    }

    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"
    private fun p(s: String) = "'" + s.replace("'", "''") + "'"
    /** Script dat wacht tot de app dicht is, installeert en de app hoe dan ook weer opent (bij een fout dus de oude versie). */
    fun script(kind: InstallKind, file: String, app: String, log: String, pid: Long): String {
        if (kind == InstallKind.WINDOWS) return """
            Start-Transcript -Path ${p(log)} -Force | Out-Null
            Get-Process -Name ServerDeck -ErrorAction SilentlyContinue | Wait-Process -Timeout 30 -ErrorAction SilentlyContinue
            ${'$'}r = Start-Process msiexec.exe -ArgumentList ('/i "' + ${p(file)} + '" /passive /norestart') -Wait -PassThru
            "msiexec code ${'$'}(${'$'}r.ExitCode)"
            if (${'$'}r.ExitCode -in 0, 3010) { Remove-Item -LiteralPath ${p(file)} -Force -ErrorAction SilentlyContinue; 'update-ok' } else { 'update-failed' }
            Start-Process -FilePath ${p(app)}
            Stop-Transcript | Out-Null
        """.trimIndent()
        val install = when (kind) {
            InstallKind.DEB -> "pkexec env DEBIAN_FRONTEND=noninteractive apt-get install -y ${q(file)}"
            InstallKind.PORTABLE -> { val root = File(app).parentFile.parentFile.path
                "rm -rf ${q("$root.new")} ${q("$root.old")} && mkdir ${q("$root.new")} && tar -xzf ${q(file)} -C ${q("$root.new")} --strip-components=1 && [ -x ${q("$root.new/bin/ServerDeck")} ] && mv ${q(root)} ${q("$root.old")} && mv ${q("$root.new")} ${q(root)} && " +
                    "{ if ${q("$root/bin/ServerDeck")} --version >/dev/null 2>&1; then rm -rf ${q("$root.old")}; else echo rollback; rm -rf ${q(root)}; mv ${q("$root.old")} ${q(root)}; false; fi; }" }
            InstallKind.MAC -> { val root = app.substringBefore("/Contents/")
                "m=\$(mktemp -d) && hdiutil attach -quiet -nobrowse -readonly -mountpoint \"\$m\" ${q(file)} && rm -rf ${q("$root.new")} ${q("$root.old")} && cp -R \"\$m/ServerDeck.app\" ${q("$root.new")} && mv ${q(root)} ${q("$root.old")} && mv ${q("$root.new")} ${q(root)} && " +
                    "{ if ${q("$root/Contents/MacOS/ServerDeck")} --version >/dev/null 2>&1; then rm -rf ${q("$root.old")}; else echo rollback; rm -rf ${q(root)}; mv ${q("$root.old")} ${q(root)}; false; fi; }; r=\$?; hdiutil detach -quiet \"\$m\"; [ \$r -eq 0 ]" }
            else -> error("Cannot install automatically")
        }
        return "#!/bin/sh\nexec >${q(log)} 2>&1 </dev/null\ni=0; while kill -0 $pid 2>/dev/null && [ \$i -lt 150 ]; do sleep 0.2; i=\$((i+1)); done\n" +
            "if { $install; }; then rm -f ${q(file)}; echo update-ok; else echo update-failed; fi\nexec ${q(app)} >/dev/null 2>&1\n"
    }
    /** Start het script los van de app en sluit de app af. */
    fun installAndRestart(file: File, store: DesktopStore, version: String): Nothing {
        val k = kind(); val s = File(file.parentFile, if (k == InstallKind.WINDOWS) "update.ps1" else "update.sh")
        s.writeText((if (k == InstallKind.WINDOWS) "\uFEFF" else "") + script(k, file.path, appPath!!, File(store.dir, "update.log").path, ProcessHandle.current().pid()))
        store.setSetting("updatingTo", version)
        val cmd = when (k) {
            InstallKind.WINDOWS -> listOf("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-File", s.path)
            InstallKind.MAC -> listOf("nohup", "/bin/sh", s.path)
            else -> listOf("setsid", "/bin/sh", s.path)
        }
        ProcessBuilder(cmd).directory(store.dir).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        exitProcess(0)
    }
}

class AppUpdater(private val store: DesktopStore, private val scope: CoroutineScope, private val log: AppLog? = null) {
    var available by mutableStateOf<AppRelease?>(null); private set
    var busy by mutableStateOf(false); private set
    var progress by mutableStateOf<Float?>(null); private set
    var msg by mutableStateOf<String?>(null); private set
    var auto by mutableStateOf(store.setting("autoUpdate", "false") == "true"); private set
    fun setAutoUpdate(on: Boolean) { auto = on; store.setSetting("autoUpdate", on.toString()) }
    fun history(): List<String> = File(store.dir, "update-history.log").takeIf { it.exists() }?.readLines()?.takeLast(20)?.reversed().orEmpty()
    private fun record(line: String) { runCatching { File(store.dir, "update-history.log").appendText("${java.time.LocalDate.now()}  $line\n") }; log?.add("INFO", "update", line) }

    init {
        val to = store.setting("updatingTo", "")
        if (to.isNotEmpty()) {
            store.setSetting("updatingTo", ""); val ok = to == Updates.version
            record(if (ok) "Updated to $to" else "Update to $to failed, still on ${Updates.version}")
            msg = if (ok) "Updated to version $to." else "The last update did not finish; you still have ${Updates.version}. Details: ${File(store.dir, "update.log")}"
        }
    }
    /** [mayAutoInstall]: alleen bij het opstarten, zodat we nooit midden in een sessie herstarten. */
    fun check(silent: Boolean = false, mayAutoInstall: Boolean = false) {
        if (busy) return
        busy = true
        scope.launch {
            var install = false
            try {
                val r = Updates.latest(); available = r?.takeIf { Updates.isNewer(it.version, Updates.version) }
                if (available != null) msg = null else if (!silent) msg = "You have the latest version."
                // automatisch: niet bij deb (vraagt een wachtwoord) en niet opnieuw na een mislukte poging
                install = mayAutoInstall && auto && available != null && Updates.kind().let { it == InstallKind.PORTABLE || it == InstallKind.WINDOWS || it == InstallKind.MAC } && store.setting("autoTried", "") != available!!.version
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (!silent) msg = "Could not check: ${e.message}" }
            busy = false
            if (install) { store.setSetting("autoTried", available!!.version); install() }
        }
    }
    fun install() {
        val r = available ?: return
        if (Updates.kind() == InstallKind.MANUAL) { if (!openUrl(Updates.PAGE)) msg = "Download it from ${Updates.PAGE}"; return }
        if (busy) return
        busy = true; progress = 0f; msg = null
        scope.launch {
            try {
                val f = Updates.download(r, File(store.dir, "update")) { progress = it }
                withContext(Dispatchers.IO) { RestorePoints(store.dir).create("before-update") }
                Updates.installAndRestart(f, store, r.version)
            }
            catch (e: CancellationException) { throw e } catch (e: Exception) { msg = "Update failed: ${e.message}"; record("Update to ${r.version} failed: ${e.message}") }
            busy = false; progress = null
        }
    }
}

@Composable
fun AppUpdatePanel(u: AppUpdater, details: Boolean = false) {
    var notes by remember { mutableStateOf(false) }; var history by remember { mutableStateOf(false) }
    Panel(Modifier.fillMaxWidth(), accent = u.available != null) {
        Text("ServerDeck ${Updates.version}", style = MaterialTheme.typography.titleMedium)
        u.msg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        val p = u.progress; val r = u.available
        when {
            p != null -> { Text("Downloading… ${(p * 100).toInt()}%. ServerDeck restarts by itself.", style = MaterialTheme.typography.bodySmall); LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth().padding(top = 6.dp)) }
            r != null -> { Button({ u.install() }, enabled = !u.busy) { Icon(Icons.Rounded.SystemUpdateAlt, null); Spacer(Modifier.width(8.dp)); Text("Update to ${r.version}") }; TextButton({ notes = true }) { Text("What's new") } }
            else -> TextButton({ u.check() }, enabled = !u.busy) { Text(if (u.busy) "Checking…" else "Check for updates") }
        }
        if (details) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Switch(u.auto, { u.setAutoUpdate(it) }); Spacer(Modifier.width(8.dp)); Text("Install updates automatically when ServerDeck starts", style = MaterialTheme.typography.bodySmall) }
            TextButton({ history = true }) { Text("Update history") }
        }
    }
    if (notes) AlertDialog(onDismissRequest = { notes = false }, title = { Text("New in ${u.available?.version}") }, text = { Text(u.available?.notes?.ifBlank { "No release notes." } ?: "") }, confirmButton = { TextButton({ notes = false }) { Text("Close") } })
    if (history) AlertDialog(onDismissRequest = { history = false }, title = { Text("Update history") }, text = { Column { val h = u.history(); if (h.isEmpty()) Text("No updates yet.") else h.forEach { Text(it) } } }, confirmButton = { TextButton({ history = false }) { Text("Close") } })
}
