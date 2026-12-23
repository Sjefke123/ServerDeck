package nl.serverhub.app.ssh

import kotlinx.serialization.json.*
import nl.serverhub.app.serverapi.*
import nl.serverhub.app.storage.HubJson

/** Pure parsers voor de uitvoer van standaard Linux-commando's (geen installatie op de server nodig). */
object SshParsers {
    /** Script dat alle systeemgegevens in één SSH-aanroep verzamelt. */
    /**
     * Echte poolgrootte: used+available van de hoofd-dataset. `zpool list` telt bij RAIDZ ook de pariteit mee.
     * Op Debian staan zfs/zpool in /usr/sbin, dat voor gewone gebruikers niet in PATH zit.
     */
    const val POOL_CMD = "(PATH=\"\$PATH:/usr/sbin:/sbin:/usr/local/sbin\"; zfs list -Hp -d 0 -o name,used,available 2>/dev/null | while read -r n u a; do printf '%s\\t%s\\t%s\\t%s\\n' \"\$n\" \"\$((u+a))\" \"\$u\" \"\$(zpool list -H -o health \"\$n\" 2>/dev/null </dev/null)\"; done)"

    const val SYSTEM_SCRIPT = """
echo '###host'; hostname
echo '###os'; (. /etc/os-release 2>/dev/null && echo "${'$'}PRETTY_NAME")
echo '###kernel'; uname -r
echo '###uptime'; cut -d' ' -f1 /proc/uptime
echo '###load'; cat /proc/loadavg
echo '###ncpu'; nproc 2>/dev/null || grep -c ^processor /proc/cpuinfo
echo '###t1'; cut -d' ' -f1 /proc/uptime
echo '###cpu1'; head -n1 /proc/stat
echo '###nics'; ls -d /sys/class/net/*/device 2>/dev/null
echo '###net1'; cat /proc/net/dev
sleep 0.5
echo '###t2'; cut -d' ' -f1 /proc/uptime
echo '###cpu2'; head -n1 /proc/stat
echo '###net2'; cat /proc/net/dev
echo '###mem'; grep -E '^(MemTotal|MemAvailable|SwapTotal|SwapFree):' /proc/meminfo
echo '###disk'; df -P -B1 2>/dev/null
echo '###zpool'; $POOL_CMD
echo '###temp'; cat /sys/class/thermal/thermal_zone*/temp 2>/dev/null | sort -n | tail -n1
echo '###svc'; systemctl list-units --type=service --state=running --no-legend --no-pager 2>/dev/null | wc -l
echo '###end'
"""

    fun sections(text: String): Map<String, String> {
        val out = LinkedHashMap<String, StringBuilder>(); var cur: StringBuilder? = null
        text.lineSequence().forEach { l ->
            if (l.startsWith("###")) { cur = StringBuilder().also { out[l.removePrefix("###").trim()] = it } } else cur?.appendLine(l)
        }
        return out.mapValues { it.value.toString().trim() }
    }

    private fun cpuTimes(line: String): Pair<Long, Long>? {
        val f = line.trim().split(Regex("\\s+")); if (f.size < 5 || f[0] != "cpu") return null
        val v = f.drop(1).mapNotNull { it.toLongOrNull() }; if (v.size < 4) return null
        val idle = v[3] + (v.getOrNull(4) ?: 0L)
        return v.sum() - 0L to idle
    }

    fun cpuPercent(a: String, b: String): Double {
        val x = cpuTimes(a) ?: return 0.0; val y = cpuTimes(b) ?: return 0.0
        val dt = (y.first - x.first).toDouble(); val di = (y.second - x.second).toDouble()
        return if (dt <= 0) 0.0 else ((dt - di) / dt * 100).coerceIn(0.0, 100.0)
    }

    private fun kv(text: String): Map<String, Long> = text.lineSequence().mapNotNull { l ->
        val p = l.split(':'); if (p.size < 2) null else p[0].trim() to (p[1].trim().split(' ').firstOrNull()?.toLongOrNull() ?: return@mapNotNull null) * 1024
    }.toMap()

