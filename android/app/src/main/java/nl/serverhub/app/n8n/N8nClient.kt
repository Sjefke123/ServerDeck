package nl.serverhub.app.n8n

import kotlinx.serialization.json.*
import nl.serverhub.app.serverapi.*
import okhttp3.OkHttpClient
import okhttp3.Request

data class N8nWorkflow(val id: String, val name: String, val active: Boolean, val updatedAt: String?)
data class N8nExecution(val id: String, val workflowId: String?, val status: String, val mode: String?, val startedAt: String?, val stoppedAt: String?)

/** Gebruikt de bestaande n8n via de officiële public API (/api/v1, X-N8N-API-KEY). */
class N8nClient(baseUrl: String, private val apiKey: String, http: OkHttpClient) : IntegrationHttp(http) {
    private val base = baseUrl.trimEnd('/')
    private fun req(path: String, post: Boolean = false): Request = Request.Builder().url("$base/api/v1/$path")
        .header("X-N8N-API-KEY", apiKey).header("Accept", "application/json")
        .let { if (post) it.post(jsonBody(JsonObject(emptyMap()))) else it.get() }.build()

    suspend fun workflows(): List<N8nWorkflow> = parseWorkflows(call(req("workflows?limit=100")))
    suspend fun executions(limit: Int = 25): List<N8nExecution> = parseExecutions(call(req("executions?limit=$limit")))
    suspend fun setActive(id: String, active: Boolean) { call(req("workflows/$id/${if (active) "activate" else "deactivate"}", post = true)) }
    suspend fun retry(executionId: String) { call(req("executions/$executionId/retry", post = true)) }

    companion object {
        fun parseWorkflows(root: JsonElement): List<N8nWorkflow> =
            (root.obj()?.get("data").arr() ?: JsonArray(emptyList())).mapNotNull {
                val o = it.obj() ?: return@mapNotNull null
                N8nWorkflow(o["id"].str() ?: return@mapNotNull null, o["name"].str() ?: "(naamloos)", o["active"].bool() ?: false, o["updatedAt"].str())
            }

        fun parseExecutions(root: JsonElement): List<N8nExecution> =
            (root.obj()?.get("data").arr() ?: JsonArray(emptyList())).mapNotNull {
                val o = it.obj() ?: return@mapNotNull null
                val status = o["status"].str() ?: if (o["finished"].bool() == true) "success" else "unknown"
                N8nExecution(o["id"].str() ?: return@mapNotNull null, o["workflowId"].str(), status, o["mode"].str(), o["startedAt"].str(), o["stoppedAt"].str())
            }
    }
}
