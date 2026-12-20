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
    fun evaluate(prev: Map<String, String>, snap: Snapshot, rules: List<NotifRule>): EvalResult {
        val alerts = mutableListOf<Alert>()
        val state = prev.toMutableMap()
        fun rule(c: NotifCategory) = rules.firstOrNull { it.category == c } ?: NotifRule(c)
        fun emit(c: NotifCategory, title: String, text: String) { val r = rule(c); if (r.enabled) alerts += Alert(c, title, text, r.highPriority) }

        // Server online/offline
        val serverKey = "server"
        val wasDown = prev[serverKey] == "down"
        if (!snap.serverReachable) {
            if (!wasDown) {
                emit(NotifCategory.SERVER, "Server offline", snap.error ?: "De server is niet bereikbaar.")
            }
            state[serverKey] = "down"
            return EvalResult(alerts, state) // zonder verbinding kunnen we de rest niet beoordelen
        } else {
            if (wasDown) emit(NotifCategory.SERVER, "Server weer online", "De verbinding is hersteld.")
            state[serverKey] = "up"
        }

        snap.system?.let { s ->
            threshold("cpu", NotifCategory.CPU, "CPU te hoog", s.cpuPercent, rule(NotifCategory.CPU), prev, state) { "CPU-belasting is ${"%.0f".format(it)}%." }?.let { alerts += it }
            threshold("ram", NotifCategory.RAM, "RAM te hoog", s.mem.percent, rule(NotifCategory.RAM), prev, state) { "Geheugengebruik is ${"%.0f".format(it)}%." }?.let { alerts += it }
            val worst = s.disks.maxByOrNull { it.percent }
            if (worst != null) {
                threshold("disk", NotifCategory.DISK, "Opslag bijna vol", worst.percent, rule(NotifCategory.DISK), prev, state) { "${worst.mount} is ${"%.0f".format(it)}% vol." }?.let { alerts += it }
            }
        }

        // Docker: running -> niet-running
        snap.docker?.takeIf { it.available }?.containers?.forEach { c ->
            val key = "docker:${c.name}"
            val running = c.state.equals("running", true)
            if (!running && prev[key] == "running") emit(NotifCategory.DOCKER, "Container gestopt", "${c.name} (${c.image}) is ${c.state}.")
            state[key] = if (running) "running" else "stopped"
        }

        // Systemd-services in failed-status
        snap.services?.forEach { sv ->
            val key = "svc:${sv.name}"
            val failed = sv.active.equals("failed", true)
            if (failed && prev[key] != "failed") emit(NotifCategory.SERVICE, "Service mislukt", "${sv.name} staat op 'failed'.")
            state[key] = if (failed) "failed" else "ok"
        }

        // AMP / Minecraft
        if (snap.amp != null) {
            if (prev["amp"] == "down") emit(NotifCategory.AMP, "AMP weer bereikbaar", "AMP antwoordt weer.")
            state["amp"] = "up"
            snap.amp.filter { it.isMinecraft }.forEach { i ->
                val key = "mc:${i.name}"
                if (!i.running && prev[key] == "running") emit(NotifCategory.MINECRAFT, "Minecraft offline", "${i.friendlyName} is gestopt.")
                state[key] = if (i.running) "running" else "stopped"
            }
        } else if (snap.ampError != null) {
            if (prev["amp"] != "down") emit(NotifCategory.AMP, "AMP niet bereikbaar", snap.ampError)
            state["amp"] = "down"
        }

        // Immich
        snap.immich?.let { im ->
            if (!im.reachable && prev["immich"] != "down") emit(NotifCategory.IMMICH, "Immich niet bereikbaar", "De Immich-server antwoordt niet.")
            if (im.reachable && prev["immich"] == "down") emit(NotifCategory.IMMICH, "Immich weer bereikbaar", "Immich antwoordt weer.")
            state["immich"] = if (im.reachable) "up" else "down"
        }

        // Apps met monitoring aan
        snap.appHealth.forEach { (id, up) ->
            val key = "app:$id"
            val name = snap.appNames[id] ?: id
            if (!up && prev[key] != "down") emit(NotifCategory.SERVICE, "$name niet bereikbaar", "De health-check van $name faalt.")
            state[key] = if (up) "up" else "down"
        }

        // Back-up
        snap.backup?.status?.let { b ->
            val key = "backup"
            val marker = "failed:${b.lastRun.toLong()}"
            if (b.state == "failed" && prev[key] != marker) emit(NotifCategory.BACKUP, "Back-up mislukt", b.message.ifBlank { "De laatste back-up is mislukt." })
            state[key] = if (b.state == "failed") marker else b.state
        }

        // Onderhoud: nieuwe beveiligingsupdates
        snap.updates?.let { u ->
            val key = "updates"
            val marker = "${u.count}/${u.security}"
            if (u.security > 0 && prev[key] != marker) emit(NotifCategory.MAINTENANCE, "Beveiligingsupdates beschikbaar", "${u.security} van ${u.count} updates zijn beveiligingsupdates.")
            state[key] = marker
        }
        return EvalResult(alerts, state)
    }

    private fun threshold(
        key: String, cat: NotifCategory, title: String, value: Double, rule: NotifRule,
        prev: Map<String, String>, state: MutableMap<String, String>, text: (Double) -> String,
    ): Alert? {
        val over = value >= rule.threshold
        val was = prev[key] == "high"
        state[key] = if (over) "high" else "ok"
        return if (over && !was && rule.enabled) Alert(cat, title, text(value), rule.highPriority) else null
    }
}
