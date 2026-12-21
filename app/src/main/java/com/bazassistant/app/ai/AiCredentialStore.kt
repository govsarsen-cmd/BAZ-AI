package com.bazassistant.app.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class AiProviderCredentials(
    val apiKey: String,
    val accountId: String? = null
)

/**
 * Each provider has its own Android Keystore AES-GCM key and encrypted preference value.
 * Cloudflare's Account ID is stored inside the same encrypted payload as its API token.
 */
class AiCredentialStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun save(provider: AiProvider, apiKey: String, accountId: String? = null) {
        val normalizedKey = apiKey.trim()
        require(normalizedKey.length >= 12) { "API-ключ выглядит слишком коротким." }
        val normalizedAccount = accountId?.trim().orEmpty()
        if (provider.requiresAccountId) {
            require(ACCOUNT_ID.matches(normalizedAccount)) {
                "Cloudflare Account ID должен содержать 32 шестнадцатеричных символа."
            }
        }
        val payload = JSONObject()
            .put("api_key", normalizedKey)
            .put("account_id", normalizedAccount)
            .toString()
            .toByteArray(StandardCharsets.UTF_8)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey(provider))
        val packed = cipher.iv + cipher.doFinal(payload)
        val saved = prefs.edit()
            .putString(prefKey(provider), Base64.encodeToString(packed, Base64.NO_WRAP))
            .commit()
        check(saved) { "Не удалось сохранить зашифрованные данные ${provider.displayName}." }
    }

    @Synchronized
    fun read(provider: AiProvider): AiProviderCredentials? {
        val encoded = prefs.getString(prefKey(provider), null)
        if (encoded == null) {
            return migrateLegacyOpenRouter(provider)
        }
        val packed = try {
            Base64.decode(encoded, Base64.NO_WRAP)
        } catch (_: Exception) {
            clear(provider)
            return null
        }
        if (packed.size <= IV_LENGTH + 16) {
            clear(provider)
            return null
        }
        val key = try {
            getExistingKey(provider)
        } catch (_: Exception) {
            clear(provider)
            return null
        } ?: run {
            clearStoredValue(provider)
            return null
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(128, packed.copyOfRange(0, IV_LENGTH))
            )
            val json = JSONObject(
                String(cipher.doFinal(packed.copyOfRange(IV_LENGTH, packed.size)), StandardCharsets.UTF_8)
            )
            val apiKey = json.optString("api_key").trim()
            val accountId = json.optString("account_id").trim().ifBlank { null }
            if (apiKey.length < 12 || (provider.requiresAccountId && (accountId == null || !ACCOUNT_ID.matches(accountId)))) {
                clear(provider)
                null
            } else {
                AiProviderCredentials(apiKey, accountId)
            }
        } catch (_: Exception) {
            // A Keystore key may be invalidated by device security changes. Remove both
            // the ciphertext and its alias so the next save can create a fresh key.
            clear(provider)
            null
        }
    }

    @Synchronized
    fun clear(provider: AiProvider) {
        clearStoredValue(provider)
        deleteKeyAlias(provider)
        if (provider == AiProvider.OPENROUTER) {
            try { OpenRouterKeyStore(appContext).clearApiKey() } catch (_: Exception) { }
        }
    }

    private fun migrateLegacyOpenRouter(provider: AiProvider): AiProviderCredentials? {
        if (provider != AiProvider.OPENROUTER) return null
        val oldKey = try { OpenRouterKeyStore(appContext).readApiKey() } catch (_: Exception) { null }
        if (oldKey.isNullOrBlank()) return null
        return try {
            save(AiProvider.OPENROUTER, oldKey)
            OpenRouterKeyStore(appContext).clearApiKey()
            AiProviderCredentials(oldKey)
        } catch (_: Exception) {
            null
        }
    }

    private fun clearStoredValue(provider: AiProvider) {
        prefs.edit().remove(prefKey(provider)).commit()
    }

    private fun getExistingKey(provider: AiProvider): SecretKey? {
        val store = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        return store.getKey(keyAlias(provider), null) as? SecretKey
    }

    private fun getOrCreateKey(provider: AiProvider): SecretKey {
        val existing = try {
            getExistingKey(provider)
        } catch (_: Exception) {
            deleteKeyAlias(provider)
            null
        }
        existing?.let { key ->
            val usable = try {
                Cipher.getInstance(TRANSFORMATION).apply {
                    init(Cipher.ENCRYPT_MODE, key)
                }
                true
            } catch (_: Exception) {
                false
            }
            if (usable) return key
            deleteKeyAlias(provider)
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias(provider),
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun deleteKeyAlias(provider: AiProvider) {
        try {
            val store = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
            val alias = keyAlias(provider)
            if (store.containsAlias(alias)) store.deleteEntry(alias)
        } catch (_: Exception) {
            // Removing the encrypted preference is sufficient if Keystore cleanup fails.
        }
    }

    private fun prefKey(provider: AiProvider) = "encrypted_${provider.id}_credentials"
    private fun keyAlias(provider: AiProvider) = "baz_ai_${provider.id}_credentials_aes"

    private companion object {
        const val PREFS = "baz_ai_provider_credentials"
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
        val ACCOUNT_ID = Regex("(?i)^[0-9a-f]{32}$")
    }
}
