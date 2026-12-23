package nl.serverhub.app.storage

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import nl.serverhub.app.diagnostics.ErrorSink

/** Een kapot bestand mag de app niet bij elke start laten vastlopen. De herstelpunten staan ergens anders en worden dan bij het welkomstscherm aangeboden. */
private fun startOver(what: String) = ReplaceFileCorruptionHandler { e: CorruptionException -> ErrorSink.log("storage", "$what could not be read and was started again: ${e.message}"); emptyPreferences() }
private val Context.hubDataStore: DataStore<Preferences> by preferencesDataStore("serverhub", startOver("The settings file"))
private val Context.metricsDataStore: DataStore<Preferences> by preferencesDataStore("serverhub_metrics", startOver("The history file"))

/** Generieke, getypeerde opslag van één JSON-waarde in DataStore. */
class JsonStore<T>(
    private val ds: DataStore<Preferences>,
    name: String,
    private val serializer: KSerializer<T>,
    private val default: () -> T,
) {
    private val key = stringPreferencesKey(name)

    val flow: Flow<T> = ds.data.map { p -> p[key] }.distinctUntilChanged().map { decode(it) }

    suspend fun get(): T = flow.first()

    suspend fun set(value: T) { ds.edit { keepDamaged(it); it[key] = HubJson.encodeToString(serializer, value) } }

    suspend fun update(block: (T) -> T): T {
        var result: T = default()
        ds.edit { p ->
            keepDamaged(p); result = block(decode(p[key]))
            p[key] = HubJson.encodeToString(serializer, result)
        }
        return result
    }

    private fun read(raw: String): Result<T> = runCatching { HubJson.decodeFromString(serializer, raw) }
    private fun decode(raw: String?): T = if (raw == null) default() else read(raw).getOrElse { default() }

    /** Kan een waarde niet gelezen worden, dan blijft het origineel apart bewaard in plaats van stil overschreven te worden. */
    private fun keepDamaged(p: MutablePreferences) {
        val raw = p[key] ?: return; val e = read(raw).exceptionOrNull() ?: return
        p[stringPreferencesKey("${key.name}_damaged")] = raw; ErrorSink.log("storage", "The saved ${key.name} could not be read. A copy is kept. ${e.message?.lineSequence()?.firstOrNull()}")
    }
}

internal fun dataStoreOf(context: Context): DataStore<Preferences> = context.applicationContext.hubDataStore
internal fun metricsStoreOf(context: Context): DataStore<Preferences> = context.applicationContext.metricsDataStore

internal suspend fun eraseStores(vararg stores: DataStore<Preferences>) { stores.forEach { d -> d.edit { it.clear() } } }

/** Eenmalig verhuizen na een update van de app. */
internal suspend fun moveKeys(from: DataStore<Preferences>, to: DataStore<Preferences>, names: List<String>) {
    val old = from.data.first(); val keys = names.map { stringPreferencesKey(it) }.filter { old[it] != null }; if (keys.isEmpty()) return
    to.edit { p -> keys.forEach { k -> if (p[k] == null) p[k] = old[k]!! } }; from.edit { p -> keys.forEach { p.remove(it) } }
}
