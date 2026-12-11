package com.example.core.ai

import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.prefs.AiProviderId
import com.example.core.time.JalaliCalendar
import java.util.Calendar

/**
 * Deterministic offline Persian NLP engine so core conversational capture continues working
 * gracefully when internet is unavailable or free APIs hit rate limits.
 */
class OfflinePersianNlpEngine : AiProvider {
    override val providerId: AiProviderId = AiProviderId.OFFLINE_NLP

    override suspend fun generateStructuredReply(request: AiTurnRequest): AiProviderResult {
        val start = System.currentTimeMillis()
        val reply = parseUtterance(
            rawInput = request.userMessage,
            timeZoneId = request.timeZoneId
        )
        return AiProviderResult.Success(
            structured = reply,
            providerId = AiProviderId.OFFLINE_NLP,
            modelId = "persian-offline-parser-v1",
            latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
            rawOutputLength = reply.assistantReplyFa.length
        )
    }

    fun parseUtterance(
        rawInput: String,
        nowUtc: Long = System.currentTimeMillis(),
        timeZoneId: String = JalaliCalendar.deviceZoneId()
    ): AiStructuredReply {
        val normalized = JalaliCalendar.toEnglishDigits(rawInput).trim()
        if (normalized.isBlank()) {
            return AiStructuredReply("پیامت خالی بود؛ هر وقت آماده بودی بگو چه کاری در ذهنت هست.")
        }

        // Check query intents first
        if (isOverdueQuery(normalized)) {
            return AiStructuredReply(
                assistantReplyFa = "بیا کارهای عقب‌افتاده را با هم بررسی کنیم (بدون نگرانی، فقط اولویت‌بندی می‌کنیم).",
                toolCalls = listOf(AiToolCall(toolName = "get_overdue_tasks"))
            )
        }

        if (isPlanQuery(normalized)) {
            return AiStructuredReply(
                assistantReplyFa = "برنامه امروزت را با توجه به زمان و سطح انرژیت می‌چینم.",
                toolCalls = listOf(AiToolCall(toolName = "generate_daily_plan"))
            )
        }

        if (isMemoryOrSearchQuery(normalized)) {
            val query = extractSearchKeyword(normalized)
            return AiStructuredReply(
                assistantReplyFa = "در کارها، یادداشت‌ها و حافظه‌ات جست‌وجو کردم:",
                toolCalls = listOf(
                    AiToolCall(toolName = "search_tasks", searchQuery = query),
                    AiToolCall(toolName = "search_notes", searchQuery = query),
                    AiToolCall(toolName = "search_user_memory", searchQuery = query)
                )
            )
        }

        // Split compound Persian sentences cleanly
        val clauses = splitPersianClauses(normalized)
        val calls = mutableListOf<AiToolCall>()
        var missingTimeCount = 0

        for (clause in clauses) {
            if (clause.length < 3) continue
            val dayOffset = detectDayOffset(clause, nowUtc, timeZoneId)
            val (hour24, minute) = detectTime24h(clause)
            val isReminder = containsAny(clause, listOf("یادم بنداز", "یادآوری", "فراموش نکنم", "یادم نره"))
            val isNote = containsAny(clause, listOf("یادداشت کن", "یادداشت", "ایده دارم", "ایده:", "بنویس"))
            val isComplete = containsAny(clause, listOf("انجام شد", "تموم شد", "تکمیل شد"))
            val isDelete = containsAny(clause, listOf("حذف کن", "پاک کن"))

            val cleanedTitle = cleanClauseToTitle(clause)
            if (cleanedTitle.isBlank()) continue

            when {
                isComplete -> calls.add(
                    AiToolCall(toolName = "complete_task", searchQuery = cleanedTitle)
                )
                isDelete -> calls.add(
                    AiToolCall(toolName = "delete_task", searchQuery = cleanedTitle)
                )
                isNote -> calls.add(
                    AiToolCall(
                        toolName = "create_note",
                        title = cleanedTitle.take(48),
                        noteContent = clause,
                        category = if ("ایده" in clause) "ایده" else "یادداشت"
                    )
                )
                isReminder -> {
                    if (hour24 == null) missingTimeCount++
                    calls.add(
                        AiToolCall(
                            toolName = "create_reminder",
                            title = cleanedTitle,
                            dayOffset = dayOffset,
                            hour24 = hour24,
                            minute = minute,
                            category = detectCategory(clause)
                        )
                    )
                }
                else -> {
                    val isMeeting = containsAny(clause, listOf("جلسه", "دکتر", "پزشک", "کلاس", "قرار", "دانشگاه", "امتحان"))
                    val isUrgent = containsAny(clause, listOf("فوری", "حتماً", "حتما", "واجب", "مهم", "امروز باید"))
                    val isLifeBacklog = containsAny(clause, listOf("خرید", "بخرم", "قطعات", "تعمیر", "یه زمانی", "بعدا", "بعداً"))
                    if (hour24 == null && dayOffset == null) missingTimeCount++

                    calls.add(
                        AiToolCall(
                            toolName = "create_task",
                            title = cleanedTitle,
                            listType = if (isLifeBacklog) TaskListType.BACKLOG_LIFE.name else TaskListType.PRIMARY_FOCUS.name,
                            priority = when {
                                isUrgent -> TaskPriority.HIGH.name
                                isMeeting -> TaskPriority.HIGH.name
                                isLifeBacklog -> TaskPriority.LOW.name
                                else -> TaskPriority.MEDIUM.name
                            },
                            dayOffset = dayOffset,
                            hour24 = hour24,
                            minute = minute,
                            isFixedEvent = isMeeting && hour24 != null,
                            category = detectCategory(clause)
                        )
                    )
                }
            }
        }

        if (calls.isEmpty()) {
            return AiStructuredReply(
                assistantReplyFa = "پیامت را شنیدم. اگر دوست داری آن را به عنوان کار یا یادداشت ثبت کنم، با یک جمله کوتاه مثل «فردا ساعت ۱۰ به علی زنگ بزنم» بگو."
            )
        }

        val followUp = if (missingTimeCount > 0) {
            "برای موردی که زمانش مشخص نیست، دوست داری چه ساعتی یا چه روزی انجامش بدی؟"
        } else null

        val summary = if (calls.size == 1) {
            "ثبت شد! مورد «${calls.first().title ?: "جدید"}» را در سیستمت قرار دادم."
        } else {
            "عالیه! ${JalaliCalendar.toPersianDigits(calls.size.toString())} مورد را از صحبتت جدا کردم و ثبت کردم."
        }

        return AiStructuredReply(
            assistantReplyFa = summary,
            followUpQuestionFa = followUp,
            toolCalls = calls
        )
    }

