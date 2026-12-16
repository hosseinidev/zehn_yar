package com.example.core.ai

import android.util.Log
import com.example.core.data.prefs.AiProviderId
import com.google.firebase.ai.type.FinishReason
import com.google.firebase.ai.type.PromptBlockedException
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseStoppedException
import com.google.firebase.ai.type.ServerException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID

enum class AiErrorCategory(val labelFa: String) {
    NONE("بدون خطا"),
    MAX_TOKENS("اتمام بودجه تولید خروجی مدل"),
    SAFETY("مسدودسازی ایمنی محتوا"),
    RECITATION("مسدودسازی به دلیل شباهت متنی"),
    MALFORMED_RESPONSE("پاسخ ناقص یا مخدوش مدل"),
    MALFORMED_FUNCTION_CALL("فراخوانی ابزار نامعتبر از سوی مدل"),
    UNEXPECTED_TOOL_CALL("فراخوانی ابزار غیرمنتظره از سوی مدل"),
    PROMPT_BLOCKED("مسدودشدن درخواست پیش از تولید پاسخ"),
    RESPONSE_STOPPED("توقف تولید پاسخ توسط مدل"),
    REQUEST_TIMEOUT("اتمام مهلت پاسخ‌گویی"),
    QUOTA_EXCEEDED("اتمام سهمیه یا محدودیت نرخ درخواست"),
    NETWORK_FAILURE("خطای اتصال شبکه یا اینترنت"),
    AUTH_FAILURE("خطای احراز هویت یا کلید API"),
    APP_CHECK_FAILURE("خطای تأیید امنیتی App Check"),
    INVALID_MODEL("مدل نامعتبر یا در دسترس نیست"),
    UNSUPPORTED_MODALITY("عدم پشتیبانی مدل از نوع ورودی (مثل صوت)"),
    UNSUPPORTED_MIME_TYPE("فرمت فایل یا MIME Type پشتیبانی نمی‌شود"),
    INVALID_JSON("ساختار JSON پاسخ نامعتبر است"),
    EMPTY_RESPONSE("پاسخ خالی از مدل دریافت شد"),
    INVALID_RESPONSE_SCHEMA("فیلدها یا نوع داده در پاسخ مدل نامعتبر است"),
    RECORDING_FAILURE("خطا در ضبط یا اعتبارسنجی فایل صوتی"),
    CANCELLED("درخواست توسط کاربر یا چرخه برنامه لغو شد"),
    OTHER("خطای نامشخص سرویس هوش مصنوعی")
}

data class AiDiagnosticMetadata(
    val requestId: String = UUID.randomUUID().toString().take(12),
    val providerId: AiProviderId,
    val modelId: String,
    val audioDurationMs: Long? = null,
    val audioBytes: Int? = null,
    val mimeType: String? = null,
    val processingStage: String,
    val latencyMs: Long = 0L,
    val finishReason: String? = null,
    val errorCategory: AiErrorCategory = AiErrorCategory.NONE,
    val timestampUtc: Long = System.currentTimeMillis()
)

object AiDiagnosticsRecorder {
    private const val TAG = "ZehnYarAiDiag"
    private const val MAX_ENTRIES = 40
    private val lock = Any()
    private val ringBuffer = ArrayDeque<AiDiagnosticMetadata>(MAX_ENTRIES)

    fun record(meta: AiDiagnosticMetadata) {
        synchronized(lock) {
            if (ringBuffer.size >= MAX_ENTRIES) {
                ringBuffer.removeFirst()
            }
            ringBuffer.addLast(meta)
        }
        // Strictly sanitized diagnostic fields ONLY: never log prompts, transcripts, audio bytes, titles, or keys.
        Log.d(
            TAG,
            "req=${meta.requestId} provider=${meta.providerId.name} model=${meta.modelId} " +
                "stage=${meta.processingStage} latencyMs=${meta.latencyMs} " +
                "audioDurMs=${meta.audioDurationMs ?: -1} audioBytes=${meta.audioBytes ?: -1} " +
                "mime=${meta.mimeType ?: "-"} finishReason=${meta.finishReason ?: "-"} " +
                "err=${meta.errorCategory.name}"
        )
    }

