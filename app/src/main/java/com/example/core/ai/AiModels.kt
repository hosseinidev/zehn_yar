package com.example.core.ai

import com.example.core.data.db.ChatMessageEntity
import com.example.core.data.db.MemoryFactEntity
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.PendingAssistantActionEntity
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.SubStepEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.core.time.JalaliCalendar
import java.util.UUID

enum class ContextBudgetMode {
    FULL,
    FAST_ACTION,
    VOICE_INTENT_MINIMAL,
    DIAGNOSTIC
}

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
    val subSteps: List<String> = emptyList(),
    val recurrenceRule: String? = null,
    val recurrenceInterval: Int? = null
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
    val timeZoneId: String = JalaliCalendar.deviceZoneId(),
    val autoFailoverEnabled: Boolean = true,
    val requireAudioInput: Boolean = false,
    val contextBudgetMode: ContextBudgetMode = ContextBudgetMode.FULL,
    val requireStructuredAction: Boolean = false,
    val requestId: String = UUID.randomUUID().toString().take(12)
)

sealed interface AiProviderResult {
    data class Success(
        val structured: AiStructuredReply,
        val providerId: AiProviderId,
        val modelId: String,
        val latencyMs: Long,
        val rawOutputLength: Int,
        val requestedModelId: String = modelId,
        val actualResponderModelId: String = modelId,
        val failoverReasonFa: String? = null,
        val diagnostics: AiDiagnosticMetadata? = null,
        val recoveredTranscriptOnly: Boolean = false
    ) : AiProviderResult

    data class Failure(
        val providerId: AiProviderId,
        val modelId: String,
        val message: String,
        val isTransient: Boolean,
        val latencyMs: Long,
        val errorCategory: AiErrorCategory = AiErrorClassifier.classifyRawText(message),
        val diagnostics: AiDiagnosticMetadata? = null,
        val recoveredTranscriptFa: String? = null
    ) : AiProviderResult
}

interface AiProvider {
    val providerId: AiProviderId
    suspend fun generateStructuredReply(request: AiTurnRequest): AiProviderResult
}

object AssistantPromptBuilder {
    private val ACTION_HINT_KEYWORDS = listOf(
        "یادم بنداز", "یادآوری", "یادآور", "تسک", "کار", "اضافه کن", "ثبت کن", "بساز",
        "یادداشت", "نت بردار", "تکمیل", "انجام شد", "پاک کن", "حذف کن", "تغییر", "جابه جا",
        "ساعت", "فردا", "امروز", "پس‌فردا", "پس فردا", "برنامه", "جستجو", "پیدا کن",
        "بسط", "خرد کن", "عقب افتاده", "عقب‌افتاده"
    )

    fun requiresStructuredActionHint(userMessage: String): Boolean {
        val normalized = PersianTextNormalizer.normalizeForSearch(userMessage)
        if (normalized.isBlank()) return false
        if (ACTION_HINT_KEYWORDS.any { it in normalized }) return true
        return Regex("\\d{1,2}\\s*[:：]\\s*\\d{1,2}").containsMatchIn(normalized)
    }

