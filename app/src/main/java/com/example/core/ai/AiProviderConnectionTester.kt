package com.example.core.ai

import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import kotlinx.coroutines.CancellationException

enum class DiagnosticCheckStep(val titleFa: String) {
    LOCAL_CONFIG_VALIDITY("۱. اعتبارسنجی تنظیمات محلی"),
    ENDPOINT_CONNECTIVITY("۲. اتصال شبکه و آدرس سرویس"),
    AUTH_API_KEY("۳. احراز هویت / کلید API"),
    MODEL_AVAILABILITY("۴. موجود بودن و اعتبار مدل"),
    SHORT_TEXT_REPLY("۵. پاسخ متنی کوتاه"),
    VALID_STRUCTURED_JSON("۶. خروجی JSON ساختاریافته"),
    SAMPLE_PERSIAN_COMMAND("۷. تست نمونه دستور فارسی (بدون ذخیره در دیتابیس)"),
    AUDIO_MODALITY_SUPPORT("۸. بررسی پشتیبانی ورودی صوتی")
}

enum class DiagnosticOverallStatus(val labelFa: String, val isHealthy: Boolean) {
    CONNECTED_SUCCESS("اتصال موفق", true),
    MODEL_USABLE("مدل قابل استفاده", true),
    MODEL_UNAVAILABLE("مدل در دسترس نیست", false),
    INVALID_KEY("کلید نامعتبر", false),
    QUOTA_EXCEEDED("سهمیه تمام شده", false),
    NO_AUDIO_SUPPORT("مدل فاقد پشتیبانی صوتی", true),
    INCOMPATIBLE_SETTINGS("تنظیمات ناسازگار", false),
    AUTH_ERROR("خطای احراز هویت", false),
    APP_CHECK_ERROR("خطای App Check", false),
    NETWORK_ERROR("خطای شبکه", false)
}

data class DiagnosticStepResult(
    val step: DiagnosticCheckStep,
    val passed: Boolean,
    val skipped: Boolean = false,
    val detailFa: String
)

data class ProviderDiagnosticReport(
    val providerId: AiProviderId,
    val requestedModelId: String,
    val actualResponderModelId: String?,
    val overallStatus: DiagnosticOverallStatus,
    val steps: List<DiagnosticStepResult>,
    val latencyMs: Long,
    val summaryFa: String
)

/**
 * Non-mutating end-to-end provider & model tester (`P4-AI-03`).
 * Zero tasks, reminders, or notes are ever written to Room during diagnostics.
 */
object AiProviderConnectionTester {

