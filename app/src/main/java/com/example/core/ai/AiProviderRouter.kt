package com.example.core.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.core.data.db.AiUsageLogEntity
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.repo.ZehnYarRepository
import kotlinx.coroutines.CancellationException

data class RoutedAiResponse(
    val result: AiProviderResult.Success,
    val failoverNotesFa: String? = null
)

/**
 * Multi-provider AI router enforcing:
 * - Zero-cost / free-tier priority
 * - Manual model selection & provider enable/disable toggles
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
            throw IllegalStateException("برای پردازش پیام صوتی ضبط‌شده اتصال اینترنت لازم است. می‌توانی از گزینه «تبدیل آفلاین» یا تایپ متن استفاده کنی.")
        }
        val activeTasks = repo.getActiveTasksOnce()
        val recentNotes = repo.searchNotes("")
        val memoryFacts = repo.getTopMemoryFacts()
        val recentChat = repo.getRecentChatMessages(6)

        val sysInstr = AssistantPromptBuilder.buildSystemInstruction(prefs)
        val contextPrompt = AssistantPromptBuilder.buildContextPrompt(
            userMessage = "[پیام صوتی کاربر در فایل ضمیمه]",
            prefs = prefs,
            activeTasks = activeTasks,
            recentNotes = recentNotes,
            memoryFacts = memoryFacts,
            recentChat = recentChat
        )

        val turnRequest = AiTurnRequest(
            userMessage = "",
            systemInstruction = sysInstr,
            promptWithContext = contextPrompt,
            preferredModelId = prefs.firebaseModelId
        )

        val outcome = firebaseProvider.generateStructuredReplyFromAudio(audioBytes, mimeType, turnRequest)
        return when (outcome) {
            is AiProviderResult.Success -> {
                logUsage(outcome.structured.transcribedUserTextFa?.length ?: 20, outcome)
                RoutedAiResponse(result = outcome)
            }
            is AiProviderResult.Failure -> {
                repo.logAiUsage(
                    AiUsageLogEntity(
                        providerId = outcome.providerId.name,
                        modelId = outcome.modelId,
                        inputChars = audioBytes.size,
                        outputChars = 0,
                        latencyMs = outcome.latencyMs,
                        success = false,
                        errorSummary = outcome.message.take(120)
                    )
                )
                throw IllegalStateException(outcome.message)
            }
        }
    }

    suspend fun sendTurn(
        userMessage: String,
        prefs: UserPreferences
    ): RoutedAiResponse {
        val activeTasks = repo.getActiveTasksOnce()
        val recentNotes = repo.searchNotes("")
        val memoryFacts = repo.getTopMemoryFacts()
        val recentChat = repo.getRecentChatMessages(6)

        val sysInstr = AssistantPromptBuilder.buildSystemInstruction(prefs)
        val contextPrompt = AssistantPromptBuilder.buildContextPrompt(
            userMessage = userMessage,
            prefs = prefs,
            activeTasks = activeTasks,
            recentNotes = recentNotes,
            memoryFacts = memoryFacts,
            recentChat = recentChat
        )

        val isOnline = isNetworkAvailable()
        if (!isOnline) {
            val offlineResult = offlineProvider.generateStructuredReply(
                AiTurnRequest(userMessage, sysInstr, contextPrompt, "persian-offline-parser-v1")
            ) as AiProviderResult.Success
            logUsage(userMessage.length, offlineResult)
            return RoutedAiResponse(
                result = offlineResult,
                failoverNotesFa = "حالت آفلاین: پردازش هوشمند محلی فعال است."
            )
        }

        val orderedChain = buildProviderChain(prefs)
        val failedMessages = mutableListOf<String>()

        for ((providerId, modelId) in orderedChain) {
            val provider = instantiateProvider(providerId, prefs)
            val turnRequest = AiTurnRequest(
                userMessage = userMessage,
                systemInstruction = sysInstr,
                promptWithContext = contextPrompt,
                preferredModelId = modelId
            )

            val outcome = try {
                provider.generateStructuredReply(turnRequest)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AiProviderResult.Failure(
                    providerId = providerId,
                    modelId = modelId,
                    message = e.localizedMessage ?: "خطای غیرمنتظره",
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
                    repo.logAiUsage(
                        AiUsageLogEntity(
                            providerId = providerId.name,
                            modelId = modelId,
                            inputChars = userMessage.length,
                            outputChars = 0,
                            latencyMs = outcome.latencyMs,
                            success = false,
                            errorSummary = outcome.message.take(120)
                        )
                    )
                    failedMessages.add("${providerId.displayNameFa}: ${outcome.message}")
                    if (!prefs.autoFailoverEnabled) break
                }
            }
        }

        // Graceful continuity fallback to Offline Persian NLP so app never blocks user
        val fallback = offlineProvider.generateStructuredReply(
            AiTurnRequest(userMessage, sysInstr, contextPrompt, "persian-offline-parser-v1")
        ) as AiProviderResult.Success
        logUsage(userMessage.length, fallback)

        val reason = failedMessages.firstOrNull()?.let { " ($it)" }.orEmpty()
        return RoutedAiResponse(
            result = fallback,
            failoverNotesFa = "سرویس ابری در دسترس نبود؛ با پردازشگر آفلاین فارسی انجام شد$reason"
        )
    }

    private fun buildProviderChain(prefs: UserPreferences): List<Pair<AiProviderId, String>> {
        val enabled = mutableListOf<Pair<AiProviderId, String>>()

        fun addIfEnabled(id: AiProviderId) {
            when (id) {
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
                AiProviderId.FIREBASE_GEMINI,
                AiProviderId.OPENROUTER,
                AiProviderId.NVIDIA_NIM,
                AiProviderId.LOCAL_OLLAMA
            ).filter { it != prefs.activeProvider }.forEach(::addIfEnabled)
        }
        return enabled
    }

    private fun instantiateProvider(id: AiProviderId, prefs: UserPreferences): AiProvider = when (id) {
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
