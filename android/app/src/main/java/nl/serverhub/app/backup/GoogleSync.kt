package nl.serverhub.app.backup

import android.app.PendingIntent
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import nl.serverhub.app.HubApp
import nl.serverhub.app.diagnostics.ErrorSink
import nl.serverhub.app.hub
import nl.serverhub.app.ui.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Inloggen met Google en de configuratie versleuteld bewaren in de eigen Drive-app-map. */
class GoogleSync(private val app: HubApp) {
    private val device = object : SyncDevice {
        override suspend fun collect() = HubConfigBackup.collect(app.store, app.secrets, includeSecrets = true)
        override suspend fun apply(snap: ConfigSnapshot) {
            val lock = app.store.settings.get().biometricLock   // vergrendeling hoort bij het toestel
            HubConfigBackup.apply(snap.copy(settings = snap.settings.copy(biometricLock = lock)), app.store, app.secrets); app.clients.invalidate()
        }
        override fun getState(key: String) = app.secrets.get(key)
        override fun putState(key: String, value: String?) = app.secrets.put(key, value)
    }
    val engine = SyncEngine(device)
    val status = MutableStateFlow<String?>(null)
    val conflict = MutableStateFlow(false)
    val enabled = MutableStateFlow(app.secrets.get(ON) == "1")
    val lastSync: Long get() = app.secrets.get(SyncEngine.TIME)?.toLongOrNull() ?: 0L

    suspend fun authorize(ctx: Context): AuthorizationResult = suspendCancellableCoroutine { k ->
        Identity.getAuthorizationClient(ctx).authorize(AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(DriveApi.SCOPE))).build())
            .addOnSuccessListener { if (k.isActive) k.resume(it) }.addOnFailureListener { if (k.isActive) k.resumeWithException(it) }
    }

    /** Start de achtergrond-sync: bij openen van de app en 5 s na de laatste wijziging. */
    @OptIn(FlowPreview::class)
    fun start() {
        val s = app.store
        app.appScope.launch {
            merge(s.profiles.flow, s.apps.flow, s.widgets.flow, s.settings.flow, s.sshKeys.flow, s.knownHosts.flow, s.notifRules.flow, enabled).debounce(5000).collect { if (enabled.value && !conflict.value) background() }
        }
    }
    private suspend fun background() {
        try {
            val token = authorize(app).takeIf { !it.hasResolution() }?.accessToken
            if (token == null) { status.value = "Sign in to Google again to keep syncing."; return }
            run(token)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { status.value = explain(e); ErrorSink.log("google-sync", explain(e)) }
    }
    suspend fun run(token: String, choice: SyncChoice = SyncChoice.AUTO): SyncResult {
        val r = engine.sync(token, choice)
        app.secrets.put(ON, "1"); enabled.value = true
        conflict.value = r == SyncResult.CONFLICT
        status.value = when (r) { SyncResult.CONFLICT -> null; SyncResult.RESTORED -> "Restored from your Google account."; SyncResult.UPLOADED -> "Saved to your Google account."; SyncResult.UP_TO_DATE -> "Everything is up to date." }
        return r
    }
    fun setPassword(p: String) = app.secrets.put(SyncEngine.PASSWORD, p)
    fun signOut() { engine.forget(); app.secrets.put(ON, null); enabled.value = false; conflict.value = false; status.value = "Signed out on this device. Your data stays in your Google account." }

    companion object {
        private const val ON = "gsync_on"
        fun explain(e: Exception): String = when {
            e is ApiException && e.statusCode == 10 -> "Google sign-in is not set up for this app yet (error 10). See docs/GOOGLE.md in the ServerDeck repository for the one-time setup."
            e is ApiException && e.statusCode in setOf(16, 12501) -> "Google sign-in was cancelled."
            e is ApiException -> "Google sign-in failed (code ${e.statusCode})."
            else -> e.message ?: "Google sync failed."
        }
    }
}

/** [onRestored] wordt aangeroepen zodra er gegevens uit Google zijn teruggezet. */
@Composable
fun GoogleSyncCard(onRestored: () -> Unit = {}) {
    val ctx = LocalContext.current; val g = ctx.hub.google; val scope = rememberCoroutineScope()
    val on by g.enabled.collectAsState(); val status by g.status.collectAsState(); val conflict by g.conflict.collectAsState()
    var ask by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; var pending by remember { mutableStateOf(SyncChoice.AUTO) }

    suspend fun finish(token: String?) {
        try {
            if (token == null) g.status.value = "Google did not return access. Try again."
            else if (g.run(token, pending) == SyncResult.RESTORED) onRestored()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { g.status.value = GoogleSync.explain(e); ErrorSink.log("google-sync", GoogleSync.explain(e)) }
        busy = false
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        scope.launch {
            val token = try { Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(r.data).accessToken } catch (e: Exception) { g.status.value = GoogleSync.explain(e); busy = false; return@launch }
            finish(token)
        }
    }
    fun go(choice: SyncChoice) {
        pending = choice; busy = true
        scope.launch {
            try {
                val a = g.authorize(ctx); val pi: PendingIntent? = a.pendingIntent
                if (a.hasResolution() && pi != null) launcher.launch(IntentSenderRequest.Builder(pi.intentSender).build()) else finish(a.accessToken)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { g.status.value = GoogleSync.explain(e); ErrorSink.log("google-sync", GoogleSync.explain(e)); busy = false }
        }
    }

    HubCard {
        Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.CloudSync, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp)); Text("Google account", style = MaterialTheme.typography.titleMedium) }
        Text(if (on) "Your servers, passwords, apps and settings are kept in your Google account." else "Sign in once and your servers, passwords, apps and settings come back on every device. Everything is encrypted with your sync password before it leaves this device.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (on && g.lastSync > 0) Text("Last change synced: ${Fmt.time(g.lastSync)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        status?.let { Text(it, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium) }
        Spacer(Modifier.height(8.dp))
        if (busy) CircularProgressIndicator(Modifier.size(24.dp))
        else if (!on) Button({ ask = true }) { Text("Sign in with Google") }
        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ go(SyncChoice.AUTO) }) { Text("Sync now") }; OutlinedButton({ g.signOut() }) { Text("Sign out") } }
    }
    if (ask) {
        var p by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { ask = false }, title = { Text("Sync password") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("First device: choose a password (at least 8 characters). Other device: enter the same one. Google and ServerDeck cannot recover it, so write it down.")
                HubTextField(p, { p = it }, "Sync password", password = true)
            }
        }, confirmButton = { TextButton({ g.setPassword(p); ask = false; go(SyncChoice.AUTO) }, enabled = p.length >= 8) { Text("Continue") } }, dismissButton = { TextButton({ ask = false }) { Text("Cancel") } })
    }
    if (conflict) AlertDialog(onDismissRequest = {}, title = { Text("Which data do you want to keep?") }, text = { Text("This device and your Google account contain different data. The one you do not choose is replaced.") },
        confirmButton = { TextButton({ g.conflict.value = false; go(SyncChoice.USE_GOOGLE) }) { Text("Use Google") } }, dismissButton = { TextButton({ g.conflict.value = false; go(SyncChoice.USE_DEVICE) }) { Text("Use this device") } })
}
