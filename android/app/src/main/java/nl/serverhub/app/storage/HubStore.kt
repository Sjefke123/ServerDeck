package nl.serverhub.app.storage

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import nl.serverhub.app.model.*

/** Alle persistente, niet-geheime data. Geheimen: zie security/SecretStore. */
class HubStore(context: Context) {
    private val ds = dataStoreOf(context)
    /** Metingen veranderen elke paar minuten; in een eigen bestand hoeft niet steeds alles opnieuw geschreven te worden. */
    private val dsMetrics = metricsStoreOf(context)

    val settings = JsonStore(ds, "settings", AppSettings.serializer()) { AppSettings() }
    val profiles = JsonStore(ds, "profiles", ListSerializer(ServerProfile.serializer())) { emptyList() }
    val apps = JsonStore(ds, "apps", ListSerializer(AppEntry.serializer())) { emptyList() }
    val widgets = JsonStore(ds, "widgets", ListSerializer(WidgetConfig.serializer())) { defaultWidgets() }
    val notifRules = JsonStore(ds, "notif_rules", ListSerializer(NotifRule.serializer())) { defaultRules() }
    val notifHistory = JsonStore(ds, "notif_history", ListSerializer(NotifRecord.serializer())) { emptyList() }
    /** Tijdlijn-metingen per profiel-sleutel 'profileId'. Maximaal 24 u bij 30 s. */
    val metrics = JsonStore(dsMetrics, "metrics", MapSerializer(String.serializer(), ListSerializer(nl.serverhub.app.serverapi.MetricSample.serializer()))) { emptyMap() }
    val audit = JsonStore(ds, "audit", ListSerializer(nl.serverhub.app.serverapi.AuditEntry.serializer())) { emptyList() }
    val errorLog = JsonStore(ds, "error_log", ListSerializer(LogEntry.serializer())) { emptyList() }
    val connHistory = JsonStore(ds, "conn_history", ListSerializer(ConnectionEvent.serializer())) { emptyList() }
    val browserHistory = JsonStore(ds, "browser_history", ListSerializer(BrowserHistoryItem.serializer())) { emptyList() }
    val savedTabs = JsonStore(ds, "saved_tabs", ListSerializer(SavedTab.serializer())) { emptyList() }
    val sshKeys = JsonStore(ds, "ssh_keys", ListSerializer(SshKey.serializer())) { emptyList() }
    val knownHosts = JsonStore(ds, "known_hosts", ListSerializer(KnownHost.serializer())) { emptyList() }
    /** Eigen certificaten van apps die via SSH bij de server zijn nagekeken: "adres:poort" -> SHA-256. */
    val trustedCerts = JsonStore(ds, "trusted_certs", MapSerializer(String.serializer(), String.serializer())) { emptyMap() }
    /** Laatste bekende status-JSON per profiel (offline modus). */
    val statusCache = JsonStore(dsMetrics, "status_cache", MapSerializer(String.serializer(), String.serializer())) { emptyMap() }
    /** Laatste bekende alert-status per sleutel, om herhaalde meldingen te voorkomen. */
    val alertState = JsonStore(ds, "alert_state", MapSerializer(String.serializer(), String.serializer())) { emptyMap() }

    val settingsFlow: Flow<AppSettings> get() = settings.flow

    suspend fun clear() { eraseStores(ds, dsMetrics) }

    suspend fun migrate() = moveKeys(ds, dsMetrics, listOf("metrics", "status_cache"))

    suspend fun log(level: String, tag: String, message: String) {
        val now = System.currentTimeMillis()
        errorLog.update { l -> if (l.lastOrNull()?.let { it.tag == tag && it.message == message.take(500) && now - it.time < 60_000 } == true) l else (l + LogEntry(now, level, tag, message.take(500))).takeLast(300) }
    }

    suspend fun activeProfile(): ServerProfile? {
        val s = settings.get(); val all = profiles.get()
        return all.firstOrNull { it.id == s.activeProfileId } ?: all.firstOrNull()
    }

    companion object {
        fun defaultWidgets(): List<WidgetConfig> = listOf(
            WidgetType.CPU, WidgetType.RAM, WidgetType.STORAGE, WidgetType.NETWORK, WidgetType.UPTIME, WidgetType.DOCKER, WidgetType.BACKUPS,
            WidgetType.NOTIFICATIONS, WidgetType.RECENT
        ).mapIndexed { i, t ->
            WidgetConfig(t, enabled = t in setOf(WidgetType.CPU, WidgetType.RAM, WidgetType.STORAGE, WidgetType.NETWORK, WidgetType.UPTIME, WidgetType.DOCKER, WidgetType.RECENT), order = i)
        }

        fun defaultRules(): List<NotifRule> = NotifCategory.values().map {
            NotifRule(it, enabled = true, threshold = when (it) { NotifCategory.CPU -> 90; NotifCategory.RAM -> 90; NotifCategory.DISK -> 90; else -> 0 })
        }
    }
}
