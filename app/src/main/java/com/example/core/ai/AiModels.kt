package com.example.core.ai

import com.example.core.data.db.ChatMessageEntity
import com.example.core.data.db.MemoryFactEntity
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.core.time.JalaliCalendar

data class AiModelOption(
    val id: String,
    val labelFa: String,
    val providerId: AiProviderId,
    val persianQualityNote: String,
    val isFreeTier: Boolean
)

object AiModelCatalog {
    val firebaseModels = listOf(
        AiModelOption(
            id = "gemini-4-hydrogen",
            labelFa = "Gemini 4 Hydrogen (اصلی، بسیار دقیق در فارسی)",
            providerId = AiProviderId.FIREBASE_GEMINI,
            persianQualityNote = "درک عالی فارسی محاوره و خروجی ساختاریافته",
            isFreeTier = true
        ),
        AiModelOption(
            id = "gemini-3.5-flash-lite",
            labelFa = "Gemini 3.5 Flash-Lite (فوق‌سریع و پشتیبان)",
            providerId = AiProviderId.FIREBASE_GEMINI,
            persianQualityNote = "سرعت بسیار بالا برای دستورات روزمره",
            isFreeTier = true
        )
    )

    val openRouterFreeModels = listOf(
        AiModelOption(
            id = "google/gemma-3-27b-it:free",
            labelFa = "Gemma 3 27B (رایگان OpenRouter)",
            providerId = AiProviderId.OPENROUTER,
            persianQualityNote = "پشتیبانی مناسب فارسی و پاسخ ساختاریافته",
            isFreeTier = true
        ),
        AiModelOption(
            id = "qwen/qwen-2.5-72b-instruct:free",
            labelFa = "Qwen 2.5 72B (رایگان OpenRouter)",
            providerId = AiProviderId.OPENROUTER,
            persianQualityNote = "دقت بالا در استخراج JSON و زبان فارسی",
            isFreeTier = true
        ),
        AiModelOption(
            id = "meta-llama/llama-3.3-70b-instruct:free",
            labelFa = "Llama 3.3 70B (رایگان OpenRouter)",
            providerId = AiProviderId.OPENROUTER,
            persianQualityNote = "مناسب مکالمه و خلاصه‌سازی",
            isFreeTier = true
        )
    )

    val nvidiaNimModels = listOf(
        AiModelOption(
            id = "qwen/qwen2.5-72b-instruct",
            labelFa = "Qwen 2.5 72B (NVIDIA NIM)",
            providerId = AiProviderId.NVIDIA_NIM,
            persianQualityNote = "عملکرد قوی فارسی و پیروی از دستورالعمل",
            isFreeTier = true
        ),
        AiModelOption(
            id = "meta/llama-3.3-70b-instruct",
            labelFa = "Llama 3.3 70B (NVIDIA NIM)",
            providerId = AiProviderId.NVIDIA_NIM,
            persianQualityNote = "پاسخ‌گویی سریع با سهمیه رایگان توسعه‌دهنده",
            isFreeTier = true
        ),
        AiModelOption(
            id = "google/gemma-2-27b-it",
            labelFa = "Gemma 2 27B (NVIDIA NIM)",
            providerId = AiProviderId.NVIDIA_NIM,
            persianQualityNote = "سبک و سریع",
            isFreeTier = true
        )
    )

    val localOllamaModels = listOf(
        AiModelOption(
            id = "qwen2.5:7b",
            labelFa = "Qwen 2.5 7B (محلی / GGUF)",
            providerId = AiProviderId.LOCAL_OLLAMA,
            persianQualityNote = "بهترین مدل سبک محلی برای فارسی",
            isFreeTier = true
        ),
        AiModelOption(
            id = "gemma3:4b",
            labelFa = "Gemma 3 4B (محلی بسیار سبک)",
            providerId = AiProviderId.LOCAL_OLLAMA,
            persianQualityNote = "مناسب رم پایین (۴ تا ۶ گیگابایت)",
            isFreeTier = true
        ),
        AiModelOption(
            id = "llama3.2:3b",
            labelFa = "Llama 3.2 3B (محلی سریع)",
            providerId = AiProviderId.LOCAL_OLLAMA,
            persianQualityNote = "سرعت بالا با مصرف منابع کم",
            isFreeTier = true
        )
    )
}

