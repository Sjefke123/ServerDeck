package nl.serverhub.app.immich

import kotlinx.serialization.json.*
import nl.serverhub.app.serverapi.*
import okhttp3.OkHttpClient
import okhttp3.Request

data class ImmichInfo(
    val reachable: Boolean, val version: String?, val photos: Long?, val videos: Long?, val usageBytes: Long?,
    val diskSize: Long?, val diskUse: Long?, val diskPercent: Double?, val note: String = "",
)

/** Leest status van de BESTAANDE Immich-server via de officiële API (x-api-key). Geen tweede Immich. */
class ImmichClient(baseUrl: String, private val apiKey: String?, http: OkHttpClient) : IntegrationHttp(http) {
    private val base = baseUrl.trimEnd('/')
    private fun get(path: String, auth: Boolean): Request = Request.Builder().url("$base/api/$path").apply {
        if (auth && !apiKey.isNullOrBlank()) header("x-api-key", apiKey)
        header("Accept", "application/json")
    }.get().build()

    suspend fun ping(): Boolean = call(get("server/ping", false)).obj()?.get("res").str() == "pong"

    suspend fun info(): ImmichInfo {
        val reachable = runCatching { ping() }.getOrDefault(false)
        if (!reachable) return ImmichInfo(false, null, null, null, null, null, null, null, "Immich niet bereikbaar")
        val version = runCatching { call(get("server/version", false)).obj()?.let { "${it["major"].lng()}.${it["minor"].lng()}.${it["patch"].lng()}" } }.getOrNull()
        if (apiKey.isNullOrBlank()) return ImmichInfo(true, version, null, null, null, null, null, null, "Geen API-sleutel ingesteld: alleen bereikbaarheid.")
        var note = ""
        val stats = runCatching { call(get("server/statistics", true)).obj() }.onFailure { note = "Statistieken vereisen een admin-API-sleutel (${it.message})" }.getOrNull()
        val storage = runCatching { call(get("server/storage", true)).obj() }.getOrNull()
        return ImmichInfo(
            true, version, stats?.get("photos").lng(), stats?.get("videos").lng(), stats?.get("usage").lng(),
            storage?.get("diskSizeRaw").lng(), storage?.get("diskUseRaw").lng(), storage?.get("diskUsagePercentage").dbl(), note,
        )
    }
}
