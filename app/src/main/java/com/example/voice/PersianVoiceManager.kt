package com.example.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.core.ai.AiDiagnosticMetadata
import com.example.core.ai.AiDiagnosticsRecorder
import com.example.core.ai.AiErrorCategory
import com.example.core.ai.AiProviderRouter
import com.example.core.ai.toFriendlyAiErrorFa
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.PendingVoiceSessionMetadata
import com.example.core.data.prefs.UserPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener as VoskRecognitionListener
import org.vosk.android.SpeechService
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

private const val VOICE_TAG = "PersianVoiceManager"
private const val VOICE_SESSION_TTL_MS = 30 * 60_000L

data class PendingVoiceSession(
    val sessionId: Long,
    val filePath: String,
    val audioBytes: ByteArray,
    val mimeType: String,
    val durationMs: Long,
    val operationKey: String,
    val createdAtUtc: Long = System.currentTimeMillis()
)

sealed interface VoiceUiState {
    data object Idle : VoiceUiState
    data class RecordingAudio(
        val elapsedSeconds: Int = 0,
        val amplitude: Float = 0f
    ) : VoiceUiState
    data class ListeningDictation(
        val partialText: String = "",
        val isLoading: Boolean = false
    ) : VoiceUiState
    data class AudioCaptured(
        val audioBytes: ByteArray,
        val mimeType: String = "audio/mp4",
        val sessionId: Long = 0L,
        val durationMs: Long = 0L,
        val operationKey: String = ""
    ) : VoiceUiState
    data class DictationResult(val text: String) : VoiceUiState
    data class Error(val messageFa: String) : VoiceUiState
}

sealed interface TtsPlaybackState {
    data object Idle : TtsPlaybackState
    data class Loading(val messageId: Long) : TtsPlaybackState
    data class Speaking(val messageId: Long) : TtsPlaybackState
    data class Error(val messageFa: String) : TtsPlaybackState
}

private data class PendingNativeTts(
    val sessionId: Long,
    val text: String,
    val messageId: Long,
    val cloudReason: String?
)

/**
 * Dual-mode Persian Voice Input:
 * - Online Smart Audio: MediaRecorder -> Gemini Multimodal Audio
 * - Offline Persian ASR: Real on-device Vosk Persian Model (downloaded on demand) + SpeechRecognizer fallback
 * and Dual-mode Persian Text-to-Speech (Gemini 3.8 Flash TTS WAV playback + native Persian TTS fallback).
 */
