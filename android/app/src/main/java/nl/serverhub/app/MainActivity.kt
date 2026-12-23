package nl.serverhub.app

import kotlinx.coroutines.launch
import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import nl.serverhub.app.navigation.AppRoot
import nl.serverhub.app.security.BiometricGate
import nl.serverhub.app.ui.ServerHubTheme

class MainActivity : FragmentActivity() {
    private var unlocked by mutableStateOf(false)
    private var stoppedAt = 0L
    private var pendingRoute by mutableStateOf<String?>(null)
    private var ready = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        // het openingsscherm blijft staan tot de instellingen gelezen zijn: geen flits van een ander thema of van de inhoud achter het slot
        val root = findViewById<View>(android.R.id.content)
        root.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener { override fun onPreDraw(): Boolean { if (ready) root.viewTreeObserver.removeOnPreDrawListener(this); return ready } })
        setContent {
            val hub = applicationContext.hub
            val loaded by hub.store.settings.flow.collectAsState(initial = null); val settings = loaded ?: return@setContent
            SideEffect { ready = true }
            LaunchedEffect(settings.biometricLock) { if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!settings.biometricLock) }
            ServerHubTheme(settings.themeMode, settings.accentHex, settings.animations) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    // achter het slot wordt niets getekend, maar na het ontgrendelen sta je weer op dezelfde plek
                    val keep = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                    if (settings.biometricLock && !unlocked) LockScreen(::promptUnlock)
                    else keep.SaveableStateProvider("app") { AppRoot(pendingRoute) { pendingRoute = null } }
                }
            }
        }
        applicationContext.hub.tabs.restore()
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleIntent(intent) }

    private fun handleIntent(i: Intent?) {
        val data = i?.data
        pendingRoute = when {
            data?.scheme == "serverhub" && data.host == "app" -> "openapp/" + (data.lastPathSegment ?: "")
            i?.getStringExtra("route") != null -> i.getStringExtra("route")
            else -> null
        }
    }

    override fun onStart() {
        super.onStart()
        applicationContext.hub.foreground = true; applicationContext.hub.monitor.start()
        if (stoppedAt != 0L && System.currentTimeMillis() - stoppedAt > 30_000) unlocked = false
    }

    override fun onStop() {
        super.onStop()
        stoppedAt = System.currentTimeMillis()
        applicationContext.hub.tabs.persist()
        val hub = applicationContext.hub; hub.foreground = false; hub.monitor.stop()
        // na een minuut op de achtergrond de verbinding sluiten: die houdt anders de radio en dus de batterij bezig
        hub.appScope.launch { kotlinx.coroutines.delay(60_000); if (!hub.foreground) hub.clients.closeIdle(hub.busy) }
    }

    private fun promptUnlock() {
        if (!BiometricGate.available(this)) { unlocked = true; return } // geen vergrendeling op toestel ingesteld: niet buitensluiten
        BiometricGate.prompt(this, "Unlock ServerDeck") { ok, _ -> if (ok) unlocked = true }
    }

    @androidx.compose.runtime.Composable
    private fun LockScreen(onUnlock: () -> Unit) {
        LaunchedEffect(Unit) { onUnlock() }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { nl.serverhub.ui.Empty(Icons.Rounded.Fingerprint, "ServerDeck is locked", "Use your fingerprint, face or screen lock.") { nl.serverhub.ui.PrimaryButton("Unlock", onClick = onUnlock) } }
    }
}