    suspend fun runDiagnosticTest(
        providerId: AiProviderId,
        prefs: UserPreferences,
        isNetworkOnline: Boolean = true,
        ignoreDisabledToggle: Boolean = false,
        customProviderInvoker: (suspend (AiTurnRequest) -> AiProviderResult)? = null
    ): ProviderDiagnosticReport {
        val startMs = System.currentTimeMillis()
        val steps = mutableListOf<DiagnosticStepResult>()

        val requestedModelId = modelForProvider(providerId, prefs)
        val caps = AiModelCapabilityRegistry.resolve(providerId, requestedModelId)
        val configIssues = validateLocalConfig(providerId, prefs, caps, ignoreDisabledToggle)

        // Step 1: Local config validity
        if (configIssues.isNotEmpty()) {
            val issueText = configIssues.joinToString("؛ ")
            steps += DiagnosticStepResult(
                step = DiagnosticCheckStep.LOCAL_CONFIG_VALIDITY,
                passed = false,
                detailFa = issueText
            )
            val status = when {
                "کلید" in issueText -> DiagnosticOverallStatus.INVALID_KEY
                else -> DiagnosticOverallStatus.INCOMPATIBLE_SETTINGS
            }
            return ProviderDiagnosticReport(
                providerId = providerId,
                requestedModelId = requestedModelId,
                actualResponderModelId = null,
                overallStatus = status,
                steps = steps,
                latencyMs = System.currentTimeMillis() - startMs,
                summaryFa = "${status.labelFa}: $issueText"
            )
        }
        steps += DiagnosticStepResult(
            step = DiagnosticCheckStep.LOCAL_CONFIG_VALIDITY,
            passed = true,
            detailFa = "تنظیمات محلی معتبر است."
        )

        // Step 2: Endpoint connectivity
        val needsInternet = providerId != AiProviderId.OFFLINE_NLP &&
            !(providerId == AiProviderId.LOCAL_OLLAMA && isLoopbackOrLan(prefs.localOllamaUrl))
        if (needsInternet && !isNetworkOnline) {
            steps += DiagnosticStepResult(
                step = DiagnosticCheckStep.ENDPOINT_CONNECTIVITY,
                passed = false,
                detailFa = "اتصال اینترنت دستگاه برقرار نیست."
            )
            return ProviderDiagnosticReport(
                providerId = providerId,
                requestedModelId = requestedModelId,
                actualResponderModelId = null,
                overallStatus = DiagnosticOverallStatus.NETWORK_ERROR,
                steps = steps,
                latencyMs = System.currentTimeMillis() - startMs,
                summaryFa = "خطای شبکه: اتصال اینترنت قطع است."
            )
        }
        steps += DiagnosticStepResult(
            step = DiagnosticCheckStep.ENDPOINT_CONNECTIVITY,
            passed = true,
            detailFa = "آدرس سرویس و وضعیت شبکه آماده است."
        )

        // Step 3: Auth / API Key check
        if (caps.requiresApiKey) {
            val key = apiKeyForProvider(providerId, prefs)
            if (key.isBlank()) {
                steps += DiagnosticStepResult(
                    step = DiagnosticCheckStep.AUTH_API_KEY,
                    passed = false,
                    detailFa = "کلید API وارد نشده است."
                )
                return ProviderDiagnosticReport(
                    providerId = providerId,
                    requestedModelId = requestedModelId,
                    actualResponderModelId = null,
                    overallStatus = DiagnosticOverallStatus.INVALID_KEY,
                    steps = steps,
                    latencyMs = System.currentTimeMillis() - startMs,
                    summaryFa = "کلید نامعتبر: کلید API برای این ارائه‌دهنده خالی است."
                )
            }
            steps += DiagnosticStepResult(
                step = DiagnosticCheckStep.AUTH_API_KEY,
                passed = true,
                detailFa = "کلید رمزنگاری‌شده در مخزن امن موجود است (صحت آن با سرور بررسی می‌شود)."
            )
        } else {
            steps += DiagnosticStepResult(
                step = DiagnosticCheckStep.AUTH_API_KEY,
                passed = true,
                detailFa = "نیاز به کلید API شخصی ندارد."
            )
        }

        // Step 4: Model availability
        if (!caps.availableForCurrentProvider || !caps.supportsText) {
            steps += DiagnosticStepResult(
                step = DiagnosticCheckStep.MODEL_AVAILABILITY,
                passed = false,
                detailFa = "مدل «$requestedModelId» با این ارائه‌دهنده سازگار نیست."
            )
            return ProviderDiagnosticReport(
                providerId = providerId,
                requestedModelId = requestedModelId,
                actualResponderModelId = null,
                overallStatus = DiagnosticOverallStatus.MODEL_UNAVAILABLE,
                steps = steps,
                latencyMs = System.currentTimeMillis() - startMs,
                summaryFa = "مدل در دسترس نیست: $requestedModelId"
            )
        }
        steps += DiagnosticStepResult(
            step = DiagnosticCheckStep.MODEL_AVAILABILITY,
            passed = true,
            detailFa = "مدل «$requestedModelId» با این ارائه‌دهنده سازگار است."
        )

        // Steps 5, 6, 7: Live non-mutating roundtrip test (no failover during diagnostic so exact model is verified!)
        val sampleUserCmd = "فردا ساعت ۸ یادم بنداز آب بخورم"
        val diagRequest = AiTurnRequest(
            userMessage = sampleUserCmd,
            systemInstruction = AssistantPromptBuilder.buildSystemInstruction(prefs),
            promptWithContext = "پیام آزمایشی کاربر (بدون ذخیره در دیتابیس، فقط ابزار مناسب را در JSON برگردان):\n\"$sampleUserCmd\"",
            preferredModelId = requestedModelId,
            timeZoneId = prefs.timeZoneId,
            autoFailoverEnabled = false,
            requireAudioInput = false,
            contextBudgetMode = ContextBudgetMode.DIAGNOSTIC,
            requireStructuredAction = true
        )

        val result = try {
            customProviderInvoker?.invoke(diagRequest)
                ?: defaultProviderInstance(providerId, prefs).generateStructuredReply(diagRequest)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val classified = AiErrorClassifier.classifyThrowable(e)
            AiProviderResult.Failure(
                providerId = providerId,
                modelId = requestedModelId,
                message = classified.friendlyMessageFa,
                isTransient = classified.retryable,
                latencyMs = System.currentTimeMillis() - startMs,
                errorCategory = classified.category
            )
        }

        when (result) {
            is AiProviderResult.Failure -> {
                val mappedStatus = mapErrorCategoryToOverall(result.errorCategory)
                steps += DiagnosticStepResult(
                    step = DiagnosticCheckStep.SHORT_TEXT_REPLY,
                    passed = false,
                    detailFa = result.message
                )
                steps += DiagnosticStepResult(
                    step = DiagnosticCheckStep.VALID_STRUCTURED_JSON,
                    passed = false,
                    skipped = true,
                    detailFa = "به دلیل خطا در مرحله قبل بررسی نشد."
                )
                steps += DiagnosticStepResult(
                    step = DiagnosticCheckStep.SAMPLE_PERSIAN_COMMAND,
                    passed = false,
                    skipped = true,
                    detailFa = "به دلیل خطا در مرحله قبل بررسی نشد."
                )
                steps += audioCapabilityStep(caps)
                return ProviderDiagnosticReport(
                    providerId = providerId,
                    requestedModelId = requestedModelId,
                    actualResponderModelId = null,
                    overallStatus = mappedStatus,
                    steps = steps,
                    latencyMs = System.currentTimeMillis() - startMs,
                    summaryFa = "${mappedStatus.labelFa}: ${result.message}"
                )
            }

            is AiProviderResult.Success -> {
                val replyOk = result.structured.assistantReplyFa.isNotBlank()
                steps += DiagnosticStepResult(
                    step = DiagnosticCheckStep.SHORT_TEXT_REPLY,
                    passed = replyOk,
                    detailFa = if (replyOk) "پاسخ متنی فارسی دریافت شد (${result.latencyMs}ms)." else "پاسخ متنی خالی بود."
                )

                val validJson = result.rawOutputLength > 0
                steps += DiagnosticStepResult(
                    step = DiagnosticCheckStep.VALID_STRUCTURED_JSON,
                    passed = validJson,
                    detailFa = if (validJson) "ساختار JSON معتبر دریافت و تحلیل شد." else "خروجی JSON معتبر نبود."
                )

                val hasTaskOrReminderCall = result.structured.toolCalls.any {
                    it.toolName == "create_task" || it.toolName == "create_reminder"
                }
                steps += DiagnosticStepResult(
                    step = DiagnosticCheckStep.SAMPLE_PERSIAN_COMMAND,
                    passed = hasTaskOrReminderCall,
                    detailFa = if (hasTaskOrReminderCall) {
                        "دستور فارسی نمونه با موفقیت به اقدام ساختاریافته تبدیل شد (بدون تغییر دیتابیس)."
                    } else {
                        "مدل پاسخ داد اما ابزار ایجاد کار/یادآوری در تست نمونه تولید نشد."
                    }
                )

                steps += audioCapabilityStep(caps)

                val overall = when {
                    !replyOk || !validJson -> DiagnosticOverallStatus.INCOMPATIBLE_SETTINGS
                    !caps.supportsAudioInput -> DiagnosticOverallStatus.NO_AUDIO_SUPPORT
                    hasTaskOrReminderCall -> DiagnosticOverallStatus.CONNECTED_SUCCESS
                    else -> DiagnosticOverallStatus.MODEL_USABLE
                }

                return ProviderDiagnosticReport(
                    providerId = providerId,
                    requestedModelId = requestedModelId,
                    actualResponderModelId = result.actualResponderModelId,
                    overallStatus = overall,
                    steps = steps,
                    latencyMs = System.currentTimeMillis() - startMs,
                    summaryFa = if (overall == DiagnosticOverallStatus.NO_AUDIO_SUPPORT) {
                        "اتصال موفق (فقط متنی؛ مدل فاقد پشتیبانی صوتی)"
                    } else {
                        "${overall.labelFa} — پاسخ از ${result.actualResponderModelId} (${result.latencyMs} میلی‌ثانیه)"
                    }
                )
            }
        }
    }