    fun mem(text: String): Pair<MemInfo, MemInfo> {
        val m = kv(text); val total = m["MemTotal"] ?: 0; val used = total - (m["MemAvailable"] ?: m["MemTotal"] ?: 0)
        val st = m["SwapTotal"] ?: 0; val su = st - (m["SwapFree"] ?: 0)
        return MemInfo(total, used, if (total > 0) used * 100.0 / total else 0.0) to MemInfo(st, su, if (st > 0) su * 100.0 / st else 0.0)
    }

    private val VIRTUAL = Regex("^(lo|docker|veth|br-|virbr|vmbr|tap|tun|fwbr|fwpr|fwln|tailscale|wg|zt|cni|flannel|cali|podman|vnet|bond|dummy|ifb).*")
    /** [nics] = echte netwerkkaarten; leeg (bv. in een container) = alles wat er niet virtueel uitziet. Zo telt verkeer over een bridge niet dubbel. */
    private fun netTotals(text: String, nics: Set<String> = emptySet()): Pair<Long, Long> {
        var rx = 0L; var tx = 0L
        text.lineSequence().forEach { l ->
            if (!l.contains(':')) return@forEach
            val name = l.substringBefore(':').trim(); if (if (nics.isNotEmpty()) name !in nics else VIRTUAL.matches(name)) return@forEach
            val f = l.substringAfter(':').trim().split(Regex("\\s+")); rx += f.getOrNull(0)?.toLongOrNull() ?: 0; tx += f.getOrNull(8)?.toLongOrNull() ?: 0
        }
        return rx to tx
    }

    fun net(n1: String, n2: String, dtSec: Double, nics: Set<String> = emptySet()): NetInfo {
        val a = netTotals(n1, nics); val b = netTotals(n2, nics); val dt = if (dtSec > 0) dtSec else 0.5
        return NetInfo(b.first, b.second, ((b.first - a.first) / dt).coerceAtLeast(0.0), ((b.second - a.second) / dt).coerceAtLeast(0.0))
    }

    /** `df -P -B1`: alleen echte apparaten (/dev/...), gededupliceerd op apparaat. */
    fun disks(text: String): List<DiskInfo> = text.lineSequence().drop(1).mapNotNull { l ->
        val f = l.trim().split(Regex("\\s+")); if (f.size < 6 || !f[0].startsWith("/dev/") || f[0].startsWith("/dev/loop")) return@mapNotNull null
        val total = f[1].toLongOrNull() ?: return@mapNotNull null; val used = f[2].toLongOrNull() ?: return@mapNotNull null
        Triple(f[0], f.drop(5).joinToString(" "), DiskInfo(f.drop(5).joinToString(" "), total, used, if (total > 0) used * 100.0 / total else 0.0))
    }.groupBy { it.first }.map { (_, v) -> v.minBy { it.second.length }.third.let { if (it.mount.startsWith("/etc/")) it.copy(mount = "/") else it } }.toList()

