package com.example

import com.example.core.ai.AiErrorCategory
import com.example.core.ai.AiProviderResult
import com.example.core.ai.AiTurnRequest
import com.example.core.ai.FirebaseAiProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase41ModelUnavailableFallbackTest {

    private fun baseRequest(preferredModelId: String, autoFailoverEnabled: Boolean): AiTurnRequest =
        AiTurnRequest(
            userMessage = "سلام",
            systemInstruction = "system",
            promptWithContext = "user prompt",
            preferredModelId = preferredModelId,
            timeZoneId = "Asia/Tehran",
            autoFailoverEnabled = autoFailoverEnabled
        )

    @Test
    fun `hydrogen INVALID_MODEL automatically fails over to flash-lite when autoFailover is enabled`() = runBlocking {
        val invoked = mutableListOf<String>()
        val provider = FirebaseAiProvider(
            customStreamExecutor = { modelId, _, _, _ ->
                invoked += modelId
                if (modelId == "gemini-4-hydrogen") {
                    throw IllegalStateException("404 Not Found: models/gemini-4-hydrogen is not found for API version")
                }
                """{"assistantReplyFa":"پاسخ از مدل ۳.۵ دریافت شد","toolCalls":[]}"""
            }
        )

        val result = provider.generateStructuredReply(baseRequest("gemini-4-hydrogen", autoFailoverEnabled = true))
        assertTrue("Expected failover success, got $result", result is AiProviderResult.Success)
        val ok = result as AiProviderResult.Success
        assertEquals(listOf("gemini-4-hydrogen", "gemini-3.5-flash-lite"), invoked)
        assertEquals("gemini-4-hydrogen", ok.requestedModelId)
        assertEquals("gemini-3.5-flash-lite", ok.actualResponderModelId)
        assertNotNull(ok.failoverReasonFa)
        assertTrue(ok.failoverReasonFa!!.contains("gemini-3.5-flash-lite"))
    }

    @Test
    fun `flash-lite INVALID_MODEL fails over cleanly in reverse direction to hydrogen`() = runBlocking {
        val invoked = mutableListOf<String>()
        val provider = FirebaseAiProvider(
            customStreamExecutor = { modelId, _, _, _ ->
                invoked += modelId
                if (modelId == "gemini-3.5-flash-lite") {
                    throw IllegalStateException("Publisher model gemini-3.5-flash-lite does not exist")
                }
                """{"assistantReplyFa":"پاسخ از مدل ۴ دریافت شد","toolCalls":[]}"""
            }
        )

        val result = provider.generateStructuredReply(baseRequest("gemini-3.5-flash-lite", autoFailoverEnabled = true))
        assertTrue("Expected reverse failover success, got $result", result is AiProviderResult.Success)
        val ok = result as AiProviderResult.Success
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-4-hydrogen"), invoked)
        assertEquals("gemini-3.5-flash-lite", ok.requestedModelId)
        assertEquals("gemini-4-hydrogen", ok.actualResponderModelId)
    }

    @Test
    fun `autoFailover disabled stops strictly on primary model even on INVALID_MODEL`() = runBlocking {
        val invoked = mutableListOf<String>()
        val provider = FirebaseAiProvider(
            customStreamExecutor = { modelId, _, _, _ ->
                invoked += modelId
                throw IllegalStateException("404: models/$modelId is not found")
            }
        )

        val result = provider.generateStructuredReply(baseRequest("gemini-4-hydrogen", autoFailoverEnabled = false))
        assertTrue(result is AiProviderResult.Failure)
        val fail = result as AiProviderResult.Failure
        assertEquals(listOf("gemini-4-hydrogen"), invoked)
        assertEquals(AiErrorCategory.INVALID_MODEL, fail.errorCategory)
        assertFalse(fail.isTransient)
    }

    @Test
    fun `security and auth failures never fail over to another model even when autoFailover is enabled`() = runBlocking {
        val invoked = mutableListOf<String>()
        val provider = FirebaseAiProvider(
            customStreamExecutor = { modelId, _, _, _ ->
                invoked += modelId
                throw IllegalStateException("403 Firebase App Check attestation invalid")
            }
        )

        val result = provider.generateStructuredReply(baseRequest("gemini-4-hydrogen", autoFailoverEnabled = true))
        assertTrue(result is AiProviderResult.Failure)
        val fail = result as AiProviderResult.Failure
        assertEquals(listOf("gemini-4-hydrogen"), invoked)
        assertEquals(AiErrorCategory.APP_CHECK_FAILURE, fail.errorCategory)
    }

    @Test
    fun `when both models fail with INVALID_MODEL failure message explicitly names both unavailable models`() = runBlocking {
        val invoked = mutableListOf<String>()
        val provider = FirebaseAiProvider(
            customStreamExecutor = { modelId, _, _, _ ->
                invoked += modelId
                throw IllegalStateException("404 Not Found: models/$modelId is not available")
            }
        )

        val result = provider.generateStructuredReply(baseRequest("gemini-4-hydrogen", autoFailoverEnabled = true))
        assertTrue(result is AiProviderResult.Failure)
        val fail = result as AiProviderResult.Failure
        assertEquals(listOf("gemini-4-hydrogen", "gemini-3.5-flash-lite"), invoked)
        assertEquals(AiErrorCategory.INVALID_MODEL, fail.errorCategory)
        assertTrue(fail.message.contains("gemini-4-hydrogen"))
        assertTrue(fail.message.contains("gemini-3.5-flash-lite"))
        assertTrue(fail.message.contains("code=INVALID_MODEL"))
    }
}