    private fun audioCapabilityStep(caps: ModelCapabilities): DiagnosticStepResult =
        if (caps.supportsAudioInput) {
            DiagnosticStepResult(
                step = DiagnosticCheckStep.AUDIO_MODALITY_SUPPORT,
                passed = true,
                detailFa = "این مدل از دریافت مستقیم پیام صوتی پشتیبانی می‌کند."
            )
        } else {
            DiagnosticStepResult(
                step = DiagnosticCheckStep.AUDIO_MODALITY_SUPPORT,
                passed = false,
                detailFa = "مدل فاقد پشتیبانی صوتی است (فقط متن؛ برای صوت از دیکته آفلاین یا مدل صوتی استفاده شود)."
            )
        }

    private fun mapErrorCategoryToOverall(category: AiErrorCategory): DiagnosticOverallStatus = when (category) {
        AiErrorCategory.AUTH_FAILURE -> DiagnosticOverallStatus.INVALID_KEY
        AiErrorCategory.APP_CHECK_FAILURE -> DiagnosticOverallStatus.APP_CHECK_ERROR
        AiErrorCategory.QUOTA_EXCEEDED -> DiagnosticOverallStatus.QUOTA_EXCEEDED
        AiErrorCategory.INVALID_MODEL -> DiagnosticOverallStatus.MODEL_UNAVAILABLE
        AiErrorCategory.UNSUPPORTED_MODALITY -> DiagnosticOverallStatus.NO_AUDIO_SUPPORT
        AiErrorCategory.NETWORK_FAILURE, AiErrorCategory.REQUEST_TIMEOUT -> DiagnosticOverallStatus.NETWORK_ERROR
        AiErrorCategory.INVALID_RESPONSE_SCHEMA, AiErrorCategory.INVALID_JSON,
        AiErrorCategory.MALFORMED_RESPONSE, AiErrorCategory.MALFORMED_FUNCTION_CALL -> DiagnosticOverallStatus.INCOMPATIBLE_SETTINGS
        else -> DiagnosticOverallStatus.NETWORK_ERROR
    }

