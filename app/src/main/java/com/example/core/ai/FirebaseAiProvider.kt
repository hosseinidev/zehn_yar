package com.example.core.ai

import android.util.Log
import com.example.core.data.prefs.AiProviderId
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.SpeechMetadata
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val TAG = "FirebaseAiProvider"
private const val PRIMARY_TIMEOUT_MS = 12_000L
private const val FALLBACK_TIMEOUT_MS = 15_000L
private const val MODEL_HYDROGEN = "gemini-4-hydrogen"
private const val MODEL_FLASH_LITE = "gemini-3.5-flash-lite"

class FirebaseAiProvider(
    private val customStreamExecutor: (suspend (modelId: String, request: AiTurnRequest, isAudio: Boolean, mimeType: String?) -> String)? = null
) : AiProvider {
    override val providerId: AiProviderId = AiProviderId.FIREBASE_GEMINI

    private val toolCallSchema = Schema.obj(
        properties = mapOf(
            "toolName" to Schema.enumeration(
                values = listOf(
                    "create_task",
                    "create_reminder",
                    "create_note",
                    "expand_task",
                    "complete_task",
                    "update_task",
                    "delete_task",
                    "search_tasks",
                    "search_notes",
                    "get_overdue_tasks",
                    "generate_daily_plan",
                    "search_user_memory",
                    "save_memory_fact"
                ),
                description = "Tool identifier to execute"
            ),
            "title" to Schema.string(description = "Concise 3-7 word Persian action title (never copy whole long sentence)", nullable = true),
            "description" to Schema.string(description = "Full nuances, conditions, people, locations, and details from user prompt", nullable = true),
            "listType" to Schema.string(description = "PRIMARY_FOCUS or BACKLOG_LIFE", nullable = true),
            "priority" to Schema.string(description = "URGENT, HIGH, MEDIUM, or LOW", nullable = true),
            "dayOffset" to Schema.integer(description = "Days from today: 0=today, 1=tomorrow", nullable = true),
            "hour24" to Schema.integer(description = "24-hour clock hour 0..23 if explicitly stated", nullable = true),
            "minute" to Schema.integer(description = "Minute 0..59 if explicitly stated", nullable = true),
            "estimatedMinutes" to Schema.integer(description = "Estimated duration in minutes if explicitly stated", nullable = true),
            "isFixedEvent" to Schema.boolean(description = "True for fixed appointments/classes/meetings", nullable = true),
            "category" to Schema.string(description = "Persian category name", nullable = true),
            "nextStepHint" to Schema.string(description = "Tiny first actionable step in Persian", nullable = true),
            "targetTaskId" to Schema.integer(description = "Existing task id if referencing one", nullable = true),
            "searchQuery" to Schema.string(description = "Search query in Persian", nullable = true),
            "noteContent" to Schema.string(description = "Content for note", nullable = true),
            "memoryKey" to Schema.string(description = "Key for memory fact", nullable = true),
            "memoryValue" to Schema.string(description = "Value for memory fact", nullable = true),
            "subSteps" to Schema.array(items = Schema.string(), description = "2-4 practical micro-steps for complex tasks", nullable = true),
            "recurrenceRule" to Schema.string(description = "NONE, DAILY, WEEKLY, MONTHLY, CUSTOM_HOURS, CUSTOM_DAYS, CUSTOM_WEEKS", nullable = true),
            "recurrenceInterval" to Schema.integer(description = "Interval count for recurrence rule (>=1)", nullable = true)
        ),
        optionalProperties = listOf(
            "title", "description", "listType", "priority", "dayOffset", "hour24", "minute",
            "estimatedMinutes", "isFixedEvent", "category", "nextStepHint", "targetTaskId",
            "searchQuery", "noteContent", "memoryKey", "memoryValue", "subSteps",
            "recurrenceRule", "recurrenceInterval"
        )
    )

    private val responseSchema = Schema.obj(
        properties = mapOf(
            "assistantReplyFa" to Schema.string(description = "Warm, concise Persian reply to user"),
            "followUpQuestionFa" to Schema.string(description = "Optional single clarifying question if time/detail is missing", nullable = true),
            "toolCalls" to Schema.array(items = toolCallSchema, description = "Structured tool actions to run")
        ),
        optionalProperties = listOf("followUpQuestionFa")
    )

    private val voiceResponseSchema = Schema.obj(
        properties = mapOf(
            "transcribedUserTextFa" to Schema.string(description = "Accurate Persian verbatim transcription of what the user said in the audio"),
            "assistantReplyFa" to Schema.string(description = "Warm, concise Persian reply to user"),
            "followUpQuestionFa" to Schema.string(description = "Optional single clarifying question if time/detail is missing", nullable = true),
            "toolCalls" to Schema.array(items = toolCallSchema, description = "Structured tool actions to run")
        ),
        optionalProperties = listOf("followUpQuestionFa")
    )

    private fun buildModel(
        modelName: String,
        params: CompatibleGenerationParams,
        sysInstr: String,
        schema: Schema = responseSchema
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        systemInstruction = content { text(sysInstr) },
        generationConfig = generationConfig {
            if (params.useStructuredJsonMimeType) {
                responseMimeType = "application/json"
            }
            if (params.useResponseSchema) {
                responseSchema = schema
            }
            maxOutputTokens = params.maxOutputTokens
            if (params.thinkingLevel == null) {
                params.temperature?.let { temperature = it.toFloat() }
            }
            params.thinkingLevel?.let { lvl ->
                thinkingConfig = thinkingConfig {
                    thinkingLevel = lvl
                }
            }
        }
    )

    @OptIn(PublicPreviewAPI::class)
    private fun buildTtsModel(modelName: String): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.AUDIO)
                speechConfig = SpeechConfig(
                    voice = Voice("Kore"),
                    languageCode = "fa-IR"
                )
            }
        )

    private val primaryTtsModel by lazy { buildTtsModel("gemini-3.8-flash-lite-tts") }
    private val fallbackTtsModel by lazy { buildTtsModel("gemini-3.8-flash-tts") }

    override suspend fun generateStructuredReply(request: AiTurnRequest): AiProviderResult {
        val requestedModel = request.preferredModelId
            .trim()
            .removePrefix("models/")
            .ifBlank { MODEL_HYDROGEN }

        return executeFirebaseTurn(
            request = request,
            requestedModel = requestedModel,
            isAudio = false,
            schema = responseSchema,
            audioBytes = null,
            mimeType = null
        ) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(request.promptWithContext).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) buffer.append(delta)
            }
            buffer.toString()
        }
    }

    suspend fun generateStructuredReplyFromAudio(
        audioBytes: ByteArray,
        mimeType: String,
        request: AiTurnRequest
    ): AiProviderResult {
        val requestedModel = request.preferredModelId
            .trim()
            .removePrefix("models/")
            .ifBlank { MODEL_HYDROGEN }

        val audioPrompt = content {
            inlineData(audioBytes, mimeType)
            text(
                """
                به این فایل صوتی فارسی با دقت گوش بده.
                ۱) ابتدا عین صحبت کاربر را به فارسی روان در فیلد transcribedUserTextFa بنویس. اگر صدا نامفهوم یا سکوت بود، عبارت «(صدایی شنیده نشد)» بگذار.
                ۲) سپس مطابق بافت زیر، منظور کاربر را بفهم و پاسخ و toolCalls مناسب را برگردان:
                ${request.promptWithContext}
                """.trimIndent()
            )
        }

        return executeFirebaseTurn(
            request = request,
            requestedModel = requestedModel,
            isAudio = true,
            schema = voiceResponseSchema,
            audioBytes = audioBytes,
            mimeType = mimeType
        ) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(audioPrompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) buffer.append(delta)
            }
            buffer.toString()
        }
    }

    private suspend fun executeFirebaseTurn(
        request: AiTurnRequest,
        requestedModel: String,
        isAudio: Boolean,
        schema: Schema,
        audioBytes: ByteArray?,
        mimeType: String?,
        streamBlock: suspend (GenerativeModel) -> String
    ): AiProviderResult {
        val startMs = System.currentTimeMillis()
        val requestedCaps = AiModelCapabilityRegistry.resolve(providerId, requestedModel)
        val rawChain = buildFirebaseModelChain(
            preferredModelId = requestedModel,
            autoFailoverEnabled = request.autoFailoverEnabled,
            requireAudio = isAudio
        )
        val requestedUsable = requestedCaps.availableForCurrentProvider &&
            ((!isAudio && requestedCaps.supportsText) || (isAudio && requestedCaps.supportsAudioInput))
        val validFallbackChain = rawChain.filter { candidate ->
            val caps = AiModelCapabilityRegistry.resolve(providerId, candidate)
            caps.availableForCurrentProvider &&
                ((!isAudio && caps.supportsText) || (isAudio && caps.supportsAudioInput))
        }

        if (!requestedUsable) {
            val cat = if (isAudio && !requestedCaps.supportsAudioInput && requestedCaps.supportsText) {
                AiErrorCategory.UNSUPPORTED_MODALITY
            } else {
                AiErrorCategory.INVALID_MODEL
            }
            val meta = AiDiagnosticMetadata(
                requestId = request.requestId,
                providerId = providerId,
                modelId = requestedModel,
                audioBytes = audioBytes?.size,
                mimeType = mimeType,
                processingStage = if (isAudio) "FIREBASE_AUDIO_CAPABILITY_CHECK" else "FIREBASE_TEXT_CAPABILITY_CHECK",
                latencyMs = System.currentTimeMillis() - startMs,
                errorCategory = cat
            )
            AiDiagnosticsRecorder.record(meta)
            if (!request.autoFailoverEnabled || validFallbackChain.isEmpty()) {
                return AiProviderResult.Failure(
                    providerId = providerId,
                    modelId = requestedModel,
                    message = AiErrorClassifier.friendlyMessageFa(cat, requestedModel, isAudio),
                    isTransient = false,
                    latencyMs = meta.latencyMs,
                    errorCategory = cat,
                    diagnostics = meta
                )
            }
        }

        val chain = validFallbackChain.ifEmpty { rawChain }

        var lastFailure: AiProviderResult.Failure? = null
        val failoverReasons = mutableListOf<String>()
        val unavailableModels = mutableListOf<String>()
        if (!requestedUsable) {
            failoverReasons += "$requestedModel: ${AiErrorCategory.INVALID_MODEL.labelFa}"
            unavailableModels += requestedModel
        }

        for ((index, candidateModel) in chain.withIndex()) {
            currentCoroutineContext().ensureActive()
            val caps = AiModelCapabilityRegistry.resolve(providerId, candidateModel)
            val params = AiModelCapabilityRegistry.buildCompatibleParams(
                capabilities = caps,
                requireStructuredOutput = true,
                compactOutputBudget = request.contextBudgetMode == ContextBudgetMode.FAST_ACTION
            )
            val timeoutMs = if (index == 0) PRIMARY_TIMEOUT_MS else FALLBACK_TIMEOUT_MS
            val attemptStart = System.currentTimeMillis()

            try {
                val rawText = withTimeout(timeoutMs) {
                    if (customStreamExecutor != null) {
                        customStreamExecutor.invoke(candidateModel, request, isAudio, mimeType)
                    } else {
                        val model = buildModel(
                            modelName = candidateModel,
                            params = params,
                            sysInstr = request.systemInstruction,
                            schema = schema
                        )
                        streamBlock(model)
                    }
                }
                val attemptLatency = System.currentTimeMillis() - attemptStart

                if (rawText.isBlank()) {
                    val emptyCat = AiErrorCategory.EMPTY_RESPONSE
                    val meta = AiDiagnosticMetadata(
                        requestId = request.requestId,
                        providerId = providerId,
                        modelId = candidateModel,
                        audioBytes = audioBytes?.size,
                        mimeType = mimeType,
                        processingStage = if (isAudio) "FIREBASE_AUDIO_EMPTY" else "FIREBASE_TEXT_EMPTY",
                        latencyMs = attemptLatency,
                        errorCategory = emptyCat
                    )
                    AiDiagnosticsRecorder.record(meta)
                    lastFailure = AiProviderResult.Failure(
                        providerId = providerId,
                        modelId = candidateModel,
                        message = AiErrorClassifier.friendlyMessageFa(emptyCat, null, isAudio),
                        isTransient = true,
                        latencyMs = System.currentTimeMillis() - startMs,
                        errorCategory = emptyCat,
                        diagnostics = meta
                    )
                    failoverReasons += "$candidateModel: پاسخ خالی"
                    continue
                }

                val detailed = AiJsonParser.parseStructuredReplyDetailed(rawText)
                if (detailed.isTruncatedOrIncomplete) {
                    val truncCat = AiErrorCategory.MAX_TOKENS
                    val meta = AiDiagnosticMetadata(
                        requestId = request.requestId,
                        providerId = providerId,
                        modelId = candidateModel,
                        audioBytes = audioBytes?.size,
                        mimeType = mimeType,
                        processingStage = if (isAudio) "FIREBASE_AUDIO_TRUNCATED" else "FIREBASE_TEXT_TRUNCATED",
                        latencyMs = attemptLatency,
                        finishReason = "TRUNCATED_JSON",
                        errorCategory = truncCat
                    )
                    AiDiagnosticsRecorder.record(meta)
                    lastFailure = AiProviderResult.Failure(
                        providerId = providerId,
                        modelId = candidateModel,
                        message = AiErrorClassifier.friendlyMessageFa(truncCat, "truncated", isAudio),
                        isTransient = true,
                        latencyMs = System.currentTimeMillis() - startMs,
                        errorCategory = truncCat,
                        diagnostics = meta,
                        recoveredTranscriptFa = detailed.reply.transcribedUserTextFa
                    )
                    failoverReasons += "$candidateModel: خروجی ناقص"
                    continue
                }

                val totalLatency = System.currentTimeMillis() - startMs
                val successMeta = AiDiagnosticMetadata(
                    requestId = request.requestId,
                    providerId = providerId,
                    modelId = candidateModel,
                    audioBytes = audioBytes?.size,
                    mimeType = mimeType,
                    processingStage = if (isAudio) "FIREBASE_AUDIO_OK" else "FIREBASE_TEXT_OK",
                    latencyMs = totalLatency,
                    finishReason = "STOP",
                    errorCategory = AiErrorCategory.NONE
                )
                AiDiagnosticsRecorder.record(successMeta)

                val failoverNote = if (candidateModel != requestedModel && failoverReasons.isNotEmpty()) {
                    "انتقال خودکار مدل از $requestedModel به $candidateModel (${failoverReasons.last()})"
                } else null

                return AiProviderResult.Success(
                    structured = detailed.reply,
                    providerId = providerId,
                    modelId = candidateModel,
                    latencyMs = totalLatency,
                    rawOutputLength = rawText.length,
                    requestedModelId = requestedModel,
                    actualResponderModelId = candidateModel,
                    failoverReasonFa = failoverNote,
                    diagnostics = successMeta
                )
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                val classified = AiErrorClassifier.classifyThrowable(e, isAudio)
                val meta = AiDiagnosticMetadata(
                    requestId = request.requestId,
                    providerId = providerId,
                    modelId = candidateModel,
                    audioBytes = audioBytes?.size,
                    mimeType = mimeType,
                    processingStage = if (isAudio) "FIREBASE_AUDIO_TIMEOUT" else "FIREBASE_TEXT_TIMEOUT",
                    latencyMs = System.currentTimeMillis() - attemptStart,
                    finishReason = "TIMEOUT",
                    errorCategory = classified.category
                )
                AiDiagnosticsRecorder.record(meta)
                Log.w(TAG, "Model $candidateModel timed out (${request.requestId})")
                lastFailure = AiProviderResult.Failure(
                    providerId = providerId,
                    modelId = candidateModel,
                    message = classified.friendlyMessageFa,
                    isTransient = true,
                    latencyMs = System.currentTimeMillis() - startMs,
                    errorCategory = classified.category,
                    diagnostics = meta
                )
                failoverReasons += "$candidateModel: پایان مهلت پاسخ‌گویی"
            } catch (e: CancellationException) {
                throw e
            } catch (e: JSONException) {
                val cat = AiErrorCategory.INVALID_JSON
                val meta = AiDiagnosticMetadata(
                    requestId = request.requestId,
                    providerId = providerId,
                    modelId = candidateModel,
                    audioBytes = audioBytes?.size,
                    mimeType = mimeType,
                    processingStage = if (isAudio) "FIREBASE_AUDIO_JSON_ERR" else "FIREBASE_TEXT_JSON_ERR",
                    latencyMs = System.currentTimeMillis() - attemptStart,
                    errorCategory = cat
                )
                AiDiagnosticsRecorder.record(meta)
                lastFailure = AiProviderResult.Failure(
                    providerId = providerId,
                    modelId = candidateModel,
                    message = AiErrorClassifier.friendlyMessageFa(cat, null, isAudio),
                    isTransient = true,
                    latencyMs = System.currentTimeMillis() - startMs,
                    errorCategory = cat,
                    diagnostics = meta
                )
                failoverReasons += "$candidateModel: ساختار JSON نامعتبر"
            } catch (e: Exception) {
                val classified = AiErrorClassifier.classifyThrowable(e, isAudio)
                val meta = AiDiagnosticMetadata(
                    requestId = request.requestId,
                    providerId = providerId,
                    modelId = candidateModel,
                    audioBytes = audioBytes?.size,
                    mimeType = mimeType,
                    processingStage = if (isAudio) "FIREBASE_AUDIO_ERR" else "FIREBASE_TEXT_ERR",
                    latencyMs = System.currentTimeMillis() - attemptStart,
                    finishReason = classified.finishReasonName,
                    errorCategory = classified.category
                )
                AiDiagnosticsRecorder.record(meta)
                Log.w(TAG, "Firebase model $candidateModel failed: ${classified.category}", e)

                if (classified.category == AiErrorCategory.INVALID_MODEL) {
                    unavailableModels += candidateModel
                }

                val canModelFailover = request.autoFailoverEnabled &&
                    AiErrorClassifier.isModelFailoverEligibleCategory(classified.category) &&
                    index < chain.lastIndex

                val distinctUnavailable = unavailableModels.distinct()
                val explicitMessage = if (
                    classified.category == AiErrorCategory.INVALID_MODEL &&
                    !canModelFailover &&
                    distinctUnavailable.size >= 2
                ) {
                    "هیچ‌کدام از مدل‌های (${distinctUnavailable.joinToString(" و ")}) روی این پروژه Firebase در دسترس نیستند. [code=INVALID_MODEL]"
                } else {
                    classified.friendlyMessageFa
                }

                val failure = AiProviderResult.Failure(
                    providerId = providerId,
                    modelId = candidateModel,
                    message = explicitMessage,
                    isTransient = classified.retryable,
                    latencyMs = System.currentTimeMillis() - startMs,
                    errorCategory = classified.category,
                    diagnostics = meta
                )
                lastFailure = failure

                // Fail over to next model candidate (e.g. 4 <-> 3.5) on model-level errors when auto-failover is enabled,
                // while NEVER bypassing auth/app-check/safety/cancellation.
                if (!canModelFailover) {
                    return failure
                }
                failoverReasons += "$candidateModel: ${classified.category.labelFa}"
            }
        }

        return lastFailure ?: AiProviderResult.Failure(
            providerId = providerId,
            modelId = requestedModel,
            message = AiErrorClassifier.friendlyMessageFa(AiErrorCategory.OTHER, null, isAudio),
            isTransient = true,
            latencyMs = System.currentTimeMillis() - startMs,
            errorCategory = AiErrorCategory.OTHER
        )
    }

    @OptIn(PublicPreviewAPI::class)
    suspend fun synthesizePersianSpeechWav(text: String): ByteArray {
        val cleanText = text
            .replace(Regex("[*_`#>-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(1500)
        if (cleanText.isBlank()) throw IllegalArgumentException("متنی برای خوانش وجود ندارد.")

        val ttsPrompt = content {
            text(
                text = cleanText,
                speechMetadata = SpeechMetadata(style = "calm, clear, warm natural Iranian Persian")
            )
        }

        val response = try {
            withTimeout(PRIMARY_TIMEOUT_MS) {
                primaryTtsModel.generateContent(ttsPrompt)
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary TTS timed out; falling back to gemini-3.8-flash-tts", e)
            withTimeout(FALLBACK_TIMEOUT_MS) {
                fallbackTtsModel.generateContent(ttsPrompt)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val classified = AiErrorClassifier.classifyThrowable(e)
            if (!classified.retryable) throw e
            Log.w(TAG, "Primary TTS transient failure; falling back to gemini-3.8-flash-tts", e)
            withTimeout(FALLBACK_TIMEOUT_MS) {
                fallbackTtsModel.generateContent(ttsPrompt)
            }
        }

        val part = response.candidates.firstOrNull()?.content?.parts
            ?.firstOrNull { it is InlineDataPart } as? InlineDataPart
            ?: throw IllegalStateException("خروجی صوتی از سرویس تولید گفتار دریافت نشد.")

        return part.inlineData
    }

    companion object {
        /**
         * Loop-free bidirectional failover chain (`P4-GEMINI-01`):
         * - gemini-4-hydrogen -> [gemini-4-hydrogen, gemini-3.5-flash-lite]
         * - gemini-3.5-flash-lite -> [gemini-3.5-flash-lite, gemini-4-hydrogen]
         * - other supported Firebase models -> [preferred, gemini-3.5-flash-lite, gemini-4-hydrogen]
         */
        fun buildFirebaseModelChain(
            preferredModelId: String,
            autoFailoverEnabled: Boolean,
            requireAudio: Boolean = false
        ): List<String> {
            val primary = preferredModelId.trim().removePrefix("models/").ifBlank { MODEL_HYDROGEN }
            val candidates = if (!autoFailoverEnabled) {
                listOf(primary)
            } else {
                when (primary) {
                    MODEL_HYDROGEN -> listOf(MODEL_HYDROGEN, MODEL_FLASH_LITE)
                    MODEL_FLASH_LITE -> listOf(MODEL_FLASH_LITE, MODEL_HYDROGEN)
                    else -> listOf(primary, MODEL_FLASH_LITE, MODEL_HYDROGEN).distinct()
                }
            }
            return candidates.filter { modelId ->
                val caps = AiModelCapabilityRegistry.resolve(AiProviderId.FIREBASE_GEMINI, modelId)
                caps.availableForCurrentProvider && (!requireAudio || caps.supportsAudioInput)
            }.ifEmpty { listOf(primary) }
        }
    }
}

data class ParsedStructuredOutput(
    val reply: AiStructuredReply,
    val isTruncatedOrIncomplete: Boolean = false,
    val hadParseRecovery: Boolean = false
)

object AiJsonParser {

    fun parseStructuredReply(raw: String): AiStructuredReply {
        val detailed = parseStructuredReplyDetailed(raw)
        if (detailed.isTruncatedOrIncomplete) {
            throw JSONException("Truncated JSON output recovered only partial text")
        }
        return detailed.reply
    }

    fun parseStructuredReplyDetailed(raw: String): ParsedStructuredOutput {
        val trimmed = raw.trim()
        val unwrapped = stripMarkdownCodeFences(trimmed)
        val exactSlice = findCompleteJsonObjectSlice(unwrapped)
        if (exactSlice != null) {
            val obj = JSONObject(exactSlice)
            return ParsedStructuredOutput(
                reply = parseJsonObjectStrict(obj),
                isTruncatedOrIncomplete = false,
                hadParseRecovery = false
            )
        }

        // Output is truncated or lacks closing braces: recover ONLY transcribedUserTextFa & plain text,
        // NEVER execute incomplete toolCalls.
        val recoveredTranscript = extractSafeStringField(unwrapped, "transcribedUserTextFa")
        val recoveredReply = extractSafeStringField(unwrapped, "assistantReplyFa")
            ?: "پاسخ مدل ناقص دریافت شد؛ لطفاً دوباره تلاش کن."
        return ParsedStructuredOutput(
            reply = AiStructuredReply(
                assistantReplyFa = recoveredReply,
                followUpQuestionFa = null,
                toolCalls = emptyList(),
                transcribedUserTextFa = recoveredTranscript
            ),
            isTruncatedOrIncomplete = true,
            hadParseRecovery = true
        )
    }

    private fun parseJsonObjectStrict(obj: JSONObject): AiStructuredReply {
        val reply = obj.optString("assistantReplyFa").trim().ifBlank {
            "متوجه شدم، بررسی کردم."
        }
        val followUp = obj.optString("followUpQuestionFa").takeIf {
            it.isNotBlank() && it != "null"
        }
        val transcribed = obj.optString("transcribedUserTextFa").takeIf {
            it.isNotBlank() && it != "null"
        }
        val callsArr = obj.optJSONArray("toolCalls") ?: JSONArray()
        val calls = buildList {
            for (i in 0 until callsArr.length()) {
                val c = callsArr.optJSONObject(i) ?: continue
                val name = c.optString("toolName").trim()
                if (name.isBlank()) continue
                val subArr = c.optJSONArray("subSteps")
                val subs = buildList {
                    if (subArr != null) {
                        for (j in 0 until subArr.length()) {
                            subArr.optString(j).takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                }
                val rawHour = c.optStrictInt("hour24")?.takeIf { it in 0..23 }
                val rawMin = c.optStrictInt("minute")?.takeIf { it in 0..59 }
                add(
                    AiToolCall(
                        toolName = name,
                        title = c.optNullableString("title"),
                        description = c.optNullableString("description"),
                        listType = c.optNullableString("listType"),
                        priority = c.optNullableString("priority"),
                        dayOffset = c.optStrictInt("dayOffset"),
                        hour24 = rawHour,
                        minute = rawMin,
                        estimatedMinutes = c.optStrictInt("estimatedMinutes")?.takeIf { it > 0 },
                        isFixedEvent = c.optStrictBoolean("isFixedEvent"),
                        category = c.optNullableString("category"),
                        nextStepHint = c.optNullableString("nextStepHint"),
                        targetTaskId = c.optStrictLong("targetTaskId"),
                        searchQuery = c.optNullableString("searchQuery"),
                        noteContent = c.optNullableString("noteContent"),
                        memoryKey = c.optNullableString("memoryKey"),
                        memoryValue = c.optNullableString("memoryValue"),
                        subSteps = subs,
                        recurrenceRule = c.optNullableString("recurrenceRule"),
                        recurrenceInterval = c.optStrictInt("recurrenceInterval")?.takeIf { it >= 1 }
                    )
                )
            }
        }
        return AiStructuredReply(
            assistantReplyFa = reply,
            followUpQuestionFa = followUp,
            toolCalls = calls,
            transcribedUserTextFa = transcribed
        )
    }

    private fun stripMarkdownCodeFences(raw: String): String {
        val clean = raw.trim()
        if (!clean.startsWith("```")) return clean
        val withoutFirstLine = clean.substringAfter('\n', clean)
        return withoutFirstLine.substringBeforeLast("```").trim()
    }

    private fun findCompleteJsonObjectSlice(raw: String): String? {
        val start = raw.indexOf('{')
        if (start < 0) return null
        var inString = false
        var escaped = false
        var depth = 0
        for (i in start until raw.length) {
            val ch = raw[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                when (ch) {
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            val candidate = raw.substring(start, i + 1)
                            if (runCatching { JSONObject(candidate) }.isSuccess) {
                                return candidate
                            }
                        }
                    }
                }
            }
        }
        return null
    }

    fun extractSafeStringField(raw: String, fieldName: String): String? {
        val regex = Regex("\"${Regex.escape(fieldName)}\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val match = regex.find(raw) ?: return null
        val decoded = runCatching {
            JSONObject("{\"v\":\"${match.groupValues[1]}\"}").getString("v")
        }.getOrNull()?.trim()
        return decoded?.takeIf { it.isNotBlank() && it != "null" }
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val rawVal = opt(key)
        if (rawVal is JSONObject || rawVal is JSONArray) return null
        val s = rawVal?.toString()?.trim().orEmpty()
        return if (s.isBlank() || s == "null") null else s
    }

    private fun JSONObject.optStrictInt(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        return when (val v = opt(key)) {
            is Int -> v
            is Long -> if (v in Int.MIN_VALUE..Int.MAX_VALUE) v.toInt() else null
            is Double -> if (v.isFinite() && v % 1.0 == 0.0 && v in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) v.toInt() else null
            is Number -> v.toInt()
            is String -> {
                val clean = PersianTextNormalizer.toAsciiDigits(v.trim())
                clean.toIntOrNull()
            }
            else -> null
        }
    }

    private fun JSONObject.optStrictLong(key: String): Long? {
        if (!has(key) || isNull(key)) return null
        return when (val v = opt(key)) {
            is Long -> v
            is Int -> v.toLong()
            is Double -> if (v.isFinite() && v % 1.0 == 0.0) v.toLong() else null
            is Number -> v.toLong()
            is String -> PersianTextNormalizer.toAsciiDigits(v.trim()).toLongOrNull()
            else -> null
        }
    }

    private fun JSONObject.optStrictBoolean(key: String): Boolean? {
        if (!has(key) || isNull(key)) return null
        return when (val v = opt(key)) {
            is Boolean -> v
            is String -> when (v.trim().lowercase()) {
                "true" -> true
                "false" -> false
                else -> null
            }
            else -> null
        }
    }
}
