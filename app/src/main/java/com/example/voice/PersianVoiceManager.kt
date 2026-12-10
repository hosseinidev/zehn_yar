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
import com.example.core.ai.AiProviderRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private const val VOICE_TAG = "PersianVoiceManager"

sealed interface VoiceUiState {
    data object Idle : VoiceUiState
    data class RecordingAudio(
        val elapsedSeconds: Int = 0,
        val amplitude: Float = 0f
    ) : VoiceUiState
    data class ListeningDictation(val partialText: String = "") : VoiceUiState
    data class AudioCaptured(val audioBytes: ByteArray, val mimeType: String = "audio/mp4") : VoiceUiState
    data class DictationResult(val text: String) : VoiceUiState
    data class Error(val messageFa: String) : VoiceUiState
}

sealed interface TtsPlaybackState {
    data object Idle : TtsPlaybackState
    data class Loading(val messageId: Long) : TtsPlaybackState
    data class Speaking(val messageId: Long) : TtsPlaybackState
    data class Error(val messageFa: String) : TtsPlaybackState
}

/**
 * Dual-mode Persian Voice Input (MediaRecorder -> Gemini Multimodal Audio + optional offline SpeechRecognizer)
 * and Dual-mode Persian Text-to-Speech (Gemini 3.8 Flash TTS WAV playback + native Persian TTS fallback).
 */