data class AiToolCall(
    val toolName: String,
    val title: String? = null,
    val description: String? = null,
    val listType: String? = null,
    val priority: String? = null,
    val dayOffset: Int? = null,
    val hour24: Int? = null,
    val minute: Int? = null,
    val estimatedMinutes: Int? = null,
    val isFixedEvent: Boolean? = null,
    val category: String? = null,
    val nextStepHint: String? = null,
    val targetTaskId: Long? = null,
    val searchQuery: String? = null,
    val noteContent: String? = null,
    val memoryKey: String? = null,
    val memoryValue: String? = null,
    val subSteps: List<String> = emptyList()
)

data class AiStructuredReply(
    val assistantReplyFa: String,
    val followUpQuestionFa: String? = null,
    val toolCalls: List<AiToolCall> = emptyList(),
    val transcribedUserTextFa: String? = null
)

data class AiTurnRequest(
    val userMessage: String,
    val systemInstruction: String,
    val promptWithContext: String,
    val preferredModelId: String,
    val timeZoneId: String = JalaliCalendar.deviceZoneId()
)

sealed interface AiProviderResult {
    data class Success(
        val structured: AiStructuredReply,
        val providerId: AiProviderId,
        val modelId: String,
        val latencyMs: Long,
        val rawOutputLength: Int
    ) : AiProviderResult

    data class Failure(
        val providerId: AiProviderId,
        val modelId: String,
        val message: String,
        val isTransient: Boolean,
        val latencyMs: Long
    ) : AiProviderResult
}

interface AiProvider {
    val providerId: AiProviderId
    suspend fun generateStructuredReply(request: AiTurnRequest): AiProviderResult
}

object AssistantPromptBuilder {
    fun buildSystemInstruction(prefs: UserPreferences): String = """
تو «ذهن‌یار» هستی؛ یک دستیار شخصی هوشمند، آرام، دقیق و بدون قضاوت برای کمک به افراد دارای ADHD به زبان فارسی.
قوانین اصلی:
1. کاربر نباید درگیر فرم‌های پیچیده شود. از متن طبیعی و محاوره‌ای فارسی کاربر، وظایف (تسک‌ها)، قرارها، یادآوری‌ها، یادداشت‌ها و اطلاعات حافظه را دقیق استخراج کن.
2. اگر کاربر چندین کار را در یک جمله گفت (مثلاً «فردا صبح برم دکتر، بعدش به علی زنگ بزنم، قبض رو هم یادم بنداز»)، برای هر کدام toolCall جداگانه بساز.
3. درباره اطلاعات نامشخص (مثل مدت‌زمان یا ساعت دقیق وقتی گفته نشده) هرگز حدس قطعی نزن؛ مقدار estimatedMinutes یا hour24 را null بگذار و فقط در صورت ضرورت یک سؤال کوتاه و ملایم در followUpQuestionFa بپرس.
4. لحن پاسخ فارسی باید گرم، کوتاه، شفاف، امیدوارکننده و بدون سرزنش باشد.
5. نام دو فهرست کاربر:
   - PRIMARY_FOCUS: "${prefs.listOneTitle}" (کارهای فوری، امروز و قرارها)
   - BACKLOG_LIFE: "${prefs.listTwoTitle}" (کارهای بعدی، خریدها، ایده‌ها)
6. ابزارهای مجاز در toolCalls:
   - create_task: ایجاد تسک یا قرار (title, description, listType [PRIMARY_FOCUS|BACKLOG_LIFE], priority [URGENT|HIGH|MEDIUM|LOW], dayOffset [0=امروز, 1=فردا, ...], hour24 [0..23], minute [0..59], estimatedMinutes, isFixedEvent, category, nextStepHint, subSteps)
   - create_reminder: تنظیم یادآوری مستقل (title, description, dayOffset, hour24, minute)
   - create_note: ثبت یادداشت یا ایده (title, noteContent, category)
   - complete_task: تکمیل تسک (targetTaskId یا searchQuery)
   - update_task: ویرایش یا انتقال تسک (targetTaskId یا searchQuery, dayOffset, hour24, minute, priority, listType)
   - delete_task: حذف تسک (targetTaskId یا searchQuery — قبل از اجرا از کاربر تأیید گرفته می‌شود)
   - search_tasks: جست‌وجوی تسک‌ها (searchQuery)
   - search_notes: جست‌وجوی یادداشت‌ها (searchQuery)
   - get_overdue_tasks: بررسی کارهای عقب‌افتاده
   - generate_daily_plan: ساخت یا بازچینی برنامه روزانه
   - search_user_memory: جست‌وجو در حافظه و اطلاعات قبلی کاربر (searchQuery)
   - save_memory_fact: ذخیره یک نکته یا ترجیح مهم کاربر در حافظه (memoryKey, memoryValue)
7. همیشه خروجی JSON معتبر مطابق اسکیما برگردان. اگر پیامی صرفاً سلام یا گفتگو است، toolCalls را خالی بگذار و پاسخ همدلانه بده.
""".trimIndent()

