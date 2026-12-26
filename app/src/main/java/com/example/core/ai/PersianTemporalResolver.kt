package com.example.core.ai

import com.example.core.data.db.RecurrenceRule
import com.example.core.time.JalaliCalendar
import java.util.Calendar

data class TemporalResolutionResult(
    val matchedExpressions: List<String> = emptyList(),
    val dayOffset: Int? = null,
    val targetDateEpochDay: Long? = null,
    val hour24: Int? = null,
    val minute: Int? = null,
    val isExplicitTime: Boolean = false,
    val isExplicitPeriodOnly: Boolean = false,
    val isRelativeDelta: Boolean = false,
    val deltaMillis: Long? = null,
    val durationMinutes: Int? = null,
    val recurrenceRule: String? = null,
    val recurrenceInterval: Int? = null,
    val resolvedTriggerAtUtc: Long? = null,
    val hasPastTimeConflict: Boolean = false,
    val clarificationNeededFa: String? = null,
    val invalidTimeToken: String? = null,
    val hasDayReference: Boolean = false,
    val rolledToTomorrowNoteFa: String? = null
)

/**
 * Single authoritative Persian temporal parser, clause splitter, and schedule/reminder resolver (`P4-TIME-01`..`05`).
 * Shared across OfflinePersianNlpEngine, AssistantToolExecutor reconciliation, and Multi-Turn Follow-up Continuity.
 */
