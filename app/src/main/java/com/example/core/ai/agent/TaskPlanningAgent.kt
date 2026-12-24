package com.example.core.ai.agent

import com.example.core.ai.PersianTemporalResolver
import com.example.core.data.db.TaskPriority
import com.example.core.time.JalaliCalendar

sealed interface PlanningOutcome {
    data class AskClarification(
        val clarification: ClarifyingPromptState,
        val replyFa: String
    ) : PlanningOutcome

    data class DraftReady(
        val plan: ProposedTaskPlan,
        val replyFa: String
    ) : PlanningOutcome
}

class TaskPlanningAgent {
    private val temporalResolver = PersianTemporalResolver()

    fun planOrClarify(
        userMessage: String,
        priorClarification: ClarifyingPromptState?
    ): PlanningOutcome {
        val combinedGoal = if (priorClarification != null) {
            "${priorClarification.topicGoal} (${userMessage.trim()})"
        } else {
            userMessage.trim()
        }
        val normalized = JalaliCalendar.toEnglishDigits(combinedGoal)
            .replace('\u200c', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        val temporalHint = temporalResolver.resolve(combinedGoal)

        val hasDaysOrDeadline = Regex("\\b\\d{1,2}\\s*(?:روز|هفته|ماه)\\b|فردا|پس فردا|شنبه|یکشنبه|دوشنبه|سه شنبه|چهارشنبه|پنجشنبه|جمعه|پنج روز|سه روز|دو روز|یک هفته|یه هفته").containsMatchIn(normalized)
        val hasDailyBudget = temporalHint.durationMinutes != null ||
            Regex("\\d+\\s*(?:ساعت|دقیقه)").containsMatchIn(normalized) ||
            "صبح" in normalized || "عصر" in normalized || "شب" in normalized
        val hasTopicsOrDetail = priorClarification != null ||
            normalized.length > 48 && (":" in normalized || "،" in normalized || "فصل" in normalized || "بخش" in normalized || "درس" in normalized)

        // If broad goal was first stated without timeline/budget/topics, ask concise clarifying questions first
        if (priorClarification == null && !hasDaysOrDeadline && !hasDailyBudget) {
            val cleanTopic = extractCleanGoalTitle(userMessage)
            val isExam = containsAny(normalized, listOf("امتحان", "آزمون", "کنکور", "پایان ترم"))
            val questions = if (isExam) {
                listOf(
                    "چند روز تا امتحان فرصت داری و روزی چند ساعت می‌توانی مطالعه کنی؟",
                    "کدام فصل‌ها یا مباحث برایت مهم‌تر یا سخت‌تر هستند؟"
                )
            } else {
                listOf(
                    "مهلت نهایی یا بازه زمانی این هدف چقدر است و روزی چقدر زمان داری؟",
                    "بخش یا مرحله اصلی که می‌خواهی در اولویت باشد کدام است؟"
                )
            }
            val suggestions = if (isExam) {
                listOf(
                    "۵ روز وقت دارم، روزی ۲ ساعت، تمرکز روی فصل‌های کلیدی و حل نمونه سؤال",
                    "۱ هفته فرصت دارم، روزی ۹۰ دقیقه، از ساعت ۵ عصر"
                )
            } else {
                listOf(
                    "۷ روز فرصت دارم، روزی ۱ ساعت در عصر",
                    "تا آخر هفته، روزانه ۴۵ دقیقه"
                )
            }
            val reply = buildString {
                append("برای اینکه برنامه «$cleanTopic» دقیق، قابل اجرا و بدون فشار اضافه باشد، قبل از ثبت به من بگو:\n")
                questions.forEachIndexed { idx, q ->
                    append("${JalaliCalendar.toPersianDigits((idx + 1).toString())}. $q\n")
                }
            }.trim()

            return PlanningOutcome.AskClarification(
                clarification = ClarifyingPromptState(
                    topicGoal = userMessage.trim(),
                    questionsFa = questions,
                    quickSuggestions = suggestions
                ),
                replyFa = reply
            )
        }

        // Build structured draft plan from goal + constraints
        val plan = buildStructuredPlan(
            goalText = combinedGoal,
            normalized = normalized,
            priorTopic = priorClarification?.topicGoal ?: userMessage.trim()
        )
        val summaryReply = buildString {
            append("پیش‌نویس برنامه «${plan.goalTitle}» در ${JalaliCalendar.toPersianDigits(plan.steps.size.toString())} مرحله آماده شد:\n")
            plan.steps.forEach { step ->
                val dur = JalaliCalendar.toPersianDigits(step.estimatedMinutes.toString())
                append("${JalaliCalendar.toPersianDigits(step.stepIndex.toString())}. ${step.title} ($dur دقیقه)\n")
            }
            append("\nمی‌توانی هر مرحله را تغییر دهی (مثلاً «مرحله دوم رو تغییر بده ...») یا دکمه «تأیید و ثبت نهایی» را بزنی.")
        }
        return PlanningOutcome.DraftReady(plan = plan, replyFa = summaryReply)
    }

    fun modifyDraftStep(
        plan: ProposedTaskPlan,
        instruction: String,
        targetStepIndex: Int?
    ): ProposedTaskPlan {
        val norm = JalaliCalendar.toEnglishDigits(instruction)
            .replace('\u200c', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        val resolvedIdx = targetStepIndex ?: 2.coerceAtMost(plan.steps.size)
        val newContent = extractReplacementStepTitle(norm)
        val newMinutes = extractMinutes(norm)

        val updatedSteps = plan.steps.map { step ->
            if (step.stepIndex != resolvedIdx) {
                step
            } else {
                val updatedTitle = if (newContent.length >= 3) newContent else step.title
                val updatedDesc = if (newContent.length >= 3) {
                    "اصلاح‌شده توسط کاربر: $newContent (${step.description})"
                } else {
                    step.description
                }
                step.copy(
                    title = updatedTitle,
                    description = updatedDesc,
                    estimatedMinutes = newMinutes ?: step.estimatedMinutes,
                    completionCriterion = if (newContent.length >= 3) {
                        "تکمیل و بررسی «$updatedTitle»"
                    } else {
                        step.completionCriterion
                    }
                )
            }
        }
        return plan.copy(steps = updatedSteps)
    }

    private fun buildStructuredPlan(
        goalText: String,
        normalized: String,
        priorTopic: String
    ): ProposedTaskPlan {
        val cleanGoal = extractCleanGoalTitle(priorTopic)
        val temporal = temporalResolver.resolve(goalText)
        val dailyMinutes = extractDailyMinutes(normalized, temporal.durationMinutes) ?: 60
        val totalDays = extractHorizonDays(normalized) ?: 5
        val preferredTime = extractPreferredTime(goalText, normalized, temporal)
        val preferredHour = preferredTime?.first
        val preferredMinute = preferredTime?.second
        val nowUtc = System.currentTimeMillis()
        val startDayOffset = if (preferredHour != null) {
            val todayCandidate = JalaliCalendar.combineDayOffsetAndTime(
                baseUtcMillis = nowUtc,
                dayOffset = 0,
                hour24 = preferredHour,
                minute = preferredMinute ?: 0
            )
            if (todayCandidate <= nowUtc + PersianTemporalResolver.MIN_FUTURE_CUTOFF_MS) 1 else 0
        } else {
            0
        }

        val isExam = containsAny(normalized, listOf("امتحان", "آزمون", "کنکور", "پایان ترم", "درس"))
        val isLanguage = containsAny(normalized, listOf("زبان", "انگلیسی", "آیلتس", "تافل"))
        val isProject = containsAny(normalized, listOf("پروژه", "سایت", "اپ", "کد", "ارائه", "پایان نامه"))

        val rawSteps = when {
            isExam -> listOf(
                PlannedTaskStep(
                    stepIndex = 1,
                    title = "فهرست‌برداری مباحث و بودجه‌بندی مطالعه",
                    description = "تقسیم سرفصل‌های «$cleanGoal» متناسب با $totalDays روز فرصت و مشخص کردن بخش‌های پرتکرار.",
                    priority = TaskPriority.HIGH,
                    estimatedMinutes = if (dailyMinutes <= 30) dailyMinutes.coerceIn(10, 30) else (dailyMinutes * 0.5).toInt().coerceIn(20, 60),
                    dayOffset = 0,
                    hour24 = preferredHour,
                    minute = preferredMinute,
                    prerequisiteStepIndices = emptyList(),
                    completionCriterion = "چک‌لیست تمام فصل‌ها و اولویت هر بخش مشخص شده باشد.",
                    subSteps = listOf("جمع‌آوری جزوه و منابع", "تقسیم فصل‌ها به بخش‌های کوتاه"),
                    createReminder = preferredHour != null
                ),
                PlannedTaskStep(
                    stepIndex = 2,
                    title = "مطالعه عمیق و خلاصه‌نویسی مفاهیم کلیدی",
                    description = "خواندن بخش‌های اصلی و نوشتن نکات کلیدی به زبان ساده برای بازیابی سریع.",
                    priority = TaskPriority.HIGH,
                    estimatedMinutes = dailyMinutes.coerceIn(10, 120),
                    dayOffset = if (totalDays >= 3) 1 else 0,
                    hour24 = preferredHour,
                    minute = preferredMinute,
                    prerequisiteStepIndices = listOf(1),
                    completionCriterion = "خلاصه یک‌صفحه‌ای برای مباحث اصلی آماده شده باشد.",
                    subSteps = listOf("مطالعه فعال بخش اول", "یادداشت نکات مهم و فرمول‌ها"),
                    createReminder = preferredHour != null
                ),
                PlannedTaskStep(
                    stepIndex = 3,
                    title = "حل تمرین و نمونه‌سؤالات امتحانی",
                    description = "تمرین عملی با سؤالات دوره‌های قبل برای کشف نقاط ضعف قبل از روز آزمون.",
                    priority = TaskPriority.URGENT,
                    estimatedMinutes = dailyMinutes.coerceIn(10, 120),
                    dayOffset = (totalDays / 2).coerceAtLeast(1),
                    hour24 = preferredHour,
                    minute = preferredMinute,
                    prerequisiteStepIndices = listOf(2),
                    completionCriterion = "حداقل دو سری نمونه سؤال حل و اشتباهات تحلیل شده باشد.",
                    subSteps = listOf("حل یک آزمون آزمایشی زمان‌دار", "علامت‌زدن سؤالات غلط برای مرور"),
                    createReminder = preferredHour != null
                ),
                PlannedTaskStep(
                    stepIndex = 4,
                    title = "جمع‌بندی نهایی و مرور اشتباهات پرتکرار",
                    description = "مرور آرام خلاصه‌ها، سؤالات نشانه‌دار و آماده‌سازی وسایل شب قبل از امتحان.",
                    priority = TaskPriority.HIGH,
                    estimatedMinutes = if (dailyMinutes <= 30) dailyMinutes.coerceIn(10, 30) else (dailyMinutes * 0.75).toInt().coerceIn(20, 90),
                    dayOffset = (totalDays - 1).coerceAtLeast(1),
                    hour24 = preferredHour,
                    minute = preferredMinute,
                    prerequisiteStepIndices = listOf(3),
                    completionCriterion = "مرور کامل خلاصه‌ها بدون یادگیری مطلب جدید و استراحت کافی.",
                    subSteps = listOf("مرور برگه‌های خلاصه", "آماده‌کردن کارت و لوازم آزمون"),
                    createReminder = preferredHour != null
                )
            )
            isLanguage -> listOf(
                PlannedTaskStep(
                    stepIndex = 1,
                    title = "تعیین سطح و انتخاب منبع متمرکز",
                    description = "انتخاب فقط یک منبع اصلی برای «$cleanGoal» جهت جلوگیری از سردرگمی.",
                    priority = TaskPriority.HIGH,
                    estimatedMinutes = dailyMinutes.coerceIn(10, 45),
                    dayOffset = 0,
                    hour24 = preferredHour,
                    minute = preferredMinute,
                    completionCriterion = "منبع اصلی و زمان تمرین روزانه انتخاب شده باشد.",
                    subSteps = listOf("نصب یا بازکردن منبع اصلی", "تعیین هدف هفتگی"),
                    createReminder = preferredHour != null
                ),
                PlannedTaskStep(
                    stepIndex = 2,
                    title = "تمرین واژگان و شنیداری روزانه",
                    description = "یادگیری ۱۰ تا ۱۵ عبارت کاربردی در قالب جمله همراه با شنیدن صوت.",
                    priority = TaskPriority.MEDIUM,
                    estimatedMinutes = dailyMinutes.coerceIn(10, 90),
                    dayOffset = 1,
                    hour24 = preferredHour,
                    minute = preferredMinute,
                    prerequisiteStepIndices = listOf(1),
                    completionCriterion = "مرور فلش‌کارت‌های روز و ۱۰ دقیقه شنیدن پیوسته.",
                    subSteps = listOf("شنیدن ۱۰ دقیقه فایل صوتی", "مرور واژگان جدید"),
                    createReminder = preferredHour != null
                ),
                PlannedTaskStep(
                    stepIndex = 3,
                    title = "تمرین مکالمه یا نوشتن کوتاه",
                    description = "تولید ۵ جمله فعال با واژگان جدید برای تثبیت حافظه.",
                    priority = TaskPriority.MEDIUM,
                    estimatedMinutes = dailyMinutes.coerceIn(10, 45),
                    dayOffset = 2,
                    hour24 = preferredHour,
                    minute = preferredMinute,
                    prerequisiteStepIndices = listOf(2),
                    completionCriterion = "نوشتن یا بیان بلند یک پاراگراف کوتاه.",
                    createReminder = preferredHour != null
                )
            )
            else -> listOf(
                PlannedTaskStep(
                    stepIndex = 1,
                    title = "شفاف‌سازی خروجی نهایی و تقسیم کار",
                    description = "تعریف مشخص خروجی مطلوب برای «$cleanGoal» و لیست وسایل یا اطلاعات لازم.",
                    priority = TaskPriority.HIGH,
                    estimatedMinutes = dailyMinutes.coerceIn(10, 45),
                    dayOffset = 0,
                    hour24 = preferredHour,
                    minute = preferredMinute,
                    completionCriterion = "خروجی نهایی و قدم‌های اصلی نوشته شده باشد.",
                    subSteps = listOf("نوشتن تعریف دقیق اتمام کار", "جمع‌آوری پیش‌نیازها"),
                    createReminder = preferredHour != null
                ),
                PlannedTaskStep(
                    stepIndex = 2,
                    title = if (isProject) "پیاده‌سازی نسخه اولیه و هسته اصلی" else "اجرای بخش اول و هسته اصلی",
                    description = "انجام مهم‌ترین قسمت کار با تمرکز عمیق بدون پرداختن به جزئیات فرعی.",
                    priority = TaskPriority.HIGH,
                    estimatedMinutes = dailyMinutes.coerceIn(10, 120),
                    dayOffset = 1,
                    hour24 = preferredHour,
                    minute = preferredMinute,
                    prerequisiteStepIndices = listOf(1),
                    completionCriterion = "هسته اصلی کار قابل نمایش و بررسی باشد.",
                    subSteps = listOf("شروع با بلوک تمرکز مشخص", "ثبت پیشرفت واقعی"),
                    createReminder = preferredHour != null
                ),
                PlannedTaskStep(
                    stepIndex = 3,
                    title = "بازبینی، رفع اشکال و تحویل نهایی",
                    description = "کنترل کیفیت نهایی، تکمیل بخش‌های باقی‌مانده و بستن پرونده کار.",
                    priority = TaskPriority.MEDIUM,
                    estimatedMinutes = dailyMinutes.coerceIn(10, 60),
                    dayOffset = (totalDays - 1).coerceAtLeast(2),
                    hour24 = preferredHour,
                    minute = preferredMinute,
                    prerequisiteStepIndices = listOf(2),
                    completionCriterion = "تمام موارد چک‌لیست تأیید و کار به سرانجام رسیده باشد.",
                    createReminder = preferredHour != null
                )
            )
        }

        val shiftedSteps = if (startDayOffset > 0) {
            rawSteps.map { it.copy(dayOffset = it.dayOffset?.plus(startDayOffset)) }
        } else {
            rawSteps
        }

        return ProposedTaskPlan(
            planId = "plan_${System.currentTimeMillis()}",
            goalTitle = cleanGoal,
            goalSummaryFa = "برنامه گام‌به‌گام برای «$cleanGoal» در افق ${JalaliCalendar.toPersianDigits(totalDays.toString())} روز",
            category = when {
                isExam || isLanguage -> "کار و تحصیل"
                isProject -> "کار و تحصیل"
                else -> "عمومی"
            },
            steps = shiftedSteps,
            sourcePrompt = goalText
        )
    }

    private fun extractCleanGoalTitle(raw: String): String {
        var out = " ${JalaliCalendar.toEnglishDigits(raw)} "
        listOf(
            "می خواهم برای ", "می‌خواهم برای ", "میخوام برای ", "می خوام برای ",
            "می خواهم ", "می‌خواهم ", "میخوام ", "می خوام ",
            "کمکم کن برای ", "یه برنامه برای ", "یک برنامه برای ",
            "آماده شوم", "آماده بشم", "آماده شم", "برنامه ریزی کن", "برنامه‌ریزی کن"
        ).forEach { out = out.replace(it, " ") }
        val cleaned = out.replace(Regex("\\s+"), " ").trim()
        return if (cleaned.length in 3..42) cleaned else raw.trim().take(40)
    }

    private fun extractDailyMinutes(norm: String, temporalDurationMinutes: Int? = null): Int? {
        val hourMatch = Regex("روزی\\s*(\\d+(?:\\.\\d+)?)\\s*ساعت|(\\d+)\\s*ساعت\\s*(?:در\\s*روز|روزانه)").find(norm)
        val hours = hourMatch?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }?.toFloatOrNull()
        if (hours != null && hours in 0.5f..8f) return (hours * 60f).toInt()
        val minMatch = Regex("(\\d+)\\s*دقیقه").find(norm)
        minMatch?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 5..240 }?.let { return it }
        return temporalDurationMinutes?.takeIf { it in 5..240 }
    }

