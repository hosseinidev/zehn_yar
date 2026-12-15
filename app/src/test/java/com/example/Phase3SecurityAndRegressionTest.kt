package com.example

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.security.KeyVaultCrypto
import com.example.core.security.KeyVaultEncryptionException
import com.example.core.security.SecretSaveResult
import com.example.core.security.SecureKeyVault
import com.example.ui.screens.attemptAutoSignIn
import com.example.ui.screens.resolveWebClientId
import com.example.ui.screens.signInWithGoogleInteractive
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase3SecurityAndRegressionTest {

    private lateinit var context: Context

    @org.junit.Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    private class JceTestCrypto : KeyVaultCrypto {
        private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        override fun encrypt(plainText: String): String {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val enc = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val out = ByteArray(1 + iv.size + enc.size)
            out[0] = iv.size.toByte()
            System.arraycopy(iv, 0, out, 1, iv.size)
            System.arraycopy(enc, 0, out, 1 + iv.size, enc.size)
            return "AESGCM:" + Base64.encodeToString(out, Base64.NO_WRAP)
        }

        override fun decrypt(stored: String): String {
            val raw = Base64.decode(stored.removePrefix("AESGCM:"), Base64.NO_WRAP)
            val ivLen = raw[0].toInt() and 0xFF
            val iv = raw.copyOfRange(1, 1 + ivLen)
            val enc = raw.copyOfRange(1 + ivLen, raw.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return String(cipher.doFinal(enc), Charsets.UTF_8)
        }
    }

    private fun vaultPrefsName(ownerId: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(ownerId.toByteArray(Charsets.UTF_8))
        val hash = digest.take(8).joinToString("") { "%02x".format(it) }
        return if (ownerId.isBlank()) "zehnyar_secure_vault" else "zehnyar_secure_vault_u_$hash"
    }

    @Test
    fun `FIX-18 failing Keystore rejects save cleanly and NEVER writes PLAIN_FALLBACK to disk`() {
        val owner = "sec_fail_user"
        val failingCrypto = object : KeyVaultCrypto {
            override fun encrypt(plainText: String): String {
                throw KeyVaultEncryptionException("کلید سخت‌افزاری در دسترس نیست.")
            }

            override fun decrypt(stored: String): String {
                throw KeyVaultEncryptionException("کلید سخت‌افزاری در دسترس نیست.")
            }
        }
        val vault = SecureKeyVault(context, owner, failingCrypto)
        val result = vault.saveSecretResult(SecureKeyVault.KEY_OPENROUTER, "sk-test-must-never-leak-plain")
        assertTrue(result is SecretSaveResult.Failure)

        val diskPrefs = context.getSharedPreferences(vaultPrefsName(owner), Context.MODE_PRIVATE)
        val rawStored = diskPrefs.getString(SecureKeyVault.KEY_OPENROUTER, null)
        assertNull(rawStored)
        assertFalse(diskPrefs.all.values.any { it.toString().contains("PLAIN_FALLBACK") })
    }

    @Test
    fun `FIX-18 legacy PLAIN_FALLBACK upgrades to AESGCM only when encryption succeeds and preserves valid keys on rollback`() = runBlocking {
        val owner = "sec_upgrade_user"
        val crypto = JceTestCrypto()
        val diskPrefs = context.getSharedPreferences(vaultPrefsName(owner), Context.MODE_PRIVATE)
        val legacyValue = "sk-legacy-12345"
        diskPrefs.edit()
            .putString(SecureKeyVault.KEY_NVIDIA, "PLAIN_FALLBACK:" + Base64.encodeToString(legacyValue.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
            .commit()

        val vault = SecureKeyVault(context, owner, crypto)
        assertEquals(legacyValue, vault.getSecret(SecureKeyVault.KEY_NVIDIA))
        val upgradedRaw = diskPrefs.getString(SecureKeyVault.KEY_NVIDIA, "").orEmpty()
        assertTrue(upgradedRaw.startsWith("AESGCM:"))

        // Now test UserPreferencesRepository rollback protection when third key encryption fails
        val partialFailCrypto = object : KeyVaultCrypto {
            override fun encrypt(plainText: String): String {
                if (plainText == "trigger-nvidia-fail") {
                    throw KeyVaultEncryptionException("رمزنگاری کلید سوم شکست خورد.")
                }
                return crypto.encrypt(plainText)
            }

            override fun decrypt(stored: String): String = crypto.decrypt(stored)
        }
        val safeVault = SecureKeyVault(context, "rollback_owner", partialFailCrypto)
        safeVault.saveSecret(SecureKeyVault.KEY_GEMINI_DIRECT, "valid-gemini-key")
        val prefsRepo = UserPreferencesRepository(context, "rollback_owner", safeVault)

        val saveRes = prefsRepo.updateAiProviderConfig(
            activeProvider = AiProviderId.GEMINI_DIRECT,
            autoFailoverEnabled = true,
            geminiDirectEnabled = true,
            geminiDirectApiKey = "new-gemini-key",
            geminiDirectModelId = "gemini-2.5-flash",
            firebaseEnabled = true,
            firebaseModelId = "gemini-4-hydrogen",
            openRouterEnabled = false,
            openRouterApiKey = "",
            openRouterModelId = "",
            nvidiaEnabled = true,
            nvidiaApiKey = "trigger-nvidia-fail",
            nvidiaModelId = "model",
            localOllamaEnabled = false,
            localOllamaUrl = "http://localhost:11434",
            localOllamaModelId = "qwen"
        )
        assertTrue(saveRes.isFailure)
        // Previous valid Gemini key MUST still be intact!
        assertEquals("valid-gemini-key", safeVault.getSecret(SecureKeyVault.KEY_GEMINI_DIRECT))
    }

    @Test
    fun `FIX-19 AuthScreen dynamic default_web_client_id lookup handles missing Firebase config gracefully without crashing`() = runBlocking {
        // Under test environment without google-services web client resource, resolveWebClientId returns null cleanly
        val resolved = resolveWebClientId(context)
        if (resolved == null) {
            val autoRes = attemptAutoSignIn(context)
            assertTrue(autoRes.isFailure)
            val interactiveRes = signInWithGoogleInteractive(context)
            assertTrue(interactiveRes.isFailure)
            assertNotNull(interactiveRes.exceptionOrNull()?.message)
        }
    }
}