class PersianVoiceManager(
    private val context: Context,
    private val aiRouter: AiProviderRouter
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var mediaRecorder: MediaRecorder? = null
    private var currentRecordingFile: File? = null
    private var recordingMeterJob: Job? = null
    private var recordingStartMs: Long = 0L

    private var speechRecognizer: SpeechRecognizer? = null

    private var mediaPlayer: MediaPlayer? = null
    private var currentTtsFile: File? = null
    private var nativeTts: TextToSpeech? = null
    private var nativeTtsReady: Boolean = false
    private var nativeTtsHasPersian: Boolean = false
    private var ttsJob: Job? = null

    private val _voiceState = MutableStateFlow<VoiceUiState>(VoiceUiState.Idle)
    val voiceState: StateFlow<VoiceUiState> = _voiceState.asStateFlow()

    private val _ttsState = MutableStateFlow<TtsPlaybackState>(TtsPlaybackState.Idle)
    val ttsState: StateFlow<TtsPlaybackState> = _ttsState.asStateFlow()

    fun isDeviceSpeechRecognitionAvailable(): Boolean =
        runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)

    /**
     * Primary voice input:
     * - When [preferOfflineDictation] is false (default): records high-compatibility M4A AAC audio and sends
     *   to Gemini Multimodal Audio for accurate colloquial Persian understanding on ANY device.
     * - When [preferOfflineDictation] is true: uses Android SpeechRecognizer with fa-IR and offline preference.
     */
    fun startVoiceInput(preferOfflineDictation: Boolean = false) {
        if (preferOfflineDictation) {
            startSpeechRecognizerDictation(preferOffline = true)
        } else {
            startAudioRecording()
        }
    }

    fun stopVoiceInput() {
        when (_voiceState.value) {
            is VoiceUiState.RecordingAudio -> stopAndEmitAudioRecording()
            is VoiceUiState.ListeningDictation -> {
                runCatching { speechRecognizer?.stopListening() }
                if (_voiceState.value is VoiceUiState.ListeningDictation) {
                    _voiceState.value = VoiceUiState.Idle
                }
            }
            else -> cancelVoiceInput()
        }
    }

    fun cancelVoiceInput() {
        stopAudioRecordingInternal(deleteFile = true)
        stopSpeechRecognizerInternal()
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
        stopAudioRecordingInternal(deleteFile = true)
        stopSpeechRecognizerInternal()

        val outFile = File(appContext.cacheDir, "zehnyar_voice_${System.currentTimeMillis()}.m4a")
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
                    if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) {
                        mainHandler.post { stopAndEmitAudioRecording() }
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
                while (isActive && _voiceState.value is VoiceUiState.RecordingAudio) {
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
            // Fallback to native SpeechRecognizer if microphone hardware rejected MediaRecorder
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
        recordingMeterJob?.cancel()
        recordingMeterJob = null
        val file = currentRecordingFile
        val durationMs = System.currentTimeMillis() - recordingStartMs

        val stoppedCleanly = runCatching {
            mediaRecorder?.stop()
        }.isSuccess
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null
        currentRecordingFile = null

        if (!stoppedCleanly || file == null || !file.exists() || durationMs < 400L || file.length() < 512L) {
            runCatching { file?.delete() }
            _voiceState.value = VoiceUiState.Error("پیام صوتی خیلی کوتاه بود؛ کمی بیشتر صحبت کن و دوباره ارسال کن.")
            return
        }

        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { file.readBytes() }.also { runCatching { file.delete() } }.getOrNull()
            }
            if (bytes == null || bytes.isEmpty()) {
                _voiceState.value = VoiceUiState.Error("فایل صوتی قابل خواندن نبود.")
            } else {
                _voiceState.value = VoiceUiState.AudioCaptured(bytes, "audio/mp4")
            }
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

    private fun startSpeechRecognizerDictation(preferOffline: Boolean) {
        if (!isDeviceSpeechRecognitionAvailable()) {
            _voiceState.value = VoiceUiState.Error(
                if (preferOffline) {
                    "سرویس تشخیص گفتار آفلاین روی این دستگاه نصب نیست. حالت «ضبط صوتی هوشمند» بدون نیاز به بسته آفلاین کار می‌کند."
                } else {
                    "سرویس تشخیص گفتار روی دستگاه فعال نیست."
                }
            )
            return
        }

        mainHandler.post {
            stopSpeechRecognizerInternal()
            stopAudioRecordingInternal(deleteFile = true)

            try {
                val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
                speechRecognizer = recognizer
                _voiceState.value = VoiceUiState.ListeningDictation("")

                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        _voiceState.value = VoiceUiState.ListeningDictation("")
                    }

                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}

                    override fun onError(error: Int) {
                        val msg = when (error) {
                            SpeechRecognizer.ERROR_AUDIO -> "مشکل در دریافت صدا از میکروفون"
                            SpeechRecognizer.ERROR_NO_MATCH -> "گفتار فارسی تشخیص داده نشد؛ از حالت ضبط صوتی هوشمند استفاده کن."
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "صدایی شنیده نشد"
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "دسترسی میکروفون داده نشده است"
                            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                                "بسته زبان فارسی آفلاین روی این دستگاه نصب نیست؛ حالت عادی ضبط صدا فارسی را دقیق می‌فهمد."
                            SpeechRecognizer.ERROR_NETWORK,
                            SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                                "برای تشخیص گفتار آنلاین اینترنت لازم است"
                            else -> "خطا در تشخیص گفتار محلی (کد $error)"
                        }
                        _voiceState.value = VoiceUiState.Error(msg)
                    }

                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val best = matches?.firstOrNull().orEmpty().trim()
                        _voiceState.value = if (best.isNotBlank()) {
                            VoiceUiState.DictationResult(best)
                        } else {
                            VoiceUiState.Error("متنی از صدا استخراج نشد.")
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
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
                _voiceState.value = VoiceUiState.Error("اجرای تشخیص گفتار محلی ناموفق بود.")
            }
        }
    }

    private fun stopSpeechRecognizerInternal() {
        mainHandler.post {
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
        _ttsState.value = TtsPlaybackState.Loading(messageId)

        ttsJob = scope.launch {
            try {
                val wavBytes = aiRouter.synthesizePersianSpeechWav(text)
                playWavBytes(wavBytes, messageId)
            } catch (e: CancellationException) {
                throw e
            } catch (cloudError: Exception) {
                Log.w(VOICE_TAG, "Gemini Persian TTS unavailable; trying on-device Persian TTS", cloudError)
                tryNativePersianTts(text, messageId, cloudError.localizedMessage)
            }
        }
    }

    fun stopSpeaking() {
        ttsJob?.cancel()
        ttsJob = null
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        runCatching { currentTtsFile?.delete() }
        currentTtsFile = null
        runCatching { nativeTts?.stop() }
        if (_ttsState.value !is TtsPlaybackState.Error) {
            _ttsState.value = TtsPlaybackState.Idle
        }
    }

    private suspend fun playWavBytes(wavBytes: ByteArray, messageId: Long) {
        val file = withContext(Dispatchers.IO) {
            val f = File(appContext.cacheDir, "zehnyar_tts_${System.currentTimeMillis()}.wav")
            f.writeBytes(wavBytes)
            f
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
                _ttsState.value = TtsPlaybackState.Idle
                runCatching { release() }
                mediaPlayer = null
                runCatching { file.delete() }
            }
            setOnErrorListener { mp, what, extra ->
                Log.e(VOICE_TAG, "MediaPlayer playback error: what=$what extra=$extra")
                _ttsState.value = TtsPlaybackState.Error("خطا در پخش فایل صوتی پاسخ.")
                runCatching { mp.release() }
                mediaPlayer = null
                runCatching { file.delete() }
                true
            }
            prepare()
            start()
        }
        mediaPlayer = player
        _ttsState.value = TtsPlaybackState.Speaking(messageId)
    }

    private fun tryNativePersianTts(text: String, messageId: Long, cloudReason: String?) {
        val existingTts = nativeTts
        if (existingTts == null) {
            nativeTts = TextToSpeech(appContext) { status ->
                mainHandler.post {
                    if (status == TextToSpeech.SUCCESS) {
                        val ttsEngine = nativeTts ?: return@post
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
                            dispatchNativeTts(ttsEngine, text, messageId)
                        } else {
                            _ttsState.value = TtsPlaybackState.Error(
                                "دستگاه صدای فارسی آفلاین ندارد و سرویس صوتی ابری نیز در دسترس نبود (${cloudReason ?: "عدم اتصال"})."
                            )
                        }
                    } else {
                        _ttsState.value = TtsPlaybackState.Error(
                            "موتور خوانش متن در دسترس نیست؛ لطفاً اتصال اینترنت را برای خوانش فارسی بررسی کن."
                        )
                    }
                }
            }
        } else if (nativeTtsReady) {
            if (nativeTtsHasPersian) {
                dispatchNativeTts(existingTts, text, messageId)
            } else {
                _ttsState.value = TtsPlaybackState.Error(
                    "برای خوانش متن فارسی روی این دستگاه اتصال اینترنت لازم است (بسته صوتی فارسی روی گوشی نصب نیست)."
                )
            }
        } else {
            _ttsState.value = TtsPlaybackState.Idle
        }
    }

    private fun dispatchNativeTts(ttsEngine: TextToSpeech, text: String, messageId: Long) {
        ttsEngine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                mainHandler.post { _ttsState.value = TtsPlaybackState.Speaking(messageId) }
            }

            override fun onDone(utteranceId: String?) {
                mainHandler.post { _ttsState.value = TtsPlaybackState.Idle }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                mainHandler.post {
                    _ttsState.value = TtsPlaybackState.Error("خوانش صوتی متن با خطا متوقف شد.")
                }
            }
        })
        ttsEngine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "zehnyar_tts_$messageId")
    }

    fun release() {
        stopVoiceInput()
        stopSpeaking()
        runCatching {
            nativeTts?.stop()
            nativeTts?.shutdown()
        }
        nativeTts = null
        nativeTtsReady = false
    }
}