    private fun validateLocalConfig(
        providerId: AiProviderId,
        prefs: UserPreferences,
        caps: ModelCapabilities,
        ignoreDisabledToggle: Boolean = false
    ): List<String> = buildList {
        when (providerId) {
            AiProviderId.GEMINI_DIRECT -> {
                if (!ignoreDisabledToggle && !prefs.geminiDirectEnabled) add("ارائه‌دهنده جمینای مستقیم غیرفعال است.")
                if (prefs.geminiDirectApiKey.isBlank()) add("کلید API جمینای مستقیم وارد نشده است.")
                if (prefs.geminiDirectModelId.isBlank()) add("نام مدل جمینای مستقیم خالی است.")
            }
            AiProviderId.FIREBASE_GEMINI -> {
                if (!ignoreDisabledToggle && !prefs.firebaseGeminiEnabled) add("جمینای داخلی اپ غیرفعال است.")
                if (prefs.firebaseModelId.isBlank()) add("نام مدل جمینای داخلی انتخاب نشده است.")
            }
            AiProviderId.OPENROUTER -> {
                if (!ignoreDisabledToggle && !prefs.openRouterEnabled) add("ارائه‌دهنده OpenRouter غیرفعال است.")
                if (prefs.openRouterApiKey.isBlank()) add("کلید API برای OpenRouter وارد نشده است.")
                if (prefs.openRouterModelId.isBlank()) add("شناسه مدل OpenRouter خالی است.")
            }
            AiProviderId.NVIDIA_NIM -> {
                if (!ignoreDisabledToggle && !prefs.nvidiaEnabled) add("ارائه‌دهنده NVIDIA NIM غیرفعال است.")
                if (prefs.nvidiaApiKey.isBlank()) add("کلید API برای NVIDIA NIM وارد نشده است.")
                if (prefs.nvidiaModelId.isBlank()) add("نام مدل NVIDIA NIM خالی است.")
            }
            AiProviderId.LOCAL_OLLAMA -> {
                if (!ignoreDisabledToggle && !prefs.localOllamaEnabled) add("سرور محلی Ollama غیرفعال است.")
                if (!AiEndpointValidator.isAllowedEndpointUrl(prefs.localOllamaUrl)) {
                    add("آدرس سرور محلی باید با https:// یا آدرس شبکه محلی مجاز شروع شود.")
                }
                if (prefs.localOllamaModelId.isBlank()) add("نام مدل سرور محلی خالی است.")
            }
            AiProviderId.OFFLINE_NLP -> Unit
        }
        if (!caps.availableForCurrentProvider && isEmpty()) {
            add("مدل انتخاب‌شده با ساختار ارائه‌دهنده سازگار نیست.")
        }
    }