    fun system(text: String, dockerRunning: Int? = null, dockerTotal: Int? = null): SystemInfo {
        val s = sections(text)
        val (mem, swap) = mem(s["mem"].orEmpty())
        val t1 = s["t1"]?.toDoubleOrNull() ?: 0.0; val t2 = s["t2"]?.toDoubleOrNull() ?: 0.5
        return SystemInfo(
            hostname = s["host"].orEmpty(), os = s["os"].orEmpty(), kernel = s["kernel"].orEmpty(),
            uptimeS = s["uptime"]?.toDoubleOrNull()?.toLong() ?: 0,
            cpuPercent = cpuPercent(s["cpu1"].orEmpty(), s["cpu2"].orEmpty()),
            cpuCount = s["ncpu"]?.trim()?.toIntOrNull() ?: 0,
            load = s["load"].orEmpty().split(' ').take(3).mapNotNull { it.toDoubleOrNull() },
            mem = mem, swap = swap, disks = disks(s["disk"].orEmpty()) + zpools(s["zpool"].orEmpty()).map { DiskInfo("ZFS pool ${it.name}", it.size, it.alloc, it.percent) }, net = net(s["net1"].orEmpty(), s["net2"].orEmpty(), t2 - t1, s["nics"].orEmpty().lines().mapNotNull { it.substringAfter("/net/", "").substringBefore("/device").ifBlank { null } }.toSet()),
            temperatureC = s["temp"]?.trim()?.toDoubleOrNull()?.let { if (it > 1000) it / 1000.0 else it },
            servicesRunning = s["svc"]?.trim()?.toIntOrNull() ?: 0, dockerRunning = dockerRunning, dockerTotal = dockerTotal,
            timestamp = System.currentTimeMillis() / 1000.0,
        )
    }

    fun processes(ps: String): List<ProcInfo> = ps.lineSequence().drop(1).mapNotNull { l ->
        val f = l.trim().split(Regex("\\s+"), limit = 5); if (f.size < 5) null else ProcInfo(f[0].toIntOrNull() ?: return@mapNotNull null, f[4], f[1], f[2].toDoubleOrNull() ?: 0.0, f[3].toDoubleOrNull() ?: 0.0)
    }.toList()

    val DETAILS_SCRIPT = """
echo '###cpu'; (grep -m1 -E '^(model name|Model|Hardware)' /proc/cpuinfo || lscpu | grep -m1 'Model name') 2>/dev/null | cut -d: -f2
echo '###arch'; uname -m
echo '###machine'; (cat /sys/class/dmi/id/sys_vendor /sys/class/dmi/id/product_name || tr -d '\\0' < /proc/device-tree/model) 2>/dev/null
echo '###virt'; systemd-detect-virt 2>/dev/null
echo '###tz'; timedatectl show -p Timezone --value 2>/dev/null || cat /etc/timezone 2>/dev/null
echo '###boot'; uptime -s 2>/dev/null
echo '###users'; who 2>/dev/null
echo '###addr'; hostname -I 2>/dev/null
echo '###pkgs'; dpkg-query -f '.\n' -W 2>/dev/null | wc -l
"""
    private val VAGUE = setOf("to be filled by o.e.m.", "system manufacturer", "system product name", "default string", "not specified", "")
    fun details(text: String): SystemDetails {
        val s = sections(text); fun g(k: String) = s[k].orEmpty().trim()
        return SystemDetails(
            cpuModel = g("cpu").replace(Regex("\\((R|TM|r|tm)\\)"), "").replace(Regex("\\s+"), " ").trim(), arch = g("arch"),
            machine = g("machine").lines().map { it.trim() }.filter { it.lowercase() !in VAGUE }.distinct().joinToString(" "),
            virtualization = g("virt").let { if (it == "none") "" else it }, timezone = g("tz").lines().first(), bootTime = g("boot"),
            users = g("users").lines().filter { it.isNotBlank() }.map { it.replace(Regex("\\s+"), " ") },
            addresses = g("addr").split(' ').filter { it.isNotBlank() && !it.startsWith("172.") }.take(8), packages = g("pkgs").toIntOrNull() ?: 0,
        )
    }

    /** Eenheden in geheugen plus alle geïnstalleerde servicebestanden; zo blijven gestopte en uitgeschakelde diensten vindbaar. */
    fun mergeServices(units: String, files: String): List<ServiceInfo> {
        val state = files.lineSequence().mapNotNull { l -> val f = l.trim().split(Regex("\\s+")); if (f.size >= 2 && f[0].endsWith(".service")) f[0].removeSuffix(".service") to f[1] else null }.toMap()
        val loaded = units.lineSequence().filterNot { it.contains(" not-found ") || it.contains(" masked ") }.joinToString("\n").let(::services)
        val known = loaded.map { it.name }.toSet()
        val rest = state.filter { (n, st) -> n !in known && st in setOf("enabled", "disabled") && !n.endsWith("@") }.map { (n, st) -> ServiceInfo(n, "", "inactive", "dead", st) }
        val order = mapOf("failed" to 0, "activating" to 1, "active" to 2)
        return (loaded.map { it.copy(enabled = state[it.name] ?: "") } + rest).sortedWith(compareBy({ order[it.active] ?: 3 }, { it.name.lowercase() }))
    }

