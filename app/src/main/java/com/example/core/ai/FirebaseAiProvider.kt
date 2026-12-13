package com.example.core.ai

import android.util.Log
import com.example.core.data.prefs.AiProviderId
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ResponseStoppedException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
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
import org.json.JSONObject

private const val TAG = "FirebaseAiProvider"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val DEFAULT_FIREBASE_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_FIREBASE_MODEL = "gemini-3.5-flash-lite"

private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

class FirebaseAiProvider : AiProvider {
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
        level: ThinkingLevel,
        sysInstr: String,
        schema: Schema = responseSchema
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        systemInstruction = content { text(sysInstr) },
        generationConfig = generationConfig {
            responseMimeType = "application/json"
            responseSchema = schema
            maxOutputTokens = 8192
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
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

    private fun isTransient(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException || e is ResponseStoppedException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_HTTP_REGEX.containsMatchIn(msg) || TRANSIENT_PHRASES.any { it in msg }
        }
        val msg = e.message.orEmpty().lowercase()
        return "timeout" in msg || "unable to resolve host" in msg || "connection" in msg ||
            "max_tokens" in msg || "content generation stopped" in msg
    }

    private fun resolveThinkingLevel(modelId: String): ThinkingLevel {
        val lower = modelId.lowercase()
        return if ("lite" in lower || "flash" in lower) ThinkingLevel.MINIMAL else ThinkingLevel.LOW
    }

    override suspend fun generateStructuredReply(request: AiTurnRequest): AiProviderResult {
        val startMs = System.currentTimeMillis()
        val chosenPrimary = request.preferredModelId
            .trim()
            .removePrefix("models/")
            .ifBlank { DEFAULT_FIREBASE_MODEL }

        val primaryModel = buildModel(
            chosenPrimary,
            resolveThinkingLevel(chosenPrimary),
            request.systemInstruction
        )
        val fallbackModel = buildModel(
            FALLBACK_FIREBASE_MODEL,
            ThinkingLevel.MINIMAL,
            request.systemInstruction
        )

        var usedModel = chosenPrimary
        try {
            val partialBuffer = StringBuilder()
            val jsonText = try {
                withTimeout(PRIMARY_TIMEOUT_MS) {
                    primaryModel.generateContentStream(request.promptWithContext).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) partialBuffer.append(delta)
                    }
                    partialBuffer.toString()
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                if (chosenPrimary == FALLBACK_FIREBASE_MODEL) throw e
                Log.w(TAG, "Primary model $chosenPrimary timed out; failing over to $FALLBACK_FIREBASE_MODEL", e)
                usedModel = FALLBACK_FIREBASE_MODEL
                withTimeout(FALLBACK_TIMEOUT_MS) {
                    val buffer = StringBuilder()
                    fallbackModel.generateContentStream(request.promptWithContext).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) buffer.append(delta)
                    }
                    buffer.toString()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val partialStr = partialBuffer.toString()
                val repairedPartial = if (e is ResponseStoppedException && partialStr.contains("\"assistantReplyFa\"")) {
                    runCatching { AiJsonParser.parseStructuredReply(partialStr); partialStr }.getOrNull()
                } else null
                if (repairedPartial != null) {
                    repairedPartial
                } else {
                    if (!isTransient(e) || chosenPrimary == FALLBACK_FIREBASE_MODEL) throw e
                    Log.w(TAG, "Primary model $chosenPrimary hit recoverable error; failing over to $FALLBACK_FIREBASE_MODEL", e)
                    usedModel = FALLBACK_FIREBASE_MODEL
                    withTimeout(FALLBACK_TIMEOUT_MS) {
                        val buffer = StringBuilder()
                        fallbackModel.generateContentStream(request.promptWithContext).collect { chunk ->
                            val delta = chunk.text
                            if (!delta.isNullOrEmpty()) buffer.append(delta)
                        }
                        buffer.toString()
                    }
                }
            }

