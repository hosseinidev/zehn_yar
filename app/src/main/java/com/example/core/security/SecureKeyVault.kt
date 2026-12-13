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

/**
 * Hardware-backed Android Keystore AES-256-GCM vault for encrypting user-supplied API keys at rest.
 * Falls back gracefully in JVM unit test environments (Robolectric) where KeyStore may be unavailable.
 * Scoped per ownerId so switching accounts cleanly isolates stored API keys.
 */
class SecureKeyVault(context: Context, ownerId: String = "") {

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

    fun saveSecret(keyName: String, plainValue: String) {
        val cleaned = plainValue.trim()
        memoryCache[keyName] = cleaned
        if (cleaned.isEmpty()) {
            prefs.edit().remove(keyName).apply()
            return
        }
        val encoded = encryptToBase64(cleaned)
        prefs.edit().putString(keyName, encoded).apply()
    }

    fun getSecret(keyName: String): String {
        memoryCache[keyName]?.let { return it }
        val stored = prefs.getString(keyName, null).orEmpty()
        val decrypted = if (stored.isBlank()) "" else decryptFromBase64(stored)
        memoryCache[keyName] = decrypted
        return decrypted
    }

    private fun getOrCreateKey(): SecretKey? {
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
            Log.w(TAG, "AndroidKeyStore unavailable in current runtime", e)
            null
        }
    }

    private fun encryptToBase64(plainText: String): String {
        val secretKey = getOrCreateKey() ?: return "PLAIN_FALLBACK:" +
            Base64.encodeToString(plainText.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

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
            Log.e(TAG, "Encryption failed", e)
            ""
        }
    }

    private fun decryptFromBase64(stored: String): String {
        if (stored.startsWith("PLAIN_FALLBACK:")) {
            return runCatching {
                val raw = Base64.decode(stored.removePrefix("PLAIN_FALLBACK:"), Base64.NO_WRAP)
                String(raw, Charsets.UTF_8)
            }.getOrDefault("")
        }
        if (!stored.startsWith("AESGCM:")) {
            return ""
        }
        val secretKey = getOrCreateKey() ?: return ""
        return try {
            val combined = Base64.decode(stored.removePrefix("AESGCM:"), Base64.NO_WRAP)
            if (combined.size < 14) return ""
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen <= 0 || combined.size <= 1 + ivLen) return ""
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.e(TAG, "Decryption failed", e)
            ""
        }
    }

    companion object {
        const val KEY_GEMINI_DIRECT = "gemini_direct_api_key"
        const val KEY_OPENROUTER = "openrouter_api_key"
        const val KEY_NVIDIA = "nvidia_api_key"
    }
}
