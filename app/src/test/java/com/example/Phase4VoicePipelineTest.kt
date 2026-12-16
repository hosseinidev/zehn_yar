package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiDiagnosticMetadata
import com.example.core.ai.AiDiagnosticsRecorder
import com.example.core.ai.AiErrorCategory
import com.example.core.ai.AiProviderRouter
import com.example.core.ai.AssistantPromptBuilder
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.PendingAssistantActionEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import com.example.voice.PendingVoiceSession
import com.example.voice.PersianVoiceManager
import com.example.voice.VoiceAudioValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4VoicePipelineTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        AiDiagnosticsRecorder.clear()
        ShadowLog.clear()
    }

    private fun buildValidM4aBytes(size: Int = 1024): ByteArray {
        val buf = ByteArray(size) { 0x11 }
        // ISO BMFF box header: size=24, type='ftyp'
        buf[0] = 0x00; buf[1] = 0x00; buf[2] = 0x00; buf[3] = 0x18
        buf[4] = 'f'.code.toByte()
        buf[5] = 't'.code.toByte()
        buf[6] = 'y'.code.toByte()
        buf[7] = 'p'.code.toByte()
        buf[8] = 'M'.code.toByte()
        buf[9] = '4'.code.toByte()
        buf[10] = 'A'.code.toByte()
        buf[11] = ' '.code.toByte()
        return buf
    }

    private fun buildWavBytes(sampleAmplitude: Short, sampleCount: Int = 400): ByteArray {
        val dataSize = sampleCount * 2
        val totalSize = 44 + dataSize
        val bb = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray())
        bb.putInt(totalSize - 8)
        bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray())
        bb.putInt(16)
        bb.putShort(1) // PCM
        bb.putShort(1) // mono
        bb.putInt(16000)
        bb.putInt(32000)
        bb.putShort(2)
        bb.putShort(16)
        bb.put("data".toByteArray())
        bb.putInt(dataSize)
        repeat(sampleCount) { idx ->
            val v = if (idx % 2 == 0) sampleAmplitude else (-sampleAmplitude).toShort()
            bb.putShort(v)
        }
        return bb.array()
    }

    @Test
    fun `VoiceAudioValidator rejects short duration, bad container header, silent PCM, and unsupported mime`() {
        val shortRes = VoiceAudioValidator.validate(buildValidM4aBytes(), "audio/mp4", durationMs = 200L)
        assertFalse(shortRes.isValid)
        assertEquals(AiErrorCategory.RECORDING_FAILURE, shortRes.errorCategory)

        val badHeader = ByteArray(1024) { 0x55 }
        val badContainerRes = VoiceAudioValidator.validate(badHeader, "audio/mp4", durationMs = 1500L)
        assertFalse(badContainerRes.isValid)
        assertEquals(AiErrorCategory.UNSUPPORTED_MIME_TYPE, badContainerRes.errorCategory)

        val silentWav = buildWavBytes(sampleAmplitude = 0)
        val silentRes = VoiceAudioValidator.validate(silentWav, "audio/wav", durationMs = 1200L)
        assertFalse(silentRes.isValid)
        assertEquals(AiErrorCategory.RECORDING_FAILURE, silentRes.errorCategory)
        assertTrue(silentRes.reasonFa.contains("سکوت"))

        val unsupportedMime = VoiceAudioValidator.validate(buildValidM4aBytes(), "audio/flac", durationMs = 1200L)
        assertFalse(unsupportedMime.isValid)
        assertEquals(AiErrorCategory.UNSUPPORTED_MIME_TYPE, unsupportedMime.errorCategory)

        val validM4a = VoiceAudioValidator.validate(buildValidM4aBytes(), "audio/mp4", durationMs = 1500L)
        assertTrue(validM4a.isValid)
        assertEquals(AiErrorCategory.NONE, validM4a.errorCategory)

        val loudWav = VoiceAudioValidator.validate(buildWavBytes(sampleAmplitude = 2500), "audio/wav", durationMs = 1500L)
        assertTrue(loudWav.isValid)
    }

    @Test
    fun `PendingVoiceSession persists until acknowledged or expired and deletes temp file cleanly`() {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val prefsRepo = UserPreferencesRepository(context, "voice_u1")
            val repo = ZehnYarRepository(db, prefsRepo, ownerId = "voice_u1")
            val manager = PersianVoiceManager(context, AiProviderRouter(context, repo))
            val tempFile = File.createTempFile("zehnyar_voice_test_", ".m4a", context.cacheDir)
            tempFile.writeBytes(buildValidM4aBytes())

            // Simulate recorded pending voice session retained across network failure via reflection on private field
            val field = PersianVoiceManager::class.java.getDeclaredField("pendingVoiceSession")
            field.isAccessible = true
            val session = PendingVoiceSession(
                sessionId = 42L,
                filePath = tempFile.absolutePath,
                audioBytes = buildValidM4aBytes(),
                mimeType = "audio/mp4",
                durationMs = 1800L,
                operationKey = "op_voice_42"
            )
            field.set(manager, session)

            assertNotNull(manager.getPendingVoiceSession())
            assertTrue(tempFile.exists())

            // Wrong session id does NOT discard user's pending voice recording
            manager.acknowledgeVoiceSessionProcessed(99L)
            assertNotNull(manager.getPendingVoiceSession())
            assertTrue(tempFile.exists())

            // Matching session id cleans up both session and temp file
            manager.acknowledgeVoiceSessionProcessed(42L)
            assertNull(manager.getPendingVoiceSession())
            assertFalse(tempFile.exists())
            manager.release()
        } finally {
            db.close()
        }
    }

    @Test
    fun `buildVoiceAudioContextPrompt enforces VOICE_INTENT_MINIMAL budget and diagnostics never log sensitive text`() {
        val prefs = UserPreferences(timeZoneId = "Asia/Tehran")
        val tasks = (1..20).map { idx ->
            TaskEntity(
                id = idx.toLong(),
                title = "عنوان کار شماره $idx با طول متعارف",
                description = "SECRET_LONG_DESCRIPTION_MUST_NOT_APPEAR_$idx"
            )
        }
        val pending = PendingAssistantActionEntity(
            actionId = "act_1",
            actionType = "CREATE_REMINDER",
            originalUserMessage = "یادم بنداز فردا",
            title = "تماس با دکتر",
            dayOffset = 1,
            createdAtUtc = 1000L,
            expiresAtUtc = 100_000L,
            executionStatus = "NEEDS_MORE_INFO"
        )

        val prompt = AssistantPromptBuilder.buildVoiceAudioContextPrompt(prefs, tasks, pending)
        assertTrue(prompt.length < 700)
        assertFalse(prompt.contains("SECRET_LONG_DESCRIPTION"))
        assertFalse(prompt.contains("[12]")) // capped to first 6 recent tasks
        assertTrue(prompt.contains("تماس با دکتر"))

        AiDiagnosticsRecorder.record(
            AiDiagnosticMetadata(
                requestId = "req_safe_01",
                providerId = AiProviderId.FIREBASE_GEMINI,
                modelId = "gemini-4-hydrogen",
                audioDurationMs = 1900L,
                audioBytes = 2048,
                mimeType = "audio/mp4",
                processingStage = "VOICE_PIPELINE",
                latencyMs = 450L,
                finishReason = "STOP",
                errorCategory = AiErrorCategory.NONE
            )
        )
        val logs = ShadowLog.getLogsForTag("ZehnYarAiDiag").joinToString("\n") { it.msg }
        assertTrue(logs.contains("req=req_safe_01"))
        assertTrue(logs.contains("model=gemini-4-hydrogen"))
        assertFalse(logs.contains("AIza"))
        assertFalse(logs.contains("SECRET_LONG_DESCRIPTION"))
        assertFalse(logs.contains("تماس با دکتر"))
    }
}
