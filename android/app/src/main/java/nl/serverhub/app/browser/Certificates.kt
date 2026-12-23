package nl.serverhub.app.browser

import android.net.http.SslCertificate
import android.net.http.SslError
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.serverhub.app.HubApp
import nl.serverhub.app.model.ServerProfile
import nl.serverhub.app.serverapi.Tls
import java.net.URI
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/**
 * Eigen certificaten van apps thuis (Proxmox, Portainer, Unifi). Er wordt nooit zomaar iets goedgekeurd: via de beveiligde SSH-verbinding
 * kijken we welk certificaat er op de server zelf staat. Alleen als de browser precies hetzelfde kreeg, zit er niemand tussen.
 */
class Certificates(private val hub: HubApp) {
    sealed interface Verdict { data object Trusted : Verdict; data class Refused(val why: String) : Verdict }
    private val lock = Mutex()

    suspend fun check(url: String, error: SslError): Verdict = lock.withLock {
        val u = runCatching { URI(url) }.getOrNull(); val host = u?.host ?: return@withLock Verdict.Refused("This address is not valid.")
        val port = if (u.port > 0) u.port else 443; val got = fingerprint(error.certificate) ?: return@withLock Verdict.Refused("The certificate of this page cannot be read.")
        val p = hub.store.activeProfile() ?: return@withLock Verdict.Refused("This page uses a certificate that no known authority signed.")
        val key = hub.clients.hub(p)?.forwardedTo(port)?.takeIf { local(host) }?.let { "${p.id}|$it" } ?: "$host:$port"
        if (hub.store.trustedCerts.get()[key] == got) return@withLock Verdict.Trusted
        val real = try { fromServer(p, host, port) } catch (e: Exception) { return@withLock Verdict.Refused("This page uses its own certificate. ServerDeck could not check it with your server: ${e.message}") }
        when (real) {
            null -> Verdict.Refused("This page uses a certificate that no known authority signed, and it does not belong to the server ${p.name}. That is why ServerDeck does not open it.")
            got -> { hub.store.trustedCerts.update { it + (key to got) }; Verdict.Trusted }
            else -> Verdict.Refused("Warning: this page shows another certificate than your server does. Somebody may be listening in between. ServerDeck does not open it.")
        }
    }

    /** Vingerafdruk van het certificaat zoals de server het zelf ziet; null als het adres niet bij deze server hoort. */
    private suspend fun fromServer(p: ServerProfile, host: String, port: Int): String? {
        val b = hub.clients.hub(p) ?: error("the login of ${p.name} is not saved")
        val target = when {
            local(host) -> b.forwardedTo(port) ?: return null
            host.equals(p.sshHost.trim(), true) || sameAddress(host, p.sshHost.trim()) -> "127.0.0.1:$port"
            else -> return null
        }
        suspend fun ask(t: String): String? { val at = b.forward(t.substringBeforeLast(':'), t.substringAfterLast(':').toInt()); return withContext(Dispatchers.IO) { Tls.leaf("127.0.0.1", at, host) } }
        // sommige apps luisteren alleen op het netwerkadres en niet op 127.0.0.1
        return ask(target) ?: (if (local(host)) null else ask("$host:$port")) ?: error("no answer")
    }

    private fun local(h: String) = h == "127.0.0.1" || h == "localhost" || h.endsWith(".localhost")
    private suspend fun sameAddress(a: String, b: String) = withContext(Dispatchers.IO) { runCatching { val x = java.net.InetAddress.getAllByName(a).map { it.hostAddress }.toSet(); java.net.InetAddress.getAllByName(b).any { it.hostAddress in x } }.getOrDefault(false) }

    companion object {
        fun fingerprint(c: SslCertificate): String? = runCatching {
            val x = if (Build.VERSION.SDK_INT >= 29) c.x509Certificate else SslCertificate.saveState(c).getByteArray("x509-certificate")?.let { CertificateFactory.getInstance("X.509").generateCertificate(it.inputStream()) as X509Certificate }
            x?.let(Tls::sha256Hex)
        }.getOrNull()
    }
}
