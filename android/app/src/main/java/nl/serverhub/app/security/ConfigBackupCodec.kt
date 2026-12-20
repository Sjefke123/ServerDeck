package nl.serverhub.app.security

import java.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Wachtwoord-gebaseerde versleuteling voor exports die geheimen bevatten.
 * Formaat: "SHUB1." + base64(salt16 | iv12 | ciphertext+tag). KDF: PBKDF2-HMAC-SHA256, 210k iteraties.
 */
object ConfigBackupCodec {
    const val PREFIX = "SHUB1."
    private const val ITER = 210_000

    private fun key(pass: CharArray, salt: ByteArray): SecretKeySpec {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(f.generateSecret(PBEKeySpec(pass, salt, ITER, 256)).encoded, "AES")
    }

    fun encrypt(plain: String, pass: CharArray): String {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also(rnd::nextBytes)
        val iv = ByteArray(12).also(rnd::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(pass, salt), GCMParameterSpec(128, iv)) }
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.getEncoder().encodeToString(salt + iv + ct)
    }

    /** @throws IllegalArgumentException bij fout wachtwoord of beschadigde data */
    fun decrypt(blob: String, pass: CharArray): String {
        require(blob.startsWith(PREFIX)) { "Geen ServerDeck-versleutelde back-up" }
        val raw = Base64.getDecoder().decode(blob.removePrefix(PREFIX))
        require(raw.size > 28 + 16) { "Beschadigde back-up" }
        val salt = raw.copyOfRange(0, 16); val iv = raw.copyOfRange(16, 28)
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(pass, salt), GCMParameterSpec(128, iv)) }
            String(c.doFinal(raw, 28, raw.size - 28), Charsets.UTF_8)
        } catch (e: Exception) { throw IllegalArgumentException("Fout wachtwoord of beschadigde back-up") }
    }
}
