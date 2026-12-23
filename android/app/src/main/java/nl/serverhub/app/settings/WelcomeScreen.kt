package nl.serverhub.app.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SettingsBackupRestore
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import nl.serverhub.app.backup.GoogleSyncCard
import nl.serverhub.app.model.AppSettings
import nl.serverhub.app.navigation.Routes
import nl.serverhub.app.ui.rememberHub
import nl.serverhub.ui.*

/** Eerste scherm: kies je stijl. Alles kleurt meteen mee. */
@Composable
fun WelcomeScreen(nav: NavHostController) {
    val hub = rememberHub(); val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val s by hub.store.settings.flow.collectAsState(initial = AppSettings())
    val host = LocalHost.current; val earlier by produceState<nl.serverhub.app.backup.RestorePoints.Point?>(null) { value = hub.restorePoints.latestWithServers() }; var busy by remember { mutableStateOf(false) }
    fun home() = nav.navigate(Routes.HOME) { popUpTo(Routes.WELCOME) { inclusive = true } }
    val icon = remember { runCatching { ctx.packageManager.getApplicationIcon(ctx.packageName).toBitmap(192, 192).asImageBitmap() }.getOrNull() }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(36.dp)); icon?.let { Image(it, null, Modifier.size(84.dp).clip(RoundedCornerShape(24.dp))) }
            Spacer(Modifier.height(18.dp)); Text("ServerDeck", style = MaterialTheme.typography.headlineLarge); Spacer(Modifier.height(4.dp)); Muted("Your server, safely within reach"); Spacer(Modifier.height(30.dp))
            earlier?.let { p -> Panel(Modifier.fillMaxWidth(), accent = true) { Title("Your earlier setup is still on this phone"); Small("Servers, apps, passwords and settings from ${Fmt.date(p.time)}."); Spacer(Modifier.height(12.dp)); PrimaryButton("Put everything back", Icons.Rounded.SettingsBackupRestore, busy = busy) { busy = true; scope.act(host.toasts, "Everything is back", { busy = false }) { hub.restorePoints.restore(p); home(); null } } }; Spacer(Modifier.height(14.dp)) }
            Panel(Modifier.fillMaxWidth()) { Title("Choose your style"); Spacer(Modifier.height(14.dp)); Looks(s) { f -> scope.launch { hub.store.settings.update(f) } } }
            Spacer(Modifier.height(14.dp)); GoogleSyncCard { home() }; Spacer(Modifier.height(20.dp))
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) { PrimaryButton("Continue", modifier = Modifier.fillMaxWidth()) { nav.navigate(Routes.WIZARD) { popUpTo(Routes.WELCOME) { inclusive = true } } }; Spacer(Modifier.height(8.dp)); Small("You can change this later in Settings.", color = deck.faint) }
    }
}
