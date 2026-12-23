package nl.serverhub.app.ssh

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import nl.serverhub.app.serverapi.*
import nl.serverhub.app.ssh.SshParsers.shq
import nl.serverhub.app.storage.HubJson

/** Docker via de docker-opdracht op de server. */
class SshDocker(private val sh: SshShell) {
    private val PS = "ps -a --no-trunc --format '{{json .}}'"
    private suspend fun d(args: String, timeoutMs: Long = 30_000) = sh.docker(args, timeoutMs)
    private fun validId(id: String) = Regex("^[A-Za-z0-9][A-Za-z0-9_.-]*$").matches(id)
    private suspend fun act(label: String, target: String, args: String, timeoutMs: Long = 60_000, message: String = "OK"): ActionResult {
        val r = sh.docker(args, timeoutMs, action = true); cached = null
        return sh.result(label, target, r.copy(err = r.out), message)
    }

    @Volatile private var cached: Pair<Long, List<ContainerInfo>?>? = null
    /** Voor tellingen op het dashboard: hooguit elke 20 s opnieuw vragen. Null = geen Docker of geen toegang. */
    suspend fun containers(maxAgeMs: Long = if (sh.dockerNeedsSudo) 90_000 else 20_000): List<ContainerInfo>? {
        cached?.takeIf { System.currentTimeMillis() - it.first < maxAgeMs }?.let { return it.second }
        val r = runCatching { d(PS) }.getOrNull() ?: return null
        return (if (r.exit == 0) SshParsers.dockerPs(r.out) else null).also { cached = System.currentTimeMillis() to it }
    }

    suspend fun overview(): DockerOverview {
        val r = d(PS)
        if (r.exit == 0) return DockerOverview(true, "", SshParsers.dockerPs(r.out).also { cached = System.currentTimeMillis() to it })
        return DockerOverview(false, when {
            r.out.contains("not found", true) -> "Docker is not installed on this server."
            r.out.contains("permission denied", true) -> "No access to Docker: this user is not in the 'docker' group and has no sudo rights."
            r.out.contains("Cannot connect", true) || r.out.contains("failed to connect", true) -> "Docker is installed but not running."
            else -> r.out.trim().take(200)
        })
    }

    suspend fun action(id: String, action: String): ActionResult {
        require(validId(id) && action in setOf("start", "stop", "restart", "pause", "unpause")) { "Invalid container or action" }
        return act("docker $action", id, "$action $id")
    }
    suspend fun logs(id: String, lines: Int): LogsResult { require(validId(id)); return LogsResult(d("logs --tail ${lines.coerceIn(1, 2000)} $id").out.lines().dropLastWhile { it.isBlank() }) }
    suspend fun inspect(id: String): InspectResult { require(validId(id)); return InspectResult(d("inspect $id").out) }
    suspend fun images() = SshParsers.dockerImages(d("images --format '{{json .}}'").out)
    suspend fun volumes() = SshParsers.dockerVolumes(d("volume ls --format '{{json .}}'").out)
    private suspend fun list(args: String, timeoutMs: Long = 30_000): String { val r = d(args, timeoutMs); if (r.exit != 0) throw ApiException(r.exit, r.out.trim().take(200)); return r.out }
    suspend fun networks() = SshParsers.dockerNetworks(list("network ls --format '{{json .}}'"))
    suspend fun stats() = SshParsers.dockerStats(list("stats --no-stream --format '{{json .}}'", 45_000))

    /** Zonder -f: Docker weigert zelf een image dat nog in gebruik is. */
    suspend fun removeImage(id: String): ActionResult { require(Regex("^(sha256:)?[A-Fa-f0-9]{6,64}$").matches(id)) { "Invalid image" }; return act("remove image", id, "rmi $id") }
    suspend fun pruneImages(): ActionResult {
        val r = sh.docker("image prune -a -f", 300_000, action = true)
        return sh.result("remove unused images", "docker", r.copy(err = r.out), Regex("Total reclaimed space: (.+)").find(r.out)?.groupValues?.get(1)?.let { "$it freed" } ?: "OK")
    }
    suspend fun pull(image: String): ActionResult { require(Regex("^[a-zA-Z0-9][a-zA-Z0-9._/:@-]{0,250}$").matches(image)) { "This is not a valid image name" }; return act("pull image", image, "pull -q ${shq(image)}", 20 * 60_000L, "Downloaded") }
    /** Zonder -f: een draaiende container moet eerst gestopt worden. Volumes blijven staan. */
    suspend fun remove(id: String): ActionResult { require(validId(id)); return act("remove container", id, "rm $id", message = "Removed; its volumes are kept") }
    suspend fun removeVolume(name: String): ActionResult { require(validId(name)); return act("remove volume", name, "volume rm $name", message = "Removed") }
    suspend fun createNetwork(name: String): ActionResult { require(validId(name)) { "Use letters, digits, - and _" }; return act("create network", name, "network create $name", message = "Created") }
    suspend fun removeNetwork(name: String): ActionResult { require(validId(name)); return act("remove network", name, "network rm $name", message = "Removed") }