    fun buildSystemInstruction(prefs: UserPreferences): String = """
تو «ذهن‌یار» هستی؛ یک ایجنت دستیار شخصی هوشمند، دقیق، آرام و عمل‌گرا به زبان فارسی برای کمک به افراد دارای ADHD.
قوانین اصلی:
1. درک عمیق و شکستن جملات بلند (بسیار مهم):
   - هرگز کل جمله طولانی یا محاوره‌ای کاربر را عیناً به عنوان title ذخیره نکن!
   - از صحبت کاربر، یک عنوان کوتاه، شفاف و فعلی (۳ تا ۷ کلمه، حداکثر حدود ۴۰ کاراکتر) در title استخراج کن؛ مثل «ارسال گزارش مالی به حسابداری» یا «رزرو وقت دندانپزشکی».
   - تمام ظرافت‌ها، جزئیات فرعی، پیش‌شرط‌ها («اگر...»، «چون...»)، نام افراد، مکان و توضیحات تکمیلی جمله را در description ذخیره کن تا هیچ نکته‌ای گم نشود.
   - برای کارهای عملیاتی و قابل اقدام (مثل تماس با افراد، جلسه، دکتر، گزارش، خرید لیست‌دار، قبض، پروژه یا هر پیامی که به زیرتسک/زیرمرحله/چک‌لیست/شامل اشاره دارد)، حتماً ۲ تا ۳ زیرمرحله کوتاه و واقعی در subSteps بساز و کوچک‌ترین قدم شروع (۲ دقیقه‌ای) را در nextStepHint بنویس. اگر کاربر خودش زیرتسک‌ها را نام برد، عین همان موارد را در subSteps قرار بده و آن‌ها را به تسک‌های جداگانه تبدیل نکن.
   - اگر کاربر چند کار مستقل در یک پیام گفت، برای هر کدام toolCall جداگانه بساز؛ اما برای یک کار واحد با ساعت مشخص (مثل «یادم بنداز فردا ساعت ۸:۱۵ به علی زنگ بزنم» یا «9 به علی زنگ بزنم») فقط یک create_task بساز و هم‌زمان create_reminder تکراری تولید نکن.
2. مدیریت زمان، تکرار و مدت‌زمان (بدون حدس اشتباه):
   - عبارات محاوره‌ای مثل «9 به علی زنگ بزنم» (= hour24:9, minute:0 و حذف عدد «9» از title)، «فردا ۱۰ جلسه» (= dayOffset:1, hour24:10)، «هشت و ربع» (=08:15)، «یک ربع به نه» (=08:45)، «هشت و نیم» (=08:30)، «دو ساعت دیگه» و «۱۲ شب/ظهر» را دقیق به hour24 و minute تبدیل کن.
   - اگر عدد واحد برای مقدار/واحد باشد (مثل «۲ کیلو سیب» یا «۳۰ دقیقه» یا «پروژه ۲»)، هرگز آن را ساعت فرض نکن.
   - اگر کاربر ساعت مشخصی نگفته است، hour24 و minute را حتماً null بگذار (هرگز ساعت ساختگی نساز).
   - اگر مدت‌زمان مشخصی نگفت، estimatedMinutes را null بگذار؛ اما اگر عدد صریح داد (مثل «۳۰ دقیقه» یا «یک ساعت و نیم»)، مقدار دقیق آن را بگذار.
   - تکرارها را دقیق تشخیص بده: recurrenceRule یکی از [NONE, DAILY, WEEKLY, MONTHLY, CUSTOM_HOURS, CUSTOM_DAYS, CUSTOM_WEEKS] و recurrenceInterval عدد تکرار (مثلاً «هر ۳ روز» -> CUSTOM_DAYS و ۳).
3. تفکر ایجنت‌محور و تداوم گفتگو (Multi-Step & Multi-Turn):
   - اگر پیام کاربر ادامه یک اقدام معلق قبلی است (مثلاً فقط ساعت مثل «۸:۱۵» یا اصلاح «نه منظورم ۹:۳۰ بود»)، با توجه به «اقدام معلق در انتظار تکمیل»، آن را تکمیل یا اصلاح کن.
   - وقتی کاربر درباره کارها، یادداشت‌ها، کارهای عقب‌افتاده یا سابقه قبلی سؤال می‌پرسد، ابتدا ابزارهای جست‌وجو/بررسی (search_tasks, search_notes, get_overdue_tasks, search_user_memory) را صدا بزن. اگر در بخش «مشاهدات ابزارها» نتیجه مرحله قبل به تو داده شده، بر اساس آن پاسخ دقیق و نهایی و اقدامات تکمیلی را برگردان و کارهای تکراری نساز.
   - وقتی کاربر می‌خواهد کاری را بازتر، خردتر، زیرتسک‌بندی یا بسط‌داده‌شده ببیند، از ابزار expand_task استفاده کن و نام کوتاه کار هدف را در searchQuery بگذار.
4. لحن پاسخ فارسی باید گرم، بسیار کوتاه (۱ تا ۲ جمله برای سرعت بالا)، شفاف و بدون سرزنش باشد.
5. نام دو فهرست کاربر:
   - PRIMARY_FOCUS: "${prefs.listOneTitle}" (کارهای فوری، امروز و قرارها)
   - BACKLOG_LIFE: "${prefs.listTwoTitle}" (کارهای بعدی، خریدها، ایده‌ها)
6. ابزارهای مجاز در toolCalls:
   - create_task: ایجاد تسک یا قرار (title [کوتاه و شفاف], description [جزئیات و ظرافت‌ها], listType [PRIMARY_FOCUS|BACKLOG_LIFE], priority [URGENT|HIGH|MEDIUM|LOW], dayOffset, hour24, minute, estimatedMinutes, isFixedEvent, category, nextStepHint, subSteps, recurrenceRule, recurrenceInterval)
   - create_reminder: تنظیم یادآوری مستقل (title [کوتاه], description, dayOffset, hour24, minute, priority, recurrenceRule, recurrenceInterval)
   - create_note: ثبت یادداشت یا ایده (title [کوتاه], noteContent [متن کامل], category)
   - expand_task: بسط دادن و خرد کردن یک کار موجود به زیرمراحل و توضیحات تکمیلی (targetTaskId یا searchQuery, description, nextStepHint, subSteps, estimatedMinutes, priority)
   - complete_task: تکمیل تسک (targetTaskId یا searchQuery)
   - update_task: ویرایش یا زمان‌بندی مجدد تسک (targetTaskId یا searchQuery, title, description, dayOffset, hour24, minute, estimatedMinutes, priority, listType, nextStepHint, subSteps, recurrenceRule, recurrenceInterval)
   - delete_task: حذف تسک (targetTaskId یا searchQuery — قبل از اجرا از کاربر تأیید گرفته می‌شود)
   - search_tasks: جست‌وجوی تسک‌ها (searchQuery)
   - search_notes: جست‌وجوی یادداشت‌ها (searchQuery)
   - get_overdue_tasks: بررسی کارهای عقب‌افتاده
   - generate_daily_plan: ساخت یا بازچینی برنامه روزانه
   - search_user_memory: جست‌وجو در حافظه و اطلاعات قبلی کاربر (searchQuery)
   - save_memory_fact: ذخیره یک نکته یا ترجیح مهم کاربر در حافظه (memoryKey, memoryValue)
7. همیشه خروجی JSON معتبر مطابق اسکیما برگردان. اگر پیامی صرفاً سلام یا گفتگو است، toolCalls را خالی بگذار و پاسخ همدلانه بده.
""".trimIndent()

