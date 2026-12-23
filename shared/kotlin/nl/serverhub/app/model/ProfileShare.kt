package nl.serverhub.app.model

import kotlinx.serialization.Serializable
import nl.serverhub.app.storage.HubJson

/** Een server doorgeven via een QR-code: van de computer-app naar de telefoon. Het wachtwoord gaat alleen mee als de gebruiker dat kiest. */
@Serializable
data class ProfileShare(
    val serverdeck: Int = 1, val name: String, val host: String, val port: Int = 22, val user: String,
    /** Vertrouwde server-sleutels ("type fingerprint"), zodat de telefoon de server meteen kan controleren. */
    val keys: List<String> = emptyList(), val password: String? = null,
) {
    fun encode(): String = HubJson.encodeToString(serializer(), this)
    companion object {
        fun parse(text: String): ProfileShare? = runCatching { HubJson.decodeFromString(serializer(), text.trim()) }.getOrNull()
            ?.takeIf { text.contains("\"serverdeck\"") && it.host.isNotBlank() && it.user.isNotBlank() && it.port in 1..65535 }
    }
}
