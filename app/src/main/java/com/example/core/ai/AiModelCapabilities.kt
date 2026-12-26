package com.example.core.ai

import com.example.core.data.prefs.AiProviderId
import com.google.firebase.ai.type.ThinkingLevel

data class ModelCapabilities(
    val modelId: String,
    val providerId: AiProviderId,
    val supportsText: Boolean = true,
    val supportsAudioInput: Boolean = false,
    val supportsStructuredOutput: Boolean = true,
    val supportsJsonSchema: Boolean = false,
    val supportsStreaming: Boolean = false,
    val supportsThinkingConfig: Boolean = false,
    val supportedThinkingLevels: Set<ThinkingLevel> = emptySet(),
    val recommendedThinkingLevel: ThinkingLevel? = null,
    val supportsSpeechOutput: Boolean = false,
    val requiresApiKey: Boolean = false,
    val availableForCurrentProvider: Boolean = true,
    val supportsTemperature: Boolean = true,
    val maxOutputTokens: Int = 4096
)

data class CompatibleGenerationParams(
    val useStructuredJsonMimeType: Boolean,
    val useResponseSchema: Boolean,
    val thinkingLevel: ThinkingLevel?,
    val temperature: Double?,
    val maxOutputTokens: Int,
    val useStreaming: Boolean
)

object AiModelCapabilityRegistry {

    fun resolve(providerId: AiProviderId, rawModelId: String): ModelCapabilities {
        val modelId = rawModelId.trim().removePrefix("models/")
        val lower = modelId.lowercase()

        return when (providerId) {
            AiProviderId.FIREBASE_GEMINI -> {
                val isKnownTts = "-tts" in lower
                val isSupportedFirebase = modelId in setOf(
                    "gemini-4-hydrogen",
                    "gemini-3.5-flash-lite",
                    "gemini-3.8-flash",
                    "gemini-4-argon",
                    "gemini-3.8-flash-lite-tts",
                    "gemini-3.8-flash-tts"
                ) || lower.startsWith("gemini-2.5-") || lower.startsWith("gemini-3") || lower.startsWith("gemini-4")

                val supportedThinking = when {
                    isKnownTts -> emptySet()
                    "flash-lite" in lower -> setOf(
                        ThinkingLevel.MINIMAL,
                        ThinkingLevel.LOW,
                        ThinkingLevel.MEDIUM,
                        ThinkingLevel.HIGH
                    )
                    // Verified against Firebase AI Logic SDK rules:
                    // gemini-4-hydrogen, gemini-3.8-flash, gemini-4-argon only accept LOW..HIGH (MINIMAL throws HTTP 400)
                    else -> setOf(ThinkingLevel.LOW, ThinkingLevel.MEDIUM, ThinkingLevel.HIGH)
                }
                val recommendedThinking = when {
                    isKnownTts -> null
                    "flash-lite" in lower -> ThinkingLevel.MINIMAL
                    else -> ThinkingLevel.LOW
                }
                ModelCapabilities(
                    modelId = modelId,
                    providerId = providerId,
                    supportsText = !isKnownTts,
                    supportsAudioInput = !isKnownTts && isSupportedFirebase,
                    supportsStructuredOutput = !isKnownTts,
                    supportsJsonSchema = !isKnownTts,
                    supportsStreaming = !isKnownTts,
                    supportsThinkingConfig = supportedThinking.isNotEmpty(),
                    supportedThinkingLevels = supportedThinking,
                    recommendedThinkingLevel = recommendedThinking,
                    supportsSpeechOutput = isKnownTts,
                    requiresApiKey = false,
                    availableForCurrentProvider = isSupportedFirebase && modelId.isNotBlank(),
                    supportsTemperature = !isKnownTts,
                    maxOutputTokens = 4096
                )
            }

            AiProviderId.GEMINI_DIRECT -> {
                val isTts = "-tts" in lower
                val isEmbed = "embedding" in lower || "aqa" in lower
                val isLegacyTextOnly = "gemma" in lower
                val isThinkingUnsupportedSchema = "thinking" in lower
                val looksGemini = modelId.isNotBlank() && ("gemini" in lower || "gemma" in lower) && !isEmbed
                ModelCapabilities(
                    modelId = modelId,
                    providerId = providerId,
                    supportsText = !isTts && !isEmbed,
                    supportsAudioInput = !isTts && !isEmbed && !isLegacyTextOnly && "gemini" in lower,
                    supportsStructuredOutput = !isTts && !isEmbed && !isLegacyTextOnly,
                    supportsJsonSchema = !isTts && !isEmbed && !isLegacyTextOnly && !isThinkingUnsupportedSchema,
                    supportsStreaming = false,
                    supportsThinkingConfig = false,
                    supportsSpeechOutput = isTts,
                    requiresApiKey = true,
                    availableForCurrentProvider = looksGemini,
                    supportsTemperature = !isTts && !isEmbed,
                    maxOutputTokens = 8192
                )
            }

            AiProviderId.OPENROUTER, AiProviderId.NVIDIA_NIM -> {
                val supportsStructured = "embedding" !in lower && modelId.isNotBlank()
                ModelCapabilities(
                    modelId = modelId,
                    providerId = providerId,
                    supportsText = modelId.isNotBlank(),
                    supportsAudioInput = false, // Chat-completions REST pipeline sends text-only JSON prompts
                    supportsStructuredOutput = supportsStructured,
                    supportsJsonSchema = false,
                    supportsStreaming = false,
                    supportsThinkingConfig = false,
                    supportsSpeechOutput = false,
                    requiresApiKey = true,
                    availableForCurrentProvider = modelId.isNotBlank(),
                    supportsTemperature = "o1" !in lower && "o3" !in lower,
                    maxOutputTokens = 4096
                )
            }

            AiProviderId.LOCAL_OLLAMA -> {
                val valid = modelId.isNotBlank()
                ModelCapabilities(
                    modelId = modelId,
                    providerId = providerId,
                    supportsText = valid,
                    supportsAudioInput = false,
                    supportsStructuredOutput = valid,
                    supportsJsonSchema = false,
                    supportsStreaming = false,
                    supportsThinkingConfig = false,
                    supportsSpeechOutput = false,
                    requiresApiKey = false,
                    availableForCurrentProvider = valid,
                    supportsTemperature = true,
                    maxOutputTokens = 4096
                )
            }

            AiProviderId.OFFLINE_NLP -> ModelCapabilities(
                modelId = modelId.ifBlank { "persian-offline-parser-v2" },
                providerId = providerId,
                supportsText = true,
                supportsAudioInput = false,
                supportsStructuredOutput = true,
                supportsJsonSchema = true,
                supportsStreaming = false,
                supportsThinkingConfig = false,
                supportsSpeechOutput = false,
                requiresApiKey = false,
                availableForCurrentProvider = true,
                supportsTemperature = false,
                maxOutputTokens = 4096
            )
        }
    }

