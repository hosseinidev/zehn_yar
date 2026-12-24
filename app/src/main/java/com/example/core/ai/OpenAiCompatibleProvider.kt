package com.example.core.ai

import android.util.Log
import com.example.core.data.prefs.AiProviderId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private const val TAG = "OpenAiCompatible"

class OpenAiCompatibleProvider(
    override val providerId: AiProviderId,
    private val baseUrlProvider: () -> String,
    private val apiKeyProvider: () -> String,
    private val requiresApiKey: Boolean = true,
    private val client: OkHttpClient = defaultClient
) : AiProvider {

    override suspend fun generateStructuredReply(request: AiTurnRequest): AiProviderResult {
        val startMs = System.currentTimeMillis()
        val modelId = request.preferredModelId.trim()
        val apiKey = apiKeyProvider().trim()

        if (requiresApiKey && apiKey.isBlank()) {
            val cat = AiErrorCategory.AUTH_FAILURE
            val meta = AiDiagnosticMetadata(
                requestId = request.requestId,
                providerId = providerId,
                modelId = modelId,
                processingStage = "OPENAI_COMPAT_AUTH_PRECHECK",
                errorCategory = cat
            )
            AiDiagnosticsRecorder.record(meta)
            return AiProviderResult.Failure(
                providerId = providerId,
                modelId = modelId,
                message = "کلید API برای ${providerId.displayNameFa} تنظیم نشده است.",
                isTransient = false,
                latencyMs = 0,
                errorCategory = cat,
                diagnostics = meta
            )
        }

        val caps = AiModelCapabilityRegistry.resolve(providerId, modelId)
        if (!caps.availableForCurrentProvider || (request.requireAudioInput && !caps.supportsAudioInput)) {
            val cat = if (request.requireAudioInput && !caps.supportsAudioInput) {
                AiErrorCategory.UNSUPPORTED_MODALITY
            } else {
                AiErrorCategory.INVALID_MODEL
            }
            val meta = AiDiagnosticMetadata(
                requestId = request.requestId,
                providerId = providerId,
                modelId = modelId,
                processingStage = "OPENAI_COMPAT_CAPABILITY",
                errorCategory = cat
            )
            AiDiagnosticsRecorder.record(meta)
            return AiProviderResult.Failure(
                providerId = providerId,
                modelId = modelId,
                message = AiErrorClassifier.friendlyMessageFa(cat, modelId, request.requireAudioInput),
                isTransient = false,
                latencyMs = System.currentTimeMillis() - startMs,
                errorCategory = cat,
                diagnostics = meta
            )
        }

        val compatParams = AiModelCapabilityRegistry.buildCompatibleParams(
            capabilities = caps,
            requireStructuredOutput = true
        )

        val jsonSchemaHint = """
خروجی را دقیقاً در قالب یک JSON معتبر با این ساختار برگردان (بدون متن اضافی):
{
  "assistantReplyFa": "پاسخ کوتاه و صمیمی فارسی",
  "followUpQuestionFa": null,
  "toolCalls": [
    {
      "toolName": "create_task | create_reminder | create_note | expand_task | complete_task | update_task | delete_task | search_tasks | search_notes | get_overdue_tasks | generate_daily_plan | search_user_memory | save_memory_fact",
      "title": "عنوان کوتاه ۳ تا ۷ کلمه‌ای",
      "description": "جزئیات و ظرافت‌های کامل یا null",
      "listType": "PRIMARY_FOCUS",
      "priority": "MEDIUM",
      "dayOffset": 0,
      "hour24": null,
      "minute": null,
      "estimatedMinutes": null,
      "isFixedEvent": false,
      "category": "عمومی",
      "nextStepHint": null,
      "targetTaskId": null,
      "searchQuery": null,
      "noteContent": null,
      "memoryKey": null,
      "memoryValue": null,
      "subSteps": [],
      "recurrenceRule": null,
      "recurrenceInterval": null
    }
  ]
}
""".trimIndent()

        val payload = JSONObject().apply {
            put("model", modelId)
            compatParams.temperature?.let { put("temperature", it) }
            put("max_tokens", compatParams.maxOutputTokens)
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", "${request.systemInstruction}\n\n$jsonSchemaHint")
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", request.promptWithContext)
                })
            })
        }

        val rawBase = baseUrlProvider().trim().trimEnd('/')
        if (!AiEndpointValidator.isAllowedEndpointUrl(rawBase)) {
            val cat = AiErrorCategory.NETWORK_FAILURE
            val meta = AiDiagnosticMetadata(
                requestId = request.requestId,
                providerId = providerId,
                modelId = modelId,
                processingStage = "OPENAI_COMPAT_ENDPOINT_CHECK",
                errorCategory = cat
            )
            AiDiagnosticsRecorder.record(meta)
            return AiProviderResult.Failure(
                providerId = providerId,
                modelId = modelId,
                message = "برای امنیت داده‌ها، آدرس سرور خارجی باید با https:// شروع شود (http فقط برای سرور محلی مجاز است).",
                isTransient = false,
                latencyMs = 0,
                errorCategory = cat,
                diagnostics = meta
            )
        }

        val endpoint = if (rawBase.endsWith("/v1")) {
            "$rawBase/chat/completions"
        } else {
            "$rawBase/v1/chat/completions"
        }

        return try {
            withTimeout(28_000L) {
                withContext(Dispatchers.IO) {
                    val reqBuilder = Request.Builder()
                        .url(endpoint)
                        .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .header("Content-Type", "application/json")

                    if (apiKey.isNotBlank()) {
                        reqBuilder.header("Authorization", "Bearer $apiKey")
                    }
                    if (providerId == AiProviderId.OPENROUTER) {
                        reqBuilder.header("X-Title", "ZehnYar ADHD Assistant")
                    }

                    client.newCall(reqBuilder.build()).awaitCancellable().use { resp ->
                        val bodyStr = resp.body?.string().orEmpty()
                        val latency = System.currentTimeMillis() - startMs
                        if (!resp.isSuccessful) {
                            val cat = AiErrorClassifier.classifyHttpStatus(resp.code, bodyStr)
                            val meta = AiDiagnosticMetadata(
                                requestId = request.requestId,
                                providerId = providerId,
                                modelId = modelId,
                                processingStage = "OPENAI_COMPAT_HTTP_${resp.code}",
                                latencyMs = latency,
                                errorCategory = cat
                            )
                            AiDiagnosticsRecorder.record(meta)
                            return@withContext AiProviderResult.Failure(
                                providerId = providerId,
                                modelId = modelId,
                                message = "خطای سرویس (${resp.code}): ${AiErrorClassifier.friendlyMessageFa(cat, bodyStr.take(120))}",
                                isTransient = AiErrorClassifier.isRetryableCategory(cat),
                                latencyMs = latency,
                                errorCategory = cat,
                                diagnostics = meta
                            )
                        }

                        val root = JSONObject(bodyStr)
                        val choice0 = root.optJSONArray("choices")?.optJSONObject(0)
                        val finishReason = choice0?.optString("finish_reason")?.uppercase().orEmpty()
                        val content = choice0
                            ?.optJSONObject("message")
                            ?.optString("content")
                            .orEmpty()

                        if (content.isBlank()) {
                            val cat = AiErrorCategory.EMPTY_RESPONSE
                            val meta = AiDiagnosticMetadata(
                                requestId = request.requestId,
                                providerId = providerId,
                                modelId = modelId,
                                processingStage = "OPENAI_COMPAT_EMPTY",
                                latencyMs = latency,
                                finishReason = finishReason.ifBlank { "EMPTY" },
                                errorCategory = cat
                            )
                            AiDiagnosticsRecorder.record(meta)
                            return@withContext AiProviderResult.Failure(
                                providerId = providerId,
                                modelId = modelId,
                                message = AiErrorClassifier.friendlyMessageFa(cat),
                                isTransient = true,
                                latencyMs = latency,
                                errorCategory = cat,
                                diagnostics = meta
                            )
                        }

                        val parsed = runCatching { AiJsonParser.parseStructuredReplyDetailed(content) }
                        if (parsed.isFailure || parsed.getOrNull()?.isTruncatedOrIncomplete == true) {
                            val looksLikeBrokenJson = content.trimStart().startsWith("{") || content.trimStart().startsWith("```")
                            if (request.requireStructuredAction || looksLikeBrokenJson || finishReason == "LENGTH") {
                                val cat = if (finishReason == "LENGTH") AiErrorCategory.MAX_TOKENS else AiErrorCategory.INVALID_JSON
                                val meta = AiDiagnosticMetadata(
                                    requestId = request.requestId,
                                    providerId = providerId,
                                    modelId = modelId,
                                    processingStage = "OPENAI_COMPAT_PARSE_FAIL",
                                    latencyMs = latency,
                                    finishReason = finishReason.ifBlank { null },
                                    errorCategory = cat
                                )
                                AiDiagnosticsRecorder.record(meta)
                                return@withContext AiProviderResult.Failure(
                                    providerId = providerId,
                                    modelId = modelId,
                                    message = AiErrorClassifier.friendlyMessageFa(cat),
                                    isTransient = true,
                                    latencyMs = latency,
                                    errorCategory = cat,
                                    diagnostics = meta
                                )
                            }
                        }

                        val structured = parsed.getOrNull()?.reply
                            ?: AiStructuredReply(assistantReplyFa = content.trim())
                        val okMeta = AiDiagnosticMetadata(
                            requestId = request.requestId,
                            providerId = providerId,
                            modelId = modelId,
                            processingStage = "OPENAI_COMPAT_OK",
                            latencyMs = latency,
                            finishReason = finishReason.ifBlank { "STOP" },
                            errorCategory = AiErrorCategory.NONE
                        )
                        AiDiagnosticsRecorder.record(okMeta)
                        AiProviderResult.Success(
                            structured = structured,
                            providerId = providerId,
                            modelId = modelId,
                            latencyMs = latency,
                            rawOutputLength = content.length,
                            requestedModelId = modelId,
                            actualResponderModelId = modelId,
                            diagnostics = okMeta
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Provider $providerId failed", e)
            val classified = AiErrorClassifier.classifyThrowable(e)
            val meta = AiDiagnosticMetadata(
                requestId = request.requestId,
                providerId = providerId,
                modelId = modelId,
                processingStage = "OPENAI_COMPAT_EXCEPTION",
                latencyMs = System.currentTimeMillis() - startMs,
                errorCategory = classified.category
            )
            AiDiagnosticsRecorder.record(meta)
            AiProviderResult.Failure(
                providerId = providerId,
                modelId = modelId,
                message = classified.friendlyMessageFa,
                isTransient = classified.retryable,
                latencyMs = meta.latencyMs,
                errorCategory = classified.category,
                diagnostics = meta
            )
        }
    }

    companion object {
        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .build()
        }
    }
}

object AiEndpointValidator {
    fun isAllowedEndpointUrl(url: String): Boolean {
        val clean = url.trim().lowercase()
        if (clean.startsWith("https://")) return true
        if (!clean.startsWith("http://")) return false
        val host = clean.removePrefix("http://").substringBefore("/").substringBefore(":")
        return host == "localhost" ||
            host == "127.0.0.1" ||
            host == "10.0.2.2" ||
            host.startsWith("192.168.") ||
            host.startsWith("10.") ||
            Regex("^172\\.(1[6-9]|2[0-9]|3[0-1])\\.").containsMatchIn(host)
    }
}

object AiModelFetcher {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun fetchModels(
        providerId: AiProviderId,
        baseUrl: String,
        apiKey: String
    ): Result<List<String>> {
        if (providerId == AiProviderId.GEMINI_DIRECT) {
            return DirectGeminiProvider.fetchModels(apiKey)
        }

        return withContext(Dispatchers.IO) {
            runCatching {
                when (providerId) {
                    AiProviderId.OPENROUTER -> fetchOpenAiStyleModels(
                        url = "https://openrouter.ai/api/v1/models",
                        apiKey = apiKey,
                        prioritizeFreeSuffix = true
                    )
                    AiProviderId.NVIDIA_NIM -> {
                        if (apiKey.isBlank()) error("برای دریافت مدل‌های NVIDIA ابتدا کلید API را وارد کن.")
                        fetchOpenAiStyleModels(
                            url = "https://integrate.api.nvidia.com/v1/models",
                            apiKey = apiKey,
                            prioritizeFreeSuffix = false
                        )
                    }
                    AiProviderId.LOCAL_OLLAMA -> {
                        val cleanBase = baseUrl.trim().trimEnd('/').ifBlank { "http://10.0.2.2:11434" }
                        if (!AiEndpointValidator.isAllowedEndpointUrl(cleanBase)) {
                            error("آدرس سرور باید https:// یا آدرس شبکه محلی باشد.")
                        }
                        fetchOllamaTagsOrV1Models(cleanBase)
                    }
                    AiProviderId.FIREBASE_GEMINI -> AiModelCatalog.firebaseModels.map { it.id }
                    AiProviderId.OFFLINE_NLP -> listOf("persian-offline-parser-v2")
                    AiProviderId.GEMINI_DIRECT -> emptyList()
                }
            }
        }
    }

    private suspend fun fetchOpenAiStyleModels(
        url: String,
        apiKey: String,
        prioritizeFreeSuffix: Boolean
    ): List<String> {
        val reqBuilder = Request.Builder().url(url).get()
        if (apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
        }
        client.newCall(reqBuilder.build()).awaitCancellable().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error("خطا در دریافت لیست مدل‌ها (کد ${resp.code})")
            }
            val arr = JSONObject(bodyStr).optJSONArray("data") ?: JSONArray()
            val ids = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val id = arr.optJSONObject(i)?.optString("id")?.trim().orEmpty()
                if (id.isNotBlank()) ids.add(id)
            }
            val unique = ids.distinct()
            return if (prioritizeFreeSuffix) {
                unique.sortedWith(compareByDescending<String> { it.endsWith(":free") }.thenBy { it })
            } else {
                unique.sorted()
            }
        }
    }

    private suspend fun fetchOllamaTagsOrV1Models(cleanBase: String): List<String> {
        val tagsReq = Request.Builder().url("$cleanBase/api/tags").get().build()
        runCatching {
            client.newCall(tagsReq).awaitCancellable().use { resp ->
                if (resp.isSuccessful) {
                    val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("models") ?: JSONArray()
                    val names = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        val name = arr.optJSONObject(i)?.optString("name")?.trim().orEmpty()
                        if (name.isNotBlank()) names.add(name)
                    }
                    if (names.isNotEmpty()) return names.distinct().sorted()
                }
            }
        }
        return fetchOpenAiStyleModels(
            url = "$cleanBase/v1/models",
            apiKey = "",
            prioritizeFreeSuffix = false
        )
    }
}
