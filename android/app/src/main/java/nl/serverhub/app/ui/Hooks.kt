package nl.serverhub.app.ui

import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import nl.serverhub.app.HubApp
import nl.serverhub.app.hub
import nl.serverhub.app.model.*

@Composable fun rememberHub(): HubApp = LocalContext.current.hub

/** Het actieve serverprofiel (of null als er nog geen is). */
@Composable
fun rememberActiveProfile(): State<ServerProfile?> {
    val hub = rememberHub()
    val settings = hub.store.settings.flow.collectAsState(initial = AppSettings())
    val profiles = hub.store.profiles.flow.collectAsState(initial = emptyList())
    return remember { derivedStateOf { profiles.value.firstOrNull { it.id == settings.value.activeProfileId } ?: profiles.value.firstOrNull() } }
}

/** Eenvoudige laadstatus voor een suspend-aanroep. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Err(val message: String) : Load<Nothing>
}

/** Laadt en herlaadt met `reload()`; fouten komen als leesbare melding terug. */
class Loader<T>(private val scope: kotlinx.coroutines.CoroutineScope, private val block: suspend () -> T) {
    var state by mutableStateOf<Load<T>>(Load.Loading); private set
    fun reload(silent: Boolean = false) {
        if (!silent) state = Load.Loading
        scope.launch {
            state = try { Load.Ok(block()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { nl.serverhub.app.diagnostics.ErrorSink.log("load", e.message ?: e.javaClass.simpleName); Load.Err(e.message ?: e.javaClass.simpleName) }
        }
    }
}

@Composable
fun <T> rememberLoader(vararg keys: Any?, block: suspend () -> T): Loader<T> {
    val scope = rememberCoroutineScope()
    val l = remember(*keys) { Loader(scope, block) }
    LaunchedEffect(l) { l.reload() }
    return l
}