class PersianVoiceManager(
    private val context: Context,
    private val aiRouter: AiProviderRouter,
    private val prefsRepo: UserPreferencesRepository? = null
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val offlineModelManager = OfflinePersianVoiceModelManager(appContext)
    val offlineModelState: StateFlow<OfflineModelDownloadState> = offlineModelManager.state

    private val voiceSessionCounter = AtomicLong(0L)
    private val pendingSessionMutationSeq = AtomicLong(0L)
    private val ttsSessionCounter = AtomicLong(0L)
    private val voskLock = Any()

    private var mediaRecorder: MediaRecorder? = null
    private var currentRecordingFile: File? = null
    private var recordingMeterJob: Job? = null
    private var recordingStartMs: Long = 0L
    private var pendingVoiceSession: PendingVoiceSession? = null

    private fun voiceSessionsDir(): File = File(appContext.cacheDir, "voice_sessions").apply {
        if (!exists()) mkdirs()
    }

    private var speechRecognizer: SpeechRecognizer? = null

    private var voskModel: Model? = null
    private var voskModelLoadedPath: String? = null
    private var voskLoadJob: Job? = null
    private var voskSpeechService: SpeechService? = null
    private val voskSegments = mutableListOf<String>()
    private var voskLatestPartial: String = ""

    private var mediaPlayer: MediaPlayer? = null
    private var currentTtsFile: File? = null
    private var nativeTts: TextToSpeech? = null
    private var nativeTtsReady: Boolean = false
    private var nativeTtsHasPersian: Boolean = false
    private var pendingNativeTts: PendingNativeTts? = null
    private var ttsJob: Job? = null

    private val _voiceState = MutableStateFlow<VoiceUiState>(VoiceUiState.Idle)
    val voiceState: StateFlow<VoiceUiState> = _voiceState.asStateFlow()

    private val _ttsState = MutableStateFlow<TtsPlaybackState>(TtsPlaybackState.Idle)
    val ttsState: StateFlow<TtsPlaybackState> = _ttsState.asStateFlow()

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post { block() }
        }
    }

    fun isDeviceSpeechRecognitionAvailable(): Boolean =
        runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)

    fun downloadOfflinePersianModel() {
        offlineModelManager.startDownload()
    }

    fun deleteOfflinePersianModel() {
        stopVoskInternal()
        runCatching { voskModel?.close() }
        voskModel = null
        voskModelLoadedPath = null
        offlineModelManager.deleteModel()
    }

    fun getPendingVoiceSession(): PendingVoiceSession? {
        val current = pendingVoiceSession ?: return null
        if (System.currentTimeMillis() - current.createdAtUtc > VOICE_SESSION_TTL_MS) {
            clearPendingVoiceSession()
            return null
        }
        return current
    }

    suspend fun restorePendingSessionFromStore(): PendingVoiceSessionMetadata? {
        val repo = prefsRepo ?: return null
        val meta = repo.getPendingVoiceSession() ?: return null
        val file = File(meta.filePath)
        if (!file.exists() || file.length() == 0L) {
            repo.clearPendingVoiceSession()
            return null
        }
        val bytes = withContext(Dispatchers.IO) { runCatching { file.readBytes() }.getOrNull() }
        if (bytes == null || bytes.isEmpty()) {
            runCatching { file.delete() }
            repo.clearPendingVoiceSession()
            return null
        }
        pendingVoiceSession = PendingVoiceSession(
            sessionId = meta.sessionId,
            filePath = meta.filePath,
            audioBytes = bytes,
            mimeType = meta.mimeType,
            durationMs = meta.durationMs,
            operationKey = meta.operationKey,
            createdAtUtc = meta.createdAtUtc
        )
        return meta
    }

    fun acknowledgeVoiceSessionProcessed(sessionId: Long) {
        val current = pendingVoiceSession
        if (current != null && (sessionId == 0L || current.sessionId == sessionId)) {
            clearPendingVoiceSession()
        } else if (current == null && prefsRepo != null) {
            scope.launch(Dispatchers.IO) { prefsRepo.clearPendingVoiceSession() }
        }
    }

    fun clearPendingVoiceSession() {
        val clearSeq = pendingSessionMutationSeq.incrementAndGet()
        val prev = pendingVoiceSession
        pendingVoiceSession = null
        if (prev != null) {
            runCatching { File(prev.filePath).delete() }
        }
        if (prefsRepo != null) {
            scope.launch(Dispatchers.IO) {
                if (clearSeq == pendingSessionMutationSeq.get()) {
                    prefsRepo.clearPendingVoiceSession()
                }
            }
        }
    }

    private fun cleanupExpiredVoiceTempFiles() {
        val now = System.currentTimeMillis()
        val keepPath = pendingVoiceSession?.filePath
        runCatching {
            listOf(appContext.cacheDir, voiceSessionsDir()).forEach { dir ->
                dir.listFiles { _, name -> name.startsWith("zehnyar_voice_") && name.endsWith(".m4a") }
                    ?.forEach { f ->
                        if (f.absolutePath != keepPath && now - f.lastModified() > VOICE_SESSION_TTL_MS) {
                            runCatching { f.delete() }
                        }
                    }
            }
        }
    }

    /**
     * Primary voice input:
     * - When [preferOfflineDictation] is false (default): records high-compatibility M4A AAC audio and sends
     *   to Gemini Multimodal Audio for accurate colloquial Persian understanding on ANY device.
     * - When [preferOfflineDictation] is true: uses downloaded Vosk Persian offline model first, or falls back
     *   to Android SpeechRecognizer / guides user to download the offline Persian model.
     */
    fun startVoiceInput(preferOfflineDictation: Boolean = false) {
        if (preferOfflineDictation) {
            val readyPath = offlineModelManager.getReadyModelPath()
            if (readyPath != null) {
                startVoskOfflineRecognition(readyPath)
            } else {
                startSpeechRecognizerDictation(preferOffline = true)
            }
        } else {
            startAudioRecording()
        }
    }

    fun stopVoiceInput() {
        when (val current = _voiceState.value) {
            is VoiceUiState.RecordingAudio -> stopAndEmitAudioRecording()
            is VoiceUiState.ListeningDictation -> {
                val activeVosk = synchronized(voskLock) { voskSpeechService }
                when {
                    current.isLoading && activeVosk == null -> cancelVoiceInput()
                    activeVosk != null -> runCatching { activeVosk.stop() }
                    speechRecognizer != null -> {
                        val activeRecognizer = speechRecognizer
                        if (activeRecognizer != null) {
                            runOnMain { runCatching { activeRecognizer.stopListening() } }
                        } else {
                            cancelVoiceInput()
                        }
                    }
                    else -> cancelVoiceInput()
                }
            }
            else -> cancelVoiceInput()
        }
    }

    fun cancelVoiceInput() {
        voiceSessionCounter.incrementAndGet()
        stopAudioRecordingInternal(deleteFile = true)
        stopSpeechRecognizerInternal()
        stopVoskInternal()
        _voiceState.value = VoiceUiState.Idle
    }

    fun consumeResult() {
        _voiceState.value = VoiceUiState.Idle
    }

    fun dismissTtsError() {
        if (_ttsState.value is TtsPlaybackState.Error) {
            _ttsState.value = TtsPlaybackState.Idle
        }
    }

    private fun startAudioRecording() {
        val sessionId = voiceSessionCounter.incrementAndGet()
        stopAudioRecordingInternal(deleteFile = true)
        stopSpeechRecognizerInternal()
        stopVoskInternal()
        cleanupExpiredVoiceTempFiles()

        val nowTs = System.currentTimeMillis()
        val outFile = File(voiceSessionsDir(), "zehnyar_voice_${nowTs}.m4a")
        currentRecordingFile = outFile

        try {
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(appContext)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(16_000)
                setAudioEncodingBitRate(64_000)
                setAudioChannels(1)
                setMaxDuration(180_000) // 3 min safety cap (< 2MB)
                setOutputFile(outFile.absolutePath)
                setOnInfoListener { _, what, _ ->
                    if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED &&
                        sessionId == voiceSessionCounter.get()
                    ) {
                        runOnMain {
                            if (sessionId == voiceSessionCounter.get()) {
                                stopAndEmitAudioRecording()
                            }
                        }
                    }
                }
                prepare()
                start()
            }
            mediaRecorder = recorder
            recordingStartMs = System.currentTimeMillis()
            _voiceState.value = VoiceUiState.RecordingAudio(elapsedSeconds = 0, amplitude = 0.1f)

            recordingMeterJob?.cancel()
            recordingMeterJob = scope.launch {
                while (isActive && sessionId == voiceSessionCounter.get() && _voiceState.value is VoiceUiState.RecordingAudio) {
                    val elapsed = ((System.currentTimeMillis() - recordingStartMs) / 1000L).toInt()
                    val amp = runCatching {
                        val maxAmp = mediaRecorder?.maxAmplitude ?: 0
                        (maxAmp / 18_000f).coerceIn(0.08f, 1f)
                    }.getOrDefault(0.15f)
                    _voiceState.value = VoiceUiState.RecordingAudio(elapsedSeconds = elapsed, amplitude = amp)
                    delay(120L)
                }
            }
        } catch (e: Exception) {
            Log.e(VOICE_TAG, "Failed to start MediaRecorder", e)
            stopAudioRecordingInternal(deleteFile = true)
            AiDiagnosticsRecorder.record(
                AiDiagnosticMetadata(
                    providerId = AiProviderId.FIREBASE_GEMINI,
                    modelId = "mic",
                    processingStage = "VOICE_CAPTURE_START",
                    errorCategory = AiErrorCategory.RECORDING_FAILURE
                )
            )
            if (isDeviceSpeechRecognitionAvailable()) {
                startSpeechRecognizerDictation(preferOffline = false)
            } else {
                _voiceState.value = VoiceUiState.Error(
                    "ضبط صدا روی این دستگاه با خطا مواجه شد. بررسی کن میکروفون آزاد باشد."
                )
            }
        }
    }

    private fun stopAndEmitAudioRecording() {
        val sessionId = voiceSessionCounter.get()
        recordingMeterJob?.cancel()
        recordingMeterJob = null
        val file = currentRecordingFile
        val durationMs = (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(0L)

        val stoppedCleanly = runCatching {
            mediaRecorder?.stop()
        }.isSuccess
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null
        currentRecordingFile = null

        if (!stoppedCleanly || file == null || !file.exists()) {
            runCatching { file?.delete() }
            AiDiagnosticsRecorder.record(
                AiDiagnosticMetadata(
                    providerId = AiProviderId.FIREBASE_GEMINI,
                    modelId = "mic",
                    audioDurationMs = durationMs,
                    mimeType = "audio/mp4",
                    processingStage = "VOICE_CAPTURE_STOP",
                    errorCategory = AiErrorCategory.RECORDING_FAILURE
                )
            )
            if (sessionId == voiceSessionCounter.get()) {
                _voiceState.value = VoiceUiState.Error("پیام صوتی خیلی کوتاه بود یا کامل ضبط نشد؛ کمی واضح‌تر صحبت کن و دوباره ارسال کن.")
            }
            return
        }

        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { file.readBytes() }.getOrNull()
            }
            if (sessionId != voiceSessionCounter.get()) {
                runCatching { file.delete() }
                return@launch
            }
            if (bytes == null || bytes.isEmpty()) {
                runCatching { file.delete() }
                _voiceState.value = VoiceUiState.Error("فایل صوتی قابل خواندن نبود.")
                return@launch
            }

            val validation = withContext(Dispatchers.IO) {
                VoiceAudioValidator.validate(
                    audioBytes = bytes,
                    mimeType = "audio/mp4",
                    durationMs = durationMs,
                    audioFile = file
                )
            }
            if (sessionId != voiceSessionCounter.get()) {
                runCatching { file.delete() }
                return@launch
            }
            if (!validation.isValid) {
                runCatching { file.delete() }
                AiDiagnosticsRecorder.record(
                    AiDiagnosticMetadata(
                        providerId = AiProviderId.FIREBASE_GEMINI,
                        modelId = "mic",
                        audioDurationMs = durationMs,
                        audioBytes = bytes.size,
                        mimeType = "audio/mp4",
                        processingStage = "VOICE_PAYLOAD_VALIDATION",
                        errorCategory = validation.errorCategory
                    )
                )
                _voiceState.value = VoiceUiState.Error(validation.reasonFa)
                return@launch
            }

            // Retain PendingVoiceSession (in private cache + DataStore) until downstream succeeds or user cancels/expires (`P4-VOICE-02`)
            val saveSeq = pendingSessionMutationSeq.incrementAndGet()
            val prevPending = pendingVoiceSession
            if (prevPending != null && prevPending.filePath != file.absolutePath) {
                runCatching { File(prevPending.filePath).delete() }
            }
            val opKey = "voice_${UUID.randomUUID()}"
            val createdAt = System.currentTimeMillis()
            val newSession = PendingVoiceSession(
                sessionId = sessionId,
                filePath = file.absolutePath,
                audioBytes = bytes,
                mimeType = "audio/mp4",
                durationMs = durationMs,
                operationKey = opKey,
                createdAtUtc = createdAt
            )
            pendingVoiceSession = newSession
            if (prefsRepo != null) {
                scope.launch(Dispatchers.IO) {
                    if (saveSeq == pendingSessionMutationSeq.get()) {
                        prefsRepo.savePendingVoiceSession(
                            PendingVoiceSessionMetadata(
                                sessionId = newSession.sessionId,
                                filePath = newSession.filePath,
                                mimeType = newSession.mimeType,
                                durationMs = newSession.durationMs,
                                operationKey = newSession.operationKey,
                                createdAtUtc = newSession.createdAtUtc
                            )
                        )
                    }
                }
            }
            AiDiagnosticsRecorder.record(
                AiDiagnosticMetadata(
                    providerId = AiProviderId.FIREBASE_GEMINI,
                    modelId = "mic",
                    audioDurationMs = durationMs,
                    audioBytes = bytes.size,
                    mimeType = "audio/mp4",
                    processingStage = "VOICE_CAPTURE_VALIDATED",
                    errorCategory = AiErrorCategory.NONE
                )
            )
            _voiceState.value = VoiceUiState.AudioCaptured(
                audioBytes = bytes,
                mimeType = "audio/mp4",
                sessionId = sessionId,
                durationMs = durationMs,
                operationKey = opKey
            )
        }
    }

    private fun stopAudioRecordingInternal(deleteFile: Boolean) {
        recordingMeterJob?.cancel()
        recordingMeterJob = null
        runCatching { mediaRecorder?.stop() }
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null
        if (deleteFile) {
            runCatching { currentRecordingFile?.delete() }
        }
        currentRecordingFile = null
    }

    private fun startVoskOfflineRecognition(modelPath: String) {
        val sessionId = voiceSessionCounter.incrementAndGet()
        stopAudioRecordingInternal(deleteFile = true)
        stopSpeechRecognizerInternal()
        stopVoskInternal()

        synchronized(voskLock) {
            voskSegments.clear()
            voskLatestPartial = ""
        }
        _voiceState.value = VoiceUiState.ListeningDictation(partialText = "", isLoading = true)

        voskLoadJob = scope.launch {
            try {
                val loadedModel = withContext(Dispatchers.IO) {
                    if (!isActive || sessionId != voiceSessionCounter.get()) return@withContext null
                    val existing = voskModel
                    if (existing != null && voskModelLoadedPath == modelPath) {
                        existing
                    } else {
                        runCatching { existing?.close() }
                        val created = Model(modelPath)
                        if (isActive && sessionId == voiceSessionCounter.get()) {
                            voskModel = created
                            voskModelLoadedPath = modelPath
                            created
                        } else {
                            runCatching { created.close() }
                            null
                        }
                    }
                }
                if (!isActive || loadedModel == null || sessionId != voiceSessionCounter.get()) {
                    return@launch
                }
                val recognizer = Recognizer(loadedModel, 16_000.0f)
                val service = try {
                    SpeechService(recognizer, 16_000.0f)
                } catch (e: Exception) {
                    runCatching { recognizer.close() }
                    throw e
                }
                val attached = synchronized(voskLock) {
                    if (isActive && sessionId == voiceSessionCounter.get()) {
                        voskSpeechService = service
                        true
                    } else {
                        false
                    }
                }
                if (!attached) {
                    runCatching { service.shutdown() }
                    runCatching { recognizer.close() }
                    return@launch
                }
                _voiceState.value = VoiceUiState.ListeningDictation(partialText = "", isLoading = false)

                service.startListening(object : VoskRecognitionListener {
                    override fun onPartialResult(hypothesis: String?) {
                        if (sessionId != voiceSessionCounter.get()) return
                        val partial = extractVoskJsonField(hypothesis, "partial")
                        if (partial.isNotBlank()) {
                            val combined = synchronized(voskLock) {
                                voskLatestPartial = partial
                                (voskSegments + partial).joinToString(" ").trim()
                            }
                            runOnMain {
                                if (sessionId == voiceSessionCounter.get()) {
                                    _voiceState.value = VoiceUiState.ListeningDictation(combined)
                                }
                            }
                        }
                    }

                    override fun onResult(hypothesis: String?) {
                        if (sessionId != voiceSessionCounter.get()) return
                        val seg = extractVoskJsonField(hypothesis, "text")
                        if (seg.isNotBlank()) {
                            val full = synchronized(voskLock) {
                                voskSegments.add(seg)
                                voskLatestPartial = ""
                                voskSegments.joinToString(" ").trim()
                            }
                            runOnMain {
                                if (sessionId == voiceSessionCounter.get()) {
                                    _voiceState.value = VoiceUiState.ListeningDictation(full)
                                }
                            }
                        }
                    }

                    override fun onFinalResult(hypothesis: String?) {
                        if (sessionId != voiceSessionCounter.get()) return
                        val fullText = synchronized(voskLock) {
                            val tail = extractVoskJsonField(hypothesis, "text")
                            if (tail.isNotBlank()) {
                                voskSegments.add(tail)
                            } else if (voskSegments.isEmpty() && voskLatestPartial.isNotBlank()) {
                                voskSegments.add(voskLatestPartial)
                            }
                            voskSegments.joinToString(" ").trim()
                        }
                        runOnMain {
                            if (sessionId != voiceSessionCounter.get()) return@runOnMain
                            stopVoskInternal()
                            _voiceState.value = if (fullText.isNotBlank()) {
                                VoiceUiState.DictationResult(fullText)
                            } else {
                                VoiceUiState.Error("صدایی با کلمات قابل تشخیص دریافت نشد؛ لطفاً واضح‌تر صحبت کن.")
                            }
                        }
                    }

                    override fun onError(exception: Exception?) {
                        Log.e(VOICE_TAG, "Vosk offline recognition error", exception)
                        runOnMain {
                            if (sessionId != voiceSessionCounter.get()) return@runOnMain
                            stopVoskInternal()
                            _voiceState.value = VoiceUiState.Error(
                                toFriendlyAiErrorFa(exception?.localizedMessage)
                            )
                        }
                    }

                    override fun onTimeout() {
                        val fullText = synchronized(voskLock) {
                            (voskSegments + voskLatestPartial).filter { it.isNotBlank() }.joinToString(" ").trim()
                        }
                        runOnMain {
                            if (sessionId != voiceSessionCounter.get()) return@runOnMain
                            stopVoskInternal()
                            _voiceState.value = if (fullText.isNotBlank()) {
                                VoiceUiState.DictationResult(fullText)
                            } else {
                                VoiceUiState.Error("صدایی شنیده نشد.")
                            }
                        }
                    }
                })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(VOICE_TAG, "Failed to start Vosk offline recognition", e)
                if (sessionId == voiceSessionCounter.get()) {
                    stopVoskInternal()
                    _voiceState.value = VoiceUiState.Error(
                        "اجرای موتور آفلاین فارسی ناموفق بود: ${e.localizedMessage ?: "مدل را دوباره بررسی کنید."}"
                    )
                }
            }
        }
    }

    private fun stopVoskInternal() {
        voskLoadJob?.cancel()
        voskLoadJob = null
        synchronized(voskLock) {
            runCatching {
                voskSpeechService?.stop()
                voskSpeechService?.shutdown()
            }
            voskSpeechService = null
            voskSegments.clear()
            voskLatestPartial = ""
        }
    }

    private fun extractVoskJsonField(raw: String?, field: String): String {
        if (raw.isNullOrBlank()) return ""
        return runCatching { JSONObject(raw).optString(field, "").trim() }.getOrDefault("")
    }

    private fun startSpeechRecognizerDictation(preferOffline: Boolean) {
        val sessionId = voiceSessionCounter.incrementAndGet()
        if (!isDeviceSpeechRecognitionAvailable()) {
            _voiceState.value = VoiceUiState.Error(
                if (preferOffline) {
                    "مدل آفلاین فارسی هنوز دانلود نشده است. از دکمه «دانلود مدل فارسی آفلاین» استفاده کن تا بدون اینترنت کار کند."
                } else {
                    "سرویس تشخیص گفتار روی دستگاه فعال نیست."
                }
            )
            return
        }

        runOnMain {
            if (sessionId != voiceSessionCounter.get()) return@runOnMain
            stopSpeechRecognizerInternal()
            stopAudioRecordingInternal(deleteFile = true)
            stopVoskInternal()

            try {
                val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
                speechRecognizer = recognizer
                _voiceState.value = VoiceUiState.ListeningDictation("")

                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        if (sessionId != voiceSessionCounter.get()) return
                        _voiceState.value = VoiceUiState.ListeningDictation("")
                    }

                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}

                    override fun onError(error: Int) {
                        if (sessionId != voiceSessionCounter.get()) return
                        val msg = when (error) {
                            SpeechRecognizer.ERROR_AUDIO -> "مشکل در دریافت صدا از میکروفون"
                            SpeechRecognizer.ERROR_NO_MATCH -> "گفتار فارسی تشخیص داده نشد؛ لطفاً واضح‌تر صحبت کن یا از حالت «صوت هوشمند» استفاده کن."
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "صدایی شنیده نشد"
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "دسترسی میکروفون داده نشده است"
                            SpeechRecognizer.ERROR_CLIENT,
                            SpeechRecognizer.ERROR_SERVER,
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS,
                            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                                "تشخیص گفتار فارسی پیش‌فرض سیستم در دسترس نیست. برای تشخیص کاملاً آفلاین، دکمه «دانلود مدل فارسی آفلاین» را بزن یا از «صوت هوشمند» استفاده کن."
                            SpeechRecognizer.ERROR_NETWORK,
                            SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                                "مدل آفلاین داخلی دانلود نشده است؛ برای تشخیص بدون اینترنت دکمه «دانلود مدل فارسی آفلاین» را بزن."
                            else -> "تشخیص گفتار محلی با خطا مواجه شد؛ لطفاً مدل آفلاین فارسی را دانلود کن یا از «صوت هوشمند» استفاده کن."
                        }
                        stopSpeechRecognizerInternal()
                        _voiceState.value = VoiceUiState.Error(msg)
                    }

                    override fun onResults(results: Bundle?) {
                        if (sessionId != voiceSessionCounter.get()) return
                        stopSpeechRecognizerInternal()
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val best = matches?.firstOrNull().orEmpty().trim()
                        _voiceState.value = if (best.isNotBlank()) {
                            VoiceUiState.DictationResult(best)
                        } else {
                            VoiceUiState.Error("متنی از صدا استخراج نشد.")
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        if (sessionId != voiceSessionCounter.get()) return
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                        if (partial.isNotBlank()) {
                            _voiceState.value = VoiceUiState.ListeningDictation(partial)
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fa-IR")
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "fa-IR")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    if (preferOffline) {
                        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    }
                }
                recognizer.startListening(intent)
            } catch (e: Exception) {
                Log.e(VOICE_TAG, "SpeechRecognizer failed to start", e)
                if (sessionId == voiceSessionCounter.get()) {
                    _voiceState.value = VoiceUiState.Error("اجرای تشخیص گفتار محلی ناموفق بود.")
                }
            }
        }
    }

    private fun stopSpeechRecognizerInternal() {
        runOnMain {
            runCatching {
                speechRecognizer?.stopListening()
                speechRecognizer?.destroy()
            }
            speechRecognizer = null
        }
    }

    /**
     * Speaks Persian text aloud.
     * Tapping the same active message stops playback.
     * Primary: Gemini 3.8 Flash TTS WAV synthesis (natural Iranian Persian on every device).
     * Fallback: On-device TextToSpeech ONLY if device genuinely supports fa-IR/fa.
     */
    fun speakPersian(text: String, messageId: Long = -1L) {
        if (text.isBlank()) return

        val current = _ttsState.value
        if ((current is TtsPlaybackState.Loading && current.messageId == messageId) ||
            (current is TtsPlaybackState.Speaking && current.messageId == messageId)
        ) {
            stopSpeaking()
            return
        }

        stopSpeaking()
        val ttsSessionId = ttsSessionCounter.incrementAndGet()
        _ttsState.value = TtsPlaybackState.Loading(messageId)

        ttsJob = scope.launch {
            try {
                val wavBytes = aiRouter.synthesizePersianSpeechWav(text)
                if (ttsSessionId != ttsSessionCounter.get()) return@launch
                playWavBytes(wavBytes, messageId, ttsSessionId)
            } catch (e: CancellationException) {
                throw e
            } catch (cloudError: Exception) {
                if (ttsSessionId != ttsSessionCounter.get()) return@launch
                Log.w(VOICE_TAG, "Gemini Persian TTS unavailable; trying on-device Persian TTS", cloudError)
                tryNativePersianTts(text, messageId, cloudError.localizedMessage, ttsSessionId)
            }
        }
    }

    fun stopSpeaking() {
        ttsSessionCounter.incrementAndGet()
        pendingNativeTts = null
        ttsJob?.cancel()
        ttsJob = null
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        runCatching { currentTtsFile?.delete() }
        currentTtsFile = null
        runOnMain { runCatching { nativeTts?.stop() } }
        if (_ttsState.value !is TtsPlaybackState.Error) {
            _ttsState.value = TtsPlaybackState.Idle
        }
    }

    private suspend fun playWavBytes(wavBytes: ByteArray, messageId: Long, ttsSessionId: Long) {
        val file = withContext(Dispatchers.IO) {
            val f = File(appContext.cacheDir, "zehnyar_tts_${System.currentTimeMillis()}.wav")
            f.writeBytes(wavBytes)
            f
        }
        if (ttsSessionId != ttsSessionCounter.get()) {
            runCatching { file.delete() }
            return
        }
        currentTtsFile = file

        val player = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            setDataSource(file.absolutePath)
            setOnCompletionListener {
                runOnMain {
                    if (ttsSessionId == ttsSessionCounter.get()) {
                        _ttsState.value = TtsPlaybackState.Idle
                    }
                    runCatching { release() }
                    if (mediaPlayer === this) mediaPlayer = null
                    runCatching { file.delete() }
                }
            }
            setOnErrorListener { mp, what, extra ->
                Log.e(VOICE_TAG, "MediaPlayer playback error: what=$what extra=$extra")
                runOnMain {
                    if (ttsSessionId == ttsSessionCounter.get()) {
                        _ttsState.value = TtsPlaybackState.Error("خطا در پخش فایل صوتی پاسخ.")
                    }
                    runCatching { mp.release() }
                    if (mediaPlayer === mp) mediaPlayer = null
                    runCatching { file.delete() }
                }
                true
            }
        }

        val prepared = withContext(Dispatchers.IO) {
            runCatching {
                player.prepare()
            }.isSuccess
        }
        if (!prepared || ttsSessionId != ttsSessionCounter.get()) {
            runCatching { player.release() }
            runCatching { file.delete() }
            if (currentTtsFile === file) currentTtsFile = null
            if (!prepared && ttsSessionId == ttsSessionCounter.get()) {
                _ttsState.value = TtsPlaybackState.Error("خطا در آماده‌سازی فایل صوتی پاسخ.")
            }
            return
        }

        withContext(Dispatchers.Main.immediate) {
            if (ttsSessionId != ttsSessionCounter.get()) {
                runCatching { player.release() }
                runCatching { file.delete() }
                if (currentTtsFile === file) currentTtsFile = null
                return@withContext
            }
            mediaPlayer = player
            player.start()
            _ttsState.value = TtsPlaybackState.Speaking(messageId)
        }
    }

    private fun tryNativePersianTts(
        text: String,
        messageId: Long,
        cloudReason: String?,
        ttsSessionId: Long
    ) {
        runOnMain {
            if (ttsSessionId != ttsSessionCounter.get()) return@runOnMain
            val existingTts = nativeTts
            if (existingTts == null) {
                pendingNativeTts = PendingNativeTts(ttsSessionId, text, messageId, cloudReason)
                nativeTts = TextToSpeech(appContext) { status ->
                    runOnMain {
                        val pending = pendingNativeTts
                        pendingNativeTts = null
                        if (pending == null || pending.sessionId != ttsSessionCounter.get()) return@runOnMain
                        if (status == TextToSpeech.SUCCESS) {
                            val ttsEngine = nativeTts ?: return@runOnMain
                            val faIran = Locale.forLanguageTag("fa-IR")
                            val faBase = Locale.forLanguageTag("fa")
                            val resIran = ttsEngine.setLanguage(faIran)
                            val okIran = resIran != TextToSpeech.LANG_MISSING_DATA &&
                                resIran != TextToSpeech.LANG_NOT_SUPPORTED
                            val okBase = if (!okIran) {
                                val resBase = ttsEngine.setLanguage(faBase)
                                resBase != TextToSpeech.LANG_MISSING_DATA &&
                                    resBase != TextToSpeech.LANG_NOT_SUPPORTED
                            } else true

                            nativeTtsReady = true
                            nativeTtsHasPersian = okIran || okBase
                            if (nativeTtsHasPersian) {
                                dispatchNativeTts(ttsEngine, pending.text, pending.messageId, pending.sessionId)
                            } else {
                                val cleanReason = toFriendlyAiErrorFa(pending.cloudReason)
                                _ttsState.value = TtsPlaybackState.Error(
                                    "دستگاه صدای فارسی آفلاین ندارد و سرویس صوتی ابری نیز در دسترس نبود: $cleanReason"
                                )
                            }
                        } else {
                            val cleanReason = toFriendlyAiErrorFa(pending.cloudReason)
                            _ttsState.value = TtsPlaybackState.Error(
                                "موتور خوانش متن در دسترس نیست و سرویس صوتی ابری نیز با خطا مواجه شد: $cleanReason"
                            )
                        }
                    }
                }
            } else if (nativeTtsReady) {
                if (nativeTtsHasPersian) {
                    dispatchNativeTts(existingTts, text, messageId, ttsSessionId)
                } else {
                    val cleanReason = toFriendlyAiErrorFa(cloudReason)
                    _ttsState.value = TtsPlaybackState.Error(
                        "بسته صوتی فارسی روی گوشی نصب نیست و سرویس صوتی ابری نیز در دسترس نبود: $cleanReason"
                    )
                }
            } else {
                pendingNativeTts = PendingNativeTts(ttsSessionId, text, messageId, cloudReason)
            }
        }
    }

    private fun dispatchNativeTts(
        ttsEngine: TextToSpeech,
        text: String,
        messageId: Long,
        ttsSessionId: Long
    ) {
        val targetUtteranceId = "zehnyar_tts_${ttsSessionId}_$messageId"
        ttsEngine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                runOnMain {
                    if (ttsSessionId == ttsSessionCounter.get() && utteranceId == targetUtteranceId) {
                        _ttsState.value = TtsPlaybackState.Speaking(messageId)
                    }
                }
            }

            override fun onDone(utteranceId: String?) {
                runOnMain {
                    if (ttsSessionId == ttsSessionCounter.get() && utteranceId == targetUtteranceId) {
                        _ttsState.value = TtsPlaybackState.Idle
                    }
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                runOnMain {
                    if (ttsSessionId == ttsSessionCounter.get() && utteranceId == targetUtteranceId) {
                        _ttsState.value = TtsPlaybackState.Error("خوانش صوتی متن با خطا متوقف شد.")
                    }
                }
            }
        })
        ttsEngine.speak(text, TextToSpeech.QUEUE_FLUSH, null, targetUtteranceId)
    }

    fun release(preservePendingSession: Boolean = true) {
        cancelVoiceInput()
        if (!preservePendingSession) {
            clearPendingVoiceSession()
        }
        stopSpeaking()
        stopVoskInternal()
        runCatching { voskModel?.close() }
        voskModel = null
        voskModelLoadedPath = null
        offlineModelManager.cancelDownload()
        runOnMain {
            runCatching {
                nativeTts?.stop()
                nativeTts?.shutdown()
            }
            nativeTts = null
            nativeTtsReady = false
        }
        scope.cancel()
    }
}