    /** `systemctl list-timers`: kolommen staan op vaste posities onder de kopregel. */
    fun timers(text: String): List<TimerInfo> {
        val lines = text.lines(); val head = lines.firstOrNull { it.startsWith("NEXT") } ?: return emptyList()
        val at = listOf("NEXT", "LEFT", "LAST", "PASSED", "UNIT", "ACTIVATES").map { head.indexOf(it) }; if (at.any { it < 0 }) return emptyList()
        return lines.dropWhile { it != head }.drop(1).takeWhile { it.isNotBlank() }.mapNotNull { l ->
            fun col(i: Int) = l.padEnd(at[5] + 1).let { p -> p.substring(at[i], if (i < 5) at[i + 1] else p.length).trim() }
            fun clean(v: String) = if (v == "-" || v == "n/a") "" else v
            col(4).takeIf { it.endsWith(".timer") }?.let { TimerInfo(it.removeSuffix(".timer"), clean(col(0)).let { n -> if (n.isEmpty()) "" else "$n (in ${clean(col(1)).removeSuffix(" left")})" }, clean(col(3)), col(5)) }
        }
    }

    /** Null als er niets gelezen kon worden (geen beheerdersrechten). */
    fun firewall(text: String): FirewallInfo? {
        val lines = text.lines(); val tool = lines.firstOrNull { it.startsWith("#") }?.removePrefix("#")?.trim() ?: return null
        val rest = lines.dropWhile { !it.startsWith("#") }.drop(1).filter { it.isNotBlank() }
        val active = when (tool) { "ufw" -> rest.firstOrNull()?.contains("inactive")?.not(); "firewalld" -> rest.firstOrNull() == "running"; "pve-firewall" -> rest.any { it.contains("enabled") }; "nftables" -> rest.isNotEmpty(); else -> false }
        return FirewallInfo(if (tool == "none") "" else tool, active, rest.take(300), if (tool == "none") "No firewall tool (ufw, firewalld, nftables) found on this server." else "")
    }

    private const val TIMES = "head -n 1 /proc/stat; sed -n 's/^\\([0-9]*\\) (.*) . \\([-0-9]* \\)\\{10\\}\\([0-9]*\\) \\([0-9]*\\) .*/\\1 \\3 \\4/p' /proc/[0-9]*/stat 2>/dev/null"
    const val PROCESS_SCRIPT = "echo '###n'; nproc 2>/dev/null || echo 1; echo '###a'; $TIMES; sleep 0.8; echo '###b'; $TIMES; echo '###ps'; ps -eo pid=,user:32=,pmem=,comm="
    fun liveProcesses(text: String): List<ProcInfo> {
        val s = sections(text); val cores = s["n"]?.trim()?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        fun ticks(t: String) = t.lineSequence().drop(1).mapNotNull { l -> val f = l.trim().split(' '); if (f.size == 3) (f[0].toIntOrNull() ?: return@mapNotNull null) to ((f[1].toLongOrNull() ?: 0) + (f[2].toLongOrNull() ?: 0)) else null }.toMap()
        val a = s["a"].orEmpty(); val b = s["b"].orEmpty(); val before = ticks(a); val after = ticks(b)
        val total = ((cpuTimes(b.lineSequence().first())?.first ?: 0) - (cpuTimes(a.lineSequence().first())?.first ?: 0)).toDouble()
        return s["ps"].orEmpty().lineSequence().mapNotNull { l ->
            val f = l.trim().split(Regex("\\s+"), limit = 4); if (f.size < 4) return@mapNotNull null
            val pid = f[0].toIntOrNull() ?: return@mapNotNull null; val used = (after[pid] ?: return@mapNotNull null) - (before[pid] ?: 0)
            ProcInfo(pid, f[3], f[1], if (total > 0) (used.coerceAtLeast(0) / total * cores * 1000).toLong() / 10.0 else 0.0, f[2].toDoubleOrNull() ?: 0.0)
        }.filterNot { it.name == "ps" || it.name == "sed" }.sortedWith(compareByDescending<ProcInfo> { it.cpu }.thenByDescending { it.mem }).toList()
    }

