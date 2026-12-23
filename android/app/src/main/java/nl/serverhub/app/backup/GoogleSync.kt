package nl.serverhub.app.backup

import android.app.PendingIntent
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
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
import nl.serverhub.ui.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Inloggen met Google en de configuratie versleuteld bewaren in de eigen Drive-app-map. */
class GoogleSync(private val app: HubApp) {
    private val device = object : SyncDevice {
        override suspend fun collect() = HubConfigBackup.collect(app.store, app.secrets, includeSecrets = true)
        override suspend fun apply(snap: ConfigSnapshot) { if (app.store.profiles.get().isNotEmpty()) app.restorePoints.create("before-restore"); app.applyConfig(snap) }
        override fun getState(key: String) = app.secrets.get(key)
        override fun putState(key: String, value: String?) = app.secrets.put(key, value)
    }
    val engine = SyncEngine(device)
    val status = MutableStateFlow<String?>(null)
    val failed = MutableStateFlow(false)
    fun say(text: String?, bad: Boolean = false) { failed.value = bad; status.value = text }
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
            if (token == null) { say("Sign in to Google again to keep syncing.", true); return }
            run(token)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { say(explain(e), true); ErrorSink.log("google-sync", explain(e)) }
    }
    suspend fun run(token: String, choice: SyncChoice = SyncChoice.AUTO): SyncResult {
        val r = engine.sync(token, choice)
        app.secrets.put(ON, "1"); enabled.value = true
        conflict.value = r == SyncResult.CONFLICT
        say(when (r) { SyncResult.CONFLICT -> null; SyncResult.RESTORED -> "Your servers and apps were restored from Google."; SyncResult.UPLOADED -> "Saved to your Google account."; SyncResult.UP_TO_DATE -> "Everything is up to date."; SyncResult.NEWER -> "Your Google account has newer data. Tap Sync now." })
        return r
    }
    fun setPassword(p: String) = app.secrets.put(SyncEngine.PASSWORD, p)
    fun signOut() { engine.forget(); app.secrets.put(ON, null); enabled.value = false; conflict.value = false; say("Signed out on this phone. Your data stays in your Google account.") }

    companion object {
        private const val ON = "gsync_on"
        fun explain(e: Exception): String = when {
            e is ApiException && e.statusCode == 10 -> "Google sign-in still needs a one-time setup for this app. The guide is on the project page on GitHub, in docs/GOOGLE.md."
            e is ApiException && e.statusCode in setOf(16, 12501) -> "Google sign-in was cancelled."
            e is ApiException -> "Google sign-in failed (code ${e.statusCode})."
            e is java.io.IOException -> "No connection to Google. Check your internet connection."
            else -> e.message ?: "Syncing with Google failed."
        }
    }
}

/** [onRestored] wordt aangeroepen zodra er gegevens uit Google zijn teruggezet. */
@Composable
fun GoogleSyncCard(onRestored: () -> Unit = {}) {
    val ctx = LocalContext.current; val g = ctx.hub.google; val scope = rememberCoroutineScope()
    val on by g.enabled.collectAsState(); val status by g.status.collectAsState(); val failed by g.failed.collectAsState(); val conflict by g.conflict.collectAsState()
    var ask by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; var pending by remember { mutableStateOf(SyncChoice.AUTO) }

    fun fail(e: Exception) { val m = GoogleSync.explain(e); g.say(m, true); ErrorSink.log("google-sync", m) }
    suspend fun finish(token: String?) {
        try { if (token == null) g.say("Google did not give access. Try again.", true) else if (g.run(token, pending) == SyncResult.RESTORED) onRestored() }
        catch (e: CancellationException) { throw e } catch (e: Exception) { fail(e) }
        busy = false
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        scope.launch { val token = try { Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(r.data).accessToken } catch (e: Exception) { fail(e); busy = false; return@launch }; finish(token) }
    }
    fun go(choice: SyncChoice) {
        pending = choice; busy = true
        scope.launch {
            try { val a = g.authorize(ctx); val pi: PendingIntent? = a.pendingIntent; if (a.hasResolution() && pi != null) launcher.launch(IntentSenderRequest.Builder(pi.intentSender).build()) else finish(a.accessToken) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { fail(e); busy = false }
        }
    }

    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.CloudSync, null, Modifier.size(26.dp), tint = deck.accent); Spacer(Modifier.width(14.dp)); Column(Modifier.weight(1f)) { Title("Google account"); Small(if (busy) "One moment…" else status ?: if (on) "Kept in sync, encrypted with your own sync password." else "Sign in to use the same servers and apps on your phone and computer.", color = if (failed && !busy) deck.bad else deck.muted) } }
        if (on && g.lastSync > 0) { Spacer(Modifier.height(6.dp)); Small("Last change saved ${Fmt.ago(g.lastSync)}", color = deck.faint) }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { if (!on) OutlineButton("Sign in with Google", Icons.Rounded.Login, busy = busy) { ask = true } else { OutlineButton("Sync now", Icons.Rounded.Sync, busy = busy) { go(SyncChoice.AUTO) }; GhostButton("Sign out", enabled = !busy) { g.signOut() } } }
    }
    if (ask) { var p by remember { mutableStateOf("") }; fun next() { if (p.length < 8) return; g.setPassword(p); ask = false; go(SyncChoice.AUTO) }
        DeckDialog("Choose a sync password", { ask = false }, buttons = { OutlineButton("Cancel") { ask = false }; PrimaryButton("Continue", enabled = p.length >= 8, onClick = ::next) }) {
            Muted("Everything is encrypted with this password before it goes to your own Google account, so Google cannot read it. Did you already choose one on another device? Then enter the same one.")
            Field("Sync password", p, { p = it }, secret = true, hint = "At least 8 characters. It cannot be recovered, so write it down.", onEnter = ::next) } }
    if (conflict) DeckDialog("Which data do you want to keep?", {}, buttons = { OutlineButton("Use this phone") { g.conflict.value = false; go(SyncChoice.USE_DEVICE) }; PrimaryButton("Use Google") { g.conflict.value = false; go(SyncChoice.USE_GOOGLE) } }) { Muted("This phone and your Google account contain different data. The one you do not choose is replaced.") }
}
