package nl.serverhub.app.serverapi

import okhttp3.OkHttpClient
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.*

object Tls {
    fun sha256Hex(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString(":") { "%02X".format(it) }

    private fun systemTrustManager(): X509TrustManager {
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()); tmf.init(null as java.security.KeyStore?)
        return tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    /**
     * Vertrouwt het normale systeem-trust-store, OF precies het leaf-certificaat waarvan de gebruiker de
     * SHA-256-vingerafdruk heeft goedgekeurd (voor self-signed servers). Dit is géén SSL-bypass:
     * elk ander certificaat wordt geweigerd.
     */
    class PinnedTrustManager(private val pinHex: String?, private val system: X509TrustManager = systemTrustManager()) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = system.checkClientTrusted(chain, authType)
        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
            try { system.checkServerTrusted(chain, authType) }
            catch (e: CertificateException) {
                val pin = pinHex?.uppercase()
                if (pin == null || chain.isEmpty() || sha256Hex(chain[0]) != pin) throw e
            }
        }
        override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers
    }

    fun client(pinHex: String?, callTimeoutSec: Long = 20, base: OkHttpClient.Builder = OkHttpClient.Builder()): OkHttpClient {
        base.connectTimeout(8, TimeUnit.SECONDS).readTimeout(callTimeoutSec, TimeUnit.SECONDS).writeTimeout(callTimeoutSec, TimeUnit.SECONDS)
        if (pinHex != null) {
            val tm = PinnedTrustManager(pinHex)
            val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(tm), SecureRandom()) }
            base.sslSocketFactory(ctx.socketFactory, tm)
            // Hostnaam mag afwijken bij een gepind certificaat (self-signed op IP); de pin zelf is de identiteit.
            base.hostnameVerifier { _, session ->
                val default = HttpsURLConnection.getDefaultHostnameVerifier()
                val cert = session.peerCertificates.firstOrNull() as? X509Certificate
                default.verify(session.peerHost, session) || (cert != null && sha256Hex(cert) == pinHex.uppercase())
            }
        }
        return base.build()
    }

    /** Haalt het leaf-certificaat van een HTTPS-server op ZONDER het te vertrouwen — enkel om de vingerafdruk te tonen of te vergelijken. */
    fun fetchLeafFingerprint(url: String): String? = try { val u = URL(url); leaf(u.host, if (u.port > 0) u.port else 443, u.host) } catch (e: Exception) { null }

    /** [name]: naam die we de server vragen (SNI); een proxy kiest daarmee het juiste certificaat. */
    fun leaf(host: String, port: Int, name: String): String? = try {
        var found: String? = null
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(c: Array<out X509Certificate>, a: String) {}
            override fun checkServerTrusted(c: Array<out X509Certificate>, a: String) { found = c.firstOrNull()?.let(::sha256Hex) }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(tm), SecureRandom()) }
        (ctx.socketFactory.createSocket() as SSLSocket).use { s ->
            if (name.any { it.isLetter() } && ':' !in name) s.sslParameters = s.sslParameters.apply { serverNames = listOf(javax.net.ssl.SNIHostName(name)) }
            s.connect(java.net.InetSocketAddress(host, port), 8000); s.soTimeout = 8000; s.startHandshake()
        }
        found
    } catch (e: Exception) { null }
}