    /** `systemctl list-units --type=service --all --plain --no-legend`: UNIT LOAD ACTIVE SUB DESCRIPTION */
    fun services(text: String): List<ServiceInfo> = text.lineSequence().mapNotNull { l ->
        val f = l.trim().removePrefix("●").trim().split(Regex("\\s+"), limit = 5); if (f.size < 4 || !f[0].endsWith(".service")) null
        else ServiceInfo(f[0].removeSuffix(".service"), f.getOrElse(4) { "" }, f[2], f[3], "")
    }.toList()

    fun dockerPs(text: String): List<ContainerInfo> = text.lineSequence().mapNotNull { l ->
        val o = runCatching { HubJson.parseToJsonElement(l.trim()) as? JsonObject }.getOrNull() ?: return@mapNotNull null
        fun g(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        ContainerInfo(g("ID"), g("Names").substringBefore(','), g("Image"), g("State").ifBlank { g("Status").substringBefore(' ').lowercase() }, g("Status"), g("Ports"), g("CreatedAt"), composeProject(g("Labels")), label(g("Labels"), "com.docker.compose.service"))
    }.toList()

    private fun label(labels: String, key: String) = Regex("(?:^|,)" + Regex.escape(key) + "=([^,]*)").find(labels)?.groupValues?.get(1)?.trim().orEmpty()

    /** "a=b,com.docker.compose.project=immich,..." -> "immich" */
    fun composeProject(labels: String): String = Regex("(?:^|,)com\\.docker\\.compose\\.project=([^,]+)").find(labels)?.groupValues?.get(1)?.trim().orEmpty()

    fun dockerImages(text: String): List<ImageInfo> = text.lineSequence().mapNotNull { l ->
        val o = runCatching { HubJson.parseToJsonElement(l.trim()) as? JsonObject }.getOrNull() ?: return@mapNotNull null
        fun g(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        ImageInfo(g("ID"), g("Repository"), g("Tag"), g("Size"), g("CreatedSince").ifBlank { g("CreatedAt") })
    }.toList()

    fun dockerVolumes(text: String): List<VolumeInfo> = text.lineSequence().mapNotNull { l ->
        val o = runCatching { HubJson.parseToJsonElement(l.trim()) as? JsonObject }.getOrNull() ?: return@mapNotNull null
        VolumeInfo((o["Name"] as? JsonPrimitive)?.contentOrNull.orEmpty(), (o["Driver"] as? JsonPrimitive)?.contentOrNull.orEmpty(), (o["Mountpoint"] as? JsonPrimitive)?.contentOrNull.orEmpty())
    }.toList()

    /** Gepubliceerde HOST-poorten uit docker "Ports", bv. "0.0.0.0:8080->80/tcp, :::8080->80/tcp". Geen raden: alleen wat er staat. */
    data class Published(val address: String, val port: Int) {
        /** Alleen vanaf de server zelf te bereiken. */
        val localOnly: Boolean get() = address.startsWith("127.") || address == "::1"
    }
    /** Gepubliceerde HOST-poorten uit docker "Ports", bv. "0.0.0.0:8080->80/tcp, [::]:8080->80/tcp, 127.0.0.1:81->81/tcp, 0.0.0.0:90-92->90-92/tcp". Alleen wat er staat. */
    fun published(ports: String): List<Published> = ports.split(", ").flatMap { p ->
        val m = Regex("^(.*):(\\d+)(?:-(\\d+))?->\\d+(?:-\\d+)?/tcp$").find(p.trim()) ?: return@flatMap emptyList()
        val addr = m.groupValues[1].removePrefix("[").removeSuffix("]").ifBlank { "::" }; val from = m.groupValues[2].toInt(); val to = m.groupValues[3].toIntOrNull() ?: from
        (from..minOf(to, from + 50)).map { Published(addr, it) }
    }.groupBy { it.port }.map { (_, l) -> l.firstOrNull { !it.localOnly } ?: l.first() }

    fun hostPorts(ports: String): List<Int> = published(ports).map { it.port }

    /** `ss -tlnH`: luisterende TCP-poorten (poort, proces?) */
    fun listening(ss: String): List<Pair<Int, String>> = ss.lineSequence().mapNotNull { l ->
        val f = l.trim().split(Regex("\\s+")); if (f.size < 4) return@mapNotNull null
        val local = f[3]; val port = local.substringAfterLast(':').toIntOrNull() ?: return@mapNotNull null
        if (local.startsWith("127.") || local.startsWith("[::1]")) return@mapNotNull null
        port to (Regex("users:\\(\\(\"([^\"]+)\"").find(l)?.groupValues?.get(1) ?: "")
    }.distinct().toList()

    /** /proc/net/tcp(6): luisterende poorten (state 0A) zonder `ss` nodig te hebben. Poorten op loopback worden overgeslagen. */
    fun procListening(text: String): List<Int> = text.lineSequence().mapNotNull { l ->
        val f = l.trim().split(Regex("\\s+")); if (f.size < 4 || f[3] != "0A") return@mapNotNull null
        val local = f[1]; val addr = local.substringBefore(':'); val port = local.substringAfter(':').toIntOrNull(16) ?: return@mapNotNull null
        if (addr == "0100007F" || addr == "00000000000000000000000001000000") null else port
    }.distinct().toList()

    private fun procName(l: String) = Regex("users:\\(\\(\"([^\"]+)\"").find(l)?.groupValues?.get(1).orEmpty()

    data class ProcSocket(val localAddress: String, val localPort: Int, val peerAddress: String, val peerPort: Int, val state: String)
    /** /proc/net/tcp(6): adressen staan als little-endian hex per 32 bits. */
    fun procSockets(text: String): List<ProcSocket> = text.lineSequence().mapNotNull { l ->
        val f = l.trim().split(Regex("\\s+")); if (f.size < 4 || !f[1].contains(':') || !f[0].endsWith(":")) return@mapNotNull null
        fun addr(hex: String): String? = runCatching {
            val b = hex.chunked(8).flatMap { it.chunked(2).reversed() }.map { it.toInt(16).toByte() }.toByteArray()
            java.net.InetAddress.getByAddress(b).hostAddress.let { if (b.size == 16) "[$it]" else it }
        }.getOrNull()
        val (la, lp) = f[1].split(':', limit = 2); val (pa, pp) = f[2].split(':', limit = 2)
        ProcSocket(addr(la) ?: return@mapNotNull null, lp.toIntOrNull(16) ?: return@mapNotNull null, addr(pa) ?: return@mapNotNull null, pp.toIntOrNull(16) ?: return@mapNotNull null, f[3])
    }.toList()

    /** `ss -tulnpH`: netid state recv-q send-q local peer [process] */
    fun ports(ss: String): List<PortInfo> = ss.lineSequence().mapNotNull { l ->
        val f = l.trim().split(Regex("\\s+")); if (f.size < 6 || (f[0] != "tcp" && f[0] != "udp")) return@mapNotNull null
        val port = f[4].substringAfterLast(':').toIntOrNull() ?: return@mapNotNull null
        PortInfo(port, f[0], f[4].substringBeforeLast(':'), procName(l))
    }.distinctBy { Triple(it.port, it.proto, it.address) }.sortedWith(compareBy({ it.port }, { it.proto })).toList()

    /** `ss -tnpH state established`: recv-q send-q local peer [process] */
    fun connections(ss: String): List<ConnectionInfo> = ss.lineSequence().mapNotNull { l ->
        val f = l.trim().split(Regex("\\s+")); if (f.size < 4 || !f[2].contains(':') || !f[3].contains(':')) null else ConnectionInfo(f[2], f[3], procName(l))
    }.toList()

    private fun jsonLines(text: String) = text.lineSequence().mapNotNull { l -> runCatching { HubJson.parseToJsonElement(l.trim()) as? JsonObject }.getOrNull() }
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    fun dockerNetworks(text: String): List<NetworkInfo> = jsonLines(text).map { NetworkInfo(it.s("Name"), it.s("Driver"), it.s("Scope"), it.s("ID")) }.filter { it.name.isNotBlank() }.toList()
    fun dockerStats(text: String): List<ContainerStats> = jsonLines(text).map { ContainerStats(it.s("Name"), it.s("CPUPerc"), it.s("MemUsage"), it.s("MemPerc"), it.s("NetIO"), it.s("BlockIO")) }.filter { it.name.isNotBlank() }.toList()

    data class AptResult(val packages: List<String>, val security: Int)
    fun apt(text: String): AptResult {
        val p = text.lineSequence().filter { it.contains('/') && !it.startsWith("Listing") && !it.startsWith("WARNING") }.toList()
        return AptResult(p.map { it.substringBefore('/') + " " + it.substringAfter(' ').substringBefore(' ') }, p.count { it.contains("-security") })
    }

    /** `ls -l --time-style=+%s`: bestandslijst voor back-upmap. */
    fun lsFiles(text: String): List<BackupItem> = text.lineSequence().mapNotNull { l ->
        val f = l.trim().split(Regex("\\s+"), limit = 7); if (f.size < 7 || !f[0].startsWith("-")) null
        else BackupItem(f[6], f[4].toLongOrNull() ?: 0, f[5].toDoubleOrNull() ?: 0.0)
    }.toList()

    /** `lsblk -J -b -o NAME,SIZE,TYPE,MODEL,FSTYPE,MOUNTPOINT,ROTA` → platte lijst met inspringdiepte. */
    fun lsblk(json: String): List<BlockDevice> {
        val root = runCatching { HubJson.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return emptyList()
        val out = ArrayList<BlockDevice>()
        fun s(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        fun walk(arr: JsonArray?, depth: Int) {
            arr?.forEach { e ->
                val o = e as? JsonObject ?: return@forEach
                val mounts = ((o["mountpoints"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: listOf(s(o, "mountpoint"))).filter { it.isNotBlank() }
                val type = s(o, "type")
                if (type != "loop") out += BlockDevice(s(o, "name"), depth, s(o, "size").toLongOrNull() ?: 0, type, s(o, "model").trim(), s(o, "fstype"), mounts.joinToString(", "), (o["rota"] as? JsonPrimitive)?.let { it.booleanOrNull ?: (it.contentOrNull == "1") })
                walk(o["children"] as? JsonArray, depth + 1)
            }
        }
        walk(root["blockdevices"] as? JsonArray, 0)
        return out
    }

    private val PSEUDO = setOf("tmpfs", "devtmpfs", "overlay", "squashfs", "efivarfs", "proc", "sysfs", "cgroup2", "devpts", "ramfs", "fuse.lxcfs", "nsfs")
    /** `df -P -B1 -T`: alle echte bestandssystemen (ook nfs/zfs/btrfs/cifs), zonder pseudo-systemen, gededupliceerd. */
    fun dfAll(text: String): List<FsEntry> = text.lineSequence().drop(1).mapNotNull { l ->
        val f = l.trim().split(Regex("\\s+")); if (f.size < 7 || f[1] in PSEUDO) return@mapNotNull null
        val total = f[2].toLongOrNull() ?: return@mapNotNull null; val used = f[3].toLongOrNull() ?: return@mapNotNull null
        if (total <= 0) return@mapNotNull null
        FsEntry(f[0], f[1], f.drop(6).joinToString(" "), total, used, used * 100.0 / total)
    }.groupBy { it.device + it.total }.map { (_, v) -> v.minBy { it.mount.length }.let { if (it.mount.startsWith("/etc/")) it.copy(mount = "/") else it } }.sortedBy { it.mount }.toList()

    /** Uitvoer van [POOL_CMD]: naam, grootte, gebruikt, gezondheid. */
    fun zpools(text: String): List<PoolInfo> = text.lineSequence().mapNotNull { l ->
        val f = l.trim().split(Regex("\\s+")); if (f.size < 3) return@mapNotNull null
        val size = f[1].toLongOrNull() ?: return@mapNotNull null; val alloc = f[2].toLongOrNull() ?: return@mapNotNull null
        PoolInfo(f[0], size, alloc, f.getOrElse(3) { "" })
    }.toList()

    /** `docker system df --format '{{json .}}'` */
    fun dockerDf(text: String): List<DockerUsage> = text.lineSequence().mapNotNull { l ->
        val o = runCatching { HubJson.parseToJsonElement(l.trim()) as? JsonObject }.getOrNull() ?: return@mapNotNull null
        fun g(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        DockerUsage(g("Type"), g("TotalCount"), g("Size"), g("Reclaimable"))
    }.toList()

    /** `du -x -B1 --max-depth=1 PATH` → grootste eerst; de map zelf (laatste regel) wordt weggelaten. */
    fun du(text: String, self: String): List<DirUsage> = text.lineSequence().mapNotNull { l ->
        val t = l.split('\t', limit = 2); if (t.size < 2) return@mapNotNull null
        val sz = t[0].trim().toLongOrNull() ?: return@mapNotNull null; if (t[1].trimEnd('/') == self.trimEnd('/')) null else DirUsage(t[1], sz)
    }.sortedByDescending { it.size }.toList()

    /** `apt list --upgradable`: naam, nieuwe en huidige versie. */
    fun aptDetailed(text: String): List<PkgUpgrade> = text.lineSequence().filter { it.contains('/') && it.contains("upgradable from") }.map { l ->
        val name = l.substringBefore('/'); val rest = l.substringAfter(' ')
        PkgUpgrade(name, l.substringAfter("upgradable from: ").trimEnd(']', ' '), rest.substringBefore(' '), l.contains("-security"))
    }.toList()

    /** "nginx:1.25" -> (nginx, 1.25); zonder tag -> latest; registry met poort blijft heel. */
    fun splitImage(image: String): Pair<String, String> {
        val noDigest = image.substringBefore('@'); val i = noDigest.lastIndexOf(':')
        return if (i > 0 && !noDigest.substring(i).contains('/')) noDigest.substring(0, i) to noDigest.substring(i + 1) else noDigest to "latest"
    }

    /** Veilig quoten voor een POSIX-shell. */
    fun shq(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /** Voegt een relatief pad veilig samen met een root; weigert ontsnappen via `..`. Null bij ongeldig. */
    fun safeJoin(root: String, rel: String): String? {
        val parts = ArrayList<String>()
        for (seg in rel.split('/')) { when (seg) { "", "." -> {}; ".." -> { if (parts.isEmpty()) return null; parts.removeAt(parts.size - 1) }; else -> if (seg.contains('\u0000')) return null else parts.add(seg) } }
        val r = root.trimEnd('/')
        return if (parts.isEmpty()) r.ifEmpty { "/" } else "$r/${parts.joinToString("/")}"
    }

    private val NAME = Regex("^[A-Za-z0-9@._:\\-]+$")
    fun validName(s: String) = NAME.matches(s)
}
