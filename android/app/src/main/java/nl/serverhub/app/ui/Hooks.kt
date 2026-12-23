package nl.serverhub.app.ui

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import nl.serverhub.app.HubApp
import nl.serverhub.app.hub
import nl.serverhub.app.model.AppSettings
import nl.serverhub.app.model.ServerProfile

@Composable fun rememberHub(): HubApp = LocalContext.current.hub

/** Het actieve serverprofiel (of null als er nog geen is, of als de opslag nog geladen wordt). */
@Composable
fun rememberActiveProfile(): State<ServerProfile?> {
    val hub = rememberHub(); val settings = hub.store.settings.flow.collectAsState(initial = AppSettings()); val profiles = hub.store.profiles.flow.collectAsState(initial = emptyList())
    return remember { derivedStateOf { profiles.value.firstOrNull { it.id == settings.value.activeProfileId } ?: profiles.value.firstOrNull() } }
}
