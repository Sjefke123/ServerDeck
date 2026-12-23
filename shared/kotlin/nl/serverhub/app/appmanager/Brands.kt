package nl.serverhub.app.appmanager

/** Merklogo's (Simple Icons, CC0) als vectorpad op een raster van 24x24, meegeleverd met de app. */
object Brands {
    data class Brand(val key: String, val rgb: Int, val path: String) {
        /** Helderheid 0..1, om een leesbare voorgrondkleur te kiezen. */
        val luminance: Double get() = (0.299 * (rgb shr 16 and 255) + 0.587 * (rgb shr 8 and 255) + 0.114 * (rgb and 255)) / 255
    }
    private val all: Map<String, Brand> by lazy {
        val text = Brands::class.java.getResourceAsStream("/brands.txt")?.use { String(it.readBytes()) }.orEmpty()
        text.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.mapNotNull { l -> val f = l.split('|', limit = 3); if (f.size == 3) f[0] to Brand(f[0], f[1].toInt(16), f[2]) else null }.toMap()
    }
    fun get(key: String): Brand? = if (key.isBlank()) null else all[key]
    /** Logo van het besturingssysteem, op basis van bv. "Debian GNU/Linux 12 (bookworm)". */
    fun os(name: String): Brand? { val n = name.lowercase(); return listOf("proxmox", "debian", "ubuntu", "fedora", "arch", "raspbian", "raspberry", "nixos", "opensuse", "alpine", "rocky", "alma", "red hat", "truenas", "unraid").firstOrNull { n.contains(it) }?.let { get(mapOf("arch" to "archlinux", "raspbian" to "raspberrypi", "raspberry" to "raspberrypi", "alpine" to "alpinelinux", "rocky" to "rockylinux", "alma" to "almalinux", "red hat" to "redhat")[it] ?: it) } ?: get("linux") }
    val size: Int get() = all.size
}