    private data class Compose(val dir: String, val files: List<String>, val project: String, val service: String, val image: String)
    private suspend fun composeOf(container: String): Compose {
        val r = d("inspect --format '{{index .Config.Labels \"com.docker.compose.project.working_dir\"}}|{{index .Config.Labels \"com.docker.compose.project.config_files\"}}|{{index .Config.Labels \"com.docker.compose.project\"}}|{{index .Config.Labels \"com.docker.compose.service\"}}|{{.Config.Image}}' $container")
        if (r.exit != 0) throw ApiException(404, r.out.trim().take(200))
        val f = r.out.trim().split('|').map { if (it == "<no value>") "" else it }
        return Compose(f.getOrElse(0) { "" }, f.getOrElse(1) { "" }.split(',').filter { it.isNotBlank() }, f.getOrElse(2) { "" }, f.getOrElse(3) { "" }, f.getOrElse(4) { "" })
    }
    /** -p: zonder projectnaam maakt Compose bij een afwijkende naam dubbele containers aan. */
    private fun Compose.base() = "compose -p ${shq(project)} --project-directory ${shq(dir)} ${files.joinToString(" ") { "-f ${shq(it)}" }}"

    suspend fun update(container: String): ActionResult {
        require(validId(container)) { "Invalid container name" }
        val c = composeOf(container)
        if (c.project.isBlank() || c.service.isBlank()) return act("update container", container, "pull ${shq(c.image)}", 20 * 60_000L, "The new image is downloaded. This container was not made with Docker Compose, so recreate it yourself to use the new version.")
        val r = sh.docker("${c.base()} pull ${shq(c.service)} && docker ${c.base()} up -d ${shq(c.service)}", 20 * 60_000L, action = true); cached = null
        return sh.result("update container", container, r.copy(err = r.out.takeLast(300)), "Updated")
    }

    /** Eén actie voor alle containers van een Compose-project. */
    suspend fun project(project: String, action: String): ActionResult {
        require(action in setOf("start", "stop", "restart", "update")) { "Invalid action" }
        val members = containers(0).orEmpty().filter { it.project == project }; require(members.isNotEmpty()) { "Project not found" }
        val ids = members.joinToString(" ") { it.id }
        if (action != "update") return act("compose $action", project, "$action $ids", 180_000)
        val c = composeOf(members.first().id)
        val running = members.filter { it.running }.map { shq(it.service) }.distinct().joinToString(" ")   // gestopte diensten blijven gestopt
        require(running.isNotBlank()) { "Nothing is running in this project" }
        val r = sh.docker("${c.base()} pull $running && docker ${c.base()} up -d $running", 30 * 60_000L, action = true); cached = null
        return sh.result("compose update", project, r.copy(err = r.out.takeLast(300)), "Updated")
    }

    /** image -> digests van de versie die nu op de server staat. */
    suspend fun digests(): Map<String, List<String>> {
        val images = containers(0).orEmpty().map { it.image }.filter { !it.startsWith("sha256:") }.distinct(); if (images.isEmpty()) return emptyMap()
        val out = d("image inspect --format '{{json .}}' ${images.joinToString(" ") { shq(it) }}").out
        val byTag = HashMap<String, List<String>>()
        out.lineSequence().forEach { l ->
            val o = runCatching { HubJson.parseToJsonElement(l.trim()) as? JsonObject }.getOrNull() ?: return@forEach
            fun arr(k: String) = (o[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val dig = arr("RepoDigests").map { it.substringAfter('@') }; arr("RepoTags").forEach { byTag[it] = dig }
        }
        return images.mapNotNull { i -> val (name, tag) = SshParsers.splitImage(i); byTag["$name:$tag"]?.let { i to it } }.toMap()
    }
}
