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

    private fun netTotals(text: String): Pair<Long, Long> {
        var rx = 0L; var tx = 0L
        text.lineSequence().forEach { l ->
            if (!l.contains(':')) return@forEach
            val name = l.substringBefore(':').trim(); if (name == "lo" || name.startsWith("docker") || name.startsWith("veth") || name.startsWith("br-")) return@forEach
            val f = l.substringAfter(':').trim().split(Regex("\\s+")); rx += f.getOrNull(0)?.toLongOrNull() ?: 0; tx += f.getOrNull(8)?.toLongOrNull() ?: 0
        }
        return rx to tx
    }

    fun net(n1: String, n2: String, dtSec: Double): NetInfo {
        val a = netTotals(n1); val b = netTotals(n2); val dt = if (dtSec > 0) dtSec else 0.5
        return NetInfo(b.first, b.second, ((b.first - a.first) / dt).coerceAtLeast(0.0), ((b.second - a.second) / dt).coerceAtLeast(0.0))
    }

    /** `df -P -B1`: alleen echte apparaten (/dev/...), gededupliceerd op apparaat. */
    fun disks(text: String): List<DiskInfo> = text.lineSequence().drop(1).mapNotNull { l ->
        val f = l.trim().split(Regex("\\s+")); if (f.size < 6 || !f[0].startsWith("/dev/") || f[0].startsWith("/dev/loop")) return@mapNotNull null
        val total = f[1].toLongOrNull() ?: return@mapNotNull null; val used = f[2].toLongOrNull() ?: return@mapNotNull null
        Triple(f[0], f.drop(5).joinToString(" "), DiskInfo(f.drop(5).joinToString(" "), total, used, if (total > 0) used * 100.0 / total else 0.0))
    }.groupBy { it.first }.map { (_, v) -> v.minBy { it.second.length }.third }.toList()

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
            mem = mem, swap = swap, disks = disks(s["disk"].orEmpty()) + zpools(s["zpool"].orEmpty()).map { DiskInfo("ZFS pool ${it.name}", it.size, it.alloc, it.percent) }, net = net(s["net1"].orEmpty(), s["net2"].orEmpty(), t2 - t1),
            temperatureC = s["temp"]?.trim()?.toDoubleOrNull()?.let { if (it > 1000) it / 1000.0 else it },
            servicesRunning = s["svc"]?.trim()?.toIntOrNull() ?: 0, dockerRunning = dockerRunning, dockerTotal = dockerTotal,
            timestamp = System.currentTimeMillis() / 1000.0,
        )
    }

    fun processes(ps: String): List<ProcInfo> = ps.lineSequence().drop(1).mapNotNull { l ->
        val f = l.trim().split(Regex("\\s+"), limit = 5); if (f.size < 5) null else ProcInfo(f[0].toIntOrNull() ?: return@mapNotNull null, f[4], f[1], f[2].toDoubleOrNull() ?: 0.0, f[3].toDoubleOrNull() ?: 0.0)
    }.toList()

    /** `systemctl list-units --type=service --all --plain --no-legend`: UNIT LOAD ACTIVE SUB DESCRIPTION */
    fun services(text: String): List<ServiceInfo> = text.lineSequence().mapNotNull { l ->
        val f = l.trim().removePrefix("●").trim().split(Regex("\\s+"), limit = 5); if (f.size < 4 || !f[0].endsWith(".service")) null
        else ServiceInfo(f[0].removeSuffix(".service"), f.getOrElse(4) { "" }, f[2], f[3], "")
    }.toList()

    fun dockerPs(text: String): List<ContainerInfo> = text.lineSequence().mapNotNull { l ->
        val o = runCatching { HubJson.parseToJsonElement(l.trim()) as? JsonObject }.getOrNull() ?: return@mapNotNull null
        fun g(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        ContainerInfo(g("ID"), g("Names").substringBefore(','), g("Image"), g("State").ifBlank { g("Status").substringBefore(' ').lowercase() }, g("Status"), g("Ports"), g("CreatedAt"), composeProject(g("Labels")))
    }.toList()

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
    /** Bekende poorten zonder website (databases, mail, bestandsdeling): testen kost alleen wachttijd. */
    val NOT_WEB_PORTS = setOf(21, 22, 23, 25, 53, 110, 111, 139, 143, 389, 445, 465, 514, 587, 636, 873, 993, 995, 1433, 1521, 1883, 2049, 3260, 3306, 3389, 5432, 5672, 5900, 6379, 11211, 25565, 27017)

    fun hostPorts(ports: String): List<Int> =
        Regex("(?:^|, )(?:[0-9.]+|\\[?::\\]?):(\\d+)->\\d+/tcp").findAll(ports).mapNotNull { it.groupValues[1].toIntOrNull() }.distinct().toList()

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
    }.groupBy { it.device + it.total }.map { (_, v) -> v.minBy { it.mount.length } }.sortedBy { it.mount }.toList()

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
