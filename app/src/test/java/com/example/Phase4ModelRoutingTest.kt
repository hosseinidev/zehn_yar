package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiModelCapabilityRegistry
import com.example.core.ai.AiProviderRouter
import com.example.core.data.db.AppDatabase
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import com.google.firebase.ai.type.ThinkingLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4ModelRoutingTest {

    @Test
    fun `AiModelCapabilityRegistry sets valid ThinkingLevel and rejects MINIMAL on gemini-4-hydrogen`() {
        val hydrogenCaps = AiModelCapabilityRegistry.resolve(AiProviderId.FIREBASE_GEMINI, "gemini-4-hydrogen")
        assertTrue(hydrogenCaps.availableForCurrentProvider)
        assertTrue(hydrogenCaps.supportsAudioInput)
        assertFalse(ThinkingLevel.MINIMAL in hydrogenCaps.supportedThinkingLevels)
        assertEquals(ThinkingLevel.LOW, hydrogenCaps.recommendedThinkingLevel)

        val hydrogenParams = AiModelCapabilityRegistry.buildCompatibleParams(hydrogenCaps, requireStructuredOutput = true)
        assertEquals(ThinkingLevel.LOW, hydrogenParams.thinkingLevel)
        assertTrue(hydrogenParams.useResponseSchema)

        val flashLiteCaps = AiModelCapabilityRegistry.resolve(AiProviderId.FIREBASE_GEMINI, "gemini-3.5-flash-lite")
        assertTrue(ThinkingLevel.MINIMAL in flashLiteCaps.supportedThinkingLevels)
        assertEquals(ThinkingLevel.MINIMAL, AiModelCapabilityRegistry.buildCompatibleParams(flashLiteCaps).thinkingLevel)

        val ttsCaps = AiModelCapabilityRegistry.resolve(AiProviderId.FIREBASE_GEMINI, "gemini-3.8-flash-tts")
        assertTrue(ttsCaps.supportsSpeechOutput)
        assertFalse(ttsCaps.supportsText)
        assertFalse(ttsCaps.supportsAudioInput)
    }

    @Test
    fun `text-only providers report supportsAudioInput false and buildAudioProviderChain respects failover flag`() {
        listOf(
            AiProviderId.OPENROUTER to "google/gemma-3-27b-it:free",
            AiProviderId.NVIDIA_NIM to "qwen/qwen2.5-72b-instruct",
            AiProviderId.LOCAL_OLLAMA to "qwen2.5:7b"
        ).forEach { (pid, model) ->
            val caps = AiModelCapabilityRegistry.resolve(pid, model)
            assertFalse("$pid should not accept raw audio input", caps.supportsAudioInput)
            assertFalse(AiModelCapabilityRegistry.buildCompatibleParams(caps).useResponseSchema)
        }
        val offlineCaps = AiModelCapabilityRegistry.resolve(AiProviderId.OFFLINE_NLP, "persian-offline-parser-v2")
        assertFalse(offlineCaps.supportsAudioInput)
        assertTrue(offlineCaps.supportsJsonSchema)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val router = AiProviderRouter(context, ZehnYarRepository(db, UserPreferencesRepository(context, "route_u1"), ownerId = "route_u1"))

            // OpenRouter active + autoFailover OFF -> audio chain must stay EMPTY (never silently switch to Firebase)
            val noFailoverOpenRouter = UserPreferences(
                activeProvider = AiProviderId.OPENROUTER,
                openRouterEnabled = true,
                openRouterApiKey = "sk-or-test-key",
                firebaseGeminiEnabled = true,
                autoFailoverEnabled = false
            )
            assertTrue(router.buildAudioProviderChain(noFailoverOpenRouter).isEmpty())

            // OpenRouter active + autoFailover ON -> audio chain skips OpenRouter and routes to Firebase Gemini audio
            val failoverOpenRouter = noFailoverOpenRouter.copy(autoFailoverEnabled = true)
            val audioChain = router.buildAudioProviderChain(failoverOpenRouter)
            assertEquals(listOf(AiProviderId.FIREBASE_GEMINI to "gemini-4-hydrogen"), audioChain)

            // Direct Gemini disabled or missing key is excluded from audio & text chains
            val noKeyDirect = UserPreferences(
                activeProvider = AiProviderId.GEMINI_DIRECT,
                geminiDirectEnabled = true,
                geminiDirectApiKey = "",
                firebaseGeminiEnabled = true,
                autoFailoverEnabled = false
            )
            assertTrue(router.buildProviderChain(noKeyDirect).isEmpty())
            assertTrue(router.buildAudioProviderChain(noKeyDirect).isEmpty())
        } finally {
            db.close()
        }
    }
}
