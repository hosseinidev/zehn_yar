package com.example

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiErrorCategory
import com.example.core.ai.AiProviderConnectionTester
import com.example.core.ai.AiProviderResult
import com.example.core.ai.AiStructuredReply
import com.example.core.ai.AiToolCall
import com.example.core.ai.DiagnosticCheckStep
import com.example.core.ai.DiagnosticOverallStatus
import com.example.core.data.db.AppDatabase
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.security.KeyVaultCrypto
import com.example.core.security.SecureKeyVault
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4ProviderConfigTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun testCrypto(): KeyVaultCrypto {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return object : KeyVaultCrypto {
            override fun encrypt(plainText: String): String {
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.ENCRYPT_MODE, key)
                val iv = c.iv
                val ct = c.doFinal(plainText.toByteArray(Charsets.UTF_8))
                val out = ByteArray(1 + iv.size + ct.size)
                out[0] = iv.size.toByte()
                System.arraycopy(iv, 0, out, 1, iv.size)
                System.arraycopy(ct, 0, out, 1 + iv.size, ct.size)
                return "AESGCM:" + Base64.encodeToString(out, Base64.NO_WRAP)
            }

            override fun decrypt(stored: String): String {
                val combined = Base64.decode(stored.removePrefix("AESGCM:"), Base64.NO_WRAP)
                val ivLen = combined[0].toInt() and 0xFF
                val iv = combined.copyOfRange(1, 1 + ivLen)
                val ct = combined.copyOfRange(1 + ivLen, combined.size)
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                return String(c.doFinal(ct), Charsets.UTF_8)
            }
        }
    }

    @Test
    fun `updateAiProviderConfig rejects incomplete providers and preserves LastKnownWorkingAiConfig recovery`() = runBlocking {
        val owner = "cfg_u_${System.currentTimeMillis()}"
        val vault = SecureKeyVault(context, owner, testCrypto())
        val prefsRepo = UserPreferencesRepository(context, owner, vault)

        // Attempt to select GEMINI_DIRECT without API key -> MUST reject
        val invalidSave = prefsRepo.updateAiProviderConfig(
            activeProvider = AiProviderId.GEMINI_DIRECT,
            autoFailoverEnabled = false,
            geminiDirectEnabled = true,
            geminiDirectApiKey = "",
            geminiDirectModelId = "gemini-2.5-flash",
            firebaseEnabled = true,
            firebaseModelId = "gemini-4-hydrogen",
            openRouterEnabled = false,
            openRouterApiKey = "",
            openRouterModelId = "google/gemma-3-27b-it:free",
            nvidiaEnabled = false,
            nvidiaApiKey = "",
            nvidiaModelId = "qwen/qwen2.5-72b-instruct",
            localOllamaEnabled = false,
            localOllamaUrl = "http://10.0.2.2:11434",
            localOllamaModelId = "qwen2.5:7b"
        )
        assertTrue(invalidSave.isFailure)
        assertEquals(AiProviderId.FIREBASE_GEMINI, prefsRepo.getSnapshot().activeProvider)

        // Switching active provider directly to disabled OPENROUTER -> MUST reject
        val badSwitch = prefsRepo.updateActiveProviderIfReady(AiProviderId.OPENROUTER)
        assertTrue(badSwitch.isFailure)

        // Valid save on FIREBASE_GEMINI + record last known working config
        prefsRepo.recordLastKnownWorkingAiConfig(AiProviderId.FIREBASE_GEMINI, "gemini-4-hydrogen", nowUtc = 5000L)
        val validDirectSave = prefsRepo.updateAiProviderConfig(
            activeProvider = AiProviderId.GEMINI_DIRECT,
            autoFailoverEnabled = true,
            geminiDirectEnabled = true,
            geminiDirectApiKey = "valid-test-key-token",
            geminiDirectModelId = "gemini-2.5-flash",
            firebaseEnabled = true,
            firebaseModelId = "gemini-4-hydrogen",
            openRouterEnabled = false,
            openRouterApiKey = "",
            openRouterModelId = "google/gemma-3-27b-it:free",
            nvidiaEnabled = false,
            nvidiaApiKey = "",
            nvidiaModelId = "qwen/qwen2.5-72b-instruct",
            localOllamaEnabled = false,
            localOllamaUrl = "http://10.0.2.2:11434",
            localOllamaModelId = "qwen2.5:7b"
        )
        assertTrue(validDirectSave.isSuccess)
        assertEquals(AiProviderId.GEMINI_DIRECT, prefsRepo.getSnapshot().activeProvider)

        // Restore last known working config cleanly brings back FIREBASE_GEMINI / gemini-4-hydrogen
        val restored = prefsRepo.restoreLastKnownWorkingAiConfig()
        assertTrue(restored.isSuccess)
        assertEquals(AiProviderId.FIREBASE_GEMINI, prefsRepo.getSnapshot().activeProvider)
        assertEquals("gemini-4-hydrogen", prefsRepo.getSnapshot().firebaseModelId)
    }

    @Test
    fun `AiProviderConnectionTester executes 8 diagnostic steps and causes zero Room mutations`() = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val prefsRepo = UserPreferencesRepository(context, "diag_u1")
            val repo = ZehnYarRepository(db, prefsRepo, ownerId = "diag_u1")

            val prefsFirebase = UserPreferences(
                activeProvider = AiProviderId.FIREBASE_GEMINI,
                firebaseGeminiEnabled = true,
                firebaseModelId = "gemini-4-hydrogen"
            )
            val okReport = AiProviderConnectionTester.runDiagnosticTest(
                providerId = AiProviderId.FIREBASE_GEMINI,
                prefs = prefsFirebase,
                isNetworkOnline = true,
                customProviderInvoker = { req ->
                    assertFalse(req.autoFailoverEnabled)
                    AiProviderResult.Success(
                        structured = AiStructuredReply(
                            assistantReplyFa = "باشه، برای فردا ساعت ۸ یادآور می‌سازم.",
                            toolCalls = listOf(AiToolCall(toolName = "create_reminder", title = "نوشیدن آب", dayOffset = 1, hour24 = 8, minute = 0))
                        ),
                        providerId = AiProviderId.FIREBASE_GEMINI,
                        modelId = "gemini-4-hydrogen",
                        latencyMs = 120L,
                        rawOutputLength = 96
                    )
                }
            )
            assertEquals(DiagnosticOverallStatus.CONNECTED_SUCCESS, okReport.overallStatus)
            assertEquals(8, okReport.steps.size)
            assertTrue(okReport.steps.all { it.passed })
            assertEquals(0, repo.getActiveTasksOnce().size)
            assertEquals(0, repo.getAllRemindersOnce().size)

            // Text-only OpenRouter succeeds text & JSON steps but clearly marks NO_AUDIO_SUPPORT on step 8
            val prefsOpenRouter = UserPreferences(
                activeProvider = AiProviderId.OPENROUTER,
                openRouterEnabled = true,
                openRouterApiKey = "sk-or-test-key",
                openRouterModelId = "qwen/qwen-2.5-72b-instruct:free"
            )
            val textOnlyReport = AiProviderConnectionTester.runDiagnosticTest(
                providerId = AiProviderId.OPENROUTER,
                prefs = prefsOpenRouter,
                isNetworkOnline = true,
                customProviderInvoker = {
                    AiProviderResult.Success(
                        structured = AiStructuredReply(
                            assistantReplyFa = "ثبت آزمایشی",
                            toolCalls = listOf(AiToolCall(toolName = "create_task", title = "نوشیدن آب"))
                        ),
                        providerId = AiProviderId.OPENROUTER,
                        modelId = "qwen/qwen-2.5-72b-instruct:free",
                        latencyMs = 210L,
                        rawOutputLength = 88
                    )
                }
            )
            assertEquals(DiagnosticOverallStatus.NO_AUDIO_SUPPORT, textOnlyReport.overallStatus)
            val audioStep = textOnlyReport.steps.firstOrNull { it.step == DiagnosticCheckStep.AUDIO_MODALITY_SUPPORT }
            assertNotNull(audioStep)
            assertFalse(audioStep!!.passed)

            // Invalid key / Auth error mapping
            val authFailReport = AiProviderConnectionTester.runDiagnosticTest(
                providerId = AiProviderId.OPENROUTER,
                prefs = prefsOpenRouter,
                isNetworkOnline = true,
                customProviderInvoker = {
                    AiProviderResult.Failure(
                        providerId = AiProviderId.OPENROUTER,
                        modelId = "qwen/qwen-2.5-72b-instruct:free",
                        message = "کلید نامعتبر است",
                        isTransient = false,
                        latencyMs = 50L,
                        errorCategory = AiErrorCategory.AUTH_FAILURE
                    )
                }
            )
            assertEquals(DiagnosticOverallStatus.INVALID_KEY, authFailReport.overallStatus)
            assertEquals(0, repo.getActiveTasksOnce().size)
            assertEquals(0, repo.getAllRemindersOnce().size)
        } finally {
            db.close()
        }
    }
}
