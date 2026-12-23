package nl.serverhub.app.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json


private val Context.hubDataStore: DataStore<Preferences> by preferencesDataStore(name = "serverhub")
private val Context.metricsDataStore: DataStore<Preferences> by preferencesDataStore(name = "serverhub_metrics")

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

    suspend fun set(value: T) { ds.edit { it[key] = HubJson.encodeToString(serializer, value) } }

    suspend fun update(block: (T) -> T): T {
        var result: T = default()
        ds.edit { p ->
            result = block(decode(p[key]))
            p[key] = HubJson.encodeToString(serializer, result)
        }
        return result
    }

    private fun decode(raw: String?): T =
        if (raw == null) default() else runCatching { HubJson.decodeFromString(serializer, raw) }.getOrElse { default() }
}

internal fun dataStoreOf(context: Context): DataStore<Preferences> = context.applicationContext.hubDataStore
internal fun metricsStoreOf(context: Context): DataStore<Preferences> = context.applicationContext.metricsDataStore

internal suspend fun eraseStores(vararg stores: DataStore<Preferences>) { stores.forEach { d -> d.edit { it.clear() } } }

/** Eenmalig verhuizen na een update van de app. */
internal suspend fun moveKeys(from: DataStore<Preferences>, to: DataStore<Preferences>, names: List<String>) {
    val old = from.data.first(); val keys = names.map { stringPreferencesKey(it) }.filter { old[it] != null }; if (keys.isEmpty()) return
    to.edit { p -> keys.forEach { k -> if (p[k] == null) p[k] = old[k]!! } }; from.edit { p -> keys.forEach { p.remove(it) } }
}