    private fun splitPersianClauses(text: String): List<String> {
        val preSplit = text
            .replace("،", "|")
            .replace(".", "|")
            .replace("؛", "|")
            .replace("\n", "|")
            .replace(" راستی ", "|راستی ")
            .replace(" بعدش هم ", "|")
            .replace(" بعدش ", "|")
            .replace(" همچنین ", "|")
            .replace(" و هم ", "|")
            .replace(" و قبلش هم ", "|")
            .replace(" قبلش هم ", "|")
            .replace(" قبلش ", "|")
            .replace(" و یه ", "|یه ")
            .replace(" و فردا ", "|فردا ")
            .replace(" و جمعه ", "|جمعه ")
            .replace(" و شنبه ", "|شنبه ")
            .replace(" و به ", "|به ")
        return preSplit.split("|").map { it.trim() }.filter { it.isNotBlank() }
    }

    private fun detectDayOffset(clause: String, nowUtc: Long, timeZoneId: String): Int? {
        return when {
            "پس‌فردا" in clause || "پس فردا" in clause -> 2
            "فردا" in clause -> 1
            "امروز" in clause || "امشب" in clause -> 0
            "شنبه" in clause && "یکشنبه" !in clause && "دوشنبه" !in clause && "سه‌شنبه" !in clause &&
                "چهارشنبه" !in clause && "پنج‌شنبه" !in clause ->
                JalaliCalendar.nextWeekdayOffset(Calendar.SATURDAY, nowUtc, timeZoneId)
            "یکشنبه" in clause || "یک‌شنبه" in clause ->
                JalaliCalendar.nextWeekdayOffset(Calendar.SUNDAY, nowUtc, timeZoneId)
            "دوشنبه" in clause -> JalaliCalendar.nextWeekdayOffset(Calendar.MONDAY, nowUtc, timeZoneId)
            "سه‌شنبه" in clause || "سه شنبه" in clause -> JalaliCalendar.nextWeekdayOffset(Calendar.TUESDAY, nowUtc, timeZoneId)
            "چهارشنبه" in clause -> JalaliCalendar.nextWeekdayOffset(Calendar.WEDNESDAY, nowUtc, timeZoneId)
            "پنج‌شنبه" in clause || "پنجشنبه" in clause -> JalaliCalendar.nextWeekdayOffset(Calendar.THURSDAY, nowUtc, timeZoneId)
            "جمعه" in clause -> JalaliCalendar.nextWeekdayOffset(Calendar.FRIDAY, nowUtc, timeZoneId)
            else -> null
        }
    }

