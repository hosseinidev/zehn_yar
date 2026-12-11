package com.example.core.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.core.data.db.AiUsageLogEntity
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.repo.ZehnYarRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

data class RoutedAiResponse(
    val result: AiProviderResult.Success,
    val failoverNotesFa: String? = null
)

fun toFriendlyAiErrorFa(raw: String?): String {
    val msg = raw.orEmpty().trim()
    val lower = msg.lowercase()
    return when {
        msg.isBlank() -> "خطایی در برقراری ارتباط با سرویس هوش مصنوعی رخ داد."
        "app check" in lower || "attestation" in lower ->
            "تأیید امنیتی سرویس ابری انجام نشد. می‌توانی در تنظیمات، «جمینای مستقیم (کلید شخصی)» یا «OpenRouter» یا «دیکته آفلاین» را فعال کنی."
        "unexpected" in lower ->
            "خطای موقت در پاسخ‌گویی سرور رخ داد. دوباره تلاش کن یا از حالت «دیکته آفلاین» استفاده کن."
        "unable to resolve host" in lower || "failed to connect" in lower || "network" in lower || "socket" in lower ->
            "اتصال اینترنت ناپایدار یا قطع است؛ لطفاً شبکه یا وی‌پی‌ان را بررسی کن."
        "timeout" in lower || "timed out" in lower ->
            "پاسخ‌گویی سرویس طول کشید (تایم‌اوت). دوباره تلاش کن."
        "401" in lower || "403" in lower || "permission" in lower || "api key" in lower ->
            "کلید API یا مجوز دسترسی سرویس معتبر نیست."
        "max_tokens" in lower || "max tokens" in lower || "content generation stopped" in lower ->
            "پاسخ مدل ناقص ماند؛ لطفاً پیام را کوتاه‌تر بفرست یا دوباره تلاش کن."
        "429" in lower || "quota" in lower || "rate limit" in lower || "resource_exhausted" in lower ->
            "سهمیه موقت این مدل پر شده است؛ مدل دیگری انتخاب کن یا کمی بعد تلاش کن."
        else -> if (msg.any { it in '\u0600'..'\u06FF' }) msg else "ارتباط با سرویس ابری با خطا مواجه شد؛ پردازش محلی انجام شد."
    }
}

/**
 * Multi-provider AI router enforcing:
 * - Zero-cost / user-supplied provider flexibility (Direct Gemini key, built-in Gemini, OpenRouter, NVIDIA, Ollama)
 * - Automatic failover on transient errors or rate limits
 * - Offline Persian NLP continuity when network is absent
 * - Usage logging
 */
