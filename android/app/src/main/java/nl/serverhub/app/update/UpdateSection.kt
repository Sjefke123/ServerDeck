package nl.serverhub.app.update

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import nl.serverhub.app.BuildConfig
import nl.serverhub.app.model.AppSettings
import nl.serverhub.app.ui.*

private const val TOKEN_KEY = "github_token"

/** Update-knop: controleert GitHub op een nieuwere versie, downloadt, verifieert en start de installatie. */
@Composable
fun UpdateSection(settings: AppSettings, onSettings: ((AppSettings) -> AppSettings) -> Unit) {
    val hub = rememberHub(); val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<UpdateInfo?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var token by remember { mutableStateOf("") }
    val http = remember { okhttp3.OkHttpClient() }
    fun tok() = token.ifBlank { hub.secrets.get(TOKEN_KEY) }

    HubCard {
        Text("Current version: ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        Button({ scope.launch {
            busy = true; error = null; status = null; info = null
            try { val i = Updater.check(http, settings.updateRepo, settings.updateBranch, tok()); info = i
                status = if (Updater.isNewer(i, BuildConfig.VERSION_CODE)) "New version available: ${i.versionName} (build ${i.versionCode})${if (i.notes.isNotBlank()) "\n${i.notes}" else ""}" else "You have the latest version."
            } catch (e: Exception) { error = e.message; nl.serverhub.app.diagnostics.ErrorSink.log("app-update", e.message) }
            busy = false
        } }, Modifier.fillMaxWidth(), enabled = !busy) { Icon(Icons.Rounded.SystemUpdate, null); Spacer(Modifier.width(8.dp)); Text("Check for update") }
        if (busy && progress > 0f) LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth().padding(top = 8.dp))
        status?.let { Spacer(Modifier.height(8.dp)); InfoBanner(it) }
        error?.let { Spacer(Modifier.height(8.dp)); ErrorBanner(it) }
        val i = info
        if (i != null && Updater.isNewer(i, BuildConfig.VERSION_CODE)) {
            Spacer(Modifier.height(8.dp))
            Button({ scope.launch {
                busy = true; error = null; progress = 0.01f
                try {
                    val f = Updater.download(ctx, hub.clients.plainHttp(), settings.updateRepo, settings.updateBranch, tok(), i) { progress = it }
                    status = if (Updater.install(ctx, f)) "Download verified. Confirm the installation in the system dialog." else "First allow ServerDeck to install apps, then press Download again."
                } catch (e: Exception) { error = e.message }
                busy = false; progress = 0f
            } }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Download and install (${i.versionName})") }
        }
        Spacer(Modifier.height(12.dp))
        HubTextField(settings.updateRepo, { v -> onSettings { it.copy(updateRepo = v.trim()) } }, "GitHub repo", placeholder = "eigenaar/repo")
        Spacer(Modifier.height(6.dp))
        HubTextField(settings.updateBranch, { v -> onSettings { it.copy(updateBranch = v.trim()) } }, "Branch")
        Spacer(Modifier.height(6.dp))
        HubTextField(token, { token = it; hub.secrets.put(TOKEN_KEY, it.ifBlank { null }) }, "GitHub token (only needed for a private repo)", password = true,
            supporting = if (hub.secrets.get(TOKEN_KEY) != null && token.isBlank()) "Token is saved (encrypted). Type to replace." else "The repo is public: no token needed. Only for a private fork: fine-grained token with 'Contents: Read'.")
        Text("The APK is only installed if its SHA-256 matches and it is signed with the same key as the current app (Android checks this itself).", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
