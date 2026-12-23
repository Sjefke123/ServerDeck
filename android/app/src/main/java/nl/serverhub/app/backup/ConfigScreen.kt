package nl.serverhub.app.backup

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.serverhub.app.HubHost
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Alles over je ServerDeck-gegevens zelf: Google, herstelpunten, exporteren en importeren. Back-ups van de server staan op Server > Backups. */
@Composable
fun ConfigScreen(back: () -> Unit, host: HubHost) {
    CompositionLocalProvider(LocalBack provides back) { Page("Sync and restore", "Your servers, apps and settings in ServerDeck") {
        item("google") { GoogleSyncCard { host.toasts.show("Your servers and apps are back") } }
        item("points") { RestoreCard(host) }
        item("file") { FileCard(host) }
    } }
}

@Composable
private fun RestoreCard(host: HubHost) {
    val hub = rememberHub(); val scope = rememberCoroutineScope(); val points = hub.restorePoints; var list by remember { mutableStateOf(points.list()) }; var all by remember { mutableStateOf(false) }; var restore by remember { mutableStateOf<RestorePoints.Point?>(null) }
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.SettingsBackupRestore, null, Modifier.size(26.dp), tint = deck.accent); Spacer(Modifier.width(14.dp)); Column(Modifier.weight(1f)) { Title("Restore points"); Small("Made every day and before every update. The last ${RestorePoints.KEEP} of each kind are kept on this phone.") } }
        if (list.isNotEmpty()) Spacer(Modifier.height(8.dp))
        list.take(if (all) 40 else 4).forEach { p -> RowItem { Column(Modifier.weight(1f)) { Text(Fmt.date(p.time)); Small("${RestorePoints.label(p.reason)} · ${Fmt.bytes(p.size)}") }; GhostButton("Restore") { restore = p } } }
        Spacer(Modifier.height(10.dp)); Row(verticalAlignment = Alignment.CenterVertically) { OutlineButton("Make one now", Icons.Rounded.Add) { scope.act(host.toasts, "Restore point made", { list = points.list() }) { points.create("manual"); null } }; Spacer(Modifier.width(10.dp)); if (list.size > 4) GhostButton(if (all) "Show fewer" else "Show all ${list.size}") { all = !all } }
    }
    restore?.let { p -> ConfirmDialog("Go back to ${Fmt.date(p.time)}?", "Your current servers, apps and settings in ServerDeck are replaced. The current situation is saved first, so you can always go back. Nothing changes on your servers.", "Restore", true, onYes = { scope.act(host.toasts, "Restored", { list = points.list() }) { points.restore(p); null } }, onDismiss = { restore = null }) }
}

@Composable
private fun FileCard(host: HubHost) {
    val hub = rememberHub(); val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val save = rememberFileSaver(host); var export by remember { mutableStateOf(false) }; var text by remember { mutableStateOf<String?>(null) }; var found by remember { mutableStateOf<ConfigSnapshot?>(null) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) scope.launch { try { text = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(u)!!.use { i -> val b = i.readNBytesCompat(MAX + 1); require(b.size <= MAX) { "This file is too large to be a ServerDeck export." }; String(b) } } } catch (e: Exception) { host.toasts.error(e) } } }
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.ImportExport, null, Modifier.size(26.dp), tint = deck.accent); Spacer(Modifier.width(14.dp)); Column(Modifier.weight(1f)) { Title("Export and import"); Small("One file with everything, for another phone or to keep somewhere safe.") } }
        Spacer(Modifier.height(14.dp)); Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { OutlineButton("Export", Icons.Rounded.Upload) { export = true }; OutlineButton("Import", Icons.Rounded.Download) { open.launch(arrayOf("*/*")) } }
    }
    if (export) ExportDialog({ export = false }) { pass, share ->
        export = false; val name = "serverdeck-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())}" + if (pass.isEmpty()) ".json" else ".serverdeck"
        suspend fun content() = withContext(Dispatchers.IO) { HubConfigBackup.encode(HubConfigBackup.collect(hub.store, hub.secrets, includeSecrets = pass.isNotEmpty()), pass.takeIf { it.isNotEmpty() }?.toCharArray()) }
        if (share) scope.act(host.toasts) { shareFile(ctx, name, content()); null } else save.save(name, {}) { f -> f.writeText(content()) }
    }
    text?.let { t -> val enc = remember(t) { HubConfigBackup.isEncrypted(t) }; var pass by remember(t) { mutableStateOf("") }; var err by remember(t) { mutableStateOf<String?>(null) }; var busy by remember(t) { mutableStateOf(false) }
        fun read() { busy = true; scope.launch { try { found = withContext(Dispatchers.Default) { HubConfigBackup.decode(t, pass.toCharArray()) }; text = null } catch (e: Exception) { err = friendly(e) }; busy = false } }
        LaunchedEffect(t) { if (!enc) read() }
        DeckDialog("Import", { text = null }, buttons = { OutlineButton("Cancel") { text = null }; if (enc) PrimaryButton("Continue", enabled = pass.isNotEmpty(), busy = busy, onClick = ::read) }) { if (enc) Field("Password of this file", pass, { pass = it; err = null }, secret = true, error = err, onEnter = ::read) else err?.let { ErrorBox(it) } ?: Loading() }
    }
    found?.let { f -> ConfirmDialog("Replace what is on this phone?", "The file from ${Fmt.date(f.createdAt)} holds ${f.profiles.size} ${if (f.profiles.size == 1) "server" else "servers"}, ${f.apps.size} ${if (f.apps.size == 1) "app" else "apps"} and ${if (f.secrets.isEmpty()) "no passwords" else "your passwords"}. Your current servers, apps and settings are replaced, after a restore point is made.", "Import", true,
        onYes = { scope.act(host.toasts, "Imported") { hub.restorePoints.create("before-restore"); hub.applyConfig(f); null } }, onDismiss = { found = null }) }
}
private const val MAX = 20 * 1024 * 1024
private fun java.io.InputStream.readNBytesCompat(n: Int): ByteArray { val out = java.io.ByteArrayOutputStream(); val b = ByteArray(65536); while (out.size() < n) { val r = read(b, 0, minOf(b.size, n - out.size())); if (r < 0) break; out.write(b, 0, r) }; return out.toByteArray() }

private fun shareFile(ctx: Context, name: String, text: String) {
    val f = File(File(ctx.cacheDir, "open").apply { mkdirs() }, name); f.writeText(text); val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_SUBJECT, "ServerDeck").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share the export").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
private fun ExportDialog(onDismiss: () -> Unit, go: (pass: String, share: Boolean) -> Unit) {
    var with by remember { mutableStateOf(true) }; var a by remember { mutableStateOf("") }; var b by remember { mutableStateOf("") }; val ok = !with || (a.length >= 8 && a == b); val pass = if (with) a else ""
    DeckDialog("Export", onDismiss, buttons = { OutlineButton("Share…", enabled = ok) { go(pass, true) }; PrimaryButton("Save as file", enabled = ok) { go(pass, false) } }) {
        CheckRow("Include passwords and keys", with, hint = if (with) "The whole file is encrypted with the password you choose here." else "Your servers and apps, readable for anybody who has the file. You have to enter your passwords again.") { with = it }
        if (with) { Field("Choose a password", a, { a = it }, secret = true, hint = "At least 8 characters. It cannot be recovered."); Field("Repeat it", b, { b = it }, secret = true, error = if (b.isNotEmpty() && a != b) "The passwords are not the same" else null) }
    }
}
