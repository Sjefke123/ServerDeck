package nl.serverhub.app.monitoring

import nl.serverhub.app.model.NotifCategory
import nl.serverhub.app.model.NotifRule

data class Alert(val category: NotifCategory, val title: String, val text: String, val high: Boolean)
data class EvalResult(val alerts: List<Alert>, val newState: Map<String, String>)

/**
 * Zuivere functie: vergelijkt de vorige alert-status met een nieuwe snapshot en geeft alleen NIEUWE meldingen terug
 * (statusovergangen), zodat een aanhoudend probleem niet elke 15 minuten opnieuw een melding geeft.
 */
object AlertEvaluator {
    private const val MARGIN = 3
    fun evaluate(prev: Map<String, String>, snap: Snapshot, rules: List<NotifRule>): EvalResult {
        val alerts = mutableListOf<Alert>()
        val state = prev.toMutableMap()
        fun rule(c: NotifCategory) = rules.firstOrNull { it.category == c } ?: NotifRule(c)
        fun emit(c: NotifCategory, title: String, text: String) { val r = rule(c); if (r.enabled) alerts += Alert(c, title, text, r.highPriority) }

        // Server online/offline
        val serverKey = "server"
        val wasDown = prev[serverKey] == "down"
        if (!snap.serverReachable) {
            // één gemiste meting is nog geen storing (kort geen bereik, wisselen van netwerk)
            val suspect = prev[serverKey] == "suspect"
            if (!wasDown && suspect) emit(NotifCategory.SERVER, "Server offline", snap.error ?: "The server cannot be reached.")
            state[serverKey] = if (wasDown || suspect) "down" else "suspect"
            return EvalResult(alerts, state) // zonder verbinding kunnen we de rest niet beoordelen
        } else {
            if (wasDown) emit(NotifCategory.SERVER, "Server back online", "The connection is restored.")
            state[serverKey] = "up"
        }

        snap.system?.let { s ->
            threshold("cpu", NotifCategory.CPU, "CPU too high", sustainedCpu(s), rule(NotifCategory.CPU), prev, state) { "The processor has been ${"%.0f".format(it)}% busy for several minutes." }?.let { alerts += it }
            threshold("ram", NotifCategory.RAM, "RAM too high", s.mem.percent, rule(NotifCategory.RAM), prev, state) { "Memory usage is ${"%.0f".format(it)}%." }?.let { alerts += it }
            val worst = s.disks.maxByOrNull { it.percent }
            if (worst != null) {
                threshold("disk", NotifCategory.DISK, "Storage almost full", worst.percent, rule(NotifCategory.DISK), prev, state) { "${worst.mount} is ${"%.0f".format(it)}% full." }?.let { alerts += it }
            }
        }

        // Docker: running -> niet-running
        snap.docker?.takeIf { it.available }?.containers?.forEach { c ->
            val key = "docker:${c.name}"
            val running = c.state.equals("running", true)
            if (!running && prev[key] == "running") emit(NotifCategory.DOCKER, "Container stopped", "${c.name} (${c.image}) is ${c.state}.")
            state[key] = if (running) "running" else "stopped"
        }

        // Systemd-services in failed-status
        snap.services?.forEach { sv ->
            val key = "svc:${sv.name}"
            val failed = sv.active.equals("failed", true)
            if (failed && prev[key] != "failed") emit(NotifCategory.SERVICE, "Service failed", "${sv.name} is in the 'failed' state.")
            state[key] = if (failed) "failed" else "ok"
        }

        // Apps met monitoring aan
        snap.appHealth.forEach { (id, up) ->
            val key = "app:$id"
            val name = snap.appNames[id] ?: id
            if (!up && prev[key] != "down") emit(NotifCategory.SERVICE, "$name unreachable", "The health check of $name is failing.")
            state[key] = if (up) "up" else "down"
        }

        // Back-up
        snap.backup?.status?.let { b ->
            val key = "backup"
            val marker = "failed:${b.lastRun.toLong()}"
            if (b.state == "failed" && prev[key] != marker) emit(NotifCategory.BACKUP, "Backup failed", b.message.ifBlank { "The last backup failed." })
            state[key] = if (b.state == "failed") marker else b.state
        }

        // Onderhoud: nieuwe beveiligingsupdates
        snap.updates?.let { u ->
            val key = "updates"
            val marker = "${u.count}/${u.security}"
            // alleen als er beveiligingsupdates bij komen, niet als er een paar zijn geïnstalleerd
            if (u.security > (prev[key]?.substringAfter('/')?.toIntOrNull() ?: 0)) emit(NotifCategory.MAINTENANCE, "Security updates available", "${u.security} of ${u.count} updates are security updates.")
            state[key] = marker
        }
        return EvalResult(alerts, state)
    }

    /** Eén meting kan een korte piek zijn. De gemiddelde belasting over 5 minuten laat zien of het echt zo druk blijft. */
    fun sustainedCpu(s: nl.serverhub.app.serverapi.SystemInfo): Double { val five = s.load.getOrNull(1) ?: return s.cpuPercent; return if (s.cpuCount <= 0) s.cpuPercent else minOf(s.cpuPercent, five * 100 / s.cpuCount) }

    private fun threshold(
        key: String, cat: NotifCategory, title: String, value: Double, rule: NotifRule,
        prev: Map<String, String>, state: MutableMap<String, String>, text: (Double) -> String,
    ): Alert? {
        val was = prev[key] == "high"
        // pas weer "goed" als het duidelijk onder de grens zit: anders komt er bij schommelen rond de grens steeds een nieuwe melding
        val over = value >= rule.threshold - (if (was) MARGIN else 0)
        state[key] = if (over) "high" else "ok"
        return if (over && !was && rule.enabled) Alert(cat, title, text(value), rule.highPriority) else null
    }
}