    fun recent(): List<AiDiagnosticMetadata> = synchronized(lock) { ringBuffer.toList() }

    fun clear() = synchronized(lock) { ringBuffer.clear() }
}

data class ClassifiedAiError(
    val category: AiErrorCategory,
    val finishReasonName: String? = null,
    val retryable: Boolean,
    val friendlyMessageFa: String
)

object AiErrorClassifier {

    fun classifyThrowable(e: Throwable, isAudioInput: Boolean = false): ClassifiedAiError {
        if (e is TimeoutCancellationException) {
            return ClassifiedAiError(
                category = AiErrorCategory.REQUEST_TIMEOUT,
                retryable = true,
                friendlyMessageFa = friendlyMessageFa(AiErrorCategory.REQUEST_TIMEOUT, e.message, isAudioInput)
            )
        }
        if (e is CancellationException) {
            return ClassifiedAiError(
                category = AiErrorCategory.CANCELLED,
                retryable = false,
                friendlyMessageFa = friendlyMessageFa(AiErrorCategory.CANCELLED, e.message, isAudioInput)
            )
        }
        if (e is PromptBlockedException) {
            val blockReason = runCatching { e.response?.promptFeedback?.blockReason?.toString() }.getOrNull()
            return ClassifiedAiError(
                category = AiErrorCategory.PROMPT_BLOCKED,
                finishReasonName = blockReason,
                retryable = false,
                friendlyMessageFa = friendlyMessageFa(AiErrorCategory.PROMPT_BLOCKED, blockReason ?: e.message, isAudioInput)
            )
        }
        if (e is ResponseStoppedException) {
            val finishReasonObj = runCatching { e.response?.candidates?.firstOrNull()?.finishReason }.getOrNull()
            val finishName = finishReasonObj?.toString()?.uppercase()
            val category = mapFinishReason(finishReasonObj, finishName)
            return ClassifiedAiError(
                category = category,
                finishReasonName = finishName ?: "STOPPED",
                retryable = isRetryableCategory(category),
                friendlyMessageFa = friendlyMessageFa(category, finishName ?: e.message, isAudioInput)
            )
        }
        if (e is RequestTimeoutException || e is SocketTimeoutException) {
            return ClassifiedAiError(
                category = AiErrorCategory.REQUEST_TIMEOUT,
                retryable = true,
                friendlyMessageFa = friendlyMessageFa(AiErrorCategory.REQUEST_TIMEOUT, e.message, isAudioInput)
            )
        }
        if (e is QuotaExceededException) {
            return ClassifiedAiError(
                category = AiErrorCategory.QUOTA_EXCEEDED,
                retryable = true,
                friendlyMessageFa = friendlyMessageFa(AiErrorCategory.QUOTA_EXCEEDED, e.message, isAudioInput)
            )
        }
        if (e is UnknownHostException || e is IOException) {
            return ClassifiedAiError(
                category = AiErrorCategory.NETWORK_FAILURE,
                retryable = true,
                friendlyMessageFa = friendlyMessageFa(AiErrorCategory.NETWORK_FAILURE, e.message, isAudioInput)
            )
        }
        if (e is ServerException) {
            val cat = classifyRawText(e.message)
            return ClassifiedAiError(
                category = cat,
                retryable = isRetryableCategory(cat),
                friendlyMessageFa = friendlyMessageFa(cat, e.message, isAudioInput)
            )
        }
        val cat = classifyRawText(e.message)
        return ClassifiedAiError(
            category = cat,
            retryable = isRetryableCategory(cat),
            friendlyMessageFa = friendlyMessageFa(cat, e.message, isAudioInput)
        )
    }

