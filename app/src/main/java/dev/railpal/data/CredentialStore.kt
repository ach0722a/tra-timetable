package dev.railpal.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.railpal.data.tdx.TdxCredentials
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.secureStore by preferencesDataStore(name = "secure")

/**
 * TDX 金鑰存放：DataStore 只存 AES-GCM 密文，金鑰由 Android Keystore 保管（不可匯出）。
 * 不提供任何會輸出明文的 toString / log。
 */
class CredentialStore(private val context: Context) {
    private val keyBlob = stringPreferencesKey("tdx_blob")

    val hasCredentials: Flow<Boolean> = context.secureStore.data.map { it[keyBlob] != null }

    suspend fun load(): TdxCredentials? {
        val blob = context.secureStore.data.first()[keyBlob] ?: return null
        return runCatching {
            val plain = decrypt(blob)
            val sep = plain.indexOf('\n')
            TdxCredentials(plain.substring(0, sep), plain.substring(sep + 1))
        }.getOrNull()
    }

    suspend fun save(clientId: String, clientSecret: String) {
        val blob = encrypt(clientId.trim() + "\n" + clientSecret.trim())
        context.secureStore.edit { it[keyBlob] = blob }
    }

    suspend fun clear() {
        context.secureStore.edit { it.remove(keyBlob) }
    }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv + ct, Base64.NO_WRAP)
    }

    private fun decrypt(blob: String): String {
        val raw = Base64.decode(blob, Base64.NO_WRAP)
        val iv = raw.copyOfRange(0, 12)
        val ct = raw.copyOfRange(12, raw.size)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    private companion object {
        const val ALIAS = "railpal_tdx_key"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}
