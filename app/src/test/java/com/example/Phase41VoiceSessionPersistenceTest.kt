package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiErrorCategory
import com.example.core.ai.AiProviderRouter
import com.example.core.ai.FirebaseAiProvider
import com.example.core.ai.VoiceAudioCompatibilityRegistry
import com.example.core.ai.VoiceTurnException
import com.example.core.data.db.AppDatabase
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.PendingVoiceSessionMetadata
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import com.example.ui.MainViewModel
import com.example.ui.PendingVoiceRecoveryUiState
import com.example.voice.PersianVoiceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase41VoiceSessionPersistenceTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork
        if (network != null) {
            val caps = ShadowNetworkCapabilities.newInstance()
            Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            Shadows.shadowOf(cm).setNetworkCapabilities(network, caps)
        }
    }

    private fun validM4aBytes(): ByteArray {
        val buf = ByteArray(1024) { 0x11 }
        buf[0] = 0x00; buf[1] = 0x00; buf[2] = 0x00; buf[3] = 0x18
        buf[4] = 'f'.code.toByte(); buf[5] = 't'.code.toByte(); buf[6] = 'y'.code.toByte(); buf[7] = 'p'.code.toByte()
        buf[8] = 'M'.code.toByte(); buf[9] = '4'.code.toByte(); buf[10] = 'A'.code.toByte(); buf[11] = ' '.code.toByte()
        return buf
    }

    @Test
    fun `pending voice session survives release(preserve=true) and restores across brand-new MainViewModel`() = runBlocking {
        val ownerId = "p41_voice_persist_u1"
        val prefsRepo = UserPreferencesRepository(context, ownerId)
        val sessionsDir = File(context.cacheDir, "voice_sessions").apply { mkdirs() }
        val audioFile = File(sessionsDir, "zehnyar_voice_persist_test.m4a")
        audioFile.writeBytes(validM4aBytes())

        val now = System.currentTimeMillis()
        prefsRepo.savePendingVoiceSession(
            PendingVoiceSessionMetadata(
                sessionId = 501L,
                filePath = audioFile.absolutePath,
                mimeType = "audio/mp4",
                durationMs = 2200L,
                operationKey = "op_persist_501",
                transcriptDraft = "فردا ساعت ۹ جلسه",
                errorMessageFa = "خطای شبکه",
                errorCategoryName = AiErrorCategory.NETWORK_FAILURE.name,
                createdAtUtc = now
            )
        )

        val db = AppDatabase.getInstance(context)
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = ownerId)
        val manager1 = PersianVoiceManager(context, AiProviderRouter(context, repo), prefsRepo)
        assertNotNull(manager1.restorePendingSessionFromStore())
        manager1.release(preservePendingSession = true)
        assertTrue("Cached audio file must stay on disk when preservePendingSession=true", audioFile.exists())

        val vm2 = MainViewModel(context, userId = ownerId, enableCloudSync = false)
        var collectedRecovery: PendingVoiceRecoveryUiState? = null
        val collectorJob = launch(Dispatchers.Unconfined) {
            vm2.uiState.collect { st ->
                if (st.pendingVoiceRecovery != null) {
                    collectedRecovery = st.pendingVoiceRecovery
                }
            }
        }
        try {
            val deadline = System.currentTimeMillis() + 4_000L
            while (collectedRecovery == null && System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                delay(30L)
            }
            val recovery = collectedRecovery
            assertNotNull("Expected pendingVoiceRecovery to restore across MainViewModel recreation", recovery)
            assertEquals(501L, recovery!!.sessionId)
            assertEquals("فردا ساعت ۹ جلسه", recovery.transcriptDraft)
            assertEquals(AiErrorCategory.NETWORK_FAILURE, recovery.errorCategory)
            assertTrue(recovery.audioBytes != null && recovery.audioBytes.isNotEmpty())
        } finally {
            collectorJob.cancel()
            vm2.teardownSessionForSignOut()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `expired pending voice session is auto-purged instead of restoring stale draft`() = runBlocking {
        val ownerId = "p41_voice_expired_u1"
        val prefsRepo = UserPreferencesRepository(context, ownerId)
        val sessionsDir = File(context.cacheDir, "voice_sessions").apply { mkdirs() }
        val expiredFile = File(sessionsDir, "zehnyar_voice_expired.m4a").apply { writeBytes(validM4aBytes()) }
        val expiredAt = System.currentTimeMillis() - 35 * 60_000L

        prefsRepo.savePendingVoiceSession(
            PendingVoiceSessionMetadata(
                sessionId = 601L,
                filePath = expiredFile.absolutePath,
                mimeType = "audio/mp4",
                durationMs = 1500L,
                operationKey = "op_expired_601",
                createdAtUtc = expiredAt
            )
        )

        assertNull(prefsRepo.getPendingVoiceSession())
        val db = AppDatabase.getInstance(context)
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = ownerId)
        val manager = PersianVoiceManager(context, AiProviderRouter(context, repo), prefsRepo)
        assertNull(manager.restorePendingSessionFromStore())
        manager.release(preservePendingSession = false)
    }

    @Test
    fun `VoiceAudioCompatibilityRegistry and router reject unsupported MIME cleanly before cloud call`() = runBlocking {
        assertFalse(VoiceAudioCompatibilityRegistry.isMimeSupportedForProvider(AiProviderId.FIREBASE_GEMINI, "audio/3gpp"))
        assertFalse(VoiceAudioCompatibilityRegistry.isMimeSupportedForProvider(AiProviderId.FIREBASE_GEMINI, "video/mp4"))
        assertTrue(VoiceAudioCompatibilityRegistry.isMimeSupportedForProvider(AiProviderId.FIREBASE_GEMINI, "audio/mp4"))
        assertTrue(VoiceAudioCompatibilityRegistry.isMimeSupportedForProvider(AiProviderId.FIREBASE_GEMINI, "audio/wav; charset=utf-8"))

        var networkCalled = false
        val fakeProvider = FirebaseAiProvider(
            customStreamExecutor = { _, _, _, _ ->
                networkCalled = true
                """{"assistantReplyFa":"ok","toolCalls":[]}"""
            }
        )
        val db = AppDatabase.getInstance(context)
        val prefsRepo = UserPreferencesRepository(context, "p41_mime_u1")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "p41_mime_u1")
        val router = AiProviderRouter(context, repo, fakeProvider)

        var caught: VoiceTurnException? = null
        try {
            router.sendVoiceTurn(
                audioBytes = ByteArray(100) { 0x01 },
                mimeType = "audio/3gpp",
                prefs = UserPreferences(
                    activeProvider = AiProviderId.FIREBASE_GEMINI,
                    firebaseGeminiEnabled = true,
                    autoFailoverEnabled = false
                )
            )
        } catch (vte: VoiceTurnException) {
            caught = vte
        }
        assertNotNull(caught)
        assertEquals(AiErrorCategory.UNSUPPORTED_MIME_TYPE, caught!!.errorCategory)
        assertFalse("Unsupported MIME must fail BEFORE calling cloud stream executor", networkCalled)
    }

    @Test
    fun `recovered voice transcript automatically executes single text turn fallback and cleans session`() = runBlocking {
        val ownerId = "p41_voice_autoretry_u1"
        val db = AppDatabase.getInstance(context)
        withContext(Dispatchers.IO) {
            db.clearAllTables()
        }
        val prefsRepo = UserPreferencesRepository(context, ownerId)
        prefsRepo.updateAiProviderConfig(
            activeProvider = AiProviderId.FIREBASE_GEMINI,
            firebaseModelId = "gemini-4-hydrogen",
            geminiDirectApiKey = "",
            geminiDirectModelId = "gemini-2.5-flash",
            openRouterApiKey = "",
            openRouterModelId = "",
            nvidiaApiKey = "",
            nvidiaModelId = "",
            localOllamaUrl = "http://127.0.0.1:11434",
            localOllamaModelId = "",
            firebaseEnabled = true,
            geminiDirectEnabled = false,
            openRouterEnabled = false,
            nvidiaEnabled = false,
            localOllamaEnabled = false,
            autoFailoverEnabled = false
        )
        prefsRepo.updatePreferOfflineDictation(false)

        var audioCalls = 0
        var textCalls = 0
        val fakeProvider = FirebaseAiProvider(
            customStreamExecutor = { _, _, isAudio, _ ->
                if (isAudio) {
                    audioCalls++
                    """
                    {"transcribedUserTextFa":"فردا ساعت ۹ به علی زنگ بزن","assistantReplyFa":"در حال ثبت...","toolCalls":[{"toolName":"create_task"
                    """.trimIndent()
                } else {
                    textCalls++
                    """
                    {"assistantReplyFa":"ثبت شد!","toolCalls":[{"toolName":"create_task","title":"تماس با علی","dayOffset":1,"hour24":9,"minute":0}]}
                    """.trimIndent()
                }
            }
        )

        val vm = MainViewModel(context, userId = ownerId, enableCloudSync = false, firebaseProviderOverride = fakeProvider)
        val uiCollector = launch(Dispatchers.Unconfined) {
            vm.uiState.collect { }
        }
        try {
            vm.sendVoiceAudio(validM4aBytes(), "audio/mp4", sessionId = 777L)
            val deadline = System.currentTimeMillis() + 5_000L
            while ((vm.repo.getActiveTasksOnce().isEmpty() || vm.uiState.value.isAiThinking) && System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                delay(30L)
                Shadows.shadowOf(Looper.getMainLooper()).idle()
            }
            assertEquals(1, audioCalls)
            assertEquals("Recovered transcript must trigger one automatic text retry", 1, textCalls)
            val tasks = vm.repo.getActiveTasksOnce()
            assertEquals(1, tasks.size)
            assertTrue(tasks.first().title.contains("علی"))
            assertNull("Successful auto-retry clears manual voice recovery banner", vm.uiState.value.pendingVoiceRecovery)
        } finally {
            uiCollector.cancel()
            val prev = vm.cancelActiveAiAndVoice(clearPendingVoice = true)
            val drainDeadline = System.currentTimeMillis() + 2_000L
            while (prev?.isActive == true && System.currentTimeMillis() < drainDeadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                delay(15L)
            }
            vm.teardownSessionForSignOut()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