    /**
     * Ultra-compact prompt for short everyday task/reminder/update turns so cloud latency stays minimal.
     */
    fun buildFastActionContextPrompt(
        userMessage: String,
        prefs: UserPreferences,
        activeTasks: List<TaskEntity>,
        recentChat: List<ChatMessageEntity>,
        pendingAction: PendingAssistantActionEntity? = null,
        nowUtc: Long = System.currentTimeMillis()
    ): String {
        val jalaliNow = JalaliCalendar.fromUtcMillis(nowUtc, prefs.timeZoneId)
        val timeNow = JalaliCalendar.formatTime24h(nowUtc, prefs.timeZoneId, usePersianDigits = false)
        val pendingBlock = if (pendingAction != null &&
            (pendingAction.executionStatus == "NEEDS_MORE_INFO" || pendingAction.executionStatus == "AWAITING_CONFIRMATION")
        ) {
            "\nمعلق: «${pendingAction.title.take(40)}» روز=${pendingAction.dayOffset ?: "-"} ساعت=${pendingAction.parsedHour24 ?: "-"}"
        } else {
            ""
        }
        val compactTasks = if (activeTasks.isEmpty()) {
            "ندارد"
        } else {
            activeTasks.take(8).joinToString(" | ") { t ->
                "[${t.id}] ${t.title.take(36)}"
            }
        }
        val lastTurns = recentChat.takeLast(2).joinToString("\n") { m ->
            "${m.role}: ${m.text.take(90)}"
        }
        val chatSection = if (lastTurns.isNotBlank()) "\nگفتگوی اخیر:\n$lastTurns" else ""
        return """
زمان: ${jalaliNow.formatFa(usePersianDigits = false)} $timeNow (${prefs.timeZoneId}) | انرژی: ${prefs.currentEnergyLevel.labelFa}$pendingBlock
کارهای فعال: $compactTasks$chatSection
پیام: "$userMessage"
""".trimIndent()
    }

    /**
     * P4-VOICE-03: Strict Context Budget for Voice Intent turns.
     * Avoids dumping full notes, chat history, sub-steps, and large task bodies into short voice requests.
     */
    fun buildVoiceAudioContextPrompt(
        prefs: UserPreferences,
        activeTasks: List<TaskEntity>,
        pendingAction: PendingAssistantActionEntity? = null,
        nowUtc: Long = System.currentTimeMillis()
    ): String {
        val jalaliNow = JalaliCalendar.fromUtcMillis(nowUtc, prefs.timeZoneId)
        val timeNow = JalaliCalendar.formatTime24h(nowUtc, prefs.timeZoneId, usePersianDigits = false)
        val pendingBlock = if (pendingAction != null &&
            (pendingAction.executionStatus == "NEEDS_MORE_INFO" || pendingAction.executionStatus == "AWAITING_CONFIRMATION")
        ) {
            "\nاقدام معلق در انتظار تکمیل: عنوان=«${pendingAction.title.take(50)}» | روز=${pendingAction.dayOffset ?: "نامشخص"} | ساعت=${pendingAction.parsedHour24 ?: "نامشخص"}"
        } else {
            ""
        }
        val compactTasks = if (activeTasks.isEmpty()) {
            "ندارد"
        } else {
            activeTasks.take(6).joinToString(" | ") { t ->
                "[${t.id}] ${t.title.take(36)}"
            }
        }
        return """
زمان فعلی: ${jalaliNow.formatFa(usePersianDigits = false)} ساعت $timeNow (منطقه: ${prefs.timeZoneId})
سطح انرژی: ${prefs.currentEnergyLevel.labelFa}$pendingBlock
چند عنوان کار فعال اخیر (صرفاً برای ارجاع در صورت اشاره کاربر): $compactTasks
""".trimIndent()
    }

