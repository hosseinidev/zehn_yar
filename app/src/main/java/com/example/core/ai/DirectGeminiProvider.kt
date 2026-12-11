package com.example.core.ai

import android.util.Base64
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

private const val TAG = "DirectGeminiProvider"
private const val GEMINI_API_BASE = "https://generativelanguage.googleapis.com/v1beta"

/**
 * Direct Gemini REST provider using the end user's own Gemini API key.
 * Zero developer key is embedded in code; key is passed solely via x-goog-api-key HTTP header
 * and stored encrypted at rest in Android Keystore via SecureKeyVault.
 */
class DirectGeminiProvider(
    private val apiKeyProvider: () -> String
) : AiProvider {

    override val providerId: AiProviderId = AiProviderId.GEMINI_DIRECT

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    override suspend fun generateStructuredReply(request: AiTurnRequest): AiProviderResult {
        val parts = JSONArray().apply {
            put(JSONObject().apply { put("text", request.promptWithContext) })
        }
        return executeGenerateContent(
            modelId = request.preferredModelId.ifBlank { "gemini-2.5-flash" },
            systemInstruction = request.systemInstruction,
            userParts = parts,
            includeVoiceTranscriptField = false
        )
    }

    suspend fun generateStructuredReplyFromAudio(
        audioBytes: ByteArray,
        mimeType: String,
        request: AiTurnRequest
    ): AiProviderResult {
        val base64Audio = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
        val parts = JSONArray().apply {
            put(JSONObject().apply {
                put("inlineData", JSONObject().apply {
                    put("mimeType", mimeType)
                    put("data", base64Audio)
                })
            })
            put(JSONObject().apply {
                put(
                    "text",
                    """
                    به این فایل صوتی فارسی با دقت گوش بده.
                    ۱) ابتدا عین صحبت کاربر را به فارسی روان در فیلد transcribedUserTextFa بنویس. اگر صدا نامفهوم یا سکوت بود، عبارت «(صدایی شنیده نشد)» بگذار.
                    ۲) سپس مطابق بافت زیر، منظور کاربر را بفهم و پاسخ و toolCalls مناسب را برگردان:
                    ${request.promptWithContext}
                    """.trimIndent()
                )
            })
        }
        return executeGenerateContent(
            modelId = request.preferredModelId.ifBlank { "gemini-2.5-flash" },
            systemInstruction = request.systemInstruction,
            userParts = parts,
            includeVoiceTranscriptField = true
        )
    }

    private suspend fun executeGenerateContent(
        modelId: String,
        systemInstruction: String,
        userParts: JSONArray,
        includeVoiceTranscriptField: Boolean
    ): AiProviderResult {
        val startMs = System.currentTimeMillis()
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isBlank()) {
            return AiProviderResult.Failure(
                providerId = providerId,
                modelId = modelId,
                message = "کلید شخصی Gemini API وارد نشده است. آن را در تنظیمات هوش مصنوعی ثبت کن.",
                isTransient = false,
                latencyMs = 0
            )
        }

        val cleanModel = modelId.trim().removePrefix("models/")
        val transcriptLine = if (includeVoiceTranscriptField) {
            "  \"transcribedUserTextFa\": \"متن دقیق صحبت کاربر به فارسی\",\n"
        } else {
            ""
        }
        val jsonSchemaHint = """
خروجی را دقیقاً در قالب یک JSON معتبر با این ساختار برگردان (بدون متن اضافی):
{
$transcriptLine  "assistantReplyFa": "پاسخ کوتاه و صمیمی فارسی",
  "followUpQuestionFa": null,
  "toolCalls": [
    {
      "toolName": "create_task | create_reminder | create_note | expand_task | complete_task | update_task | delete_task | search_tasks | search_notes | get_overdue_tasks | generate_daily_plan | search_user_memory | save_memory_fact",
      "title": "عنوان کوتاه ۳ تا ۷ کلمه‌ای",
      "description": "جزئیات، ظرافت‌ها و نکات کامل جمله یا null",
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
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().apply {
                    put(JSONObject().apply { put("text", "$systemInstruction\n\n$jsonSchemaHint") })
                })
            })
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("parts", userParts)
                })
            })
            put("generationConfig", JSONObject().apply {
                put("responseMimeType", "application/json")
                put("temperature", 0.2)
                put("maxOutputTokens", 8192)
            })
        }

        val endpoint = "$GEMINI_API_BASE/models/$cleanModel:generateContent"

        return try {
            withTimeout(42_000L) {
                withContext(Dispatchers.IO) {
                    val req = Request.Builder()
                        .url(endpoint)
                        .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .header("Content-Type", "application/json")
                        .header("x-goog-api-key", apiKey)
                        .build()

                    client.newCall(req).execute().use { resp ->
                        val bodyStr = resp.body?.string().orEmpty()
                        val latency = System.currentTimeMillis() - startMs
                        if (!resp.isSuccessful) {
                            val isTransient = resp.code in listOf(408, 429, 500, 502, 503, 504)
                            return@withContext AiProviderResult.Failure(
                                providerId = providerId,
                                modelId = cleanModel,
                                message = friendlyHttpError(resp.code, bodyStr),
                                isTransient = isTransient,
                                latencyMs = latency
                            )
                        }

                        val root = JSONObject(bodyStr)
                        val candidates = root.optJSONArray("candidates")
                        val contentParts = candidates?.optJSONObject(0)
                            ?.optJSONObject("content")
                            ?.optJSONArray("parts")
                        val textOut = buildString {
                            if (contentParts != null) {
                                for (i in 0 until contentParts.length()) {
                                    val t = contentParts.optJSONObject(i)?.optString("text").orEmpty()
                                    if (t.isNotBlank()) append(t)
                                }
                            }
                        }

                        if (textOut.isBlank()) {
                            return@withContext AiProviderResult.Failure(
                                providerId = providerId,
                                modelId = cleanModel,
                                message = "پاسخ خالی از Gemini دریافت شد.",
                                isTransient = true,
                                latencyMs = latency
                            )
                        }

                        val structured = runCatching { AiJsonParser.parseStructuredReply(textOut) }
                            .getOrElse { AiStructuredReply(assistantReplyFa = textOut.trim()) }

                        AiProviderResult.Success(
                            structured = structured,
                            providerId = providerId,
                            modelId = cleanModel,
                            latencyMs = latency,
                            rawOutputLength = textOut.length
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Direct Gemini call failed", e)
            AiProviderResult.Failure(
                providerId = providerId,
                modelId = cleanModel,
                message = toFriendlyAiErrorFa(e.localizedMessage),
                isTransient = true,
                latencyMs = System.currentTimeMillis() - startMs
            )
        }
    }

    private fun friendlyHttpError(code: Int, body: String): String {
        val apiMessage = runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        }.getOrDefault("")
        return when (code) {
            400 -> if ("api key" in apiMessage.lowercase()) {
                "کلید شخصی Gemini API نامعتبر است."
            } else {
                "درخواست نامعتبر برای مدل انتخاب‌شده (${apiMessage.take(80)})."
            }
            401, 403 -> "کلید شخصی Gemini مجوز دسترسی ندارد یا محدود شده است."
            404 -> "مدل انتخاب‌شده در Gemini پیدا نشد؛ نام مدل را بررسی یا لیست مدل‌ها را دریافت کن."
            429 -> "سهمیه درخواست‌های Gemini موقتاً پر شده است؛ کمی بعد دوباره تلاش کن."
            else -> "خطای سرویس Gemini (کد $code)"
        }
    }

    companion object {
        suspend fun fetchModels(apiKey: String): Result<List<String>> = withContext(Dispatchers.IO) {
            val cleanKey = apiKey.trim()
            if (cleanKey.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("ابتدا کلید شخصی Gemini API را وارد کن."))
            }
            runCatching {
                val client = OkHttpClient.Builder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(20, TimeUnit.SECONDS)
                    .build()
                val req = Request.Builder()
                    .url("$GEMINI_API_BASE/models?pageSize=100")
                    .get()
                    .header("x-goog-api-key", cleanKey)
                    .build()

                client.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        error("خطا در دریافت لیست مدل‌های Gemini (کد ${resp.code})")
                    }
                    val root = JSONObject(bodyStr)
                    val arr = root.optJSONArray("models") ?: JSONArray()
                    val ids = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        val m = arr.optJSONObject(i) ?: continue
                        val methods = m.optJSONArray("supportedGenerationMethods")
                        var supportsGenerate = false
                        if (methods != null) {
                            for (j in 0 until methods.length()) {
                                if (methods.optString(j) == "generateContent") {
                                    supportsGenerate = true
                                    break
                                }
                            }
                        }
                        if (supportsGenerate) {
                            val name = m.optString("name").removePrefix("models/").trim()
                            if (name.isNotBlank()) ids.add(name)
                        }
                    }
                    ids.distinct().sorted()
                }
            }
        }
    }
}