class AiProviderRouter(
    private val context: Context,
    private val repo: ZehnYarRepository
) {
    private val firebaseProvider by lazy { FirebaseAiProvider() }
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
        if (!isNetworkAvailable()) {
            throw IllegalStateException("برای پردازش پیام صوتی ضبط‌شده اتصال اینترنت لازم است. می‌توانی از گزینه «دیکته آفلاین» یا تایپ متن استفاده کنی.")
        }
        val activeTasks = repo.getActiveTasksOnce()
        val recentNotes = repo.searchNotes("")
        val memoryFacts = repo.getTopMemoryFacts()
        val recentChat = repo.getRecentChatMessages(6)
        val activeReminders = repo.getPendingReminders()
        val subStepsByTaskId = runCatching {
            repo.allSubSteps.first().groupBy { it.taskId }
        }.getOrDefault(emptyMap())

        val sysInstr = AssistantPromptBuilder.buildSystemInstruction(prefs)
        val contextPrompt = AssistantPromptBuilder.buildContextPrompt(
            userMessage = "[پیام صوتی کاربر در فایل ضمیمه]",
            prefs = prefs,
            activeTasks = activeTasks,
            recentNotes = recentNotes,
            memoryFacts = memoryFacts,
            recentChat = recentChat,
            activeReminders = activeReminders,
            subStepsByTaskId = subStepsByTaskId
        )

        val audioProviders = buildList {
            if (prefs.activeProvider == AiProviderId.GEMINI_DIRECT &&
                prefs.geminiDirectEnabled &&
                prefs.geminiDirectApiKey.isNotBlank()
            ) {
                add(AiProviderId.GEMINI_DIRECT to prefs.geminiDirectModelId)
            } else if (prefs.activeProvider == AiProviderId.FIREBASE_GEMINI && prefs.firebaseGeminiEnabled) {
                add(AiProviderId.FIREBASE_GEMINI to prefs.firebaseModelId)
            }
            if (prefs.autoFailoverEnabled || isEmpty()) {
                if (prefs.geminiDirectEnabled && prefs.geminiDirectApiKey.isNotBlank() &&
                    none { it.first == AiProviderId.GEMINI_DIRECT }
                ) {
                    add(AiProviderId.GEMINI_DIRECT to prefs.geminiDirectModelId)
                }
                if (prefs.firebaseGeminiEnabled && none { it.first == AiProviderId.FIREBASE_GEMINI }) {
                    add(AiProviderId.FIREBASE_GEMINI to prefs.firebaseModelId)
                }
            }
        }

        if (audioProviders.isEmpty()) {
            throw IllegalStateException(
                "هیچ موتور پردازش صوتی ابری فعال نیست. در تنظیمات، «جمینای مستقیم (کلید شخصی)» یا «جمینای داخلی» را فعال کن یا از «دیکته آفلاین» استفاده کن."
            )
        }

        val failedNotes = mutableListOf<String>()
        for ((providerId, modelId) in audioProviders) {
            val turnRequest = AiTurnRequest(
                userMessage = "",
                systemInstruction = sysInstr,
                promptWithContext = contextPrompt,
                preferredModelId = modelId,
                timeZoneId = prefs.timeZoneId
            )
            val outcome = try {
                when (providerId) {
                    AiProviderId.GEMINI_DIRECT ->
                        DirectGeminiProvider { prefs.geminiDirectApiKey }
                            .generateStructuredReplyFromAudio(audioBytes, mimeType, turnRequest)
                    else ->
                        firebaseProvider.generateStructuredReplyFromAudio(audioBytes, mimeType, turnRequest)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AiProviderResult.Failure(
                    providerId = providerId,
                    modelId = modelId,
                    message = toFriendlyAiErrorFa(e.localizedMessage),
                    isTransient = true,
                    latencyMs = 0
                )
            }

            when (outcome) {
                is AiProviderResult.Success -> {
                    logUsage(outcome.structured.transcribedUserTextFa?.length ?: 20, outcome)
                    val note = if (failedNotes.isNotEmpty()) {
                        "انتقال خودکار صوتی به ${providerId.displayNameFa} انجام شد."
                    } else null
                    return RoutedAiResponse(result = outcome, failoverNotesFa = note)
                }
                is AiProviderResult.Failure -> {
                    val friendly = toFriendlyAiErrorFa(outcome.message)
                    repo.logAiUsage(
                        AiUsageLogEntity(
                            providerId = outcome.providerId.name,
                            modelId = outcome.modelId,
                            inputChars = audioBytes.size,
                            outputChars = 0,
                            latencyMs = outcome.latencyMs,
                            success = false,
                            errorSummary = friendly.take(120)
                        )
                    )
                    failedNotes.add(friendly)
                }
            }
        }

        throw IllegalStateException(
            failedNotes.firstOrNull() ?: "پردازش صوتی انجام نشد؛ لطفاً از حالت «دیکته آفلاین» یا تایپ متن استفاده کن."
        )
    }

    suspend fun sendTurn(
        userMessage: String,
        prefs: UserPreferences,
        agentObservations: String? = null
    ): RoutedAiResponse {
        val activeTasks = repo.getActiveTasksOnce()
        val recentNotes = repo.searchNotes("")
        val memoryFacts = repo.getTopMemoryFacts()
        val recentChat = repo.getRecentChatMessages(6)
        val activeReminders = repo.getPendingReminders()
        val subStepsByTaskId = runCatching {
            repo.allSubSteps.first().groupBy { it.taskId }
        }.getOrDefault(emptyMap())

        val sysInstr = AssistantPromptBuilder.buildSystemInstruction(prefs)
        val contextPrompt = AssistantPromptBuilder.buildContextPrompt(
            userMessage = userMessage,
            prefs = prefs,
            activeTasks = activeTasks,
            recentNotes = recentNotes,
            memoryFacts = memoryFacts,
            recentChat = recentChat,
            activeReminders = activeReminders,
            subStepsByTaskId = subStepsByTaskId,
            agentObservations = agentObservations
        )

        val isOnline = isNetworkAvailable()
        if (!isOnline || prefs.activeProvider == AiProviderId.OFFLINE_NLP) {
            val offlineResult = offlineProvider.generateStructuredReply(
                AiTurnRequest(userMessage, sysInstr, contextPrompt, "persian-offline-parser-v1", prefs.timeZoneId)
            ) as AiProviderResult.Success
            logUsage(userMessage.length, offlineResult)
            val note = if (!isOnline) "حالت آفلاین: پردازش هوشمند محلی فعال است." else null
            return RoutedAiResponse(result = offlineResult, failoverNotesFa = note)
        }

        val orderedChain = buildProviderChain(prefs)
        val failedMessages = mutableListOf<String>()

        for ((providerId, modelId) in orderedChain) {
            val provider = instantiateProvider(providerId, prefs)
            val turnRequest = AiTurnRequest(
                userMessage = userMessage,
                systemInstruction = sysInstr,
                promptWithContext = contextPrompt,
                preferredModelId = modelId,
                timeZoneId = prefs.timeZoneId
            )

            val outcome = try {
                provider.generateStructuredReply(turnRequest)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AiProviderResult.Failure(
                    providerId = providerId,
                    modelId = modelId,
                    message = toFriendlyAiErrorFa(e.localizedMessage),
                    isTransient = true,
                    latencyMs = 0
                )
            }

            when (outcome) {
                is AiProviderResult.Success -> {
                    logUsage(userMessage.length, outcome)
                    val note = if (failedMessages.isNotEmpty()) {
                        "انتقال خودکار به ${providerId.displayNameFa} انجام شد."
                    } else null
                    return RoutedAiResponse(result = outcome, failoverNotesFa = note)
                }

                is AiProviderResult.Failure -> {
                    val friendly = toFriendlyAiErrorFa(outcome.message)
                    repo.logAiUsage(
                        AiUsageLogEntity(
                            providerId = providerId.name,
                            modelId = modelId,
                            inputChars = userMessage.length,
                            outputChars = 0,
                            latencyMs = outcome.latencyMs,
                            success = false,
                            errorSummary = friendly.take(120)
                        )
                    )
                    failedMessages.add("${providerId.displayNameFa}: $friendly")
                    if (!prefs.autoFailoverEnabled) break
                }
            }
        }

        // Graceful continuity fallback to Offline Persian NLP so app never blocks user
        val fallback = offlineProvider.generateStructuredReply(
            AiTurnRequest(userMessage, sysInstr, contextPrompt, "persian-offline-parser-v1", prefs.timeZoneId)
        ) as AiProviderResult.Success
        logUsage(userMessage.length, fallback)

        return RoutedAiResponse(
            result = fallback,
            failoverNotesFa = "سرویس ابری موقتاً در دسترس نبود؛ با پردازشگر هوشمند آفلاین فارسی ثبت شد"
        )
    }

    private fun buildProviderChain(prefs: UserPreferences): List<Pair<AiProviderId, String>> {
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
                AiProviderId.OFFLINE_NLP -> enabled.add(id to "persian-offline-parser-v1")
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

    private fun instantiateProvider(id: AiProviderId, prefs: UserPreferences): AiProvider = when (id) {
        AiProviderId.GEMINI_DIRECT -> DirectGeminiProvider { prefs.geminiDirectApiKey }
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
                modelId = success.modelId,
                inputChars = inputChars,
                outputChars = success.rawOutputLength,
                latencyMs = success.latencyMs,
                success = true
            )
        )
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