    fun mapFinishReason(finishReason: FinishReason?, rawName: String? = finishReason?.toString()): AiErrorCategory {
        val normalized = rawName.orEmpty().trim().uppercase()
        return when {
            finishReason == FinishReason.MAX_TOKENS || "MAX_TOKENS" in normalized -> AiErrorCategory.MAX_TOKENS
            finishReason == FinishReason.SAFETY || "SAFETY" in normalized -> AiErrorCategory.SAFETY
            finishReason == FinishReason.RECITATION || "RECITATION" in normalized -> AiErrorCategory.RECITATION
            finishReason == FinishReason.MALFORMED_FUNCTION_CALL || "MALFORMED_FUNCTION_CALL" in normalized ->
                AiErrorCategory.MALFORMED_FUNCTION_CALL
            finishReason == FinishReason.UNEXPECTED_TOOL_CALL || "UNEXPECTED_TOOL_CALL" in normalized ->
                AiErrorCategory.UNEXPECTED_TOOL_CALL
            "MALFORMED" in normalized -> AiErrorCategory.MALFORMED_RESPONSE
            "OTHER" in normalized -> AiErrorCategory.RESPONSE_STOPPED
            normalized.isNotBlank() -> AiErrorCategory.RESPONSE_STOPPED
            else -> AiErrorCategory.RESPONSE_STOPPED
        }
    }

    fun classifyHttpStatus(httpCode: Int, body: String): AiErrorCategory {
        val bodyCategory = classifyRawText(body)
        return when (httpCode) {
            400 -> when (bodyCategory) {
                AiErrorCategory.AUTH_FAILURE,
                AiErrorCategory.APP_CHECK_FAILURE,
                AiErrorCategory.INVALID_MODEL,
                AiErrorCategory.UNSUPPORTED_MODALITY,
                AiErrorCategory.UNSUPPORTED_MIME_TYPE -> bodyCategory
                else -> if ("thinking" in body.lowercase() || "schema" in body.lowercase() || "parameter" in body.lowercase()) {
                    AiErrorCategory.INVALID_RESPONSE_SCHEMA
                } else {
                    AiErrorCategory.INVALID_MODEL
                }
            }
            401, 403 -> if (bodyCategory == AiErrorCategory.APP_CHECK_FAILURE) {
                AiErrorCategory.APP_CHECK_FAILURE
            } else {
                AiErrorCategory.AUTH_FAILURE
            }
            404 -> AiErrorCategory.INVALID_MODEL
            408, 504 -> AiErrorCategory.REQUEST_TIMEOUT
            429 -> AiErrorCategory.QUOTA_EXCEEDED
            500, 502, 503 -> if (bodyCategory != AiErrorCategory.OTHER) bodyCategory else AiErrorCategory.NETWORK_FAILURE
            else -> bodyCategory
        }
    }

