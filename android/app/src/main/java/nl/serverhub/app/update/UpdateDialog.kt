package nl.serverhub.app.update

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import nl.serverhub.app.BuildConfig
import nl.serverhub.app.model.AppSettings
import nl.serverhub.app.ui.rememberHub

/** Popup zodra er een nieuwere ServerDeck-versie is: nu downloaden + installeren, of later. */
@Composable
fun UpdateDialog() {
    val hub = rememberHub(); val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val settings by hub.store.settings.flow.collectAsState(initial = AppSettings())
    val info = hub.availableUpdate
    var dismissed by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }
    var hint by remember { mutableStateOf<String?>(null) }
    if (info == null || dismissed == info.versionCode) return
    AlertDialog(
        onDismissRequest = { if (!busy) dismissed = info.versionCode },
        title = { Text("Update available") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ServerDeck ${info.versionName} is ready (you have ${BuildConfig.VERSION_NAME}).")
                if (info.notes.isNotBlank()) Text(info.notes, style = MaterialTheme.typography.bodyMedium)
                if (busy) LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth())
                hint?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = {
            TextButton({
                scope.launch {
                    busy = true; error = null; progress = 0.01f
                    try {
                        val f = Updater.download(ctx, hub.clients.plainHttp(), settings.updateRepo, settings.updateBranch, hub.secrets.get("github_token"), info) { progress = it }
                        hint = if (Updater.install(ctx, f)) "Download verified. Confirm the installation in the system dialog." else "Allow ServerDeck to install apps, then tap Update again."
                    } catch (e: Exception) { error = e.message; nl.serverhub.app.diagnostics.ErrorSink.log("app-update", e.message) }
                    busy = false
                }
            }, enabled = !busy) { Text(if (busy) "Downloading…" else "Update now") }
        },
        dismissButton = { TextButton({ dismissed = info.versionCode }, enabled = !busy) { Text("Later") } },
    )
}
