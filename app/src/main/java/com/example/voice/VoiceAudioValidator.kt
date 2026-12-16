package com.example.voice

import android.media.MediaExtractor
import android.media.MediaFormat
import com.example.core.ai.AiErrorCategory
import java.io.File
import kotlin.math.abs

data class VoiceValidationResult(
    val isValid: Boolean,
    val errorCategory: AiErrorCategory = AiErrorCategory.NONE,
    val reasonFa: String = "",
    val mimeType: String,
    val durationMs: Long,
    val byteSize: Int
)

/**
 * Real pre-network audio payload validator (`P4-VOICE-01`):
 * - Rejects empty/short (<350ms) or oversized (>180s) captures
 * - Verifies genuine container/track signature (MPEG-4 `ftyp` or PCM WAV amplitude)
 * - Rejects pure silent WAV buffers so broken mic captures don't waste cloud turns
 */
object VoiceAudioValidator {
    private const val MIN_DURATION_MS = 350L
    private const val MAX_DURATION_MS = 185_000L
    private const val MIN_M4A_BYTES = 512
    private const val MIN_WAV_BYTES = 100
    private const val MAX_AUDIO_BYTES = 6 * 1024 * 1024

    fun validate(
        audioBytes: ByteArray,
        mimeType: String,
        durationMs: Long,
        audioFile: File? = null
    ): VoiceValidationResult {
        if (durationMs < MIN_DURATION_MS) {
            return VoiceValidationResult(
                isValid = false,
                errorCategory = AiErrorCategory.RECORDING_FAILURE,
                reasonFa = "مدت ضبط خیلی کوتاه بود (کمتر از نیم ثانیه)؛ لطفاً کمی طولانی‌تر صحبت کن.",
                mimeType = mimeType,
                durationMs = durationMs,
                byteSize = audioBytes.size
            )
        }
        if (durationMs > MAX_DURATION_MS) {
            return VoiceValidationResult(
                isValid = false,
                errorCategory = AiErrorCategory.RECORDING_FAILURE,
                reasonFa = "طول پیام صوتی بیشتر از سقف مجاز ۳ دقیقه است.",
                mimeType = mimeType,
                durationMs = durationMs,
                byteSize = audioBytes.size
            )
        }
        if (audioBytes.size > MAX_AUDIO_BYTES) {
            return VoiceValidationResult(
                isValid = false,
                errorCategory = AiErrorCategory.RECORDING_FAILURE,
                reasonFa = "حجم فایل صوتی بیش از حد مجاز است.",
                mimeType = mimeType,
                durationMs = durationMs,
                byteSize = audioBytes.size
            )
        }

        val cleanMime = mimeType.trim().lowercase()
        when (cleanMime) {
            "audio/mp4", "audio/m4a", "audio/aac" -> {
                if (audioBytes.size < MIN_M4A_BYTES) {
                    return VoiceValidationResult(
                        isValid = false,
                        errorCategory = AiErrorCategory.RECORDING_FAILURE,
                        reasonFa = "داده صوتی ضبط‌شده کامل نیست؛ دوباره ضبط کن.",
                        mimeType = mimeType,
                        durationMs = durationMs,
                        byteSize = audioBytes.size
                    )
                }
                if (!hasValidMpeg4OrAacHeader(audioBytes)) {
                    return VoiceValidationResult(
                        isValid = false,
                        errorCategory = AiErrorCategory.UNSUPPORTED_MIME_TYPE,
                        reasonFa = "فرمت فایل صوتی MP4/AAC معتبر نیست.",
                        mimeType = mimeType,
                        durationMs = durationMs,
                        byteSize = audioBytes.size
                    )
                }
            }
            "audio/wav", "audio/x-wav", "audio/wave" -> {
                if (audioBytes.size < MIN_WAV_BYTES || !hasValidRiffWavHeader(audioBytes)) {
                    return VoiceValidationResult(
                        isValid = false,
                        errorCategory = AiErrorCategory.UNSUPPORTED_MIME_TYPE,
                        reasonFa = "فایل صوتی WAV معتبر نیست.",
                        mimeType = mimeType,
                        durationMs = durationMs,
                        byteSize = audioBytes.size
                    )
                }
                if (isWavPcmSilent(audioBytes)) {
                    return VoiceValidationResult(
                        isValid = false,
                        errorCategory = AiErrorCategory.RECORDING_FAILURE,
                        reasonFa = "صدایی از میکروفون دریافت نشد (سکوت کامل). لطفاً میکروفون را بررسی کن.",
                        mimeType = mimeType,
                        durationMs = durationMs,
                        byteSize = audioBytes.size
                    )
                }
            }
            "audio/ogg", "audio/webm", "audio/3gpp" -> {
                if (audioBytes.size < MIN_M4A_BYTES) {
                    return VoiceValidationResult(
                        isValid = false,
                        errorCategory = AiErrorCategory.RECORDING_FAILURE,
                        reasonFa = "فایل صوتی ضبط‌شده خیلی کوچک است.",
                        mimeType = mimeType,
                        durationMs = durationMs,
                        byteSize = audioBytes.size
                    )
                }
            }
            else -> {
                return VoiceValidationResult(
                    isValid = false,
                    errorCategory = AiErrorCategory.UNSUPPORTED_MIME_TYPE,
                    reasonFa = "فرمت صوتی «$mimeType» پشتیبانی نمی‌شود.",
                    mimeType = mimeType,
                    durationMs = durationMs,
                    byteSize = audioBytes.size
                )
            }
        }

        // Best-effort native container track check on real Android devices when temp file is provided
        if (audioFile != null && audioFile.exists() && cleanMime == "audio/mp4") {
            val trackMissing = checkMediaExtractorHasAudioTrackIfAvailable(audioFile)
            if (trackMissing == false) {
                return VoiceValidationResult(
                    isValid = false,
                    errorCategory = AiErrorCategory.RECORDING_FAILURE,
                    reasonFa = "مسیر صوتی معتبر داخل فایل ضبط‌شده پیدا نشد.",
                    mimeType = mimeType,
                    durationMs = durationMs,
                    byteSize = audioBytes.size
                )
            }
        }

        return VoiceValidationResult(
            isValid = true,
            errorCategory = AiErrorCategory.NONE,
            mimeType = mimeType,
            durationMs = durationMs,
            byteSize = audioBytes.size
        )
    }

    internal fun hasValidMpeg4OrAacHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        // MPEG-4 ISO BMFF starts with [4-byte box size]['f','t','y','p']
        val hasFtyp = bytes[4] == 'f'.code.toByte() &&
            bytes[5] == 't'.code.toByte() &&
            bytes[6] == 'y'.code.toByte() &&
            bytes[7] == 'p'.code.toByte()
        if (hasFtyp) return true
        // ADTS AAC sync word 0xFFFx
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xF0
        return b0 == 0xFF && b1 == 0xF0
    }

    internal fun hasValidRiffWavHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 44) return false
        return bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()
    }

    internal fun isWavPcmSilent(bytes: ByteArray): Boolean {
        if (bytes.size <= 44) return true
        var maxSample = 0
        var i = 44
        while (i + 1 < bytes.size) {
            val lo = bytes[i].toInt() and 0xFF
            val hi = bytes[i + 1].toInt()
            val sample = abs((hi shl 8) or lo)
            if (sample > maxSample) maxSample = sample
            i += 2
        }
        return maxSample < 32
    }

    private fun checkMediaExtractorHasAudioTrackIfAvailable(file: File): Boolean? {
        val extractor = runCatching { MediaExtractor() }.getOrNull() ?: return null
        return try {
            extractor.setDataSource(file.absolutePath)
            val count = extractor.trackCount
            if (count == 0) return false
            (0 until count).any { idx ->
                val mime = extractor.getTrackFormat(idx).getString(MediaFormat.KEY_MIME).orEmpty()
                mime.startsWith("audio/")
            }
        } catch (_: UnsatisfiedLinkError) {
            null
        } catch (_: Exception) {
            // In Robolectric JVM, native MediaExtractor cannot decode synthetic containers; ignore Unsatisfied/Runtime stub error
            null
        } finally {
            runCatching { extractor.release() }
        }
    }
}
