package nl.serverhub.app.serverapi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import nl.serverhub.app.storage.HubJson
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** Gedeelde, kleine JSON-over-HTTP helper voor de AMP/Immich/n8n-integraties. */
open class IntegrationHttp(protected val http: OkHttpClient) {
    protected suspend fun call(req: Request): JsonElement = withContext(Dispatchers.IO) {
        try {
            http.newCall(req).execute().use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw ApiException(r.code, when (r.code) {
                    401, 403 -> "Authenticatie geweigerd (${r.code}). Controleer gebruikersnaam/wachtwoord of API-sleutel."
                    404 -> "Endpoint niet gevonden (404). Controleer URL en versie."
                    else -> "HTTP ${r.code}"
                })
                if (body.isBlank()) JsonNull else HubJson.parseToJsonElement(body)
            }
        } catch (e: ApiException) { throw e }
        catch (e: IOException) { throw ApiException(-1, "Niet bereikbaar: ${e.message}") }
        catch (e: SerializationExceptionAlias) { throw ApiException(-2, "Onverwacht antwoord van de server") }
    }

    protected fun jsonBody(o: JsonObject) = o.toString().toRequestBody("application/json".toMediaType())
}
typealias SerializationExceptionAlias = kotlinx.serialization.SerializationException

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonElement?.arr(): JsonArray? = this as? JsonArray
internal fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
internal fun JsonElement?.dbl(): Double? = (this as? JsonPrimitive)?.doubleOrNull
internal fun JsonElement?.lng(): Long? = (this as? JsonPrimitive)?.longOrNull
internal fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull
