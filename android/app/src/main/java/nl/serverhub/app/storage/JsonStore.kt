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

val HubJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false; isLenient = true }

private val Context.hubDataStore: DataStore<Preferences> by preferencesDataStore(name = "serverhub")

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
