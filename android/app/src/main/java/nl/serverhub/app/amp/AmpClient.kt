package nl.serverhub.app.amp

import kotlinx.serialization.json.*
import nl.serverhub.app.serverapi.*
import okhttp3.OkHttpClient
import okhttp3.Request

data class AmpInstance(
    val instanceId: String, val name: String, val friendlyName: String, val running: Boolean,
    val module: String, val cpuPercent: Double?, val users: Int?, val maxUsers: Int?, val stateCode: Int?,
) { val isMinecraft get() = module.contains("Minecraft", ignoreCase = true) }

data class AmpConsoleLine(val time: String, val source: String, val type: String, val text: String)
data class AmpUpdates(val lines: List<AmpConsoleLine>, val state: String?)

/**
 * Client voor de bestaande AMP (CubeCoders) installatie via de officiële AMP API (/API/...).
 * AMP wordt niet vervangen of aangepast; dit gebruikt alleen de documentaire API met de eigen AMP-gebruiker.
 */
class AmpClient(baseUrl: String, private val user: String, private val password: String, http: OkHttpClient) : IntegrationHttp(http) {
    private val base = baseUrl.trimEnd('/')
    private var session: String? = null

    private fun post(path: String, body: JsonObject): Request =
        Request.Builder().url("$base/API/$path").header("Accept", "text/javascript").post(jsonBody(body)).build()

    suspend fun login(): Boolean {
        val r = call(post("Core/Login", buildJsonObject { put("username", user); put("password", password); put("token", ""); put("rememberMe", false) })).obj()
        val ok = r?.get("success").bool() == true || r?.get("Success").bool() == true
        session = r?.get("sessionID").str() ?: r?.get("SessionID").str()
        if (!ok && session == null) throw ApiException(401, "AMP-login mislukt: ${r?.get("resultReason").str() ?: r?.get("Reason").str() ?: "onbekende reden"}")
        return session != null
    }

    private suspend fun apiWith(path: String, params: Map<String, JsonElement> = emptyMap()): JsonElement {
        if (session == null) login()
        fun build() = post(path, buildJsonObject { put("SESSIONID", session ?: ""); params.forEach { (k, v) -> put(k, v) } })
        return try {
            val r = call(build())
            // AMP geeft bij ongeldige sessie soms 200 met "Status": false / Title "Unauthorized Access"
            if (r.obj()?.get("Title").str() == "Unauthorized Access") { session = null; login(); call(build()) } else r
        } catch (e: ApiException) {
            if (e.code == 401 || e.code == 403) { session = null; login(); call(build()) } else throw e
        }
    }

    suspend fun instances(): List<AmpInstance> = parseInstances(apiWith("ADSModule/GetInstances"))

    suspend fun start(instanceName: String) = apiWith("ADSModule/StartInstance", mapOf("InstanceName" to JsonPrimitive(instanceName)))
    suspend fun stop(instanceName: String) = apiWith("ADSModule/StopInstance", mapOf("InstanceName" to JsonPrimitive(instanceName)))
    suspend fun restart(instanceName: String) = apiWith("ADSModule/RestartInstance", mapOf("InstanceName" to JsonPrimitive(instanceName)))

    /** Console-updates van één instance (via de ADS-proxy naar de instance-API). */
    suspend fun updates(instanceName: String): AmpUpdates = parseUpdates(apiWith("ADSModule/Servers/${java.net.URLEncoder.encode(instanceName, "UTF-8")}/API/Core/GetUpdates"))
    suspend fun sendConsole(instanceName: String, message: String) =
        apiWith("ADSModule/Servers/${java.net.URLEncoder.encode(instanceName, "UTF-8")}/API/Core/SendConsoleMessage", mapOf("message" to JsonPrimitive(message)))
    suspend fun status(instanceName: String): JsonElement =
        apiWith("ADSModule/Servers/${java.net.URLEncoder.encode(instanceName, "UTF-8")}/API/Core/GetStatus")

    companion object {
        fun parseInstances(root: JsonElement): List<AmpInstance> {
            // Antwoord: [ { "AvailableInstances": [ {...} ], ... } ]  (of {"result":[...]})
            val targets = root.arr() ?: root.obj()?.get("result").arr() ?: return emptyList()
            return targets.flatMap { t ->
                (t.obj()?.get("AvailableInstances").arr() ?: JsonArray(emptyList())).mapNotNull { i ->
                    val o = i.obj() ?: return@mapNotNull null
                    val name = o["InstanceName"].str() ?: return@mapNotNull null
                    if (o["IsRemote"].bool() == true && o["Module"].str() == "ADS") return@mapNotNull null
                    val metrics = o["Metrics"].obj()
                    val users = metrics?.get("Active Users").obj()
                    AmpInstance(
                        instanceId = o["InstanceID"].str() ?: name, name = name,
                        friendlyName = o["FriendlyName"].str() ?: name,
                        running = o["Running"].bool() ?: false,
                        module = o["Module"].str() ?: o["ModuleDisplayName"].str() ?: "",
                        cpuPercent = metrics?.get("CPU Usage").obj()?.get("RawValue").dbl(),
                        users = users?.get("RawValue").dbl()?.toInt(), maxUsers = users?.get("MaxValue").dbl()?.toInt(),
                        stateCode = o["AppState"].lng()?.toInt(),
                    )
                }
            }
        }

        fun parseUpdates(root: JsonElement): AmpUpdates {
            val o = root.obj()
            val lines = (o?.get("ConsoleEntries").arr() ?: JsonArray(emptyList())).mapNotNull {
                val e = it.obj() ?: return@mapNotNull null
                AmpConsoleLine(e["Timestamp"].str().orEmpty(), e["Source"].str().orEmpty(), e["Type"].str().orEmpty(), e["Contents"].str().orEmpty())
            }
            return AmpUpdates(lines, o?.get("Status").obj()?.get("State").str() ?: o?.get("Status").str())
        }
    }
}