    fun buildCompatibleParams(
        capabilities: ModelCapabilities,
        requireStructuredOutput: Boolean = true,
        compactOutputBudget: Boolean = false
    ): CompatibleGenerationParams {
        val safeThinking = if (capabilities.supportsThinkingConfig) {
            capabilities.recommendedThinkingLevel
                ?.takeIf { it in capabilities.supportedThinkingLevels }
                ?: capabilities.supportedThinkingLevels.firstOrNull()
        } else {
            null
        }
        val tokenBudget = if (compactOutputBudget) {
            capabilities.maxOutputTokens.coerceAtMost(2048).coerceIn(512, 8192)
        } else {
            capabilities.maxOutputTokens.coerceIn(512, 8192)
        }
        return CompatibleGenerationParams(
            useStructuredJsonMimeType = requireStructuredOutput && capabilities.supportsJsonSchema,
            useResponseSchema = requireStructuredOutput && capabilities.supportsJsonSchema,
            thinkingLevel = safeThinking,
            temperature = if (capabilities.supportsTemperature) 0.2 else null,
            maxOutputTokens = tokenBudget,
            useStreaming = capabilities.supportsStreaming
        )
    }
}

/**
 * Explicit compatibility matrix between container MIME types and AI provider audio endpoints.
 * Rejects unsupported container MIME types cleanly before network upload; never spoofs headers.
 */
object VoiceAudioCompatibilityRegistry {
    private val geminiSupportedMimes = setOf(
        "audio/mp4",
        "audio/m4a",
        "audio/aac",
        "audio/wav",
        "audio/x-wav",
        "audio/wave",
        "audio/ogg",
        "audio/webm",
        "audio/flac",
        "audio/mpeg",
        "audio/mp3"
    )

    fun supportedAudioMimeTypes(providerId: AiProviderId): Set<String> = when (providerId) {
        AiProviderId.FIREBASE_GEMINI,
        AiProviderId.GEMINI_DIRECT -> geminiSupportedMimes
        AiProviderId.OPENROUTER,
        AiProviderId.NVIDIA_NIM,
        AiProviderId.LOCAL_OLLAMA,
        AiProviderId.OFFLINE_NLP -> emptySet()
    }

    fun isMimeSupportedForProvider(providerId: AiProviderId, mimeType: String): Boolean {
        val clean = mimeType.trim().lowercase().substringBefore(';').trim()
        return clean in supportedAudioMimeTypes(providerId)
    }
}
