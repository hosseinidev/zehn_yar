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
    private val requiresApiKey: Boolean = true
) : AiProvider {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    override suspend fun generateStructuredReply(request: AiTurnRequest): AiProviderResult {
        val startMs = System.currentTimeMillis()
        val apiKey = apiKeyProvider().trim()
        if (requiresApiKey && apiKey.isBlank()) {
            return AiProviderResult.Failure(
                providerId = providerId,
                modelId = request.preferredModelId,
                message = "کلید API برای ${providerId.displayNameFa} تنظیم نشده است.",
                isTransient = false,
                latencyMs = 0
            )
        }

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
            put("model", request.preferredModelId)
            put("temperature", 0.2)
            put("max_tokens", 2800)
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
            return AiProviderResult.Failure(
                providerId = providerId,
                modelId = request.preferredModelId,
                message = "برای امنیت داده‌ها، آدرس سرور خارجی باید با https:// شروع شود (http فقط برای سرور محلی مجاز است).",
                isTransient = false,
                latencyMs = 0
            )
        }

        val endpoint = "$rawBase/v1/chat/completions"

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

                    client.newCall(reqBuilder.build()).execute().use { resp ->
                        val bodyStr = resp.body?.string().orEmpty()
                        val latency = System.currentTimeMillis() - startMs
                        if (!resp.isSuccessful) {
                            val isTransient = resp.code in listOf(408, 429, 500, 502, 503, 504)
                            return@withContext AiProviderResult.Failure(
                                providerId = providerId,
                                modelId = request.preferredModelId,
                                message = "خطای سرویس (${resp.code}): ${toFriendlyAiErrorFa(bodyStr.take(120))}",
                                isTransient = isTransient,
                                latencyMs = latency
                            )
                        }
                        val root = JSONObject(bodyStr)
                        val content = root.optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("message")
                            ?.optString("content")
                            .orEmpty()

                        if (content.isBlank()) {
                            return@withContext AiProviderResult.Failure(
                                providerId = providerId,
                                modelId = request.preferredModelId,
                                message = "پاسخ خالی از سرویس دریافت شد.",
                                isTransient = true,
                                latencyMs = latency
                            )
                        }

                        val structured = runCatching { AiJsonParser.parseStructuredReply(content) }
                            .getOrElse {
                                AiStructuredReply(assistantReplyFa = content.trim())
                            }
                        AiProviderResult.Success(
                            structured = structured,
                            providerId = providerId,
                            modelId = request.preferredModelId,
                            latencyMs = latency,
                            rawOutputLength = content.length
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Provider $providerId failed", e)
            AiProviderResult.Failure(
                providerId = providerId,
                modelId = request.preferredModelId,
                message = toFriendlyAiErrorFa(e.localizedMessage),
                isTransient = true,
                latencyMs = System.currentTimeMillis() - startMs
            )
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
                    AiProviderId.OFFLINE_NLP -> listOf("persian-offline-parser-v1")
                    AiProviderId.GEMINI_DIRECT -> emptyList()
                }
            }
        }
    }

    private fun fetchOpenAiStyleModels(
        url: String,
        apiKey: String,
        prioritizeFreeSuffix: Boolean
    ): List<String> {
        val reqBuilder = Request.Builder().url(url).get()
        if (apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
        }
        client.newCall(reqBuilder.build()).execute().use { resp ->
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

    private fun fetchOllamaTagsOrV1Models(cleanBase: String): List<String> {
        val tagsReq = Request.Builder().url("$cleanBase/api/tags").get().build()
        runCatching {
            client.newCall(tagsReq).execute().use { resp ->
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

