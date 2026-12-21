package ai.tesltec.app.security

import android.content.Context
import android.util.Base64
import ai.tesltec.core.model.ApiKeySource
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/**
 * AES-256-GCM encrypted provider-key storage backed by a non-exportable Android Keystore key.
 * Encrypted values live in app-private SharedPreferences; the key itself never leaves Keystore.
 */
class AndroidApiKeyVault(context: Context) : ApiKeySource {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun put(providerId: String, apiKey: String) {
        validateProviderId(providerId)
        require(apiKey.isNotBlank() && apiKey.length <= MAX_KEY_LENGTH) { "کلید API معتبر نیست." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val encrypted = cipher.doFinal(apiKey.toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + encrypted
        val saved = preferences.edit()
            .putString(storageKey(providerId), Base64.encodeToString(packed, Base64.NO_WRAP))
            .commit()
        check(saved) { "ذخیره امن کلید API انجام نشد." }
    }

    @Synchronized
    override fun getApiKey(providerId: String): String? {
        validateProviderId(providerId)
        val packedText = preferences.getString(storageKey(providerId), null) ?: return null
        return runCatching {
            val packed = Base64.decode(packedText, Base64.NO_WRAP)
            require(packed.size > GCM_IV_LENGTH) { "داده رمز‌شده نامعتبر است." }
            val iv = packed.copyOfRange(0, GCM_IV_LENGTH)
            val encrypted = packed.copyOfRange(GCM_IV_LENGTH, packed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        }.getOrNull()
    }

    @Synchronized
    fun remove(providerId: String) {
        validateProviderId(providerId)
        check(preferences.edit().remove(storageKey(providerId)).commit()) {
            "حذف کلید API از حافظه امن انجام نشد."
        }
    }

    @Synchronized
    fun hasKey(providerId: String): Boolean {
        validateProviderId(providerId)
        return preferences.contains(storageKey(providerId))
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun validateProviderId(providerId: String) {
        require(providerId.matches(Regex("[A-Za-z0-9_.-]{1,64}"))) { "شناسه ارائه‌دهنده نامعتبر است." }
    }

    private fun storageKey(providerId: String) = "provider.$providerId"

    companion object {
        private const val PREFS_NAME = "tesltec_secure_provider_keys"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "tesltec.provider.keys.v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
        private const val MAX_KEY_LENGTH = 4096
    }
}