    private fun isLoopbackOrLan(url: String): Boolean {
        val clean = url.trim().lowercase().removePrefix("http://").removePrefix("https://")
            .substringBefore("/").substringBefore(":")
        return clean == "localhost" || clean == "127.0.0.1" || clean == "10.0.2.2" ||
            clean.startsWith("192.168.") || clean.startsWith("10.")
    }

    private fun modelForProvider(id: AiProviderId, prefs: UserPreferences): String = when (id) {
        AiProviderId.GEMINI_DIRECT -> prefs.geminiDirectModelId.trim()
        AiProviderId.FIREBASE_GEMINI -> prefs.firebaseModelId.trim()
        AiProviderId.OPENROUTER -> prefs.openRouterModelId.trim()
        AiProviderId.NVIDIA_NIM -> prefs.nvidiaModelId.trim()
        AiProviderId.LOCAL_OLLAMA -> prefs.localOllamaModelId.trim()
        AiProviderId.OFFLINE_NLP -> "persian-offline-parser-v2"
    }

    private fun apiKeyForProvider(id: AiProviderId, prefs: UserPreferences): String = when (id) {
        AiProviderId.GEMINI_DIRECT -> prefs.geminiDirectApiKey.trim()
        AiProviderId.OPENROUTER -> prefs.openRouterApiKey.trim()
        AiProviderId.NVIDIA_NIM -> prefs.nvidiaApiKey.trim()
        else -> ""
    }

    private fun defaultProviderInstance(id: AiProviderId, prefs: UserPreferences): AiProvider = when (id) {
        AiProviderId.GEMINI_DIRECT -> DirectGeminiProvider(apiKeyProvider = { prefs.geminiDirectApiKey })
        AiProviderId.FIREBASE_GEMINI -> FirebaseAiProvider()
        AiProviderId.OPENROUTER -> OpenAiCompatibleProvider(
            providerId = AiProviderId.OPENROUTER,
            baseUrlProvider = { "https://openrouter.ai/api" },
            apiKeyProvider = { prefs.openRouterApiKey },
            requiresApiKey = true
        )
        AiProviderId.NVIDIA_NIM -> OpenAiCompatibleProvider(
            providerId = AiProviderId.NVIDIA_NIM,
            baseUrlProvider = { "https://integrate.api.nvidia.com" },
            apiKeyProvider = { prefs.nvidiaApiKey },
            requiresApiKey = true
        )
        AiProviderId.LOCAL_OLLAMA -> OpenAiCompatibleProvider(
            providerId = AiProviderId.LOCAL_OLLAMA,
            baseUrlProvider = { prefs.localOllamaUrl },
            apiKeyProvider = { "" },
            requiresApiKey = false
        )
        AiProviderId.OFFLINE_NLP -> OfflinePersianNlpEngine()
    }
}