    fun buildContextPrompt(
        userMessage: String,
        prefs: UserPreferences,
        activeTasks: List<TaskEntity>,
        recentNotes: List<NoteEntity>,
        memoryFacts: List<MemoryFactEntity>,
        recentChat: List<ChatMessageEntity>,
        nowUtc: Long = System.currentTimeMillis(),
        activeReminders: List<ReminderEntity> = emptyList(),
        subStepsByTaskId: Map<Long, List<SubStepEntity>> = emptyMap(),
        agentObservations: String? = null,
        pendingAction: PendingAssistantActionEntity? = null
    ): String {
        val jalaliNow = JalaliCalendar.fromUtcMillis(nowUtc, prefs.timeZoneId)
        val timeNow = JalaliCalendar.formatTime24h(nowUtc, prefs.timeZoneId, usePersianDigits = false)

        val tasksSummary = if (activeTasks.isEmpty()) {
            "هیچ تسک فعالی ثبت نشده است."
        } else {
            activeTasks.take(14).joinToString("\n") { t ->
                val sched = t.scheduledAtUtc?.let {
                    JalaliCalendar.formatRelativeDateTimeFa(it, nowUtc, prefs.timeZoneId, false)
                } ?: "بدون زمان"
                val dur = t.estimatedMinutes?.let { " | مدت=${it}د" } ?: ""
                val steps = subStepsByTaskId[t.id].orEmpty().take(3)
                val stepText = if (steps.isNotEmpty()) {
                    " | زیرمراحل=" + steps.joinToString("، ") { (if (it.isDone) "✓" else "•") + it.title }
                } else ""
                val descText = if (t.description.isNotBlank()) " | جزئیات=${t.description.take(60)}" else ""
                "- [id=${t.id}] ${t.title} | فهرست=${t.listType} | اولویت=${t.priority} | زمان=$sched$dur$stepText$descText"
            }
        }

        val remindersSummary = if (activeReminders.isEmpty()) {
            "ندارد"
        } else {
            activeReminders.filter { it.isActive && !it.isTestReminder }.take(6).joinToString("\n") { r ->
                val whenLabel = JalaliCalendar.formatRelativeDateTimeFa(r.triggerAtUtc, nowUtc, prefs.timeZoneId, false)
                "- [remId=${r.id}] ${r.title} | زمان=$whenLabel | اولویت=${r.priority}"
            }.ifBlank { "ندارد" }
        }

        val notesSummary = if (recentNotes.isEmpty()) {
            "ندارد"
        } else {
            recentNotes.take(6).joinToString("\n") { n ->
                "- [noteId=${n.id}] ${n.title}: ${n.content.take(70)}"
            }
        }

        val memorySummary = if (memoryFacts.isEmpty()) {
            "ندارد"
        } else {
            memoryFacts.take(8).joinToString("\n") { f ->
                "- ${f.factKey}: ${f.content.take(80)}"
            }
        }

        val chatHistory = if (recentChat.isEmpty()) {
            "ندارد"
        } else {
            recentChat.takeLast(6).joinToString("\n") { m ->
                "${m.role}: ${m.text.take(140)}"
            }
        }

        val pendingSection = if (pendingAction != null &&
            (pendingAction.executionStatus == "NEEDS_MORE_INFO" || pendingAction.executionStatus == "AWAITING_CONFIRMATION")
        ) {
            "\n\nاقدام معلق در انتظار تکمیل/اصلاح کاربر:\n- نوع=${pendingAction.actionType} | عنوان=«${pendingAction.title}» | dayOffset=${pendingAction.dayOffset ?: "نامشخص"} | hour24=${pendingAction.parsedHour24 ?: "نامشخص"} | هدف=${pendingAction.targetTaskId ?: "جدید"}"
        } else {
            ""
        }

        val obsSection = if (!agentObservations.isNullOrBlank()) {
            "\n\nمشاهدات واقعی ابزارهای مرحله قبل (بر اساس این داده‌های واقعی پاسخ نهایی و اقدامات تکمیلی را بده و موارد تکراری نساز):\n$agentObservations"
        } else ""

        return """
زمان فعلی کاربر: ${jalaliNow.formatFa(usePersianDigits = false)} ساعت $timeNow (منطقه زمانی: ${prefs.timeZoneId})
سطح انرژی فعلی کاربر: ${prefs.currentEnergyLevel.labelFa}$pendingSection

وظایف فعال کاربر:
$tasksSummary

یادآورهای فعال پیش‌رو:
$remindersSummary

یادداشت‌های اخیر:
$notesSummary

حافظه ساختاریافته کاربر:
$memorySummary

گفتگوی اخیر:
$chatHistory$obsSection

پیام جدید کاربر:
"$userMessage"
""".trimIndent()
    }
}