    fun buildContextPrompt(
        userMessage: String,
        prefs: UserPreferences,
        activeTasks: List<TaskEntity>,
        recentNotes: List<NoteEntity>,
        memoryFacts: List<MemoryFactEntity>,
        recentChat: List<ChatMessageEntity>,
        nowUtc: Long = System.currentTimeMillis()
    ): String {
        val jalaliNow = JalaliCalendar.fromUtcMillis(nowUtc, prefs.timeZoneId)
        val timeNow = JalaliCalendar.formatTime24h(nowUtc, prefs.timeZoneId, usePersianDigits = false)

        val tasksSummary = if (activeTasks.isEmpty()) {
            "هیچ تسک فعالی ثبت نشده است."
        } else {
            activeTasks.take(15).joinToString("\n") { t ->
                val sched = t.scheduledAtUtc?.let {
                    JalaliCalendar.formatRelativeDateTimeFa(it, nowUtc, prefs.timeZoneId, false)
                } ?: "بدون زمان"
                "- [id=${t.id}] ${t.title} | فهرست=${t.listType} | اولویت=${t.priority} | زمان=$sched | دسته‌بندی=${t.category}"
            }
        }

        val notesSummary = if (recentNotes.isEmpty()) {
            "ندارد"
        } else {
            recentNotes.take(8).joinToString("\n") { n ->
                "- [noteId=${n.id}] ${n.title}: ${n.content.take(80)}"
            }
        }

        val memorySummary = if (memoryFacts.isEmpty()) {
            "ندارد"
        } else {
            memoryFacts.take(10).joinToString("\n") { f ->
                "- ${f.factKey}: ${f.content}"
            }
        }

        val chatHistory = if (recentChat.isEmpty()) {
            "ندارد"
        } else {
            recentChat.takeLast(6).joinToString("\n") { m ->
                "${m.role}: ${m.text.take(140)}"
            }
        }

        return """
زمان فعلی کاربر: ${jalaliNow.formatFa(usePersianDigits = false)} ساعت $timeNow (منطقه زمانی: ${prefs.timeZoneId})
سطح انرژی فعلی کاربر: ${prefs.currentEnergyLevel.labelFa}

وظایف فعال کاربر:
$tasksSummary

یادداشت‌های اخیر:
$notesSummary

حافظه ساختاریافته کاربر:
$memorySummary

گفتگوی اخیر:
$chatHistory

پیام جدید کاربر:
"$userMessage"
""".trimIndent()
    }
}
