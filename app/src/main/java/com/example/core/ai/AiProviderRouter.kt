package com.example.core.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.core.data.db.AiUsageLogEntity
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.repo.ZehnYarRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first

data class RoutedAiResponse(
    val result: AiProviderResult.Success,
    val failoverNotesFa: String? = null
)

class VoiceTurnException(
    message: String,
    val errorCategory: AiErrorCategory,
    val recoveredTranscriptFa: String? = null,
    val providerId: AiProviderId? = null,
    val modelId: String? = null
) : IllegalStateException(message)

fun toFriendlyAiErrorFa(raw: String?, isAudioInput: Boolean = false): String {
    val msg = raw.orEmpty().trim()
    if (msg.isBlank()) {
        return AiErrorClassifier.friendlyMessageFa(AiErrorCategory.OTHER, null, isAudioInput)
    }
    val category = AiErrorClassifier.classifyRawText(msg)
    return if (category == AiErrorCategory.OTHER && msg.any { it in '\u0600'..'\u06FF' }) {
        msg
    } else {
        AiErrorClassifier.friendlyMessageFa(category, msg, isAudioInput)
    }
}

/**
 * Multi-provider AI router enforcing:
 * - Strict capability gating & compatible parameter routing (`P4-AI-02`)
 * - Loop-free bidirectional Gemini failover respecting `autoFailoverEnabled` (`P4-GEMINI-01`/`03`)
 * - Minimal voice context budget + transcript recovery on downstream error (`P4-VOICE-01`/`02`/`03`)
 * - Offline Persian NLP continuity when offline or explicitly selected (`P4-GEMINI-03`)
 * - Sanitized diagnostics & usage logging
 */
