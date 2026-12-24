package com.example.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val TAG = "SecureKeyVault"
private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
private const val KEY_ALIAS = "zehnyar_api_vault_aes256"
private const val PREFS_NAME = "zehnyar_secure_vault"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val GCM_TAG_BITS = 128

class KeyVaultEncryptionException(
    val userMessageFa: String,
    cause: Throwable? = null
) : IllegalStateException(userMessageFa, cause)

sealed interface SecretSaveResult {
    data object Success : SecretSaveResult
    data class Failure(val errorFa: String) : SecretSaveResult
}

interface KeyVaultCrypto {
    @Throws(KeyVaultEncryptionException::class)
    fun encrypt(plainText: String): String

    @Throws(KeyVaultEncryptionException::class)
    fun decrypt(stored: String): String
}

object AndroidKeystoreCrypto : KeyVaultCrypto {
    private fun getOrCreateKey(): SecretKey {
        return try {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            keyGen.generateKey()
        } catch (e: Exception) {
            Log.e(TAG, "AndroidKeyStore unavailable for secret encryption", e)
            throw KeyVaultEncryptionException(
                "امکان رمزنگاری سخت‌افزاری کلید API در این دستگاه در دسترس نیست؛ برای امنیت، کلید به صورت متن ساده ذخیره نشد.",
                e
            )
        }
    }

    override fun encrypt(plainText: String): String {
        val secretKey = getOrCreateKey()
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(1 + iv.size + cipherBytes.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
            "AESGCM:" + Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (e: Exception) {
            Log.e(TAG, "AES-GCM encryption failed", e)
            throw KeyVaultEncryptionException(
                "خطا در رمزنگاری امن کلید API؛ کلید ذخیره نشد.",
                e
            )
        }
    }

    override fun decrypt(stored: String): String {
        if (!stored.startsWith("AESGCM:")) {
            throw KeyVaultEncryptionException("قالب داده رمزنگاری‌شده معتبر نیست.")
        }
        val secretKey = getOrCreateKey()
        return try {
            val combined = Base64.decode(stored.removePrefix("AESGCM:"), Base64.NO_WRAP)
            if (combined.size < 14) {
                throw KeyVaultEncryptionException("داده رمزنگاری‌شده مخدوش است.")
            }
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen <= 0 || combined.size <= 1 + ivLen) {
                throw KeyVaultEncryptionException("سربرگ بردار اولیه رمزنگاری معتبر نیست.")
            }
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        } catch (e: KeyVaultEncryptionException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "AES-GCM decryption failed", e)
            throw KeyVaultEncryptionException("خطا در رمزگشایی کلید API.", e)
        }
    }
}

/**
 * Hardware-backed Android Keystore AES-256-GCM vault for encrypting user-supplied API keys at rest.
 * Strictly refuses any plaintext ("PLAIN_FALLBACK:") persistence path: if KeyStore/AES-GCM is
 * unavailable or fails, throws [KeyVaultEncryptionException] / returns [SecretSaveResult.Failure]
 * without overwriting valid stored secrets or writing unencrypted keys.
 * Scoped per ownerId so switching accounts cleanly isolates stored API keys.
 */
class SecureKeyVault(
    context: Context,
    ownerId: String = "",
    private val crypto: KeyVaultCrypto = AndroidKeystoreCrypto
) {

    private val prefsName = if (ownerId.isBlank()) {
        PREFS_NAME
    } else {
        "${PREFS_NAME}_u_${ownerHash(ownerId)}"
    }

    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val memoryCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun ownerHash(ownerId: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(ownerId.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    /**
     * Encrypts and stores [plainValue] using strict AES-256-GCM, or deletes the key if blank.
     * Throws [KeyVaultEncryptionException] if encryption fails, leaving any previous value untouched.
     */
    @Throws(KeyVaultEncryptionException::class)
    fun saveSecret(keyName: String, plainValue: String) {
        val cleaned = plainValue.trim()
        if (cleaned.isEmpty()) {
            memoryCache.remove(keyName)
            prefs.edit().remove(keyName).commit()
            return
        }
        val encoded = crypto.encrypt(cleaned)
        if (!encoded.startsWith("AESGCM:")) {
            throw KeyVaultEncryptionException("رمزنگاری امن کلید API تأیید نشد؛ کلید ذخیره نشد.")
        }
        val committed = prefs.edit().putString(keyName, encoded).commit()
        if (!committed) {
            throw KeyVaultEncryptionException("ذخیره‌سازی دیسکی کلید API ناموفق بود؛ کلید ذخیره نشد.")
        }
        memoryCache[keyName] = cleaned
    }

    fun saveSecretResult(keyName: String, plainValue: String): SecretSaveResult {
        return try {
            saveSecret(keyName, plainValue)
            SecretSaveResult.Success
        } catch (e: KeyVaultEncryptionException) {
            SecretSaveResult.Failure(e.userMessageFa)
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected vault save error", e)
            SecretSaveResult.Failure("خطا در ذخیره‌سازی امن کلید API؛ کلید ذخیره نشد.")
        }
    }

    fun getSecret(keyName: String): String {
        memoryCache[keyName]?.let { return it }
        val stored = prefs.getString(keyName, null).orEmpty()
        if (stored.isBlank()) {
            memoryCache[keyName] = ""
            return ""
        }
        // Migrate any legacy pre-Phase-3 Base64 entries transparently to AES-GCM without ever writing plaintext back
        if (stored.startsWith("PLAIN_FALLBACK:")) {
            val legacyPlain = runCatching {
                val raw = Base64.decode(stored.removePrefix("PLAIN_FALLBACK:"), Base64.NO_WRAP)
                String(raw, Charsets.UTF_8)
            }.getOrDefault("")
            if (legacyPlain.isNotBlank()) {
                runCatching {
                    val upgraded = crypto.encrypt(legacyPlain)
                    if (upgraded.startsWith("AESGCM:") && crypto.decrypt(upgraded) == legacyPlain) {
                        prefs.edit().putString(keyName, upgraded).commit()
                    }
                }
                memoryCache[keyName] = legacyPlain
                return legacyPlain
            }
            prefs.edit().remove(keyName).commit()
            memoryCache[keyName] = ""
            return ""
        }
        if (!stored.startsWith("AESGCM:")) {
            return ""
        }
        return try {
            val decrypted = crypto.decrypt(stored)
            memoryCache[keyName] = decrypted
            decrypted
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt stored key", e)
            ""
        }
    }

    fun clearMemoryCache() {
        memoryCache.clear()
    }

    companion object {
        const val KEY_GEMINI_DIRECT = "gemini_direct_api_key"
        const val KEY_OPENROUTER = "openrouter_api_key"
        const val KEY_NVIDIA = "nvidia_api_key"
    }
}
