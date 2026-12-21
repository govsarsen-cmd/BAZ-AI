package com.bazassistant.app.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** API key is encrypted with an AES-GCM key held by Android Keystore. */
class OpenRouterKeyStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("baz_openrouter_secure", Context.MODE_PRIVATE)

    @Synchronized
    fun saveApiKey(value: String) {
        val key = value.trim()
        require(key.length >= 20) { "Похоже, API-ключ слишком короткий." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(key.toByteArray(StandardCharsets.UTF_8))
        val packed = cipher.iv + encrypted
        val saved = prefs.edit().putString(PREF_API_KEY, Base64.encodeToString(packed, Base64.NO_WRAP)).commit()
        check(saved) { "Не удалось сохранить зашифрованный ключ." }
    }

    @Synchronized
    fun readApiKey(): String? {
        val encoded = prefs.getString(PREF_API_KEY, null) ?: return null
        val packed = try {
            Base64.decode(encoded, Base64.NO_WRAP)
        } catch (_: Exception) {
            clearApiKey()
            return null
        }
        if (packed.size <= IV_LENGTH + 16) {
            clearApiKey()
            return null
        }
        val key = try {
            getExistingKey()
        } catch (_: Exception) {
            clearApiKey()
            return null
        } ?: run {
            clearStoredValueOnly()
            return null
        }
        return try {
            val iv = packed.copyOfRange(0, IV_LENGTH)
            val encrypted = packed.copyOfRange(IV_LENGTH, packed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            clearApiKey()
            null
        }
    }

    @Synchronized
    fun clearApiKey() {
        clearStoredValueOnly()
        deleteKeyAlias()
    }

    private fun clearStoredValueOnly() {
        prefs.edit().remove(PREF_API_KEY).commit()
    }

    private fun deleteKeyAlias() {
        try {
            val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
        } catch (_: Exception) {
            // The encrypted value is already removed; a stale Keystore alias is harmless.
        }
    }

    private fun getExistingKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun getOrCreateKey(): SecretKey {
        val existing = try {
            getExistingKey()
        } catch (_: Exception) {
            deleteKeyAlias()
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
            deleteKeyAlias()
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val KEY_ALIAS = "baz_openrouter_api_key_aes"
        const val PREF_API_KEY = "encrypted_api_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
    }
}