            if (jsonText.isBlank()) {
                return AiProviderResult.Failure(
                    providerId = providerId,
                    modelId = usedModel,
                    message = "پاسخ خالی از مدل دریافت شد.",
                    isTransient = true,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }

            val parsed = AiJsonParser.parseStructuredReply(jsonText)
            return AiProviderResult.Success(
                structured = parsed,
                providerId = providerId,
                modelId = usedModel,
                latencyMs = System.currentTimeMillis() - startMs,
                rawOutputLength = jsonText.length
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Firebase AI timed out", e)
            return AiProviderResult.Failure(
                providerId = providerId,
                modelId = usedModel,
                message = "زمان پاسخ‌گویی مدل به پایان رسید.",
                isTransient = true,
                latencyMs = System.currentTimeMillis() - startMs
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI error", e)
            return AiProviderResult.Failure(
                providerId = providerId,
                modelId = usedModel,
                message = toFriendlyAiErrorFa(e.localizedMessage),
                isTransient = isTransient(e),
                latencyMs = System.currentTimeMillis() - startMs
            )
        }
    }

    suspend fun generateStructuredReplyFromAudio(
        audioBytes: ByteArray,
        mimeType: String,
        request: AiTurnRequest
    ): AiProviderResult {
        val startMs = System.currentTimeMillis()
        val chosenPrimary = request.preferredModelId
            .trim()
            .removePrefix("models/")
            .ifBlank { DEFAULT_FIREBASE_MODEL }

        val primaryModel = buildModel(
            chosenPrimary,
            resolveThinkingLevel(chosenPrimary),
            request.systemInstruction,
            voiceResponseSchema
        )
        val fallbackModel = buildModel(
            FALLBACK_FIREBASE_MODEL,
            ThinkingLevel.MINIMAL,
            request.systemInstruction,
            voiceResponseSchema
        )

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

        var usedModel = chosenPrimary
        return try {
            val jsonText = try {
                withTimeout(PRIMARY_TIMEOUT_MS) {
                    val buffer = StringBuilder()
                    primaryModel.generateContentStream(audioPrompt).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) buffer.append(delta)
                    }
                    buffer.toString()
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                if (chosenPrimary == FALLBACK_FIREBASE_MODEL) throw e
                Log.w(TAG, "Audio turn primary $chosenPrimary timed out; falling back", e)
                usedModel = FALLBACK_FIREBASE_MODEL
                withTimeout(FALLBACK_TIMEOUT_MS) {
                    val buffer = StringBuilder()
                    fallbackModel.generateContentStream(audioPrompt).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) buffer.append(delta)
                    }
                    buffer.toString()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isTransient(e) || chosenPrimary == FALLBACK_FIREBASE_MODEL) throw e
                Log.w(TAG, "Audio turn $chosenPrimary transient error; falling back", e)
                usedModel = FALLBACK_FIREBASE_MODEL
                withTimeout(FALLBACK_TIMEOUT_MS) {
                    val buffer = StringBuilder()
                    fallbackModel.generateContentStream(audioPrompt).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) buffer.append(delta)
                    }
                    buffer.toString()
                }
            }

            if (jsonText.isBlank()) {
                return AiProviderResult.Failure(
                    providerId = providerId,
                    modelId = usedModel,
                    message = "پاسخ خالی از پردازش صوتی دریافت شد.",
                    isTransient = true,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }

            val parsed = AiJsonParser.parseStructuredReply(jsonText)
            AiProviderResult.Success(
                structured = parsed,
                providerId = providerId,
                modelId = usedModel,
                latencyMs = System.currentTimeMillis() - startMs,
                rawOutputLength = jsonText.length
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Firebase AI audio timed out", e)
            AiProviderResult.Failure(
                providerId = providerId,
                modelId = usedModel,
                message = "زمان پردازش پیام صوتی به پایان رسید.",
                isTransient = true,
                latencyMs = System.currentTimeMillis() - startMs
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI audio error", e)
            AiProviderResult.Failure(
                providerId = providerId,
                modelId = usedModel,
                message = toFriendlyAiErrorFa(e.localizedMessage),
                isTransient = isTransient(e),
                latencyMs = System.currentTimeMillis() - startMs
            )
        }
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
            if (!isTransient(e)) throw e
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
}

object AiJsonParser {
    fun parseStructuredReply(raw: String): AiStructuredReply {
        val cleaned = extractJsonObject(raw)
        val obj = JSONObject(cleaned)
        val reply = obj.optString("assistantReplyFa").ifBlank {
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
                add(
                    AiToolCall(
                        toolName = name,
                        title = c.optNullableString("title"),
                        description = c.optNullableString("description"),
                        listType = c.optNullableString("listType"),
                        priority = c.optNullableString("priority"),
                        dayOffset = c.optNullableInt("dayOffset"),
                        hour24 = c.optNullableInt("hour24"),
                        minute = c.optNullableInt("minute"),
                        estimatedMinutes = c.optNullableInt("estimatedMinutes"),
                        isFixedEvent = if (c.has("isFixedEvent") && !c.isNull("isFixedEvent")) c.optBoolean("isFixedEvent") else null,
                        category = c.optNullableString("category"),
                        nextStepHint = c.optNullableString("nextStepHint"),
                        targetTaskId = if (c.has("targetTaskId") && !c.isNull("targetTaskId")) c.optLong("targetTaskId") else null,
                        searchQuery = c.optNullableString("searchQuery"),
                        noteContent = c.optNullableString("noteContent"),
                        memoryKey = c.optNullableString("memoryKey"),
                        memoryValue = c.optNullableString("memoryValue"),
                        subSteps = subs,
                        recurrenceRule = c.optNullableString("recurrenceRule"),
                        recurrenceInterval = c.optNullableInt("recurrenceInterval")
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

    private fun extractJsonObject(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) return trimmed
        val start = trimmed.indexOf('{')
        if (start < 0) return trimmed
        val end = trimmed.lastIndexOf('}')
        if (end > start) {
            val slice = trimmed.substring(start, end + 1)
            val valid = runCatching { JSONObject(slice) }.isSuccess
            if (valid) return slice
        }
        // Recover partial JSON when truncated mid-output (e.g. MAX_TOKENS)
        return repairTruncatedJson(trimmed.substring(start))
    }

    private fun repairTruncatedJson(fragment: String): String {
        val sb = StringBuilder(fragment.trimEnd())
        var inString = false
        var escaped = false
        val stack = ArrayDeque<Char>()
        for (ch in sb) {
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
                    '{', '[' -> stack.addLast(ch)
                    '}' -> if (stack.lastOrNull() == '{') stack.removeLast()
                    ']' -> if (stack.lastOrNull() == '[') stack.removeLast()
                }
            }
        }
        if (inString) sb.append('"')
        val cleanStr = sb.toString().trimEnd().trimEnd(',', ':')
        val out = StringBuilder(cleanStr)
        while (stack.isNotEmpty()) {
            out.append(if (stack.removeLast() == '{') '}' else ']')
        }
        return out.toString()
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val s = optString(key).trim()
        return if (s.isBlank() || s == "null") null else s
    }

    private fun JSONObject.optNullableInt(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        return optInt(key)
    }
}
