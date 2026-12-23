package nl.serverhub.app.serverapi

/** Waar acties vastgelegd worden (Android: DataStore, desktop: bestand). */
interface AuditStore {
    suspend fun add(e: AuditEntry)
    suspend fun all(): List<AuditEntry>
}
