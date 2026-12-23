package nl.serverhub.app.appmanager

import nl.serverhub.app.model.*
import nl.serverhub.app.serverapi.DiscoveredApp
import nl.serverhub.app.storage.HubJson
import kotlinx.serialization.Serializable

/** Pure logica voor de app-catalogus: ontdekken → AppEntry, zoeken/filteren/sorteren, import/export. */
object AppCatalog {
    enum class Sort(val label: String) { MANUAL("Custom order"), NAME("Name"), RECENT("Recent"), CATEGORY("Category") }

    fun filter(apps: List<AppEntry>, query: String, category: AppCategory?, onlyFav: Boolean, showHidden: Boolean): List<AppEntry> {
        val q = query.trim().lowercase()
        return apps.filter { a ->
            (showHidden || !a.hidden) && (!onlyFav || a.favorite) && (category == null || a.category == category) &&
                (q.isEmpty() || a.name.lowercase().contains(q) || a.description.lowercase().contains(q) || a.url.lowercase().contains(q) || a.category.label.lowercase().contains(q))
        }
    }

    fun sort(apps: List<AppEntry>, sort: Sort): List<AppEntry> = when (sort) {
        Sort.MANUAL -> apps.sortedWith(compareBy({ it.order }, { it.name.lowercase() }))
        Sort.NAME -> apps.sortedBy { it.name.lowercase() }
        Sort.RECENT -> apps.sortedByDescending { it.lastOpened }
        Sort.CATEGORY -> apps.sortedWith(compareBy({ it.category.ordinal }, { it.name.lowercase() }))
    }

    /** Vertaalt een door de server ontdekte app naar een catalogus-item. Raadt geen poorten: gebruikt alleen wat de server rapporteert. */
    fun fromDiscovered(d: DiscoveredApp, profileId: String): AppEntry {
        val cat = runCatching { AppCategory.valueOf(d.category) }.getOrDefault(AppCategory.OTHER)
        return AppEntry(
            profileId = profileId, name = d.name, url = d.url, port = d.port, description = d.description.ifBlank { d.image },
            category = cat, group = d.group, source = d.source, icon = iconFor(cat), container = d.container, tunnel = if (d.localOnly) d.target else "", brand = d.brand,
        )
    }

    fun iconFor(c: AppCategory) = when (c) {
        AppCategory.PHOTOS -> "photo"; AppCategory.GAMING -> "game"; AppCategory.AI -> "ai"; AppCategory.AUTOMATION -> "flow"
        AppCategory.DEVELOPMENT -> "code"; AppCategory.SERVER -> "dns"; AppCategory.FILES -> "folder"; AppCategory.MONITORING -> "chart"; AppCategory.MEDIA -> "media"; AppCategory.SECURITY -> "shield"
        AppCategory.NETWORK -> "network"; AppCategory.PRODUCTIVITY -> "notes"; AppCategory.OTHER -> "apps"
    }

    private fun placeholder(a: AppEntry) = a.group.ifBlank { a.url.substringAfter("://").substringBefore('/').substringAfterLast(':').let { "Port $it" } }
    /** Leeg, een noodnaam of de kale containernaam: mag door een nettere naam vervangen worden. Een zelfgekozen naam nooit. */
    fun needsName(a: AppEntry, container: String = a.container) = a.name.isBlank() || a.name == placeholder(a) || a.name.startsWith("Port ") || (container.isNotBlank() && a.name == container)

    /** Zelfde computer, poort en pad, ongeacht http/https. */
    fun sameAddress(a: String, b: String): Boolean {
        fun key(u: String) = runCatching { val x = java.net.URI(u); (x.host ?: u).lowercase() + ":" + (if (x.port > 0) x.port else if (x.scheme == "https") 443 else 80) + x.path.orEmpty().trimEnd('/') }.getOrDefault(u)
        return key(a) == key(b)
    }

    /** Apps in "Other" opnieuw indelen op basis van naam/image (ook handmatig toegevoegde). */
    fun recategorize(apps: List<AppEntry>): List<AppEntry> = apps.map { original ->
        val a0 = if (original.name.isBlank()) original.copy(name = placeholder(original)) else original   // nooit een naamloze kaart
        // oude scans zetten de categorienaam ("FILES") als omschrijving: opruimen
        val a = if (AppCategory.values().any { it.name == a0.description || it.label == a0.description }) a0.copy(description = KnownApps.match(a0.name)?.description.orEmpty()) else a0
        if (a.category != AppCategory.OTHER) a else KnownApps.match(a.name + " " + a.description)?.let { m -> a.copy(category = m.category, icon = if (a.icon == "apps") iconFor(m.category) else a.icon) } ?: a
    }

    /** Korte regel onder de naam: omschrijving (zonder registry-pad), anders host:poort. */
    fun subtitle(a: AppEntry): String {
        val d = a.description.substringAfterLast('/').trim()
        if (d.isNotBlank() && !d.equals(a.name, true) && !d.substringBefore(':').equals(a.name, true)) return d
        return a.url.substringAfter("://").trimEnd('/')
    }

    fun sameApp(a: AppEntry, b: AppEntry) = a.profileId == b.profileId && sameAddress(a.url, b.url)

    /**
     * Voegt nieuwe apps toe en vult bij bestaande alleen aan wat ontbreekt (logo, groep, naam); eigen keuzes blijven staan.
     * Een container die op een andere poort is gaan draaien krijgt het nieuwe adres in plaats van een tweede kaart.
     */
    fun merge(existing: List<AppEntry>, incoming: List<AppEntry>): Pair<List<AppEntry>, Int> {
        var added = 0; val out = existing.toMutableList()
        incoming.forEach { n ->
            var i = out.indexOfFirst { sameApp(it, n) }
            if (i < 0 && n.container.isNotBlank()) {
                i = out.indexOfFirst { o -> o.profileId == n.profileId && o.container == n.container && o.source == "docker" && incoming.none { sameApp(it, o) } }
                if (i >= 0) out[i] = out[i].copy(url = n.url, port = n.port, tunnel = n.tunnel)
            }
            if (i < 0) { out += n.copy(order = (out.maxOfOrNull { it.order } ?: 0) + 1); added++; return@forEach }
            val o = out[i]
            out[i] = o.copy(
                name = if (n.name.isNotBlank() && needsName(o, n.container)) n.name else o.name,
                category = if (o.category == AppCategory.OTHER) n.category else o.category, icon = if (o.icon == "apps") n.icon else o.icon,
                group = o.group.ifBlank { n.group }, brand = o.brand.ifBlank { n.brand }, container = n.container.ifBlank { o.container },
                description = if (o.description.isBlank() || o.description.contains('/')) n.description.ifBlank { o.description } else o.description,
                tunnel = if (o.source == "manual") o.tunnel else n.tunnel,
                url = if (o.source != "manual" && o.url.substringBefore(':') != n.url.substringBefore(':')) n.url else o.url,   // http <-> https
            )
        }
        return out to added
    }

    @Serializable data class Export(val version: Int = 1, val apps: List<AppEntry>)
    fun export(apps: List<AppEntry>): String = HubJson.encodeToString(Export.serializer(), Export(apps = apps))
    fun import(json: String, targetProfileId: String): List<AppEntry> =
        HubJson.decodeFromString(Export.serializer(), json).apps.map { it.copy(profileId = targetProfileId, id = java.util.UUID.randomUUID().toString()) }

    fun validateUrl(u: String): String? {
        val t = u.trim()
        if (!Regex("^https?://[^\\s/]+.*$", RegexOption.IGNORE_CASE).matches(t)) return "Enter a valid URL starting with http:// or https://"
        return null
    }
}