    fun classifyRawText(raw: String?): AiErrorCategory {
        val lower = raw.orEmpty().trim().lowercase()
        return when {
            lower.isBlank() -> AiErrorCategory.EMPTY_RESPONSE
            "app check" in lower || "appcheck" in lower || "attestation" in lower -> AiErrorCategory.APP_CHECK_FAILURE
            "max_tokens" in lower || "max tokens" in lower || "max_output_tokens" in lower -> AiErrorCategory.MAX_TOKENS
            "malformed_function_call" in lower -> AiErrorCategory.MALFORMED_FUNCTION_CALL
            "unexpected_tool_call" in lower -> AiErrorCategory.UNEXPECTED_TOOL_CALL
            "safety" in lower -> AiErrorCategory.SAFETY
            "recitation" in lower -> AiErrorCategory.RECITATION
            "promptblocked" in lower || "prompt blocked" in lower -> AiErrorCategory.PROMPT_BLOCKED
            "malformed" in lower -> AiErrorCategory.MALFORMED_RESPONSE
            "unsupported modality" in lower || "does not support audio" in lower || "audio is not supported" in lower ->
                AiErrorCategory.UNSUPPORTED_MODALITY
            "mime" in lower && ("unsupported" in lower || "invalid" in lower) -> AiErrorCategory.UNSUPPORTED_MIME_TYPE
            ("model" in lower || "404" in lower) && ("not found" in lower || "does not exist" in lower || "not available" in lower) ->
                AiErrorCategory.INVALID_MODEL
            "model not found" in lower || "unknown model" in lower || "invalid model" in lower ||
                "is not found for api version" in lower || "publisher model" in lower -> AiErrorCategory.INVALID_MODEL
            "api key" in lower || "unauthorized" in lower || "401" in lower || "403" in lower || "permission_denied" in lower ->
                AiErrorCategory.AUTH_FAILURE
            "429" in lower || "quota" in lower || "rate limit" in lower || "resource_exhausted" in lower ->
                AiErrorCategory.QUOTA_EXCEEDED
            "timeout" in lower || "timed out" in lower || "deadline exceeded" in lower || "504" in lower ->
                AiErrorCategory.REQUEST_TIMEOUT
            "unable to resolve host" in lower || "failed to connect" in lower || "socket" in lower ||
                "network" in lower || "connection reset" in lower -> AiErrorCategory.NETWORK_FAILURE
            "invalid json" in lower || "jsonobject" in lower || "end of input" in lower -> AiErrorCategory.INVALID_JSON
            "schema" in lower -> AiErrorCategory.INVALID_RESPONSE_SCHEMA
            "empty" in lower -> AiErrorCategory.EMPTY_RESPONSE
            "responsestopped" in lower || "content generation stopped" in lower -> AiErrorCategory.RESPONSE_STOPPED
            else -> AiErrorCategory.OTHER
        }
    }

    fun isRetryableCategory(category: AiErrorCategory): Boolean = when (category) {
        AiErrorCategory.REQUEST_TIMEOUT,
        AiErrorCategory.QUOTA_EXCEEDED,
        AiErrorCategory.NETWORK_FAILURE,
        AiErrorCategory.MAX_TOKENS,
        AiErrorCategory.EMPTY_RESPONSE,
        AiErrorCategory.MALFORMED_RESPONSE,
        AiErrorCategory.MALFORMED_FUNCTION_CALL,
        AiErrorCategory.UNEXPECTED_TOOL_CALL,
        AiErrorCategory.INVALID_JSON,
        AiErrorCategory.INVALID_RESPONSE_SCHEMA,
        AiErrorCategory.RESPONSE_STOPPED,
        AiErrorCategory.OTHER -> true

        AiErrorCategory.NONE,
        AiErrorCategory.SAFETY,
        AiErrorCategory.RECITATION,
        AiErrorCategory.PROMPT_BLOCKED,
        AiErrorCategory.AUTH_FAILURE,
        AiErrorCategory.APP_CHECK_FAILURE,
        AiErrorCategory.INVALID_MODEL,
        AiErrorCategory.UNSUPPORTED_MODALITY,
        AiErrorCategory.UNSUPPORTED_MIME_TYPE,
        AiErrorCategory.RECORDING_FAILURE,
        AiErrorCategory.CANCELLED -> false
    }

    /**
     * Categories that justify switching to an alternate candidate model (e.g. 4 <-> 3.5)
     * when auto-failover is enabled, without ever bypassing auth/app-check/safety/cancellation.
     */
    fun isModelFailoverEligibleCategory(category: AiErrorCategory): Boolean =
        isRetryableCategory(category) ||
            category == AiErrorCategory.INVALID_MODEL ||
            category == AiErrorCategory.UNSUPPORTED_MODALITY