class AiProviderRouter(
    private val context: Context,
    private val repo: ZehnYarRepository,
    private val firebaseProviderOverride: FirebaseAiProvider? = null
) {
    private val firebaseProvider by lazy { firebaseProviderOverride ?: FirebaseAiProvider() }
    private val offlineProvider by lazy { OfflinePersianNlpEngine() }

    suspend fun synthesizePersianSpeechWav(text: String): ByteArray {
        if (!isNetworkAvailable()) {
            throw IllegalStateException("برای تولید صدای فارسی طبیعی اینترنت لازم است.")
        }
        return firebaseProvider.synthesizePersianSpeechWav(text)
    }

    suspend fun sendVoiceTurn(
        audioBytes: ByteArray,
        mimeType: String,
        prefs: UserPreferences
    ): RoutedAiResponse {
        if (prefs.activeProvider == AiProviderId.OFFLINE_NLP || prefs.preferOfflineDictation) {
            throw VoiceTurnException(
                message = "حالت آفلاین یا دیکته آفلاین فعال است؛ برای ارسال فایل صوتی ضبط‌شده به هوش مصنوعی ابری، ارائه‌دهنده ابری صوتی را فعال کن یا از میکروفون دیکته آفلاین استفاده کن.",
                errorCategory = AiErrorCategory.UNSUPPORTED_MODALITY,
                providerId = prefs.activeProvider
            )
        }
        if (!isNetworkAvailable()) {
            throw VoiceTurnException(
                message = "برای پردازش پیام صوتی ضبط‌شده اتصال اینترنت لازم است. می‌توانی از گزینه «دیکته آفلاین» یا تایپ متن استفاده کنی.",
                errorCategory = AiErrorCategory.NETWORK_FAILURE
            )
        }

        val activeTasks = repo.getActiveTasksOnce()
        val pendingAction = runCatching {
            repo.getLatestActivePendingAction()
        }.getOrNull()

        val sysInstr = AssistantPromptBuilder.buildSystemInstruction(prefs)
        val minimalVoicePrompt = AssistantPromptBuilder.buildVoiceAudioContextPrompt(
            prefs = prefs,
            activeTasks = activeTasks,
            pendingAction = pendingAction
        )

        val requestedPrimaryModel = modelForProvider(prefs.activeProvider, prefs)
        val audioProviders = buildAudioProviderChain(prefs)
        if (audioProviders.isEmpty()) {
            val activeCaps = AiModelCapabilityRegistry.resolve(prefs.activeProvider, requestedPrimaryModel)
            val msg = if (!activeCaps.supportsAudioInput) {
                "ارائه‌دهنده یا مدل فعال (${prefs.activeProvider.displayNameFa}) از ورودی صوتی پشتیبانی نمی‌کند و انتقال خودکار به مدل صوتی فعال نیست."
            } else {
                "هیچ موتور پردازش صوتی ابری فعال نیست. در تنظیمات، «جمینای مستقیم (کلید شخصی)» یا «جمینای داخلی» را فعال کن."
            }
            throw VoiceTurnException(
                message = msg,
                errorCategory = AiErrorCategory.UNSUPPORTED_MODALITY,
                providerId = prefs.activeProvider,
                modelId = requestedPrimaryModel
            )
        }

        val failedNotes = mutableListOf<String>()
        var lastCategory = AiErrorCategory.OTHER
        var recoveredTranscript: String? = null
        var lastProviderId: AiProviderId? = null
        var lastModelId: String? = null

        for ((providerId, modelId) in audioProviders) {
            if (!VoiceAudioCompatibilityRegistry.isMimeSupportedForProvider(providerId, mimeType)) {
                val cat = AiErrorCategory.UNSUPPORTED_MIME_TYPE
                val meta = AiDiagnosticMetadata(
                    requestId = java.util.UUID.randomUUID().toString().take(12),
                    providerId = providerId,
                    modelId = modelId,
                    audioBytes = audioBytes.size,
                    mimeType = mimeType,
                    processingStage = "VOICE_MIME_COMPATIBILITY",
                    errorCategory = cat
                )
                AiDiagnosticsRecorder.record(meta)
                lastCategory = cat
                lastProviderId = providerId
                lastModelId = modelId
                failedNotes.add(
                    "فرمت صوتی «$mimeType» برای ${providerId.displayNameFa} پشتیبانی نمی‌شود؛ فایل ضبط‌شده باید با فرمت سازگار (مثل audio/mp4 یا audio/wav) باشد."
                )
                continue
            }
            val turnRequest = AiTurnRequest(
                userMessage = "",
                systemInstruction = sysInstr,
                promptWithContext = minimalVoicePrompt,
                preferredModelId = modelId,
                timeZoneId = prefs.timeZoneId,
                autoFailoverEnabled = prefs.autoFailoverEnabled,
                requireAudioInput = true,
                contextBudgetMode = ContextBudgetMode.VOICE_INTENT_MINIMAL,
                requireStructuredAction = true
            )
            val outcome = try {
                when (providerId) {
                    AiProviderId.GEMINI_DIRECT ->
                        DirectGeminiProvider(apiKeyProvider = { prefs.geminiDirectApiKey })
                            .generateStructuredReplyFromAudio(audioBytes, mimeType, turnRequest)
                    AiProviderId.FIREBASE_GEMINI ->
                        firebaseProvider.generateStructuredReplyFromAudio(audioBytes, mimeType, turnRequest)
                    else -> AiProviderResult.Failure(
                        providerId = providerId,
                        modelId = modelId,
                        message = AiErrorClassifier.friendlyMessageFa(AiErrorCategory.UNSUPPORTED_MODALITY, null, true),
                        isTransient = false,
                        latencyMs = 0,
                        errorCategory = AiErrorCategory.UNSUPPORTED_MODALITY
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val classified = AiErrorClassifier.classifyThrowable(e, isAudioInput = true)
                AiProviderResult.Failure(
                    providerId = providerId,
                    modelId = modelId,
                    message = classified.friendlyMessageFa,
                    isTransient = classified.retryable,
                    latencyMs = 0,
                    errorCategory = classified.category
                )
            }

            when (outcome) {
                is AiProviderResult.Success -> {
                    logUsage(outcome.structured.transcribedUserTextFa?.length ?: 20, outcome)
                    val notes = buildList {
                        outcome.failoverReasonFa?.let(::add)
                        if (failedNotes.isNotEmpty() && outcome.providerId != prefs.activeProvider) {
                            add("انتقال خودکار صوتی به ${providerId.displayNameFa} انجام شد.")
                        }
                    }.joinToString(" • ").takeIf { it.isNotBlank() }
                    return RoutedAiResponse(
                        result = outcome.copy(requestedModelId = requestedPrimaryModel),
                        failoverNotesFa = notes
                    )
                }
                is AiProviderResult.Failure -> {
                    lastCategory = outcome.errorCategory
                    lastProviderId = outcome.providerId
                    lastModelId = outcome.modelId
                    if (!outcome.recoveredTranscriptFa.isNullOrBlank() && recoveredTranscript.isNullOrBlank()) {
                        recoveredTranscript = outcome.recoveredTranscriptFa
                    }
                    repo.logAiUsage(
                        AiUsageLogEntity(
                            providerId = outcome.providerId.name,
                            modelId = outcome.modelId,
                            inputChars = audioBytes.size,
                            outputChars = 0,
                            latencyMs = outcome.latencyMs,
                            success = false,
                            errorSummary = "${outcome.errorCategory.name}: ${outcome.message}".take(120)
                        )
                    )
                    failedNotes.add(outcome.message)
                    if (!prefs.autoFailoverEnabled || !AiErrorClassifier.isModelFailoverEligibleCategory(outcome.errorCategory)) {
                        break
                    }
                }
            }
        }

        throw VoiceTurnException(
            message = failedNotes.firstOrNull()
                ?: AiErrorClassifier.friendlyMessageFa(lastCategory, null, isAudioInput = true),
            errorCategory = lastCategory,
            recoveredTranscriptFa = recoveredTranscript,
            providerId = lastProviderId,
            modelId = lastModelId
        )
    }

    suspend fun sendTurn(
        userMessage: String,
        prefs: UserPreferences,
        agentObservations: String? = null
    ): RoutedAiResponse {
        val isOnline = isNetworkAvailable()
        val isFastActionEligible = isFastActionTurn(userMessage, agentObservations)
        val sysInstr = AssistantPromptBuilder.buildSystemInstruction(prefs)

        val (contextPrompt, contextMode) = if (isFastActionEligible) {
            val (activeTasks, recentChat, pendingAction) = coroutineScope {
                val t = async { repo.getActiveTasksOnce() }
                val c = async { repo.getRecentChatMessages(2) }
                val p = async { runCatching { repo.getLatestActivePendingAction() }.getOrNull() }
                Triple(t.await(), c.await(), p.await())
            }
            AssistantPromptBuilder.buildFastActionContextPrompt(
                userMessage = userMessage,
                prefs = prefs,
                activeTasks = activeTasks,
                recentChat = recentChat,
                pendingAction = pendingAction
            ) to ContextBudgetMode.FAST_ACTION
        } else {
            val prompt = coroutineScope {
                val activeTasksDef = async { repo.getActiveTasksOnce() }
                val recentNotesDef = async { repo.searchNotes("") }
                val memoryFactsDef = async { repo.getTopMemoryFacts() }
                val recentChatDef = async { repo.getRecentChatMessages(4) }
                val activeRemindersDef = async { repo.getPendingReminders() }
                val subStepsDef = async { runCatching { repo.allSubSteps.first().groupBy { it.taskId } }.getOrDefault(emptyMap()) }
                val pendingActionDef = async { runCatching { repo.getLatestActivePendingAction() }.getOrNull() }
                AssistantPromptBuilder.buildContextPrompt(
                    userMessage = userMessage,
                    prefs = prefs,
                    activeTasks = activeTasksDef.await(),
                    recentNotes = recentNotesDef.await(),
                    memoryFacts = memoryFactsDef.await(),
                    recentChat = recentChatDef.await(),
                    activeReminders = activeRemindersDef.await(),
                    subStepsByTaskId = subStepsDef.await(),
                    agentObservations = agentObservations,
                    pendingAction = pendingActionDef.await()
                )
            }
            prompt to ContextBudgetMode.FULL
        }

        if (!isOnline || prefs.activeProvider == AiProviderId.OFFLINE_NLP) {
            val offlineResult = offlineProvider.generateStructuredReply(
                AiTurnRequest(userMessage, sysInstr, contextPrompt, "persian-offline-parser-v2", prefs.timeZoneId)
            ) as AiProviderResult.Success
            logUsage(userMessage.length, offlineResult)
            val note = if (!isOnline && prefs.activeProvider != AiProviderId.OFFLINE_NLP) {
                "حالت آفلاین: پردازش هوشمند محلی فعال است."
            } else null
            return RoutedAiResponse(result = offlineResult, failoverNotesFa = note)
        }

        val requestedPrimaryModel = modelForProvider(prefs.activeProvider, prefs)
        val orderedChain = buildProviderChain(prefs)
        if (orderedChain.isEmpty()) {
            throw IllegalStateException(
                "ارائه‌دهنده هوش مصنوعی انتخاب‌شده (${prefs.activeProvider.displayNameFa}) فعال نیست یا کلید/تنظیمات آن کامل نشده است."
            )
        }

        val requireStructured = AssistantPromptBuilder.requiresStructuredActionHint(userMessage)
        val failedMessages = mutableListOf<String>()
        var lastNonRetryableFailure: AiProviderResult.Failure? = null

        for ((providerId, configuredModelId) in orderedChain) {
            val modelId = if (
                providerId == AiProviderId.FIREBASE_GEMINI &&
                isFastActionEligible &&
                prefs.autoFailoverEnabled &&
                configuredModelId == "gemini-4-hydrogen"
            ) {
                "gemini-3.5-flash-lite"
            } else {
                configuredModelId
            }
            val provider = instantiateProvider(providerId, prefs)
            val turnRequest = AiTurnRequest(
                userMessage = userMessage,
                systemInstruction = sysInstr,
                promptWithContext = contextPrompt,
                preferredModelId = modelId,
                timeZoneId = prefs.timeZoneId,
                autoFailoverEnabled = prefs.autoFailoverEnabled,
                requireAudioInput = false,
                contextBudgetMode = contextMode,
                requireStructuredAction = requireStructured
            )

            val outcome = try {
                provider.generateStructuredReply(turnRequest)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val classified = AiErrorClassifier.classifyThrowable(e)
                AiProviderResult.Failure(
                    providerId = providerId,
                    modelId = modelId,
                    message = classified.friendlyMessageFa,
                    isTransient = classified.retryable,
                    latencyMs = 0,
                    errorCategory = classified.category
                )
            }

            when (outcome) {
                is AiProviderResult.Success -> {
                    logUsage(userMessage.length, outcome)
                    val notes = buildList {
                        outcome.failoverReasonFa?.let(::add)
                        if (failedMessages.isNotEmpty() && outcome.providerId != prefs.activeProvider) {
                            add("انتقال خودکار به ${providerId.displayNameFa} انجام شد.")
                        }
                    }.joinToString(" • ").takeIf { it.isNotBlank() }
                    return RoutedAiResponse(
                        result = outcome.copy(requestedModelId = requestedPrimaryModel),
                        failoverNotesFa = notes
                    )
                }

                is AiProviderResult.Failure -> {
                    repo.logAiUsage(
                        AiUsageLogEntity(
                            providerId = providerId.name,
                            modelId = modelId,
                            inputChars = userMessage.length,
                            outputChars = 0,
                            latencyMs = outcome.latencyMs,
                            success = false,
                            errorSummary = "${outcome.errorCategory.name}: ${outcome.message}".take(120)
                        )
                    )
                    failedMessages.add("${providerId.displayNameFa}: ${outcome.message}")
                    if (!AiErrorClassifier.isRetryableCategory(outcome.errorCategory) &&
                        !AiErrorClassifier.isModelFailoverEligibleCategory(outcome.errorCategory)
                    ) {
                        lastNonRetryableFailure = outcome
                        break
                    }
                    if (!prefs.autoFailoverEnabled) {
                        lastNonRetryableFailure = outcome
                        break
                    }
                }
            }
        }

        // Strict respect for autoFailoverEnabled=false and non-retryable safety/auth errors (`P4-GEMINI-03`)
        if (!prefs.autoFailoverEnabled || lastNonRetryableFailure != null) {
            val errMsg = lastNonRetryableFailure?.message
                ?: failedMessages.firstOrNull()
                ?: "خطا در دریافت پاسخ از ارائه‌دهنده انتخاب‌شده."
            throw IllegalStateException(errMsg)
        }

        // Graceful offline continuity only when autoFailoverEnabled=true and cloud chain was exhausted on transient errors
        val fallback = offlineProvider.generateStructuredReply(
            AiTurnRequest(userMessage, sysInstr, contextPrompt, "persian-offline-parser-v2", prefs.timeZoneId)
        ) as AiProviderResult.Success
        logUsage(userMessage.length, fallback)

        return RoutedAiResponse(
            result = fallback.copy(
                requestedModelId = requestedPrimaryModel,
                actualResponderModelId = "persian-offline-parser-v2",
                failoverReasonFa = "انتقال اضطراری به پردازشگر آفلاین فارسی پس از خطای سرویس ابری"
            ),
            failoverNotesFa = "سرویس ابری موقتاً در دسترس نبود؛ با پردازشگر هوشمند آفلاین فارسی انجام شد."
        )
    }

    private fun modelForProvider(id: AiProviderId, prefs: UserPreferences): String = when (id) {
        AiProviderId.GEMINI_DIRECT -> prefs.geminiDirectModelId
        AiProviderId.FIREBASE_GEMINI -> prefs.firebaseModelId
        AiProviderId.OPENROUTER -> prefs.openRouterModelId
        AiProviderId.NVIDIA_NIM -> prefs.nvidiaModelId
        AiProviderId.LOCAL_OLLAMA -> prefs.localOllamaModelId
        AiProviderId.OFFLINE_NLP -> "persian-offline-parser-v2"
    }

    internal fun buildAudioProviderChain(prefs: UserPreferences): List<Pair<AiProviderId, String>> {
        val list = mutableListOf<Pair<AiProviderId, String>>()

        fun addIfAudioCapableAndEnabled(id: AiProviderId) {
            val model = modelForProvider(id, prefs)
            val caps = AiModelCapabilityRegistry.resolve(id, model)
            if (!caps.availableForCurrentProvider || !caps.supportsAudioInput) return
            when (id) {
                AiProviderId.GEMINI_DIRECT -> if (prefs.geminiDirectEnabled && prefs.geminiDirectApiKey.isNotBlank()) {
                    list.add(id to model)
                }
                AiProviderId.FIREBASE_GEMINI -> if (prefs.firebaseGeminiEnabled) {
                    list.add(id to model)
                }
                else -> Unit
            }
        }

        addIfAudioCapableAndEnabled(prefs.activeProvider)
        if (prefs.autoFailoverEnabled) {
            listOf(AiProviderId.GEMINI_DIRECT, AiProviderId.FIREBASE_GEMINI)
                .filter { it != prefs.activeProvider }
                .forEach(::addIfAudioCapableAndEnabled)
        }
        return list.distinctBy { it.first }
    }

    internal fun buildProviderChain(prefs: UserPreferences): List<Pair<AiProviderId, String>> {
        val enabled = mutableListOf<Pair<AiProviderId, String>>()

        fun addIfEnabled(id: AiProviderId) {
            when (id) {
                AiProviderId.GEMINI_DIRECT -> if (prefs.geminiDirectEnabled && prefs.geminiDirectApiKey.isNotBlank()) {
                    enabled.add(id to prefs.geminiDirectModelId)
                }
                AiProviderId.FIREBASE_GEMINI -> if (prefs.firebaseGeminiEnabled) enabled.add(id to prefs.firebaseModelId)
                AiProviderId.OPENROUTER -> if (prefs.openRouterEnabled && prefs.openRouterApiKey.isNotBlank()) {
                    enabled.add(id to prefs.openRouterModelId)
                }
                AiProviderId.NVIDIA_NIM -> if (prefs.nvidiaEnabled && prefs.nvidiaApiKey.isNotBlank()) {
                    enabled.add(id to prefs.nvidiaModelId)
                }
                AiProviderId.LOCAL_OLLAMA -> if (prefs.localOllamaEnabled) {
                    enabled.add(id to prefs.localOllamaModelId)
                }
                AiProviderId.OFFLINE_NLP -> enabled.add(id to "persian-offline-parser-v2")
            }
        }

        addIfEnabled(prefs.activeProvider)
        if (prefs.autoFailoverEnabled) {
            listOf(
                AiProviderId.GEMINI_DIRECT,
                AiProviderId.FIREBASE_GEMINI,
                AiProviderId.OPENROUTER,
                AiProviderId.NVIDIA_NIM,
                AiProviderId.LOCAL_OLLAMA
            ).filter { it != prefs.activeProvider }.forEach(::addIfEnabled)
        }
        return enabled
    }

    suspend fun invokeSingleProviderForDiagnostics(
        providerId: AiProviderId,
        request: AiTurnRequest,
        prefs: UserPreferences
    ): AiProviderResult = instantiateProvider(providerId, prefs).generateStructuredReply(request)

    private fun instantiateProvider(id: AiProviderId, prefs: UserPreferences): AiProvider = when (id) {
        AiProviderId.GEMINI_DIRECT -> DirectGeminiProvider(apiKeyProvider = { prefs.geminiDirectApiKey })
        AiProviderId.FIREBASE_GEMINI -> firebaseProvider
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
        AiProviderId.OFFLINE_NLP -> offlineProvider
    }

    private suspend fun logUsage(inputChars: Int, success: AiProviderResult.Success) {
        repo.logAiUsage(
            AiUsageLogEntity(
                providerId = success.providerId.name,
                modelId = success.actualResponderModelId,
                inputChars = inputChars,
                outputChars = success.rawOutputLength,
                latencyMs = success.latencyMs,
                success = true
            )
        )
    }

    private fun isFastActionTurn(userMessage: String, agentObservations: String?): Boolean {
        if (!agentObservations.isNullOrBlank()) return false
        val trimmed = userMessage.trim()
        if (trimmed.isBlank() || trimmed.length > 140) return false
        val norm = PersianTextNormalizer.normalizeForSearch(trimmed)
        val deepQueryKeywords = listOf(
            "خلاصه", "جستجو", "جست و جو", "پیدا کن", "یادداشت", "چی بود", "کجا بود",
            "حافظه", "عقب افتاده", "جا مونده", "برنامه امروز", "برنامه ریزی",
            "لیست کار", "کارهام چیا", "آمار", "تحلیل"
        )
        return deepQueryKeywords.none { it in norm }
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
