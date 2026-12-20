package nl.serverhub.app.settings

import kotlinx.serialization.SerializationException
import nl.serverhub.app.serverapi.PairingPayload
import nl.serverhub.app.storage.HubJson

object ProfileUtil {
    /** Bouwt de API-basis-URL uit invoer. Als de gebruiker al een schema typt, wint dat. Geeft null bij ongeldige invoer. */
    fun buildApiUrl(hostInput: String, port: String, https: Boolean): String? {
        var h = hostInput.trim()
        if (h.isEmpty()) return null
        val hasScheme = Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(h)
        val scheme = if (hasScheme) h.substringBefore("://").lowercase() else if (https) "https" else "http"
        h = h.substringAfter("://", h).substringBefore('/').trim()
        if (h.isEmpty() || h.contains(' ')) return null
        val hasPort = if (h.startsWith("[")) h.contains("]:") else Regex(":\\d{1,5}$").containsMatchIn(h)
        val p = port.trim()
        if (p.isNotEmpty()) {
            val n = p.toIntOrNull() ?: return null
            if (n !in 1..65535) return null
            if (!hasPort) h = "$h:$n"
        }
        return "$scheme://$h"
    }

    fun parsePairing(text: String): PairingPayload? = try {
        HubJson.decodeFromString(PairingPayload.serializer(), text.trim()).takeIf { it.url.startsWith("http") && it.token.isNotBlank() }
    } catch (e: SerializationException) { null } catch (e: IllegalArgumentException) { null }

    /** Splitst een opgeslagen API-URL in (host, poort, https) voor de editor. */
    fun splitApiUrl(url: String): Triple<String, String, Boolean> {
        val https = url.startsWith("https", ignoreCase = true)
        val rest = url.substringAfter("://").trimEnd('/')
        val portPart = if (rest.startsWith("[")) rest.substringAfter("]", "").removePrefix(":") else if (rest.contains(':')) rest.substringAfterLast(':') else ""
        val host = if (portPart.isNotEmpty() && portPart.all(Char::isDigit)) rest.removeSuffix(":$portPart") else rest
        return Triple(host, portPart.takeIf { it.all(Char::isDigit) } ?: "", https)
    }

    fun isCleartext(url: String) = url.trim().startsWith("http://", ignoreCase = true)
}