    private fun detectTime24h(clause: String): Pair<Int?, Int?> {
        val normalized = normalizeSpokenHourWords(clause)
        val hasPeriod = containsAny(
            normalized,
            listOf("صبح", "ظهر", "عصر", "بعدازظهر", "بعد از ظهر", "شب", "بامداد", "نیمه‌شب", "نیمه شب")
        )
        val regex = Regex("(?:ساعت\\s*)?(\\d{1,2})(?::(\\d{2}))?(?:\\s*و\\s*نیم)?")
        val match = regex.find(normalized)
        if (match != null) {
            val rawHour = match.groupValues[1].toIntOrNull()
            val hasExplicitMarker = "ساعت" in normalized ||
                match.groupValues[2].isNotBlank() ||
                "و نیم" in match.value ||
                hasPeriod
            if (rawHour != null && rawHour in 0..23 && hasExplicitMarker) {
                var h = rawHour
                var m = match.groupValues[2].toIntOrNull()
                    ?: if ("و نیم" in match.value) 30 else 0

                when {
                    ("عصر" in normalized || "بعدازظهر" in normalized || "بعد از ظهر" in normalized) && h in 1..11 -> {
                        h += 12
                    }
                    "شب" in normalized -> {
                        if (h in 6..11) {
                            h += 12
                        } else if (h == 12) {
                            h = 23
                            if (match.groupValues[2].isBlank() && "و نیم" !in match.value) m = 59
                        }
                    }
                    "ظهر" in normalized && h in 1..11 -> {
                        h += 12
                    }
                    ("صبح" in normalized || "بامداد" in normalized) && h == 12 -> {
                        h = 0
                    }
                }
                return h.coerceIn(0, 23) to m.coerceIn(0, 59)
            }
        }
        return when {
            "نیمه‌شب" in normalized || "نیمه شب" in normalized -> 23 to 59
            "صبح" in normalized -> 9 to 0
            "ظهر" in normalized -> 13 to 0
            "عصر" in normalized || "بعدازظهر" in normalized || "بعد از ظهر" in normalized -> 17 to 0
            "شب" in normalized -> 21 to 0
            else -> null to null
        }
    }

    private fun normalizeSpokenHourWords(clause: String): String {
        val wordToNum = linkedMapOf(
            "دوازده" to "12",
            "یازده" to "11",
            "ده" to "10",
            "نه" to "9",
            "هشت" to "8",
            "هفت" to "7",
            "شش" to "6",
            "شیش" to "6",
            "پنج" to "5",
            "چهار" to "4",
            "سه" to "3",
            "دو" to "2",
            "یک" to "1"
        )
        var out = clause
        for ((word, digit) in wordToNum) {
            val afterSaAt = Regex("(ساعت\\s+)$word(?=$|\\s)")
            out = afterSaAt.replace(out) { "${it.groupValues[1]}$digit" }
            val beforePeriod = Regex("(^|\\s)$word(?=\\s+(?:و\\s*نیم\\s+)?(?:صبح|ظهر|عصر|بعدازظهر|بعد از ظهر|شب|بامداد|نیمه‌شب|نیمه شب|دقیقه))")
            out = beforePeriod.replace(out) { "${it.groupValues[1]}$digit" }
        }
        return out
    }

    private fun cleanClauseToTitle(clause: String): String {
        var result = " $clause "
        val fillers = listOf(
            " راستی ", " یادم بنداز که ", " یادم بنداز ", " یادآوری کن ", " یادآوری ",
            " یادداشت کن ", " یادداشت ", " فراموش نکنم ", " یادم نره ", " بنویس ",
            " باید ", " یه زمانی هم برای ", " یه زمانی برای ", " بذار ", " هم ", " رو ", " را "
        )
        for (f in fillers) {
            result = result.replace(f, " ")
        }
        return result.replace(Regex("\\s+"), " ").trim().take(80)
    }

    private fun detectCategory(clause: String): String = when {
        containsAny(clause, listOf("دکتر", "پزشک", "دارو", "آزمایش", "ورزش")) -> "سلامت"
        containsAny(clause, listOf("دانشگاه", "پروژه", "درس", "امتحان", "گزارش", "جلسه")) -> "کار و تحصیل"
        containsAny(clause, listOf("قبض", "بانک", "خرید", "قطعات", "پست")) -> "امور مالی و خرید"
        containsAny(clause, listOf("زنگ", "تماس", "دوست", "مامان", "بابا")) -> "ارتباطات"
        else -> "عمومی"
    }

    private fun isOverdueQuery(text: String): Boolean =
        containsAny(text, listOf("عقب افتاده", "عقب‌افتاده", "انجام نشده", "جا مونده", "فراموش شده"))

    private fun isPlanQuery(text: String): Boolean =
        containsAny(text, listOf("برنامه امروز", "برنامه‌ریزی", "برنامه ریزی", "چیکار کنم امروز", "چی کار کنم"))

    private fun isMemoryOrSearchQuery(text: String): Boolean =
        containsAny(text, listOf("چی بود", "کجا بود", "پیدا کن", "جستجو", "جست‌وجو", "قرار بود"))

    private fun extractSearchKeyword(text: String): String {
        val stopWords = listOf("اون", "کاری", "که", "قرار", "بود", "برای", "انجام", "بدم", "چی", "؟", "?")
        val tokens = text.split(" ").map { it.trim() }.filter { it.length > 1 && it !in stopWords }
        return tokens.maxByOrNull { it.length } ?: text
    }

    private fun containsAny(text: String, keywords: List<String>): Boolean =
        keywords.any { it in text }
}
