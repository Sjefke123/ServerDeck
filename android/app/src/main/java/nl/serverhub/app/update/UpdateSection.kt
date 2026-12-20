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
        Text("Huidige versie: ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        Button({ scope.launch {
            busy = true; error = null; status = null; info = null
            try { val i = Updater.check(http, settings.updateRepo, settings.updateBranch, tok()); info = i
                status = if (Updater.isNewer(i, BuildConfig.VERSION_CODE)) "Nieuwe versie beschikbaar: ${i.versionName} (build ${i.versionCode})${if (i.notes.isNotBlank()) "\n${i.notes}" else ""}" else "Je hebt de nieuwste versie."
            } catch (e: Exception) { error = e.message }
            busy = false
        } }, Modifier.fillMaxWidth(), enabled = !busy) { Icon(Icons.Rounded.SystemUpdate, null); Spacer(Modifier.width(8.dp)); Text("Controleren op update") }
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
                    status = if (Updater.install(ctx, f)) "Download gecontroleerd. Bevestig de installatie in het systeemvenster." else "Geef ServerDeck eerst toestemming om apps te installeren en druk daarna opnieuw op Downloaden."
                } catch (e: Exception) { error = e.message }
                busy = false; progress = 0f
            } }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Downloaden en installeren (${i.versionName})") }
        }
        Spacer(Modifier.height(12.dp))
        HubTextField(settings.updateRepo, { v -> onSettings { it.copy(updateRepo = v.trim()) } }, "GitHub-repo", placeholder = "eigenaar/repo")
        Spacer(Modifier.height(6.dp))
        HubTextField(settings.updateBranch, { v -> onSettings { it.copy(updateBranch = v.trim()) } }, "Branch")
        Spacer(Modifier.height(6.dp))
        HubTextField(token, { token = it; hub.secrets.put(TOKEN_KEY, it.ifBlank { null }) }, "GitHub-token (alleen nodig bij een privé-repo)", password = true,
            supporting = if (hub.secrets.get(TOKEN_KEY) != null && token.isBlank()) "Token is opgeslagen (versleuteld). Typ om te vervangen." else "De repo is openbaar: een token is niet nodig. Alleen voor een privé-fork: fine-grained token met 'Contents: Read'.")
        Text("De APK wordt alleen geïnstalleerd als de SHA-256 klopt én hij met dezelfde sleutel is ondertekend als de huidige app (Android controleert dat zelf).", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
