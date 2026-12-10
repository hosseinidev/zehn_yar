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
      "toolName": "create_task | create_reminder | create_note | complete_task | update_task | delete_task | search_tasks | search_notes | get_overdue_tasks | generate_daily_plan | search_user_memory | save_memory_fact",
      "title": "...",
      "description": null,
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
      "subSteps": []
    }
  ]
}
""".trimIndent()

        val payload = JSONObject().apply {
            put("model", request.preferredModelId)
            put("temperature", 0.2)
            put("max_tokens", 1200)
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

        val endpoint = baseUrlProvider().trimEnd('/') + "/v1/chat/completions"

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
                                message = "خطای سرویس (${resp.code}): ${bodyStr.take(120)}",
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
                message = e.localizedMessage ?: "خطای شبکه",
                isTransient = true,
                latencyMs = System.currentTimeMillis() - startMs
            )
        }
    }
}