    fun friendlyMessageFa(
        category: AiErrorCategory,
        rawDetail: String? = null,
        isAudioInput: Boolean = false
    ): String = when (category) {
        AiErrorCategory.NONE -> ""
        AiErrorCategory.MAX_TOKENS ->
            "بودجه تولید پاسخ مدل تمام شد و خروجی کامل دریافت نشد. می‌توانی دوباره تلاش کنی یا مدل دیگری را امتحان کنی."
        AiErrorCategory.SAFETY, AiErrorCategory.PROMPT_BLOCKED ->
            "درخواست به دلیل فیلترهای ایمنی سرویس هوش مصنوعی مسدود شد و قابل پردازش نبود."
        AiErrorCategory.RECITATION ->
            "پاسخ مدل به دلیل محدودیت تکرار متن متوقف شد. لطفاً عبارت را کمی متفاوت ارسال کن."
        AiErrorCategory.MALFORMED_RESPONSE, AiErrorCategory.MALFORMED_FUNCTION_CALL, AiErrorCategory.UNEXPECTED_TOOL_CALL ->
            "مدل در ساخت دستور ساختاریافته دچار خطا شد. لطفاً دوباره تلاش کن."
        AiErrorCategory.RESPONSE_STOPPED ->
            if (isAudioInput) {
                "پردازش صوتی توسط مدل پیش از تکمیل متوقف شد؛ پیام صوتیت حفظ شده و می‌توانی دوباره تلاش کنی."
            } else {
                "تولید پاسخ مدل پیش از تکمیل متوقف شد؛ لطفاً دوباره تلاش کن."
            }
        AiErrorCategory.REQUEST_TIMEOUT ->
            "پاسخ‌گویی سرویس هوش مصنوعی بیش از حد معمول طول کشید (پایان زمان پاسخ‌گویی). دوباره تلاش کن."
        AiErrorCategory.QUOTA_EXCEEDED ->
            "سهمیه موقت این مدل تکمیل شده است؛ مدل پشتیبان را امتحان کن یا کمی بعد دوباره تلاش کن."
        AiErrorCategory.NETWORK_FAILURE ->
            "اتصال اینترنت ناپایدار یا قطع است؛ لطفاً شبکه را بررسی کن."
        AiErrorCategory.AUTH_FAILURE ->
            "کلید API یا مجوز دسترسی این ارائه‌دهنده معتبر نیست."
        AiErrorCategory.APP_CHECK_FAILURE ->
            "تأیید امنیتی App Check برای سرویس ابری برقرار نشد؛ تنظیمات امنیتی برنامه یا ارائه‌دهنده جایگزین را بررسی کن."
        AiErrorCategory.INVALID_MODEL ->
            "مدل انتخاب‌شده در این ارائه‌دهنده یافت نشد یا قابل دسترس نیست."
        AiErrorCategory.UNSUPPORTED_MODALITY ->
            "مدل انتخاب‌شده از ورودی صوتی پشتیبانی نمی‌کند؛ مدل دیگری انتخاب کن یا از «دیکته آفلاین» استفاده کن."
        AiErrorCategory.UNSUPPORTED_MIME_TYPE ->
            "فرمت فایل صوتی ارسالی با این سرویس سازگار نبود."
        AiErrorCategory.INVALID_JSON ->
            "پاسخ مدل ساختار JSON معتبر نداشت و برای جلوگیری از ثبت اشتباه اجرا نشد."
        AiErrorCategory.EMPTY_RESPONSE ->
            "پاسخ خالی از مدل دریافت شد؛ لطفاً دوباره تلاش کن."
        AiErrorCategory.INVALID_RESPONSE_SCHEMA ->
            "ساختار داده‌های بازگشتی یا پارامترهای ارسال‌شده برای این مدل ناسازگار بود."
        AiErrorCategory.RECORDING_FAILURE ->
            "ضبط یا خواندن فایل صوتی با خطا مواجه شد؛ لطفاً دوباره ضبط کن."
        AiErrorCategory.CANCELLED ->
            "پردازش درخواست لغو شد."
        AiErrorCategory.OTHER -> {
            val clean = rawDetail.orEmpty().trim()
            if (clean.any { it in '\u0600'..'\u06FF' }) {
                clean
            } else if (isAudioInput) {
                "پردازش پیام صوتی با سرویس ابری ناموفق بود؛ فایل صوتی یا متن آماده برای تلاش مجدد نگه داشته شد."
            } else {
                "ارتباط با سرویس هوش مصنوعی با خطا مواجه شد."
            }
        }
    }
}
