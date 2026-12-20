package nl.serverhub.app.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Versleutelt/ontsleutelt bytes. Implementatie voor productie: Android Keystore (AES-256-GCM). */
interface SecretCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
}

class KeystoreCipher(private val alias: String = "serverhub_master_v1") : SecretCipher {
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return c.iv + c.doFinal(plain)
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        val iv = blob.copyOfRange(0, 12)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
        return c.doFinal(blob, 12, blob.size - 12)
    }
}

/** Opslag van geheimen (tokens, wachtwoorden, privésleutels). Alleen versleuteld op schijf. */
open class SecretStore(context: Context, private val cipher: SecretCipher = KeystoreCipher()) {
    private val prefs = context.applicationContext.getSharedPreferences("serverhub_secrets", Context.MODE_PRIVATE)

    fun put(key: String, value: String?) {
        if (value == null) { prefs.edit().remove(key).apply(); return }
        val enc = Base64.encodeToString(cipher.encrypt(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        prefs.edit().putString(key, enc).apply()
    }

    fun get(key: String): String? {
        val raw = prefs.getString(key, null) ?: return null
        return runCatching { String(cipher.decrypt(Base64.decode(raw, Base64.NO_WRAP)), Charsets.UTF_8) }.getOrNull()
    }

    fun remove(key: String) = put(key, null)
    fun keys(): Set<String> = prefs.all.keys
    fun clearAll() { prefs.edit().clear().apply() }

    companion object {
        fun hubToken(profileId: String) = "hub_token:$profileId"
        fun ampPassword(profileId: String) = "amp_pw:$profileId"
        fun immichKey(profileId: String) = "immich_key:$profileId"
        fun n8nKey(profileId: String) = "n8n_key:$profileId"
        fun sshPassword(profileId: String) = "ssh_pw:$profileId"
        fun sshPrivateKey(keyId: String) = "ssh_key:$keyId"
        fun sshPassphrase(keyId: String) = "ssh_kp:$keyId"
        fun appBasicPassword(appId: String) = "app_basic:$appId"
    }
}