    private fun extractHorizonDays(norm: String): Int? {
        Regex("(\\d{1,2})\\s*روز").find(norm)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            return it.coerceIn(2, 60)
        }
        Regex("(\\d{1,2})\\s*هفته").find(norm)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            return (it * 7).coerceIn(3, 60)
        }
        val persianDays = mapOf(
            "دو روز" to 2, "سه روز" to 3, "چهار روز" to 4, "پنج روز" to 5,
            "شش روز" to 6, "هفت روز" to 7, "ده روز" to 10
        )
        persianDays.entries.firstOrNull { (k, _) -> k in norm }?.value?.let { return it }
        if ("یک هفته" in norm || "یه هفته" in norm) return 7
        return null
    }

    private fun extractPreferredTime(
        goalText: String,
        norm: String,
        temporal: com.example.core.ai.TemporalResolutionResult
    ): Pair<Int, Int>? {
        if (temporal.hour24 != null) {
            var h = temporal.hour24
            if (("عصر" in norm || "بعدازظهر" in norm) && h in 1..11) h += 12
            if ("شب" in norm && h in 6..11) h += 12
            return h.coerceIn(0, 23) to (temporal.minute ?: 0).coerceIn(0, 59)
        }
        val colonMatch = Regex("(?:ساعت\\s*)?(\\d{1,2})[:.](\\d{2})").find(norm)
        if (colonMatch != null) {
            val hRaw = colonMatch.groupValues[1].toIntOrNull()
            val mRaw = colonMatch.groupValues[2].toIntOrNull()
            if (hRaw != null && hRaw in 0..23 && mRaw != null && mRaw in 0..59) {
                var h = hRaw
                if (("عصر" in norm || "بعدازظهر" in norm) && h in 1..11) h += 12
                if ("شب" in norm && h in 6..11) h += 12
                return h.coerceIn(0, 23) to mRaw
            }
        }
        val hourOnly = Regex("ساعت\\s*(\\d{1,2})").find(norm)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: return null
        if (hourOnly !in 0..23) return null
        var adjusted = hourOnly
        if (("عصر" in norm || "بعدازظهر" in norm) && adjusted in 1..11) adjusted += 12
        if ("شب" in norm && adjusted in 6..11) adjusted += 12
        return adjusted.coerceIn(0, 23) to 0
    }

    private fun extractReplacementStepTitle(norm: String): String {
        var out = norm
        val splitMarkers = listOf("تغییر بده به", "عوض کن به", "اصلاح کن به", "بشه ", "بکن ", "تغییر بده", "عوض کن", "به ")
        for (marker in splitMarkers) {
            val idx = out.indexOf(marker)
            if (idx >= 0) {
                val candidate = out.substring(idx + marker.length).trim()
                if (candidate.length >= 3) {
                    out = candidate
                    break
                }
            }
        }
        out = Regex("^[\\s:\\-«»\"'،]+").replace(out, "")
        out = Regex("[\\s,،:;\\-«»\"']*\\d+\\s*دقیقه[\\s,،.]*").replace(out, " ")
        out = Regex("[\\s,،:\\-«»\"']+$").replace(out, "")
        return out.replace(Regex("\\s+"), " ").trim().take(54)
    }

    private fun extractMinutes(norm: String): Int? =
        Regex("(\\d+)\\s*دقیقه").find(norm)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 5..480 }

    private fun containsAny(text: String, keywords: List<String>): Boolean = keywords.any { it in text }
}
