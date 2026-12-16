package com.example

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.robolectric.Shadows.shadowOf
import com.example.core.ai.AiErrorCategory
import com.example.core.ai.AiErrorClassifier
import com.example.core.ai.AiJsonParser
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.ui.MainViewModel
import com.google.firebase.ai.type.FinishReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.SocketTimeoutException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4AiErrorHandlingTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `AiErrorClassifier maps FinishReasons HTTP statuses and distinguishes Timeout vs Cancellation`() = runBlocking {
        assertEquals(AiErrorCategory.MAX_TOKENS, AiErrorClassifier.mapFinishReason(FinishReason.MAX_TOKENS))
        assertEquals(AiErrorCategory.SAFETY, AiErrorClassifier.mapFinishReason(FinishReason.SAFETY))
        assertEquals(AiErrorCategory.RECITATION, AiErrorClassifier.mapFinishReason(FinishReason.RECITATION))
        assertEquals(
            AiErrorCategory.MALFORMED_FUNCTION_CALL,
            AiErrorClassifier.mapFinishReason(FinishReason.MALFORMED_FUNCTION_CALL)
        )
        assertEquals(
            AiErrorCategory.UNEXPECTED_TOOL_CALL,
            AiErrorClassifier.mapFinishReason(FinishReason.UNEXPECTED_TOOL_CALL)
        )

        assertEquals(AiErrorCategory.AUTH_FAILURE, AiErrorClassifier.classifyHttpStatus(401, "unauthorized"))
        assertEquals(
            AiErrorCategory.APP_CHECK_FAILURE,
            AiErrorClassifier.classifyHttpStatus(403, "Firebase App Check attestation invalid")
        )
        assertEquals(AiErrorCategory.INVALID_MODEL, AiErrorClassifier.classifyHttpStatus(404, "model not found"))
        assertEquals(AiErrorCategory.QUOTA_EXCEEDED, AiErrorClassifier.classifyHttpStatus(429, "rate limit"))
        assertEquals(AiErrorCategory.REQUEST_TIMEOUT, AiErrorClassifier.classifyHttpStatus(504, "gateway timeout"))
        assertEquals(
            AiErrorCategory.INVALID_RESPONSE_SCHEMA,
            AiErrorClassifier.classifyHttpStatus(400, "Invalid thinking parameter")
        )

        var caughtTimeout: TimeoutCancellationException? = null
        try {
            withTimeout(5L) { delay(500L) }
        } catch (t: TimeoutCancellationException) {
            caughtTimeout = t
        }
        val timeoutErr = AiErrorClassifier.classifyThrowable(caughtTimeout!!)
        assertEquals(AiErrorCategory.REQUEST_TIMEOUT, timeoutErr.category)
        assertTrue(timeoutErr.retryable)

        val cancelErr = AiErrorClassifier.classifyThrowable(CancellationException("user cancelled"))
        assertEquals(AiErrorCategory.CANCELLED, cancelErr.category)
        assertFalse(cancelErr.retryable)

        val netErr = AiErrorClassifier.classifyThrowable(IOException("network error"))
        assertEquals(AiErrorCategory.NETWORK_FAILURE, netErr.category)
        assertTrue(netErr.retryable)

        val sockErr = AiErrorClassifier.classifyThrowable(SocketTimeoutException("read timed out"))
        assertEquals(AiErrorCategory.REQUEST_TIMEOUT, sockErr.category)
        assertTrue(sockErr.retryable)
    }

    @Test
    fun `AiJsonParser never executes truncated partial toolCalls and recovers transcript only`() {
        val truncatedJson = """
            {
              "transcribedUserTextFa": "فردا ساعت هشت یادم بنداز دارو بخورم",
              "assistantReplyFa": "باشه الان ثبتش می‌کنم",
              "toolCalls": [
                { "toolName": "create_task", "title": "مصرف دارو"
        """.trimIndent()

        val detailed = AiJsonParser.parseStructuredReplyDetailed(truncatedJson)
        assertTrue(detailed.isTruncatedOrIncomplete)
        assertTrue(detailed.hadParseRecovery)
        assertTrue(detailed.reply.toolCalls.isEmpty())
        assertEquals("فردا ساعت هشت یادم بنداز دارو بخورم", detailed.reply.transcribedUserTextFa)

        val validJson = """
            ```json
            {
              "assistantReplyFa": "ثبت شد",
              "toolCalls": [
                {"toolName": "create_task", "title": "خرید شیر", "hour24": 18, "minute": 30}
              ]
            }
            ```
        """.trimIndent()
        val parsed = AiJsonParser.parseStructuredReplyDetailed(validJson)
        assertFalse(parsed.isTruncatedOrIncomplete)
        assertEquals(1, parsed.reply.toolCalls.size)
        assertEquals(18, parsed.reply.toolCalls.first().hour24)
        assertEquals(30, parsed.reply.toolCalls.first().minute)
    }

    @Test
    fun `MainViewModel resets isAiThinking and voice recovery on failure or cancellation`() = runBlocking {
        val vm = MainViewModel(context, userId = "err_u1", enableCloudSync = false)
        try {
            val prefsRepo = UserPreferencesRepository(context, "err_u1")
            prefsRepo.updatePreferOfflineDictation(true)
            delay(50)

            vm.sendVoiceAudio(ByteArray(128) { 0x11 }, "audio/mp4", sessionId = 77L)
            val deadline = System.currentTimeMillis() + 3_000L
            while (vm.uiState.value.isAiThinking && System.currentTimeMillis() < deadline) {
                delay(25)
                shadowOf(Looper.getMainLooper()).idle()
            }
            delay(100)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(vm.uiState.value.isAiThinking)
            assertNull(vm.cancelActiveAiAndVoice())
        } finally {
            vm.teardownSessionForSignOut()
        }
    }
}
