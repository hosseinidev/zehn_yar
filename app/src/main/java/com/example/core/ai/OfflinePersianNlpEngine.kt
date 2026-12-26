package com.example.core.ai

import com.example.core.data.db.RecurrenceRule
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
            modelId = "persian-offline-parser-v2",
            latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
            rawOutputLength = reply.assistantReplyFa.length
        )
    }

    fun parseUtterance(
        rawInput: String,
        nowUtc: Long = System.currentTimeMillis(),
        timeZoneId: String = JalaliCalendar.deviceZoneId()
    ): AiStructuredReply {
        val normalized = PersianTextNormalizer.normalizeForParsing(rawInput)
        if (normalized.isBlank()) {
            return AiStructuredReply("پیامت خالی بود؛ هر وقت آماده بودی بگو چه کاری در ذهنت هست.")
        }

        if (isPureConversation(normalized)) {
            return AiStructuredReply(
                assistantReplyFa = "سلام! هر وقت آماده بودی کار، قرار یا هدفت را بگو تا با هم قدم‌به‌قدم تنظیمش کنیم."
            )
        }

        // Check query / expansion intents first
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

        if (isListOrTodayTasksQuery(normalized)) {
            return AiStructuredReply(
                assistantReplyFa = "فهرست کارهای فعالت را بررسی کردم:",
                toolCalls = listOf(AiToolCall(toolName = "search_tasks", searchQuery = ""))
            )
        }

        if (isNegatedExpandQuery(normalized)) {
            return AiStructuredReply(
                assistantReplyFa = "باشه، بدون تغییر یا خرد کردن این کار نگهش داشتم.",
                toolCalls = emptyList()
            )
        }

        val (textWithoutInlineSteps, inlineSubSteps) = extractExplicitSubSteps(normalized)
        val effectiveInput = textWithoutInlineSteps.ifBlank { normalized }

        if (inlineSubSteps.isEmpty() && isExpandTaskQuery(effectiveInput)) {
            val targetQuery = extractExpandKeyword(effectiveInput)
            val category = detectCategory(targetQuery)
            val steps = generateContextualSubSteps(targetQuery, category, forceSteps = true)
            val hint = steps.firstOrNull() ?: "فقط ۲ دقیقه با آماده‌کردن اولین وسیله شروع کن."
            return AiStructuredReply(
                assistantReplyFa = "این کار را به زیرمراحل کوچک و قابل شروع شکستم تا انجامش سبک‌تر شود.",
                toolCalls = listOf(
                    AiToolCall(
                        toolName = "expand_task",
                        searchQuery = targetQuery,
                        description = normalized,
                        nextStepHint = hint,
                        subSteps = steps
                    )
                )
            )
        }

        if (isMemoryOrSearchQuery(effectiveInput)) {
            val query = extractSearchKeyword(effectiveInput)
            return AiStructuredReply(
                assistantReplyFa = "در کارها، یادداشت‌ها و حافظه‌ات جست‌وجو کردم:",
                toolCalls = listOf(
                    AiToolCall(toolName = "search_tasks", searchQuery = query),
                    AiToolCall(toolName = "search_notes", searchQuery = query),
                    AiToolCall(toolName = "search_user_memory", searchQuery = query)
                )
            )
        }

        // Split compound Persian sentences cleanly without breaking trailing time/duration modifiers or inline subtask lists
        val resolver = PersianTemporalResolver(clock = { nowUtc }, timeZoneId = timeZoneId)
        val clauses = if (inlineSubSteps.isNotEmpty()) {
            listOf(effectiveInput)
        } else {
            resolver.splitClausesSmart(effectiveInput)
        }
        val calls = mutableListOf<AiToolCall>()
        val invalidTimeTokens = mutableListOf<String>()
        val negatedNoticeClauses = mutableListOf<String>()
        var missingTimeCount = 0
        var pastTimeRolledNote: String? = null

        val completePhrases = listOf(
            "انجام شد", "انجامش دادم", "انجام دادم",
            "تموم شد", "تمومش کردم", "تموم کردم",
            "تمام شد", "تمام کردم",
            "تکمیل شد", "تکمیلش کن", "تکمیل کن",
            "تیکش بزن", "تیک بزن", "تیک بخوره"
        )
        val deletePhrases = listOf(
            "حذفش کن", "حذف کن", "پاکش کن", "پاک کن", "دیلیت کن", "بنداز دور", "حذف شود"
        )
        val reschedulePhrases = listOf(
            "به تعویق بنداز", "تعویق بنداز", "عقب بنداز", "بنداز",
            "تغییر بده", "عوض کن", "منتقل کن", "انتقال بده", "جا به جا کن", "جابجا کن"
        )

        for (clause in clauses) {
            if (clause.length < 3) continue
            val temporal = resolver.resolve(clause, nowUtc, timeZoneId)
            if (temporal.invalidTimeToken != null) {
                invalidTimeTokens.add(temporal.invalidTimeToken)
                continue
            }

            if (isNegatedModificationClause(clause)) {
                negatedNoticeClauses.add(clause)
                continue
            }

            // Never turn a bare standalone time expression (e.g. "8:15", "هشت و ربع") into a fake task
            if (resolver.isPureTemporalFollowUp(clause) && clauses.size == 1) {
                return AiStructuredReply(
                    assistantReplyFa = "زمان را متوجه شدم، اما هنوز نگفتی برای چه کاری یادآور تنظیم کنم.",
                    followUpQuestionFa = "لطفاً بگو چه کاری یا یادآوری را در این ساعت ثبت کنم؟",
                    toolCalls = emptyList()
                )
            }

            val hour24 = temporal.hour24
            val minute = temporal.minute
            val dayOffset = temporal.dayOffset
            val explicitDuration = temporal.durationMinutes
            val recurrenceRule = temporal.recurrenceRule
            val recurrenceInterval = temporal.recurrenceInterval
            if (temporal.rolledToTomorrowNoteFa != null) {
                pastTimeRolledNote = temporal.rolledToTomorrowNoteFa
            }

            val isReminder = containsAny(clause, listOf("یادم بنداز", "یادآوری", "فراموش نکنم", "یادم نره"))
            val isNote = !isReminder && containsAny(clause, listOf("یادداشت کن", "یادداشت جدید", "یادداشت بنویس", "یادداشت:", "ایده دارم", "ایده:", "بنویس تو یادداشت"))
            val isComplete = containsAny(clause, completePhrases)
            val isDelete = containsAny(clause, deletePhrases)
            val isReschedule = !isReminder && !isNote && !isComplete && !isDelete &&
                isRescheduleOrPostpone(clause)

            val (shortTitle, nuancedDescription) = decomposeTitleAndDescription(clause)
            if (shortTitle.isBlank()) continue
            val category = detectCategory(clause)
            val subSteps = if (!isNote && !isComplete && !isDelete && !isReschedule) {
                when {
                    inlineSubSteps.isNotEmpty() -> inlineSubSteps
                    else -> generateContextualSubSteps(
                        clause = clause,
                        category = category,
                        forceSteps = shouldAutoGenerateSubSteps(clause)
                    )
                }
            } else {
                emptyList()
            }
            val nextHint = subSteps.firstOrNull()

            when {
                isComplete -> {
                    val query = extractActionTargetQuery(clause, completePhrases).ifBlank { shortTitle }
                    calls.add(AiToolCall(toolName = "complete_task", searchQuery = query))
                }
                isDelete -> {
                    val query = extractActionTargetQuery(clause, deletePhrases).ifBlank { shortTitle }
                    calls.add(AiToolCall(toolName = "delete_task", searchQuery = query))
                }
                isReschedule -> {
                    val query = extractActionTargetQuery(clause, reschedulePhrases).ifBlank { shortTitle }
                    calls.add(
                        AiToolCall(
                            toolName = "update_task",
                            searchQuery = query,
                            dayOffset = dayOffset ?: if ("عقب" in clause || "تعویق" in clause) 1 else null,
                            hour24 = hour24,
                            minute = minute
                        )
                    )
                }
                isNote -> calls.add(
                    AiToolCall(
                        toolName = "create_note",
                        title = shortTitle,
                        noteContent = clause,
                        category = if ("ایده" in clause) "ایده" else "یادداشت"
                    )
                )
                isReminder -> {
                    if (hour24 == null) missingTimeCount++
                    calls.add(
                        AiToolCall(
                            toolName = "create_reminder",
                            title = shortTitle,
                            description = nuancedDescription,
                            dayOffset = dayOffset,
                            hour24 = hour24,
                            minute = minute,
                            estimatedMinutes = explicitDuration,
                            category = category,
                            nextStepHint = nextHint,
                            subSteps = subSteps,
                            recurrenceRule = recurrenceRule,
                            recurrenceInterval = recurrenceInterval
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
                            title = shortTitle,
                            description = nuancedDescription,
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
                            estimatedMinutes = explicitDuration,
                            isFixedEvent = isMeeting && hour24 != null,
                            category = category,
                            nextStepHint = nextHint,
                            subSteps = subSteps,
                            recurrenceRule = recurrenceRule,
                            recurrenceInterval = recurrenceInterval
                        )
                    )
                }
            }
        }

        if (calls.isEmpty()) {
            if (invalidTimeTokens.isNotEmpty()) {
                val invalidList = invalidTimeTokens.joinToString("، ") { "«$it»" }
                return AiStructuredReply(
                    assistantReplyFa = "زمان $invalidList معتبر نیست؛ ساعت باید بین ۰ تا ۲۳ و دقیقه بین ۰ تا ۵۹ باشد، بنابراین موردی ثبت نشد.",
                    followUpQuestionFa = "لطفاً ساعت صحیح را بگو تا دقیق ثبتش کنم."
                )
            }
            if (negatedNoticeClauses.isNotEmpty()) {
                return AiStructuredReply(
                    assistantReplyFa = "متوجه شدم؛ مطابق گفته‌ات هیچ تغییری (تکمیل، حذف یا جابه‌جایی) روی کارها اعمال نکردم."
                )
            }
            return AiStructuredReply(
                assistantReplyFa = "پیامت را شنیدم. اگر دوست داری آن را به عنوان کار یا یادداشت ثبت کنم، با یک جمله کوتاه مثل «فردا ساعت ۱۰ به علی زنگ بزنم» بگو."
            )
        }

        val followUpParts = mutableListOf<String>()
        if (invalidTimeTokens.isNotEmpty()) {
            val invalidList = invalidTimeTokens.joinToString("، ") { "«$it»" }
            followUpParts.add("زمان $invalidList معتبر نیست (ساعت ۰ تا ۲۳ و دقیقه ۰ تا ۵۹)؛ این بخش ثبت نشد.")
        }
        if (negatedNoticeClauses.isNotEmpty()) {
            followUpParts.add("برای بخش منفی پیام، تغییری در وضعیت کارها اعمال نشد.")
        }
        if (pastTimeRolledNote != null) {
            followUpParts.add(pastTimeRolledNote)
        }
        if (missingTimeCount > 0) {
            followUpParts.add("برای موردی که زمانش مشخص نیست، دوست داری چه ساعتی یا چه روزی انجامش بدی؟")
        }
        val followUp = followUpParts.takeIf { it.isNotEmpty() }?.joinToString("\n")

        val summary = if (calls.size == 1) {
            val item = calls.first()
            if (item.toolName == "create_reminder" && item.hour24 == null) {
                "برای یادآور «${item.title ?: "جدید"}» هنوز ساعت مشخص نشده است؛ پس از اعلام ساعت، آن را تنظیم می‌کنم."
            } else {
                val stepCount = item.subSteps.size
                val suffix = if (stepCount > 0) {
                    " همراه با ${JalaliCalendar.toPersianDigits(stepCount.toString())} زیرمرحله عملیاتی"
                } else ""
                "ثبت شد! مورد «${item.title ?: "جدید"}» را$suffix در سیستمت قرار دادم."
            }
        } else {
            "عالیه! ${JalaliCalendar.toPersianDigits(calls.size.toString())} مورد را از صحبتت استخراج و مرتب ثبت کردم."
        }

        return AiStructuredReply(
            assistantReplyFa = summary,
            followUpQuestionFa = followUp,
            toolCalls = calls
        )
    }

    private fun splitPersianClauses(text: String): List<String> {
        val preSplit = text
            .replace("، و ", "|")
            .replace("، ولی ", "|ولی ")
            .replace("، اما ", "|اما ")
            .replace("،", "|")
            .replace(".", "|")
            .replace("؛", "|")
            .replace("\n", "|")
            .replace(" ولی ", "|ولی ")
            .replace(" اما ", "|اما ")
            .replace(" راستی ", "|راستی ")
            .replace(" ضمناً ", "|")
            .replace(" ضمنا ", "|")
            .replace(" در ضمن ", "|")
            .replace(" بعدش هم ", "|")
            .replace(" بعدش ", "|")
            .replace(" همچنین ", "|")
            .replace(" و هم ", "|")
            .replace(" و یه ", "|یه ")
            .replace(" و فردا ", "|فردا ")
            .replace(" و جمعه ", "|جمعه ")
            .replace(" و شنبه ", "|شنبه ")
            .replace(" و به ", "|به ")

        val rawParts = preSplit.split("|").map { it.trim() }.filter { it.isNotBlank() }
        val merged = mutableListOf<String>()
        val subordinateStarts = listOf(
            "چون", "اگر", "اگه", "تا اینکه", "برای اینکه", "در صورتی که",
            "وگرنه", "که بتونم", "به خاطر اینکه", "مخصوصاً", "البته"
        )
        for (part in rawParts) {
            val lower = part.lowercase()
            val isSubordinate = subordinateStarts.any { lower.startsWith("$it ") || lower == it }
            if (isSubordinate && merged.isNotEmpty()) {
                merged[merged.lastIndex] = "${merged.last()}، $part"
            } else {
                merged.add(part)
            }
        }
        return merged
    }

    private fun detectDayOffset(
        clause: String,
        nowUtc: Long,
        timeZoneId: String,
        parsedHour24: Int? = null
    ): Int? {
        val boundaryLeft = "(?:^|(?<=[\\s،.؛:؟!\\-]))"
        val boundaryRight = "(?=$|[\\s،.؛:؟!\\-])"
        if (Regex("${boundaryLeft}پس[\\s\u200c]*فردا$boundaryRight").containsMatchIn(clause)) return 2
        if (Regex("${boundaryLeft}فردا$boundaryRight").containsMatchIn(clause)) return 1
        if (Regex("${boundaryLeft}امشب$boundaryRight").containsMatchIn(clause)) {
            val (curHour, _) = JalaliCalendar.getLocalTimeParts(nowUtc, timeZoneId)
            return if (parsedHour24 != null && parsedHour24 in 0..4 && curHour >= 5) 1 else 0
        }
        if (Regex("${boundaryLeft}امروز$boundaryRight").containsMatchIn(clause)) return 0

        val forceNextWeek = containsAny(clause, listOf("هفته بعد", "هفته آینده", "هفته‌ی بعد", "هفته دیگه"))
        val dow = when {
            Regex("${boundaryLeft}پنج[\\s\u200c]*شنبه$boundaryRight").containsMatchIn(clause) -> Calendar.THURSDAY
            Regex("${boundaryLeft}چهار[\\s\u200c]*شنبه$boundaryRight").containsMatchIn(clause) -> Calendar.WEDNESDAY
            Regex("${boundaryLeft}سه[\\s\u200c]*شنبه$boundaryRight").containsMatchIn(clause) -> Calendar.TUESDAY
            Regex("${boundaryLeft}دو[\\s\u200c]*شنبه$boundaryRight").containsMatchIn(clause) -> Calendar.MONDAY
            Regex("${boundaryLeft}یک[\\s\u200c]*شنبه$boundaryRight").containsMatchIn(clause) -> Calendar.SUNDAY
            Regex("${boundaryLeft}جمعه$boundaryRight").containsMatchIn(clause) -> Calendar.FRIDAY
            Regex("${boundaryLeft}شنبه$boundaryRight").containsMatchIn(clause) -> Calendar.SATURDAY
            else -> null
        } ?: return null

        return JalaliCalendar.nextWeekdayOffset(
            targetCalendarDow = dow,
            nowUtcMillis = nowUtc,
            timeZoneId = timeZoneId,
            forceNextWeek = forceNextWeek
        )
    }

    private data class ParsedClockTime(
        val hour24: Int?,
        val minute: Int?,
        val invalidToken: String? = null
    )

    private fun hasWord(text: String, word: String): Boolean =
        Regex("(?<=^|[\\s،.؛:؟!\\-])$word(?=$|[\\s،.؛:؟!\\-])").containsMatchIn(text)

    private fun containsExplicitPeriodWord(text: String): Boolean =
        listOf("صبح", "ظهر", "عصر", "بعدازظهر", "بعد از ظهر", "بامداد", "نیمه‌شب", "نیمه شب")
            .any { it in text } || hasWord(text, "شب") || hasWord(text, "امشب")

    private fun detectTime24hDetailed(clause: String): ParsedClockTime {
        val normalized = normalizeSpokenHourWords(clause)
        val hasPeriod = containsExplicitPeriodWord(normalized)
        val regex = Regex("(?:ساعت\\s*)?(\\d{1,2})(?::(\\d{1,2}))?(?:\\s*و\\s*نیم)?")
        val validCandidates = mutableListOf<Triple<Boolean, Int, Int>>() // (isExplicitTarget, hour24, minute)
        for (match in regex.findAll(normalized)) {
            val rawHour = match.groupValues[1].toIntOrNull() ?: continue
            val rawMinute = match.groupValues[2].toIntOrNull()
            val beforeMatch = normalized.substring(0, match.range.first)
            val afterMatch = normalized.substring(match.range.last + 1)
            val afterTrimmed = afterMatch.trimStart()
            val looksLikeDuration = afterTrimmed.startsWith("دقیقه") ||
                (afterTrimmed.startsWith("ساعت") && !beforeMatch.trimEnd().endsWith("ساعت"))
            val periodImmediatelyAfter = listOf(
                "صبح", "ظهر", "عصر", "بعدازظهر", "بعد از ظهر", "شب", "بامداد", "نیمه‌شب", "نیمه شب"
            ).any { afterTrimmed.startsWith(it) }
            val beforeEndsWithSaAt = Regex("ساعت\\s*$").containsMatchIn(beforeMatch)
            val hasExplicitMarker = !looksLikeDuration && (
                beforeEndsWithSaAt ||
                    "ساعت" in match.value ||
                    match.groupValues[2].isNotBlank() ||
                    "و نیم" in match.value ||
                    periodImmediatelyAfter ||
                    (hasPeriod && rawHour in 0..23 && "ساعت" in beforeMatch.takeLast(16))
                )
            if (!hasExplicitMarker) continue

            if (rawHour !in 0..23 || (rawMinute != null && rawMinute !in 0..59)) {
                return ParsedClockTime(hour24 = null, minute = null, invalidToken = match.value.trim())
            }

            var h = rawHour
            val m = rawMinute ?: if ("و نیم" in match.value) 30 else 0
            val localContext = (beforeMatch.takeLast(16) + match.value + afterMatch.take(18))
            when {
                ("نیمه‌شب" in localContext || "نیمه شب" in localContext) && h == 12 -> h = 0
                ("عصر" in localContext || "بعدازظهر" in localContext || "بعد از ظهر" in localContext) && h in 1..11 -> h += 12
                hasWord(localContext, "شب") || (
                    hasWord(normalized, "امشب") &&
                        "صبح" !in localContext &&
                        "بامداد" !in localContext &&
                        "ظهر" !in localContext &&
                        (h in 6..11 || h == 12)
                    ) -> {
                    if (h in 6..11) {
                        h += 12
                    } else if (h == 12) {
                        h = 0
                    }
                }
                "ظهر" in localContext && h in 1..11 -> h += 12
                ("صبح" in localContext || "بامداد" in localContext) && h == 12 -> h = 0
            }
            val beforeTrim = beforeMatch.trimEnd()
            val isTarget = beforeTrim.endsWith("برای") || beforeTrim.endsWith("تا") || beforeTrim.endsWith("برای ساعت")
            validCandidates.add(Triple(isTarget, h.coerceIn(0, 23), m.coerceIn(0, 59)))
        }
        val preferred = validCandidates.lastOrNull { it.first } ?: validCandidates.lastOrNull()
        if (preferred != null) {
            return ParsedClockTime(preferred.second, preferred.third)
        }
        return when {
            "نیمه‌شب" in normalized || "نیمه شب" in normalized -> ParsedClockTime(0, 0)
            "صبح" in normalized -> ParsedClockTime(9, 0)
            "ظهر" in normalized -> ParsedClockTime(12, 0)
            "عصر" in normalized || "بعدازظهر" in normalized || "بعد از ظهر" in normalized -> ParsedClockTime(17, 0)
            hasWord(normalized, "شب") || hasWord(normalized, "امشب") -> ParsedClockTime(21, 0)
            else -> ParsedClockTime(null, null)
        }
    }

    private fun detectExplicitDurationMinutes(clause: String): Int? {
        val wordNormalized = replacePersianDurationWords(clause)
        if ("نیم ساعت" in wordNormalized) return 30
        if ("یک ربع" in wordNormalized || "یه ربع" in wordNormalized) return 15
        if ("سه ربع" in wordNormalized) return 45

        val hourHalfMatch = Regex("(\\d+(?:\\.\\d+)?)\\s*ساعت\\s*و\\s*نیم").find(wordNormalized)
        if (hourHalfMatch != null) {
            val h = hourHalfMatch.groupValues[1].toFloatOrNull()
            if (h != null) return ((h * 60f) + 30f).toInt().coerceIn(5, 480)
        }

        // Only match "<number> ساعت" (number precedes ساعت, unlike clock time "ساعت 10")
        val hoursDuration = Regex("(?:^|\\s|مدت\\s*)(\\d+)\\s*ساعت(?:ه|ی|\\s|$)").find(wordNormalized)
        if (hoursDuration != null) {
            val h = hoursDuration.groupValues[1].toIntOrNull()
            if (h != null && h in 1..8) return h * 60
        }

        val minsDuration = Regex("(\\d+)\\s*دقیقه(?:\\s*ای|ای)?").find(wordNormalized)
        if (minsDuration != null) {
            val m = minsDuration.groupValues[1].toIntOrNull()
            if (m != null && m in 5..480) return m
        }

        return null
    }

    private fun detectRecurrence(clause: String): Pair<String?, Int?> {
        val norm = replacePersianDurationWords(clause)
        val customDays = Regex("هر\\s*(\\d+)\\s*روز").find(norm)
        if (customDays != null) {
            val interval = customDays.groupValues[1].toIntOrNull()?.coerceAtLeast(1) ?: 1
            return RecurrenceRule.CUSTOM_DAYS.name to interval
        }
        val customWeeks = Regex("هر\\s*(\\d+)\\s*هفته").find(norm)
        if (customWeeks != null) {
            val interval = customWeeks.groupValues[1].toIntOrNull()?.coerceAtLeast(1) ?: 1
            return RecurrenceRule.CUSTOM_WEEKS.name to interval
        }
        val customHours = Regex("هر\\s*(\\d+)\\s*ساعت").find(norm)
        if (customHours != null) {
            val interval = customHours.groupValues[1].toIntOrNull()?.coerceAtLeast(1) ?: 1
            return RecurrenceRule.CUSTOM_HOURS.name to interval
        }
        return when {
            "هر روز" in norm || "روزانه" in norm || "هرروز" in norm -> RecurrenceRule.DAILY.name to 1
            "هر هفته" in norm || "هفتگی" in norm -> RecurrenceRule.WEEKLY.name to 1
            "هر ماه" in norm || "ماهانه" in norm -> RecurrenceRule.MONTHLY.name to 1
            else -> null to null
        }
    }

    private fun replacePersianDurationWords(text: String): String {
        val map = linkedMapOf(
            "شصت" to "60",
            "پنجاه" to "50",
            "چهل و پنج" to "45",
            "چهل" to "40",
            "سی و پنج" to "35",
            "سی" to "30",
            "بیست و پنج" to "25",
            "بیست" to "20",
            "پانزده" to "15",
            "پونزده" to "15",
            "ده" to "10",
            "پنج" to "5",
            "چهار" to "4",
            "سه" to "3",
            "دو" to "2",
            "یک" to "1",
            "یه" to "1"
        )
        var out = text
        for ((word, digit) in map) {
            out = Regex("(^|\\s)$word(?=\\s*(?:دقیقه|ساعت|روز|هفته))")
                .replace(out) { "${it.groupValues[1]}$digit" }
        }
        return out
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

    /**
     * Separates the crisp action title (<= 44 chars on word boundary) from conversational nuances,
     * conditions ("اگر...", "چون...", "تا اینکه..."), locations, and secondary details so long
     * sentences never get shoved raw into the task title.
     */
    private fun decomposeTitleAndDescription(clause: String): Pair<String, String?> {
        var core = " $clause "
        val nuanceMarkers = listOf(" چون ", " اگر ", " اگه ", " تا اینکه ", " برای اینکه ", " در صورتی که ", " ولی ", " البته ", " وگرنه ", " ضمناً ", " مخصوصاً ")
        var splitIndex = -1
        for (marker in nuanceMarkers) {
            val idx = core.indexOf(marker)
            if (idx > 6 && (splitIndex == -1 || idx < splitIndex)) {
                splitIndex = idx
            }
        }
        if (splitIndex > 0) {
            core = core.substring(0, splitIndex)
        }

        // Strip temporal / recurrence / duration modifiers from the short title using Persian-aware boundaries
        core = PersianTextNormalizer.toAsciiDigits(core).replace('：', ':')
            .replace(Regex("(\\d)\\s*:\\s*(\\d)"), "$1:$2")
        core = Regex("(?<=^|\\s|[،.؛:؟!\\-])(?:پس[\\s\u200c]*فردا|فردا|امروز|امشب|(?:هفته\\s*(?:بعد|آینده|دیگه)\\s*)?(?:پنج|چهار|سه|دو|یک)?[\\s\u200c]*شنبه|جمعه)(?=$|\\s|[،.؛:؟!\\-])").replace(core, " ")
        core = Regex("(?:ساعت\\s*)?(?:(?:یک|یه)\\s+)?ربع\\s+به\\s+(?:\\d{1,2}|[آ-ی]+)").replace(core, " ")
        core = Regex("(?:ساعت\\s*)?(?:\\d{1,2}|پنج|ده|پانزده|پونزده|بیست|بیست و پنج)\\s*دقیقه\\s+به\\s+(?:\\d{1,2}|[آ-ی]+)").replace(core, " ")
        val unitExclude = "(?!\\s*(?:تا|عدد|دونه|دانه|کیلو|گرم|لیتر|متر|سانت|تومان|تومن|ریال|دلار|هزار|میلیون|درصد|صفحه|فصل|بخش|قدم|مرحله|قسمت|بار|مرتبه|دفعه|نفر|قرص|لیوان|فنجان|قاشق|بسته|مورد|سوال|سؤال|تمرین|روز|هفته|ماه|سال|کتاب|دسته|جفت))"
        core = Regex("(?<=^|[\\s،.؛:؟!\\-])(?:ساعت\\s*)?(?:\\d{1,2}|دوازده|یازده|ده|نه|هشت|هفت|شش|شیش|پنج|چهار|سه|دو|یک)\\s+و\\s+(?:سه ربع|ربع|نیم|پانزده|پونزده|چهل و پنج|بیست|سی|ده|پنج|\\d{1,2})(?:\\s*دقیقه)?$unitExclude(?=$|[\\s،.؛:؟!\\-])").replace(core, " ")
        core = Regex(
            "(?:(?:برای\\s*)?ساعت\\s*(?:\\d{1,2}|دوازده|یازده|ده|نه|هشت|هفت|شش|شیش|پنج|چهار|سه|دو|یک)(?::\\d{1,2})?(?:\\s*و\\s*نیم)?(?:\\s*(?:صبح|ظهر|عصر|بعدازظهر|بعد از ظهر|شب|بامداد|نیمه‌شب|نیمه شب))?|" +
                "(?:برای\\s*)?\\d{1,2}:\\d{1,2}(?:\\s*(?:صبح|ظهر|عصر|بعدازظهر|بعد از ظهر|شب|بامداد|نیمه‌شب|نیمه شب))?|" +
                "(?:برای\\s*)?\\d{1,2}(?:\\s*و\\s*نیم)?\\s+(?:صبح|ظهر|عصر|بعدازظهر|بعد از ظهر|شب|بامداد|نیمه‌شب|نیمه شب))"
        ).replace(core, " ")
        core = Regex("(?:تا\\s+)?(?:\\d+|دو|سه|چهار|پنج|نیم|یک|یه)\\s*(?:دقیقه|ساعت)(?:\\s*و\\s*نیم)?(?:\\s*(?:دیگه|دیگر))?").replace(core, " ")
        core = Regex("(?:یک|یه)\\s*ربع(?:\\s*(?:دیگه|دیگر))?").replace(core, " ")
        core = Regex("هر\\s*(?:\\d+\\s*)?(?:روز|هفته|ماه|ساعت)").replace(core, " ")
        // Strip safe bare leading/trailing clock hours ("9 به علی زنگ بزنم", "راس 9 جلسه", "به علی زنگ بزنم 9") while preserving labels like "پروژه 2"
        core = Regex("(?:^|\\s)(?:راس|رأس)\\s*\\d{1,2}(?=$|\\s)").replace(core, " ")
        core = Regex("^\\s*(\\d{1,2})\\s+(?=(?:به\\s+|با\\s+|برم|زنگ|تماس|جلسه|قرار|بخرم|خرید|پرداخت|ارسال|بفرست|شروع|مرور|ورزش|دارو|کلاس|دکتر|پزشک|پیام|ایمیل|بیدار|خواب|ناهار|شام|صبحانه|برگرد|برسیم|بیام|تحویل|بررسی|فروشگاه|بانک|آزمایش|دندان|بریم|ببینم|ملاقات|هماهنگ))").replace(core, " ")
        core = Regex("(?<=(?:زنگ\\s*(?:بزن|بزنم|زدن)|تماس|جلسه|قرار|برم|بیدار\\s*شم|دارو\\s*بخورم|ورزش|کلاس|دکتر|پزشک))\\s+\\d{1,2}\\s*$").replace(core, " ")
        core = Regex("(?<=^|\\s)(?:صبح|ظهر|عصر|بعدازظهر|بعد از ظهر|شب|بامداد|دیگه|دیگر)(?=$|\\s)").replace(core, " ")

        val fillers = listOf(
            "یادم بنداز که", "یادم بنداز", "یادآوری کن", "یادآوری", "ریماندر", "ریمایندر",
            "یادداشت کن", "یادداشت", "فراموش نکنم", "یادم نره", "بنویس",
            "یه زمانی هم برای", "یه زمانی برای", "تنظیم کن", "به مدت",
            "راستی", "ولی", "اما", "لطفاً", "لطفا", "می‌خوام", "میخوام", "قراره", "باید",
            "برای", "بزار", "بذار", "حتماً", "حتما", "هم", "رو", "را"
        ).sortedByDescending { it.length }
        val fillerBoundaryLeft = "(?<=^|[\\s،.؛:؟!\\-])"
        val fillerBoundaryRight = "(?=$|[\\s،.؛:؟!\\-])"
        for (f in fillers) {
            core = Regex("$fillerBoundaryLeft${Regex.escape(f)}$fillerBoundaryRight").replace(core, " ")
        }
        val cleanedCore = core.replace(Regex("\\s+"), " ").trim()
        val finalCore = if (cleanedCore.length >= 2) cleanedCore else clause.trim()

        val shortTitle = shortenOnWordBoundary(finalCore, maxChars = 44, maxWords = 7)
        val hasNuance = clause.length > shortTitle.length + 10 || splitIndex > 0 || finalCore != clause.trim()
        val description = if (hasNuance) clause.trim() else null
        return shortTitle to description
    }

    private fun shortenOnWordBoundary(text: String, maxChars: Int, maxWords: Int): String {
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return ""
        val sb = StringBuilder()
        for ((index, word) in words.take(maxWords).withIndex()) {
            val candidateLen = sb.length + (if (index > 0) 1 else 0) + word.length
            if (candidateLen > maxChars && sb.isNotEmpty()) break
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(word)
        }
        return sb.toString().ifBlank { words.first().take(maxChars) }
    }

    private fun generateContextualSubSteps(clause: String, category: String, forceSteps: Boolean): List<String> {
        if (!forceSteps) return emptyList()
        return when {
            containsAny(clause, listOf("دکتر", "پزشک", "آزمایش", "درمانگاه", "دندان")) -> listOf(
                "ثبت یا تأیید ساعت دقیق نوبت",
                "آماده‌کردن دفترچه، کارت ملی و مدارک قبلی",
                "تنظیم زمان حرکت ۲۰ دقیقه زودتر"
            )
            containsAny(clause, listOf("گزارش", "ارائه", "پروژه", "فایل", "ایمیل", "مقاله", "تکلیف")) -> listOf(
                "باز کردن سند و نوشتن ۳ تیتر اصلی",
                "تکمیل بخش اول در ۱۵ دقیقه متمرکز",
                "بازبینی سریع و ارسال نهایی"
            )
            containsAny(clause, listOf("قبض", "بانک", "پرداخت", "مالیات", "قسط", "حساب")) -> listOf(
                "پیدا کردن شناسه پرداخت یا قبض",
                "انجام پرداخت و ذخیره رسید"
            )
            containsAny(clause, listOf("خرید", "بخرم", "فروشگاه", "بازار", "سفارش")) -> listOf(
                "یادداشت اقلام دقیق مورد نیاز",
                "بررسی بودجه و خرید یا سفارش"
            )
            containsAny(clause, listOf("زنگ", "تماس", "هماهنگ", "پیام")) -> listOf(
                "یادداشت ۲ نکته کلیدی که باید بگویم",
                "برقراری تماس و ثبت نتیجه"
            )
            category == "کار و تحصیل" -> listOf(
                "آماده‌کردن محیط و بستن حواس‌پرتی‌ها",
                "شروع با اولین قدم کوچک به مدت ۱۰ دقیقه",
                "جمع‌بندی و علامت‌زدن پیشرفت"
            )
            else -> listOf(
                "مشخص‌کردن اولین قدم ۲ دقیقه‌ای",
                "شروع اجرا و ثبت نتیجه در ذهن‌یار"
            )
        }
    }

    private fun detectCategory(clause: String): String = when {
        containsAny(clause, listOf("دکتر", "پزشک", "دارو", "آزمایش", "ورزش", "دندان")) -> "سلامت"
        containsAny(clause, listOf("دانشگاه", "پروژه", "درس", "امتحان", "گزارش", "جلسه", "کلاس")) -> "کار و تحصیل"
        containsAny(clause, listOf("قبض", "بانک", "خرید", "قطعات", "پست", "قسط", "پرداخت")) -> "امور مالی و خرید"
        containsAny(clause, listOf("زنگ", "تماس", "دوست", "مامان", "بابا", "هماهنگ")) -> "ارتباطات"
        else -> "عمومی"
    }

    private fun isOverdueQuery(text: String): Boolean =
        containsAny(text, listOf("عقب افتاده", "عقب‌افتاده", "انجام نشده", "جا مونده", "فراموش شده"))

    private fun isPlanQuery(text: String): Boolean =
        containsAny(text, listOf("برنامه امروز", "برنامه‌ریزی", "برنامه ریزی", "چیکار کنم امروز", "چی کار کنم", "امروز چیکار کنم"))

    private fun isListOrTodayTasksQuery(text: String): Boolean {
        val clean = text.trim()
        val hasCreateVerb = containsAny(clean, listOf("یادم بنداز", "یادآوری کن", "ثبت کن", "اضافه کن", "بنویس", "بذار", "بزار"))
        if (hasCreateVerb) return false
        return containsAny(
            clean,
            listOf(
                "چی کار دارم", "چیکار دارم", "چه کار دارم", "چه کارهایی دارم", "چه کارایی دارم",
                "کارهام چیه", "کارام چیه", "کارهای من چیه", "کارهای امروز", "کارای امروز",
                "لیست کارها", "لیست کارهام", "لیست کارام", "فهرست کارها",
                "امروز چی دارم", "برنامه امروزم چیه", "برنامه امروز چیه",
                "یادآوری‌هام", "یادآوری هام", "یادآوریام", "تسک‌هام چیه", "تسک هام چیه", "تسکام چیه"
            )
        )
    }

    private fun isNegatedExpandQuery(text: String): Boolean =
        containsAny(text, listOf("بسط نده", "خرد نکن", "تقسیم نکن", "جزئیات اضافه نکن"))

    private fun isExpandTaskQuery(text: String): Boolean =
        containsAny(
            text,
            listOf(
                "بسط بده", "خرد کن", "مراحلشو بنویس", "مراحلش", "زیرمرحله",
                "زیرتسک", "زیر تسک", "زیرکار", "زیر کار", "چک لیست", "چک‌لیست",
                "مرحله بندی", "مرحله‌بندی", "جزئیات اضافه کن", "کوچیکش کن", "تقسیم کن",
                "تکه تکه", "ریزش کن"
            )
        )

    private fun shouldAutoGenerateSubSteps(clause: String): Boolean {
        if (clause.length >= 40) return true
        val words = clause.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size < 3) return false
        return containsAny(
            clause,
            listOf(
                "زنگ", "تماس", "هماهنگ", "پیام", "ایمیل",
                "دکتر", "پزشک", "آزمایش", "درمانگاه", "دندان",
                "گزارش", "ارائه", "پروژه", "قرارداد", "فایل", "مقاله", "تکلیف",
                "قبض", "بانک", "پرداخت", "مالیات", "قسط", "بیمه",
                "جلسه", "قرار", "سفر", "تعمیر"
            )
        )
    }

    /**
     * Extracts explicit inline Persian subtasks like:
     * - "خرید با زیرتسک: نان، شیر، تخم مرغ"
     * - "گزارش شامل تحلیل، نمودار و جمع‌بندی"
     * - "چک‌لیست سفر: پاسپورت، بلیت، شارژر"
     */
    private fun extractExplicitSubSteps(text: String): Pair<String, List<String>> {
        val markerRegex = Regex(
            "(?:با\\s+(?:زیر[\\s\\u200c]*تسک(?:[\\s\\u200c]*ها(?:ی)?)?|زیر[\\s\\u200c]*مرحله(?:[\\s\\u200c]*ها(?:ی)?)?|زیر[\\s\\u200c]*مراحل|مراحل|چک[\\s\\u200c]*لیست)|" +
                "(?:زیر[\\s\\u200c]*تسک(?:[\\s\\u200c]*ها)?|زیر[\\s\\u200c]*مراحل|چک[\\s\\u200c]*لیست|مراحل(?:ش)?|شامل)\\s*[:：]|" +
                "شامل(?=\\s+))\\s*[:：]?\\s*(.+)$"
        )
        val match = markerRegex.find(text) ?: return text to emptyList()
        val head = text.substring(0, match.range.first).trim().trimEnd('،', ',', ':', '؛', '-')
        val rawTail = match.groupValues[1].trim()
        if (rawTail.isBlank()) return text to emptyList()

        val parts = rawTail
            .replace(" و ", "،")
            .split(Regex("[،,;؛\\n\\-/•]+"))
            .map { it.trim().trim('"', '«', '»', '.', ' ') }
            .filter { it.length >= 2 }
            .distinct()
            .take(8)

        return if (parts.isNotEmpty() && head.length >= 2) {
            head to parts
        } else {
            text to emptyList()
        }
    }

    private fun isNegatedModificationClause(text: String): Boolean =
        containsAny(
            text,
            listOf(
                "انجام ندادم", "انجامش ندادم", "انجام نده", "انجامش نده", "انجام نشه", "انجام نشده",
                "تموم نکردم", "تمومش نکردم", "تموم نکن", "تمومش نکن", "تموم نشده",
                "تمام نکردم", "تمام نکن", "تمامش نکن", "تمام نشده",
                "تکمیل نکردم", "تکمیل نکن", "تکمیلش نکن", "تکمیل نشده",
                "تیک نزن", "تیکش نزن", "تیک نزنم", "تیک نخوره",
                "حذف نکن", "حذفش نکن", "حذف نشه", "پاک نکن", "پاکش نکن", "پاک نشه", "دیلیت نکن",
                "بسط نده", "خرد نکن", "تقسیم نکن",
                "عقب ننداز", "عقبش ننداز", "تعویق ننداز",
                "منتقل نکن", "منتقلش نکن", "انتقال نده", "انتقالش نده",
                "جابجا نکن", "جابجاش نکن", "جا به جا نکن", "جا به جاش نکن", "جابه‌جا نکن",
                "تغییر نده", "تغییرش نده", "عوض نکن", "عوضش نکن",
                "ثبت نکن", "ثبتش نکن", "اضافه نکن", "نساز", "نسازش", "نذار", "نگذار", "یادداشت نکن"
            )
        )

    private fun isRescheduleOrPostpone(text: String): Boolean =
        containsAny(
            text,
            listOf(
                "بنداز فردا", "بنداز پس‌فردا", "بنداز پس فردا", "بنداز ساعت", "بنداز برای",
                "به تعویق بنداز", "تعویق بنداز", "عقب بنداز",
                "زمانشو عوض کن", "ساعتشو عوض کن", "تاریخشو عوض کن",
                "تغییر بده به", "منتقل کن به", "انتقال بده به", "انتقال بده فردا",
                "انتقال بده پس", "جابجا کن", "جا به جا کن"
            )
        )

    private fun extractActionTargetQuery(clause: String, actionPhrases: List<String>): String {
        var stripped = " $clause "
        val leftB = "(?<=^|[\\s،.؛:؟!\\-])"
        val rightB = "(?=$|[\\s،.؛:؟!\\-])"
        for (phrase in actionPhrases.sortedByDescending { it.length }) {
            stripped = Regex("$leftB${Regex.escape(phrase)}$rightB").replace(stripped, " ")
        }
        stripped = Regex("(?<=^|\\s|[،.؛:؟!\\-])(?:پس[\\s\u200c]*فردا|فردا|امروز|امشب|هفته بعد|هفته آینده)(?=$|\\s|[،.؛:؟!\\-])").replace(stripped, " ")
        stripped = Regex(
            "(?:(?:برای\\s*|به\\s*)?ساعت\\s*\\d{1,2}(?::\\d{1,2})?(?:\\s*و\\s*نیم)?(?:\\s*(?:صبح|ظهر|عصر|بعدازظهر|بعد از ظهر|شب|بامداد|نیمه‌شب|نیمه شب))?|" +
                "(?:برای\\s*|به\\s*)?\\d{1,2}:\\d{1,2}(?:\\s*(?:صبح|ظهر|عصر|بعدازظهر|بعد از ظهر|شب|بامداد|نیمه‌شب|نیمه شب))?|" +
                "(?:برای\\s*|به\\s*)?\\d{1,2}(?:\\s*و\\s*نیم)?\\s+(?:صبح|ظهر|عصر|بعدازظهر|بعد از ظهر|شب|بامداد|نیمه‌شب|نیمه شب))"
        ).replace(stripped, " ")
        val stopWords = setOf(
            "کار", "تسک", "یادآور", "مورد", "این", "اون", "رو", "را", "به", "از", "برای", "لطفا", "لطفاً", "هم", "دیگه"
        )
        return stripped
            .split(Regex("[\\s،.؛:؟!\\-]+"))
            .map { it.trim() }
            .filter { (it.length > 1 || it.any { ch -> ch.isDigit() }) && it !in stopWords }
            .joinToString(" ")
            .trim()
    }

    private fun isMemoryOrSearchQuery(text: String): Boolean =
        containsAny(text, listOf("چی بود", "کجا بود", "پیدا کن", "جستجو", "جست‌وجو", "قرار بود"))

    private fun extractExpandKeyword(text: String): String {
        val stopWords = setOf(
            "کار", "تسک", "رو", "را", "بسط", "بده", "خرد", "کن", "مراحلشو", "مراحلش", "مراحل",
            "زیرتسک", "زیر", "زیرمرحله", "زیرکار", "چک", "لیست", "چک‌لیست", "مرحله", "بندی",
            "بنویس", "بذار", "بزار", "جزئیات", "اضافه", "به", "برای", "کوچیکش", "تقسیم", "تکه",
            "این", "اون", "لطفاً", "لطفا", "بیشتر", "ریزش"
        )
        val tokens = text.split(Regex("[\\s،.؛:؟!\\-]+"))
            .map { it.trim() }
            .filter { (it.length > 1 || it.any { ch -> ch.isDigit() }) && it !in stopWords }
        return tokens.joinToString(" ").ifBlank { text }
    }

    private fun extractSearchKeyword(text: String): String {
        val stopWords = listOf("اون", "کاری", "که", "قرار", "بود", "برای", "انجام", "بدم", "چی", "؟", "?")
        val tokens = text.split(" ")
            .map { it.trim() }
            .filter { (it.length > 1 || it.any { ch -> ch.isDigit() }) && it !in stopWords }
        return tokens.maxByOrNull { it.length } ?: text
    }

    private fun isPureConversation(text: String): Boolean {
        val clean = text.trim('؟', '?', '!', '.', '،', ' ')
        val exact = setOf(
            "سلام", "سلام خوبی", "خوبی", "حالت چطوره", "چطوری", "درود",
            "مرسی", "ممنون", "ممنونم", "خداحافظ", "فعلا", "صبح بخیر", "شب بخیر"
        )
        if (clean in exact) return true
        val hasAction = containsAny(
            clean,
            listOf("یادم", "یادآور", "تسک", "کار", "یادداشت", "بخر", "برم", "زنگ", "تماس", "قبض", "گزارش", "جلسه", "دکتر", "فردا", "امروز", "ساعت", "امتحان", "پروژه")
        )
        return !hasAction && clean.length <= 40 &&
            containsAny(clean, listOf("سلام", "چطور", "کمک", "خسته", "کی هستی", "میتونی"))
    }

    private fun containsAny(text: String, keywords: List<String>): Boolean =
        keywords.any { it in text }
}