class PersianTemporalResolver(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val timeZoneId: String = JalaliCalendar.deviceZoneId()
) {

    fun resolve(rawText: String, nowUtc: Long = clock(), tzId: String = timeZoneId): TemporalResolutionResult {
        val normalized = normalizeColloquialTimeText(PersianTextNormalizer.normalizeForParsing(rawText))
        if (normalized.isBlank()) return TemporalResolutionResult()

        val matched = mutableListOf<String>()
        val (recRule, recInterval) = detectRecurrence(normalized, matched)
        val durationMin = detectExplicitDurationMinutes(normalized, matched)

        // 1. Check relative future offsets ("دو ساعت دیگه", "نیم ساعت دیگه", "۱۵ دقیقه دیگر", "تا یک ساعت دیگه")
        val relative = detectRelativeDelta(normalized, nowUtc, tzId)
        if (relative != null) {
            matched.add(relative.matchedExpr)
            val triggerUtc = nowUtc + relative.deltaMillis
            val localParts = JalaliCalendar.getLocalTimeParts(triggerUtc, tzId)
            val todayDay = JalaliCalendar.fromUtcMillis(nowUtc, tzId).toEpochDay()
            val targetDay = JalaliCalendar.fromUtcMillis(triggerUtc, tzId).toEpochDay()
            val offsetDays = (targetDay - todayDay).toInt()
            return TemporalResolutionResult(
                matchedExpressions = matched.distinct(),
                dayOffset = offsetDays,
                targetDateEpochDay = targetDay,
                hour24 = localParts.first,
                minute = localParts.second,
                isExplicitTime = true,
                isExplicitPeriodOnly = false,
                isRelativeDelta = true,
                deltaMillis = relative.deltaMillis,
                durationMinutes = durationMin,
                recurrenceRule = recRule,
                recurrenceInterval = recInterval,
                resolvedTriggerAtUtc = triggerUtc,
                hasPastTimeConflict = false,
                hasDayReference = offsetDays != 0
            )
        }

        // 2. Parse clock time & periods (colloquial + numeric + spaced colon)
        val clockTime = detectTime24hDetailed(normalized, matched)
        if (clockTime.invalidToken != null) {
            return TemporalResolutionResult(
                matchedExpressions = matched.distinct(),
                durationMinutes = durationMin,
                recurrenceRule = recRule,
                recurrenceInterval = recInterval,
                invalidTimeToken = clockTime.invalidToken,
                clarificationNeededFa = "زمان «${clockTime.invalidToken}» معتبر نیست؛ ساعت باید بین ۰ تا ۲۳ و دقیقه بین ۰ تا ۵۹ باشد."
            )
        }

        // 3. Parse day / weekday / recurrence anchor
        val dayParsed = detectDayOffset(normalized, nowUtc, tzId, clockTime.hour24, matched, clockTime.minute)

        val todayEpochDay = JalaliCalendar.fromUtcMillis(nowUtc, tzId).toEpochDay()
        val hasAnyTimeOrDay = clockTime.hour24 != null || dayParsed != null
        var resolvedDayOffset = dayParsed
        var pastConflict = false
        var rolledNote: String? = null
        var resolvedUtc: Long? = null

        if (hasAnyTimeOrDay) {
            val h = clockTime.hour24 ?: 9
            val m = clockTime.minute ?: 0
            if (resolvedDayOffset == null && clockTime.hour24 != null) {
                val todayCandidate = JalaliCalendar.combineDayOffsetAndTime(nowUtc, 0, h, m, tzId)
                if (todayCandidate <= nowUtc + MIN_FUTURE_CUTOFF_MS) {
                    resolvedDayOffset = 1
                    pastConflict = true
                    rolledNote = "چون ساعت اعلام‌شده برای امروز گذشته بود، زمان یادآوری برای فردا ثبت شد."
                    resolvedUtc = JalaliCalendar.combineDayOffsetAndTime(nowUtc, 1, h, m, tzId)
                } else {
                    resolvedDayOffset = 0
                    resolvedUtc = todayCandidate
                }
            } else {
                val d = resolvedDayOffset ?: 0
                val candidate = JalaliCalendar.combineDayOffsetAndTime(nowUtc, d, h, m, tzId)
                if (d == 0 && clockTime.hour24 != null && candidate <= nowUtc + MIN_FUTURE_CUTOFF_MS) {
                    // Explicit "امروز ساعت X" when X has already passed -> flag conflict & roll uniformly if needed
                    pastConflict = true
                    if (candidate <= nowUtc) {
                        resolvedDayOffset = 1
                        rolledNote = "ساعت گفته‌شده برای امروز گذشته بود؛ به فردا منتقل شد."
                        resolvedUtc = JalaliCalendar.combineDayOffsetAndTime(nowUtc, 1, h, m, tzId)
                    } else {
                        resolvedUtc = candidate
                    }
                } else {
                    resolvedUtc = candidate
                }
            }
        }

        val targetEpochDay = resolvedDayOffset?.let { todayEpochDay + it.toLong() }
        val clarification = when {
            clockTime.isExplicitPeriodOnly && dayParsed != null -> null // e.g. "فردا صبح" has default 09:00 unless user clarifies
            dayParsed != null && clockTime.hour24 == null ->
                "برای چه ساعتی در آن روز تنظیم کنم؟ (مثلاً ۸:۱۵ یا ۱۸:۳۰)"
            else -> null
        }

        return TemporalResolutionResult(
            matchedExpressions = matched.distinct(),
            dayOffset = resolvedDayOffset,
            targetDateEpochDay = targetEpochDay,
            hour24 = clockTime.hour24,
            minute = clockTime.minute,
            isExplicitTime = clockTime.hour24 != null && !clockTime.isExplicitPeriodOnly,
            isExplicitPeriodOnly = clockTime.isExplicitPeriodOnly,
            isRelativeDelta = false,
            deltaMillis = null,
            durationMinutes = durationMin,
            recurrenceRule = recRule,
            recurrenceInterval = recInterval,
            resolvedTriggerAtUtc = resolvedUtc,
            hasPastTimeConflict = pastConflict,
            clarificationNeededFa = clarification,
            invalidTimeToken = null,
            hasDayReference = dayParsed != null,
            rolledToTomorrowNoteFa = rolledNote
        )
    }

    /**
     * Unified schedule & reminder computation so TaskEntity.scheduledAtUtc and ReminderEntity.triggerAtUtc
     * never diverge by 30s vs 60s cutoffs (`P4-TIME-05`).
     */
    fun computeUnifiedScheduleAndReminderUtc(
        dayOffset: Int?,
        hour24: Int?,
        minute: Int?,
        leadMinutes: Int = 0,
        nowUtc: Long = clock(),
        tzId: String = timeZoneId
    ): Pair<Long?, Long?> {
        if (dayOffset == null && hour24 == null) return null to null
        val safeMinute = (minute ?: 0).coerceIn(0, 59)
        val effectiveDay = when {
            dayOffset == 0 && hour24 != null && hour24 in 0..4 -> {
                val (currentHour, _) = JalaliCalendar.getLocalTimeParts(nowUtc, tzId)
                if (currentHour >= 5) 1 else 0
            }
            dayOffset != null -> dayOffset
            hour24 != null -> {
                val todayCandidate = JalaliCalendar.combineDayOffsetAndTime(nowUtc, 0, hour24, safeMinute, tzId)
                if (todayCandidate <= nowUtc + MIN_FUTURE_CUTOFF_MS) 1 else 0
            }
            else -> 0
        }
        val effectiveHour = (hour24 ?: 9).coerceIn(0, 23)
        val taskUtc = JalaliCalendar.combineDayOffsetAndTime(
            baseUtcMillis = nowUtc,
            dayOffset = effectiveDay,
            hour24 = effectiveHour,
            minute = safeMinute,
            timeZoneId = tzId
        )
        if (hour24 == null) {
            return taskUtc to null
        }
        val safeLeadMs = leadMinutes.coerceIn(0, 120) * 60_000L
        val leadCandidate = taskUtc - safeLeadMs
        val reminderUtc = when {
            safeLeadMs > 0L && leadCandidate > nowUtc + MIN_FUTURE_CUTOFF_MS -> leadCandidate
            taskUtc > nowUtc + MIN_FUTURE_CUTOFF_MS -> taskUtc
            else -> null
        }
        return taskUtc to reminderUtc
    }

    /**
     * Reconciles an AI-generated toolCall against deterministic PersianTemporalResolver parsing
     * of the actual user prompt (`P4-TIME-04`).
     * Never trusts AI nulling out explicit user time or inventing contradictory hour/minute.
     */
    fun reconcileToolCallWithUserText(
        call: AiToolCall,
        userClauseText: String,
        nowUtc: Long = clock(),
        tzId: String = timeZoneId
    ): AiToolCall {
        val temporal = resolve(userClauseText, nowUtc, tzId)
        if (temporal.invalidTimeToken != null) return call

        val reconciledHour = when {
            temporal.isExplicitTime && temporal.hour24 != null -> temporal.hour24
            call.hour24 != null && call.hour24 in 0..23 -> call.hour24
            temporal.hour24 != null -> temporal.hour24
            else -> null
        }
        val reconciledMinute = when {
            temporal.isExplicitTime && temporal.minute != null -> temporal.minute
            call.hour24 != null && call.hour24 in 0..23 -> (call.minute ?: 0).coerceIn(0, 59)
            temporal.hour24 != null -> temporal.minute ?: 0
            else -> null
        }
        val reconciledDay = when {
            temporal.isRelativeDelta && temporal.dayOffset != null -> temporal.dayOffset
            temporal.dayOffset != null -> temporal.dayOffset
            call.dayOffset != null -> call.dayOffset
            else -> null
        }
        val reconciledDuration = temporal.durationMinutes ?: call.estimatedMinutes
        val reconciledRecurrence = temporal.recurrenceRule ?: call.recurrenceRule
        val reconciledInterval = if (temporal.recurrenceRule != null) {
            temporal.recurrenceInterval ?: 1
        } else {
            call.recurrenceInterval
        }

        return call.copy(
            dayOffset = reconciledDay,
            hour24 = reconciledHour,
            minute = reconciledMinute,
            estimatedMinutes = reconciledDuration,
            recurrenceRule = reconciledRecurrence,
            recurrenceInterval = reconciledInterval
        )
    }

    /**
     * Smart clause splitter (`P4-TIME-03`):
     * Commas separating only temporal/duration/subordinate modifiers from their task stay attached
     * (`«یادم بنداز فردا به علی زنگ بزنم، ساعت ۸:۱۵»` -> 1 clause),
     * while commas separating distinct actions split cleanly
     * (`«فردا ساعت ۸:۱۵ به علی زنگ بزنم، ساعت ۱۰ هم برم دکتر»` -> 2 clauses).
     */
    fun splitClausesSmart(rawText: String): List<String> {
        val text = PersianTextNormalizer.normalizeForParsing(rawText)
        if (text.isBlank()) return emptyList()

        val protected = text
            .replace("، و ", "\u0001")
            .replace("، ولی ", "\u0001ولی ")
            .replace("، اما ", "\u0001اما ")
            .replace("؛", "\u0001")
            .replace(".", "\u0001")
            .replace("\n", "\u0001")
            .replace(" ولی ", "\u0001ولی ")
            .replace(" اما ", "\u0001اما ")
            .replace(" راستی ", "\u0001راستی ")
            .replace(" ضمناً ", "\u0001")
            .replace(" ضمنا ", "\u0001")
            .replace(" در ضمن ", "\u0001")
            .replace(" بعدش هم ", "\u0001")
            .replace(" بعدش ", "\u0001")
            .replace(" همچنین ", "\u0001")
            .replace(" و هم ", "\u0001")
            .replace(" و یه ", "\u0001یه ")
            .replace(" و فردا ", "\u0001فردا ")
            .replace(" و جمعه ", "\u0001جمعه ")
            .replace(" و شنبه ", "\u0001شنبه ")
            .replace(" و به ", "\u0001به ")

        val majorParts = protected.split('\u0001').map { it.trim() }.filter { it.isNotBlank() }
        val splitParts = mutableListOf<String>()

        for (major in majorParts) {
            val commaSegments = major.split('،').map { it.trim() }.filter { it.isNotBlank() }
            for (seg in commaSegments) {
                val prev = splitParts.lastOrNull()
                if (prev != null && shouldMergeModifierSegmentWithPrevious(prev, seg)) {
                    splitParts[splitParts.lastIndex] = "$prev، $seg"
                } else {
                    splitParts.add(seg)
                }
            }
        }

        // Subordinate merge pass
        val finalClauses = mutableListOf<String>()
        val subordinateStarts = listOf(
            "چون", "اگر", "اگه", "تا اینکه", "برای اینکه", "در صورتی که",
            "وگرنه", "که بتونم", "به خاطر اینکه", "مخصوصاً", "البته"
        )
        for (part in splitParts) {
            val lower = part.lowercase()
            val isSubordinate = subordinateStarts.any { lower.startsWith("$it ") || lower == it }
            if (isSubordinate && finalClauses.isNotEmpty()) {
                finalClauses[finalClauses.lastIndex] = "${finalClauses.last()}، $part"
            } else {
                finalClauses.add(part)
            }
        }
        return finalClauses
    }

    private fun shouldMergeModifierSegmentWithPrevious(previous: String, candidate: String): Boolean {
        val normCand = PersianTextNormalizer.normalizeForParsing(candidate)
        if (normCand.isBlank()) return true

        val strippedTemporal = stripTemporalAndFillerTokens(normCand)
        // If after removing temporal/day/recurrence/duration/period tokens there is no meaningful action left,
        // the comma fragment is a modifier of the preceding clause (e.g. "، ساعت ۸:۱۵" or "، به مدت ۳۰ دقیقه").
        if (strippedTemporal.length < 2) return true

        // Check if candidate looks like a standalone follow-up period/time modifier without action verbs
        val actionKeywords = listOf(
            "زنگ", "تماس", "برم", "بخرم", "خرید", "پرداخت", "بفرست", "ارسال", "آماده",
            "بنویس", "یادداشت", "تکمیل", "انجام", "تموم", "تمام", "حذف", "پاک", "بست",
            "کار", "جلسه", "دکتر", "پزشک", "کلاس", "قبض", "گزارش", "ایمیل", "دارو", "ورزش",
            "یادم بنداز", "یادآوری", "پیدا", "برنامه"
        )
        val candHasAction = actionKeywords.any { it in normCand }
        if (!candHasAction) {
            val temporalRes = resolve(normCand)
            if (temporalRes.hour24 != null || temporalRes.dayOffset != null ||
                temporalRes.durationMinutes != null || temporalRes.recurrenceRule != null
            ) {
                return true
            }
        }

        // Also guard the reverse: previous had only time/day prefix ("فردا ساعت ۸، به علی زنگ بزنم")
        val prevStripped = stripTemporalAndFillerTokens(PersianTextNormalizer.normalizeForParsing(previous))
        if (prevStripped.length < 2) return true

        return false
    }

    fun isPureTemporalFollowUp(rawText: String): Boolean {
        val norm = PersianTextNormalizer.normalizeForParsing(rawText)
        if (norm.isBlank()) return false
        val stripped = stripTemporalAndFillerTokens(norm)
        val res = resolve(norm)
        val hasTimeOrDay = res.hour24 != null || res.dayOffset != null || res.isRelativeDelta ||
            res.invalidTimeToken != null
        return hasTimeOrDay && stripped.length < 3
    }

    fun stripTemporalAndFillerTokens(text: String): String {
        var out = replacePersianDurationWords(normalizeColloquialTimeText(text))
        out = normalizeSpokenHourAndFractionWords(out)
        out = " $out "
        out = Regex("(?<=^|\\s|[،.؛:؟!\\-])(?:پس[\\s\u200c]*فردا|فردا|امروز|امشب|هفته بعد|هفته آینده)(?=$|\\s|[،.؛:؟!\\-])").replace(out, " ")
        val unitExclude = "(?!\\s*(?:تا|عدد|دونه|دانه|کیلو|گرم|لیتر|متر|سانت|تومان|تومن|ریال|دلار|هزار|میلیون|درصد|صفحه|فصل|بخش|قدم|مرحله|قسمت|بار|مرتبه|دفعه|نفر|قرص|لیوان|فنجان|قاشق|بسته|مورد|سوال|سؤال|تمرین|روز|هفته|ماه|سال|کتاب|دسته|جفت))"
        out = Regex("(?<=^|[\\s،.؛:؟!\\-])(?:یک|یه)\\s*ربع\\s*به\\s*(?:\\d{1,2}|دوازده|یازده|ده|نه|هشت|هفت|شش|شیش|پنج|چهار|سه|دو|یک)(?=$|[\\s،.؛:؟!\\-])").replace(out, " ")
        out = Regex("(?<=^|[\\s،.؛:؟!\\-])\\d{1,2}\\s*دقیقه\\s*به\\s*(?:\\d{1,2}|دوازده|یازده|ده|نه|هشت|هفت|شش|شیش|پنج|چهار|سه|دو|یک)(?=$|[\\s،.؛:؟!\\-])").replace(out, " ")
        out = Regex("(?<=^|[\\s،.؛:؟!\\-])(?:\\d{1,2}|دوازده|یازده|ده|نه|هشت|هفت|شش|شیش|پنج|چهار|سه|دو|یک)\\s+و\\s+(?:سه ربع|ربع|نیم|پانزده|پونزده|چهل و پنج|بیست|سی|ده|پنج|\\d{1,2})(?:\\s*دقیقه)?$unitExclude(?=$|[\\s،.؛:؟!\\-])").replace(out, " ")
        out = Regex("(?:برای\\s*|به\\s*مدت\\s*|حدود\\s*|تا\\s*)?(?:ساعت\\s*)?\\d{1,2}(?:\\s*[:：]\\s*\\d{1,2})?(?:\\s*(?:صبح|ظهر|عصر|بعدازظهر|بعد از ظهر|شب|بامداد|نیمه‌شب|نیمه شب))?").replace(out, " ")
        out = Regex("\\d+\\s*(?:دقیقه|ساعت)\\s*(?:دیگه|دیگر|پیش|قبل)?").replace(out, " ")
        out = Regex("(?:نیم ساعت|یک ربع|یه ربع)\\s*(?:دیگه|دیگر)?").replace(out, " ")
        out = Regex("(?<=^|[\\s،.؛:؟!\\-])(?:هم|ساعت|صبح|ظهر|عصر|بعدازظهر|بعد از ظهر|شب|بامداد|نیمه‌شب|نیمه شب|بذار|بزار|تنظیم کن|بکن|بشه|کن|نه|منظورم|گفتم|بود|باشه|همون|لطفا|لطفاً|برای|به مدت|راس|رأس|دقیقا|دقیقاً)(?=$|[\\s،.؛:؟!\\-])").replace(out, " ")
        return out.replace(Regex("[،.؛:؟!]+"), " ").replace(Regex("\\s+"), " ").trim()
    }

    private fun normalizeColloquialTimeText(text: String): String {
        var out = PersianTextNormalizer.toAsciiDigits(text)
            .replace('：', ':')
            // Collapse spaces around colons between digits: "۸ : ۱۵" -> "8:15"
            .replace(Regex("(\\d)\\s*:\\s*(\\d)"), "$1:$2")
        return out
    }

    private data class RelativeDeltaParsed(
        val deltaMillis: Long,
        val matchedExpr: String
    )

    private fun detectRelativeDelta(
        clause: String,
        @Suppress("UNUSED_PARAMETER") nowUtc: Long,
        @Suppress("UNUSED_PARAMETER") tzId: String
    ): RelativeDeltaParsed? {
        val norm = replacePersianDurationWords(clause)
        val hasFutureSuffix = Regex("(?:دیگه|دیگر)(?=$|[\\s،.؛!؟])").containsMatchIn(norm) ||
            Regex("تا\\s+(?:\\d+|نیم|یک|یه)\\s*(?:ساعت|دقیقه)\\s*(?:دیگه|دیگر|آینده)").containsMatchIn(norm)
        if (!hasFutureSuffix) return null

        // "یه ساعت و نیم دیگه" / "1.5 ساعت دیگه"
        val hourAndHalfMatch = Regex("(\\d+(?:\\.\\d+)?)\\s*ساعت\\s*و\\s*نیم\\s*(?:دیگه|دیگر)").find(norm)
        if (hourAndHalfMatch != null) {
            val h = hourAndHalfMatch.groupValues[1].toDoubleOrNull()
            if (h != null && h in 0.5..48.0) {
                val mins = (h * 60.0).toLong() + 30L
                return RelativeDeltaParsed(mins * 60_000L, hourAndHalfMatch.value.trim())
            }
        }

        // "نیم ساعت دیگه"
        val halfHourMatch = Regex("(?:تا\\s+)?نیم\\s*ساعت\\s*(?:دیگه|دیگر)").find(norm)
        if (halfHourMatch != null) {
            return RelativeDeltaParsed(30L * 60_000L, halfHourMatch.value.trim())
        }

        // "یک ربع دیگه"
        val quarterHourMatch = Regex("(?:یک|یه|1)\\s*ربع\\s*(?:دیگه|دیگر)").find(norm)
        if (quarterHourMatch != null) {
            return RelativeDeltaParsed(15L * 60_000L, quarterHourMatch.value.trim())
        }

        // "دو ساعت دیگه" / "2 ساعت دیگر"
        val hoursMatch = Regex("(?:تا\\s+)?(\\d{1,2})\\s*ساعت\\s*(?:دیگه|دیگر|آینده)").find(norm)
        if (hoursMatch != null) {
            val h = hoursMatch.groupValues[1].toIntOrNull()
            if (h != null && h in 1..72) {
                return RelativeDeltaParsed(h.toLong() * 60L * 60_000L, hoursMatch.value.trim())
            }
        }

        // "15 دقیقه دیگه"
        val minsMatch = Regex("(?:تا\\s+)?(\\d{1,3})\\s*دقیقه\\s*(?:دیگه|دیگر|آینده)").find(norm)
        if (minsMatch != null) {
            val m = minsMatch.groupValues[1].toIntOrNull()
            if (m != null && m in 1..1440) {
                return RelativeDeltaParsed(m.toLong() * 60_000L, minsMatch.value.trim())
            }
        }

        return null
    }

    private fun detectDayOffset(
        clause: String,
        nowUtc: Long,
        timeZoneId: String,
        parsedHour24: Int? = null,
        matchedOut: MutableList<String>? = null,
        parsedMinute: Int? = null
    ): Int? {
        val boundaryLeft = "(?:^|(?<=[\\s،.؛:؟!\\-]))"
        val boundaryRight = "(?=$|[\\s،.؛:؟!\\-])"
        Regex("${boundaryLeft}پس[\\s\u200c]*فردا$boundaryRight").find(clause)?.let {
            matchedOut?.add(it.value.trim())
            return 2
        }
        Regex("${boundaryLeft}فردا$boundaryRight").find(clause)?.let {
            matchedOut?.add(it.value.trim())
            return if (parsedHour24 == 0 && (hasWord(clause, "شب") || "نیمه‌شب" in clause || "نیمه شب" in clause)) {
                2
            } else {
                1
            }
        }
        Regex("${boundaryLeft}امشب$boundaryRight").find(clause)?.let {
            matchedOut?.add(it.value.trim())
            val (curHour, _) = JalaliCalendar.getLocalTimeParts(nowUtc, timeZoneId)
            return if (parsedHour24 != null && parsedHour24 in 0..4 && curHour >= 5) 1 else 0
        }
        Regex("${boundaryLeft}امروز$boundaryRight").find(clause)?.let {
            matchedOut?.add(it.value.trim())
            return 0
        }

        val forceNextWeek = listOf("هفته بعد", "هفته آینده", "هفته‌ی بعد", "هفته دیگه").any { it in clause }
        val dowMatch = listOf(
            Regex("${boundaryLeft}پنج[\\s\u200c]*شنبه$boundaryRight") to Calendar.THURSDAY,
            Regex("${boundaryLeft}چهار[\\s\u200c]*شنبه$boundaryRight") to Calendar.WEDNESDAY,
            Regex("${boundaryLeft}سه[\\s\u200c]*شنبه$boundaryRight") to Calendar.TUESDAY,
            Regex("${boundaryLeft}دو[\\s\u200c]*شنبه$boundaryRight") to Calendar.MONDAY,
            Regex("${boundaryLeft}یک[\\s\u200c]*شنبه$boundaryRight") to Calendar.SUNDAY,
            Regex("${boundaryLeft}جمعه$boundaryRight") to Calendar.FRIDAY,
            Regex("${boundaryLeft}شنبه$boundaryRight") to Calendar.SATURDAY
        ).firstNotNullOfOrNull { (regex, dow) ->
            regex.find(clause)?.let { it.value.trim() to dow }
        } ?: return null

        matchedOut?.add(dowMatch.first)
        val allowToday = !forceNextWeek && (
            parsedHour24 == null ||
                JalaliCalendar.combineDayOffsetAndTime(
                    baseUtcMillis = nowUtc,
                    dayOffset = 0,
                    hour24 = parsedHour24,
                    minute = parsedMinute ?: 0,
                    timeZoneId = timeZoneId
                ) > nowUtc + MIN_FUTURE_CUTOFF_MS
            )
        return JalaliCalendar.nextWeekdayOffset(
            targetCalendarDow = dowMatch.second,
            nowUtcMillis = nowUtc,
            timeZoneId = timeZoneId,
            forceNextWeek = forceNextWeek,
            allowToday = allowToday
        )
    }

    private data class ParsedClockTime(
        val hour24: Int?,
        val minute: Int?,
        val isExplicitPeriodOnly: Boolean = false,
        val invalidToken: String? = null
    )

    private fun hasWord(text: String, word: String): Boolean =
        Regex("(?<=^|[\\s،.؛:؟!\\-])$word(?=$|[\\s،.؛:؟!\\-])").containsMatchIn(text)

    private fun containsExplicitPeriodWord(text: String): Boolean =
        listOf("صبح", "ظهر", "عصر", "بعدازظهر", "بعد از ظهر", "بامداد", "نیمه‌شب", "نیمه شب")
            .any { it in text } || hasWord(text, "شب") || hasWord(text, "امشب")

    private fun detectTime24hDetailed(clause: String, matchedOut: MutableList<String>? = null): ParsedClockTime {
        val withWordsNormalized = normalizeSpokenHourAndFractionWords(clause)
        val hasPeriod = containsExplicitPeriodWord(withWordsNormalized)

        // Check for spoken "<M> به <H>" or "یک ربع به نه" already converted to "__TO_HOUR_H_MIN_M" or direct pattern
        val regex = Regex("(?:ساعت\\s*)?(\\d{1,2})(?::(\\d{1,2}))?(?:\\s*و\\s*نیم)?")
        val validCandidates = mutableListOf<Triple<Boolean, Int, Int>>() // (isExplicitTarget, hour24, minute)

        for (match in regex.findAll(withWordsNormalized)) {
            val rawHour = match.groupValues[1].toIntOrNull() ?: continue
            val rawMinute = match.groupValues[2].toIntOrNull()
            val beforeMatch = withWordsNormalized.substring(0, match.range.first)
            val afterMatch = withWordsNormalized.substring(match.range.last + 1)
            val afterTrimmed = afterMatch.trimStart()
            val beforeTrimmed = beforeMatch.trimEnd()

            // Distinguish explicit duration ("به مدت 30 دقیقه", "30 دقیقه") vs clock time ("ساعت 8:15")
            val isExplicitDurationPrefix = beforeTrimmed.endsWith("به مدت") ||
                beforeTrimmed.endsWith("مدت") ||
                beforeTrimmed.endsWith("حدود")
            val looksLikeDuration = isExplicitDurationPrefix ||
                afterTrimmed.startsWith("دقیقه") ||
                (afterTrimmed.startsWith("ساعت") && !beforeTrimmed.endsWith("ساعت"))

            val periodImmediatelyAfter = listOf(
                "صبح", "ظهر", "عصر", "بعدازظهر", "بعد از ظهر", "شب", "بامداد", "نیمه‌شب", "نیمه شب"
            ).any { afterTrimmed.startsWith(it) }
            val beforeEndsWithSaAt = Regex("ساعت\\s*$").containsMatchIn(beforeMatch)
            val isBareClockHour = !looksLikeDuration &&
                match.groupValues[2].isBlank() &&
                isSafeBareClockHour(
                    rawHour = rawHour,
                    beforeMatch = beforeMatch,
                    afterMatch = afterMatch,
                    matchedToken = match.value
                )

            // Support bare "HH:MM" standalone follow-up or inside sentence, plus safe colloquial bare hours ("9 به علی زنگ بزنم")
            val hasExplicitMarker = !looksLikeDuration && (
                beforeEndsWithSaAt ||
                    "ساعت" in match.value ||
                    match.groupValues[2].isNotBlank() ||
                    "و نیم" in match.value ||
                    periodImmediatelyAfter ||
                    isBareClockHour ||
                    (hasPeriod && rawHour in 0..23 && "ساعت" in beforeMatch.takeLast(16))
                )
            if (!hasExplicitMarker) continue

            if (rawHour !in 0..23 || (rawMinute != null && rawMinute !in 0..59)) {
                val cleanInvalid = match.groupValues[1] +
                    (match.groupValues[2].takeIf { it.isNotBlank() }?.let { ":$it" } ?: "")
                return ParsedClockTime(hour24 = null, minute = null, invalidToken = cleanInvalid)
            }

            var h = rawHour
            val m = rawMinute ?: if ("و نیم" in match.value) 30 else 0
            val localContext = (beforeMatch.takeLast(16) + match.value + afterMatch.take(18))
            h = applyPeriodToHour(h, localContext, withWordsNormalized)

            val isRescheduleTarget = beforeTrimmed.endsWith("برای") ||
                beforeTrimmed.endsWith("برای ساعت") ||
                beforeTrimmed.endsWith("به") ||
                beforeTrimmed.endsWith("به ساعت")
            val isRangeEnd = beforeTrimmed.endsWith("تا") && validCandidates.isNotEmpty()
            val isTarget = isRescheduleTarget || (beforeTrimmed.endsWith("تا") && !isRangeEnd)
            matchedOut?.add(match.value.trim())
            if (!isRangeEnd) {
                validCandidates.add(Triple(isTarget, h.coerceIn(0, 23), m.coerceIn(0, 59)))
            }
        }

        val preferred = validCandidates.lastOrNull { it.first } ?: validCandidates.lastOrNull()
        if (preferred != null) {
            return ParsedClockTime(preferred.second, preferred.third, isExplicitPeriodOnly = false)
        }

        return when {
            "نیمه‌شب" in withWordsNormalized || "نیمه شب" in withWordsNormalized -> {
                matchedOut?.add("نیمه‌شب")
                ParsedClockTime(0, 0, isExplicitPeriodOnly = true)
            }
            "صبح" in withWordsNormalized -> {
                matchedOut?.add("صبح")
                ParsedClockTime(9, 0, isExplicitPeriodOnly = true)
            }
            "ظهر" in withWordsNormalized -> {
                matchedOut?.add("ظهر")
                ParsedClockTime(12, 0, isExplicitPeriodOnly = true)
            }
            "عصر" in withWordsNormalized || "بعدازظهر" in withWordsNormalized || "بعد از ظهر" in withWordsNormalized -> {
                matchedOut?.add("عصر")
                ParsedClockTime(17, 0, isExplicitPeriodOnly = true)
            }
            hasWord(withWordsNormalized, "شب") || hasWord(withWordsNormalized, "امشب") -> {
                matchedOut?.add("شب")
                ParsedClockTime(21, 0, isExplicitPeriodOnly = true)
            }
            else -> ParsedClockTime(null, null, isExplicitPeriodOnly = false)
        }
    }

    private fun isSafeBareClockHour(
        rawHour: Int,
        beforeMatch: String,
        afterMatch: String,
        matchedToken: String
    ): Boolean {
        if (rawHour !in 0..23) return false
        if ("ساعت" in matchedToken || "و نیم" in matchedToken) return false
        val beforeTrim = beforeMatch.trimEnd()
        val afterTrim = afterMatch.trimStart()

        // Guard against unit/quantity suffixes ("2 کیلو", "5 روز", "3 تا", "10 دقیقه", "4 فصل")
        val excludedAfterPrefixes = listOf(
            "دقیقه", "ثانیه", "ساعت", "روز", "هفته", "ماه", "سال",
            "تا", "عدد", "دونه", "دانه", "کیلو", "گرم", "لیتر", "متر", "سانت",
            "تومان", "تومن", "ریال", "دلار", "هزار", "میلیون", "درصد",
            "صفحه", "فصل", "بخش", "قدم", "مرحله", "قسمت", "بار", "مرتبه", "دفعه",
            "نفر", "قرص", "لیوان", "فنجان", "قاشق", "بسته", "مورد", "سوال", "سؤال", "تمرین",
            "و ", "از ", "تا "
        )
        if (excludedAfterPrefixes.any { afterTrim.startsWith(it) }) return false

        // Guard against ID/label/quantity prefixes ("پروژه 2", "شماره 9", "فصل 3", "مرحله 2", "حدود 5")
        val excludedBeforeSuffixes = listOf(
            "پروژه", "شماره", "تلفن", "کد", "پلاک", "صفحه", "فصل", "بخش",
            "مرحله", "قدم", "قسمت", "درس", "مدل", "نسخه", "اتاق", "طبقه", "واحد",
            "مبلغ", "قیمت", "حدود", "مدت", "هر", "روزی", "ماهی", "هفته ای", "هفته‌ای",
            "حدوداً", "تقریباً", "شماره‌ی", "شماره ی"
        )
        if (excludedBeforeSuffixes.any { beforeTrim.endsWith(it) }) return false

        // 1. Explicit clock introducer right before the number ("راس 9", "رأس 9", "برای 9", "تا 9")
        val explicitClockPrefix = Regex("(?:^|\\s)(?:راس|رأس|برای|تا)\\s*$").containsMatchIn(beforeMatch)
        if (explicitClockPrefix && rawHour in 0..23) return true

        val actionStartWords = listOf(
            "به ", "با ", "برم", "زنگ", "تماس", "جلسه", "قرار", "بخرم", "خرید",
            "پرداخت", "ارسال", "بفرست", "شروع", "مرور", "ورزش", "دارو", "کلاس",
            "دکتر", "پزشک", "پیام", "ایمیل", "بیدار", "خواب", "ناهار", "شام", "صبحانه",
            "برگرد", "برسیم", "بیام", "تحویل", "بررسی", "فروشگاه", "بانک", "آزمایش", "دندان",
            "بریم", "ببینم", "ملاقات", "هماهنگ"
        )

        // 2. Leading bare hour optionally after day/reminder phrase ("9 به علی زنگ بزنم", "فردا 9 جلسه", "یادم بنداز 9 برم دکتر")
        val isAtStartOrAfterDayPrefix = beforeTrim.isEmpty() ||
            Regex("^(?:(?:یادم\\s*بنداز|یادآوری\\s*کن|لطفاً|لطفا|حتماً|حتما|امروز|فردا|پس[\\s\\u200c]*فردا|امشب|شنبه|یک[\\s\\u200c]*شنبه|دو[\\s\\u200c]*شنبه|سه[\\s\\u200c]*شنبه|چهار[\\s\\u200c]*شنبه|پنج[\\s\\u200c]*شنبه|جمعه|هفته\\s*(?:بعد|آینده|دیگه))\\s*)+$").matches(beforeTrim)
        if (isAtStartOrAfterDayPrefix && rawHour in 1..23 && actionStartWords.any { afterTrim.startsWith(it) }) {
            return true
        }

        // 3. Mid-clause bare hour after recipient ("به علی 9 زنگ بزنم")
        val afterRecipient = Regex("(?:^|\\s)(?:به|با)\\s+[آ-ی\\u200c]{2,}$").containsMatchIn(beforeTrim)
        val midActionWords = listOf("زنگ", "تماس", "پیام", "ایمیل", "بفرست", "برم", "جلسه", "قرار", "ملاقات", "هماهنگ", "ببینم")
        if (afterRecipient && rawHour in 1..23 && midActionWords.any { afterTrim.startsWith(it) }) {
            return true
        }

        // 4. Trailing bare hour after action verb ("به علی زنگ بزنم 9", "فردا جلسه 10")
        val trailingAction = Regex("(?:زنگ\\s*(?:بزن|بزنم|زدن)|تماس|جلسه|قرار|برم|بیدار\\s*شم|دارو\\s*بخورم|ورزش|کلاس|دکتر|پزشک)$")
            .containsMatchIn(beforeTrim)
        val isEndOfClause = afterTrim.isEmpty() || Regex("^[،.؛؟!\\-]+$").matches(afterTrim)
        if (trailingAction && isEndOfClause && rawHour in 1..23) {
            return true
        }

        return false
    }

    private fun applyPeriodToHour(rawHour: Int, localContext: String, fullClause: String): Int {
        var h = rawHour
        when {
            ("نیمه‌شب" in localContext || "نیمه شب" in localContext) && h == 12 -> h = 0
            ("عصر" in localContext || "بعدازظهر" in localContext || "بعد از ظهر" in localContext) && h in 1..11 -> h += 12
            hasWord(localContext, "شب") || (
                hasWord(fullClause, "امشب") &&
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
        return h
    }

    /**
     * Converts colloquial Persian time expressions into canonical HH:MM tokens while preserving
     * surrounding period keywords ("صبح", "شب", "عصر", ...) and NOT touching explicit durations ("به مدت ۳۰ دقیقه").
     */
    private fun normalizeSpokenHourAndFractionWords(clause: String): String {
        val hourWords = linkedMapOf(
            "دوازده" to 12,
            "یازده" to 11,
            "ده" to 10,
            "نه" to 9,
            "هشت" to 8,
            "هفت" to 7,
            "شش" to 6,
            "شیش" to 6,
            "پنج" to 5,
            "چهار" to 4,
            "سه" to 3,
            "دو" to 2,
            "یک" to 1
        )
        val minuteWords = linkedMapOf(
            "پنجاه و پنج" to 55, "پنجاه" to 50,
            "چهل و پنج" to 45, "چهل" to 40,
            "سی و پنج" to 35, "سی" to 30,
            "بیست و پنج" to 25, "بیست" to 20,
            "پانزده" to 15, "پونزده" to 15,
            "دوازده" to 12, "ده" to 10, "پنج" to 5,
            "سه ربع" to 45, "ربع" to 15, "نیم" to 30
        )

        fun parseHourToken(tok: String): Int? =
            tok.toIntOrNull() ?: hourWords[tok.trim()]

        var out = clause
        val hourTokenPattern = "(\\d{1,2}|دوازده|یازده|ده|نه|هشت|هفت|شش|شیش|پنج|چهار|سه|دو|یک)"

        val leftB = "(?<=^|[\\s،.؛:؟!\\-])"
        val rightB = "(?=$|[\\s،.؛:؟!\\-])"
        val unitExclude = "(?!\\s*(?:تا|عدد|دونه|دانه|کیلو|گرم|لیتر|متر|سانت|تومان|تومن|ریال|دلار|هزار|میلیون|درصد|صفحه|فصل|بخش|قدم|مرحله|قسمت|بار|مرتبه|دفعه|نفر|قرص|لیوان|فنجان|قاشق|بسته|مورد|سوال|سؤال|تمرین|روز|هفته|ماه|سال|کتاب|دسته|جفت))"

        // 1. "<quarter/N دقیقه> به <H>": "یک ربع به نه", "ربع به نه", "ده دقیقه به نه", "۱۰ دقیقه به 9"
        out = Regex("$leftB(?:ساعت\\s*)?(?:(?:یک|یه)\\s+)?ربع\\s+به\\s+$hourTokenPattern$rightB").replace(out) { m ->
            val h = parseHourToken(m.groupValues[1]) ?: return@replace m.value
            val prevH = if (h == 1) 12 else (h - 1).coerceIn(0, 23)
            "ساعت $prevH:45"
        }
        out = Regex("$leftB(?:ساعت\\s*)?(\\d{1,2}|پنج|ده|پانزده|پونزده|بیست|بیست و پنج)\\s*دقیقه\\s+به\\s+$hourTokenPattern$rightB").replace(out) { m ->
            val minsTok = m.groupValues[1].trim()
            val minusMin = minsTok.toIntOrNull() ?: minuteWords[minsTok]
            val targetH = parseHourToken(m.groupValues[2])
            if (minusMin != null && minusMin in 1..59 && targetH != null) {
                val prevH = if (targetH == 1) 12 else if (targetH == 0) 23 else (targetH - 1).coerceIn(0, 23)
                val finalM = (60 - minusMin).coerceIn(0, 59)
                "ساعت $prevH:${"%02d".format(finalM)}"
            } else m.value
        }

        // 2. "<H> و <ربع / پانزده دقیقه / پونزده دقیقه / بیست دقیقه / نیم>":
        // Guard against noun/quantity collisions like "سه و پنج کتاب", "ده و بیست تومان", "پنج و ده کیلو"
        val minPhrasePattern = "(سه ربع|ربع|نیم|پنجاه و پنج|پنجاه|چهل و پنج|چهل|سی و پنج|سی|بیست و پنج|بیست|پانزده|پونزده|دوازده|ده|پنج|\\d{1,2})"
        out = Regex("$leftB(ساعت\\s*)?$hourTokenPattern\\s+و\\s+$minPhrasePattern(\\s*دقیقه)?$unitExclude$rightB").replace(out) { m ->
            val hasSaAt = m.groupValues[1].isNotBlank()
            val hTok = m.groupValues[2].trim()
            val minRaw = m.groupValues[3].trim()
            val hasDaghighe = m.groupValues[4].isNotBlank()
            val isFraction = minRaw == "ربع" || minRaw == "سه ربع" || minRaw == "نیم"
            val afterIdx = m.range.last + 1
            val afterText = if (afterIdx < out.length) out.substring(afterIdx).trimStart() else ""
            val hasTrailingPeriod = listOf("صبح", "ظهر", "عصر", "بعدازظهر", "بعد از ظهر", "شب", "بامداد", "نیمه‌شب", "نیمه شب")
                .any { afterText.startsWith(it) }
            // Ambiguous pairs of small Persian words ("ده و پنج", "پنج و ده", "سه و پنج") require explicit clock cue
            val isAmbiguousSmallPair = !hasSaAt && !hasDaghighe && !hasTrailingPeriod && !isFraction &&
                hTok in setOf("سه", "پنج", "ده") && minRaw in setOf("پنج", "ده")
            if (isAmbiguousSmallPair) return@replace m.value

            val h = parseHourToken(hTok) ?: return@replace m.value
            val mins = minRaw.toIntOrNull() ?: minuteWords[minRaw]
            if (mins == null || mins !in 0..59) {
                if (mins != null && mins > 59) {
                    return@replace "ساعت $h:$mins"
                }
                return@replace m.value
            }
            "ساعت $h:${"%02d".format(mins)}"
        }

        // 3. Spoken single hour words after "ساعت" or before period words ("ساعت هشت", "هشت شب", "نه صبح")
        for ((word, digit) in hourWords) {
            out = Regex("(ساعت\\s+)$word$rightB")
                .replace(out) { "${it.groupValues[1]}$digit" }
            out = Regex("(^|[\\s،.؛:؟!\\-])$word(?=\\s+(?:صبح|ظهر|عصر|بعدازظهر|بعد از ظهر|شب|بامداد|نیمه‌شب|نیمه شب))")
                .replace(out) { "${it.groupValues[1]}$digit" }
        }
        return out
    }

    private fun detectExplicitDurationMinutes(clause: String, matchedOut: MutableList<String>? = null): Int? {
        // Guard: "هشت و پانزده دقیقه" is a clock time, not a 15-minute duration!
        val norm = replacePersianDurationWords(clause)
        val clockHourToken = "(?:\\d{1,2}|دوازده|یازده|ده|نه|هشت|هفت|شش|شیش|پنج|چهار|سه|دو|یک|یه)"
        val clockMinToken = "(?:\\d{1,2}|ربع|نیم|پانزده|پونزده|بیست|سی|چهل|پنجاه|پنج|ده)"
        val withoutClockPhrase = Regex("(?:ساعت\\s*)?$clockHourToken\\s+و\\s+$clockMinToken\\s*دقیقه")
            .replace(norm, " ")
        val withoutToPhrase = Regex("(?:\\d{1,2}|پنج|ده|پانزده|پونزده|بیست|بیست و پنج)\\s*دقیقه\\s+به\\s+$clockHourToken(?=$|\\s|[،.])")
            .replace(withoutClockPhrase, " ")
        val withoutRelativePhrase = Regex("(?:تا\\s+)?(?:\\d{1,2}|نیم|یک|یه)\\s*(?:ساعت|دقیقه)\\s*(?:دیگه|دیگر)")
            .replace(withoutToPhrase, " ")

        if ("نیم ساعت" in withoutRelativePhrase) {
            matchedOut?.add("نیم ساعت")
            return 30
        }
        if ("یک ربع" in withoutRelativePhrase || "یه ربع" in withoutRelativePhrase) {
            matchedOut?.add("یک ربع")
            return 15
        }
        if ("سه ربع" in withoutRelativePhrase) {
            matchedOut?.add("سه ربع")
            return 45
        }

        val hourHalfMatch = Regex("(\\d+(?:\\.\\d+)?)\\s*ساعت\\s*و\\s*نیم").find(withoutRelativePhrase)
        if (hourHalfMatch != null) {
            val h = hourHalfMatch.groupValues[1].toFloatOrNull()
            if (h != null) {
                matchedOut?.add(hourHalfMatch.value.trim())
                return ((h * 60f) + 30f).toInt().coerceIn(5, 480)
            }
        }

        val hoursDuration = Regex("(?:^|\\s|مدت\\s*)(\\d+)\\s*ساعت(?:ه|ی|\\s|$)").find(withoutRelativePhrase)
        if (hoursDuration != null) {
            val h = hoursDuration.groupValues[1].toIntOrNull()
            if (h != null && h in 1..8) {
                matchedOut?.add(hoursDuration.value.trim())
                return h * 60
            }
        }

        val minsDuration = Regex("(\\d+)\\s*دقیقه(?:\\s*ای|ای)?").find(withoutRelativePhrase)
        if (minsDuration != null) {
            val m = minsDuration.groupValues[1].toIntOrNull()
            if (m != null && m in 5..480) {
                matchedOut?.add(minsDuration.value.trim())
                return m
            }
        }

        return null
    }

    private fun detectRecurrence(clause: String, matchedOut: MutableList<String>? = null): Pair<String?, Int?> {
        val norm = replacePersianDurationWords(clause)
        Regex("هر\\s*(\\d+)\\s*روز").find(norm)?.let {
            val interval = it.groupValues[1].toIntOrNull()?.coerceAtLeast(1) ?: 1
            matchedOut?.add(it.value.trim())
            return RecurrenceRule.CUSTOM_DAYS.name to interval
        }
        Regex("هر\\s*(\\d+)\\s*هفته").find(norm)?.let {
            val interval = it.groupValues[1].toIntOrNull()?.coerceAtLeast(1) ?: 1
            matchedOut?.add(it.value.trim())
            return RecurrenceRule.CUSTOM_WEEKS.name to interval
        }
        Regex("هر\\s*(\\d+)\\s*ساعت").find(norm)?.let {
            val interval = it.groupValues[1].toIntOrNull()?.coerceAtLeast(1) ?: 1
            matchedOut?.add(it.value.trim())
            return RecurrenceRule.CUSTOM_HOURS.name to interval
        }
        return when {
            "هر روز" in norm || "روزانه" in norm || "هرروز" in norm -> {
                matchedOut?.add("هر روز")
                RecurrenceRule.DAILY.name to 1
            }
            "هر هفته" in norm || "هفتگی" in norm -> {
                matchedOut?.add("هر هفته")
                RecurrenceRule.WEEKLY.name to 1
            }
            "هر ماه" in norm || "ماهانه" in norm -> {
                matchedOut?.add("هر ماه")
                RecurrenceRule.MONTHLY.name to 1
            }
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

    companion object {
        const val MIN_FUTURE_CUTOFF_MS = 30_000L
    }
}
