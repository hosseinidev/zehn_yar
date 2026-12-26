package com.example.core.ai.agent

import com.example.core.ai.PersianTextNormalizer

data class IntentClassification(
    val intent: UserIntentType,
    val normalizedText: String,
    val targetStepIndex: Int? = null,
    val confidence: Float = 0.9f
)

class IntentUnderstandingAgent {

    fun classify(
        rawMessage: String,
        memory: MemoryContextManager
    ): IntentClassification {
        val normalized = PersianTextNormalizer.normalizeForSearch(rawMessage)
        val lower = normalized

        if (normalized.isBlank()) {
            return IntentClassification(UserIntentType.PURE_CONVERSATION, normalized, confidence = 1f)
        }

        // 1. Active Proposed Plan follow-ups (Confirm, Reject, or Modify specific step)
        if (memory.activeProposedPlan != null) {
            if (isPlanRejectPhrase(lower)) {
                return IntentClassification(UserIntentType.PLAN_DRAFT_REJECT, normalized)
            }
            val stepIdx = detectReferencedStepIndex(lower)
            if (stepIdx != null || isPlanModifyPhrase(lower)) {
                return IntentClassification(
                    intent = UserIntentType.PLAN_DRAFT_MODIFY,
                    normalizedText = normalized,
                    targetStepIndex = stepIdx
                )
            }
            if (isPlanConfirmPhrase(lower)) {
                return IntentClassification(UserIntentType.PLAN_DRAFT_CONFIRM, normalized)
            }
        }

        // 2. Active Clarification reply (user answering agent's follow-up questions)
        if (memory.activeClarification != null &&
            !isPureGreetingOrSmallTalk(lower) &&
            !isPlanRejectPhrase(lower)
        ) {
            return IntentClassification(UserIntentType.COMPLEX_GOAL_OR_PROJECT, normalized)
        }

        // 3. Explicit queries / daily planning / task modification (including negated mutations)
        if (containsAny(lower, listOf("عقب افتاده", "جا مونده", "چی بود", "کجا بود", "پیدا کن", "جستجو", "جست و جو", "کارهام چیا", "لیست کار"))) {
            return IntentClassification(UserIntentType.QUERY_OR_SEARCH, normalized)
        }
        if (!isComplexGoalOrProject(lower) &&
            containsAny(lower, listOf("برنامه امروز", "برنامه ریزی امروز", "برنامه ریزی کن", "چیکار کنم امروز"))
        ) {
            return IntentClassification(UserIntentType.DAILY_PLANNING, normalized)
        }
        if (containsAny(
                lower,
                listOf(
                    "انجام ندادم", "انجامش ندادم", "تموم نکردم", "تمومش نکردم", "تکمیل نکردم",
                    "تیک نزن", "حذف نکن", "حذفش نکن", "پاک نکن", "پاکش نکن",
                    "بسط نده", "خرد نکن", "عقب ننداز", "منتقل نکن", "جابجا نکن",
                    "ثبت نکن", "اضافه نکن"
                )
            )
        ) {
            return IntentClassification(UserIntentType.TASK_MODIFICATION, normalized)
        }
        val hasInlineSubtaskSpec = isInlineSubtaskCreation(lower)
        if (!hasInlineSubtaskSpec && containsAny(
                lower,
                listOf(
                    "انجام شد", "انجام دادم", "انجامش دادم",
                    "تموم شد", "تموم کردم", "تمومش کردم",
                    "تمام شد", "تمام کردم",
                    "تکمیل شد", "تکمیل کن", "تکمیلش کن",
                    "تیک بزن", "تیکش بزن", "تیک بخوره",
                    "حذف کن", "حذفش کن", "پاک کن", "پاکش کن", "دیلیت کن",
                    "بسط بده", "خرد کن", "زیرمرحله", "زیرتسک", "زیر تسک", "زیرکار", "زیر کار",
                    "چک لیست", "مرحله بندی", "تقسیم کن", "تکه تکه", "ریزش کن",
                    "بنداز فردا", "بنداز پس فردا", "به تعویق بنداز", "تعویق بنداز", "عقب بنداز",
                    "منتقل کن به", "انتقال بده به", "انتقال بده فردا", "جابجا کن", "جا به جا کن"
                )
            )
        ) {
            return IntentClassification(UserIntentType.TASK_MODIFICATION, normalized)
        }

        // 4. Broad complex goals & projects (require decomposition + clarifying questions / draft plan)
        if (isComplexGoalOrProject(lower)) {
            return IntentClassification(UserIntentType.COMPLEX_GOAL_OR_PROJECT, normalized)
        }

        // 5. Pure conversation / greetings / gratitude / encouragement (must NOT create tasks)
        if (isPureGreetingOrSmallTalk(lower)) {
            return IntentClassification(UserIntentType.PURE_CONVERSATION, normalized)
        }

        // 6. Explicit Note capture
        if (containsAny(lower, listOf("یادداشت کن", "یادداشت جدید", "ایده دارم", "ایده:", "بنویس تو یادداشت"))) {
            return IntentClassification(UserIntentType.NOTE_CAPTURE, normalized)
        }

        // 7. Compound multi-task vs Reminder vs Simple single task
        val likelyMultiClause = !hasInlineSubtaskSpec &&
            com.example.core.ai.PersianTemporalResolver().splitClausesSmart(lower).size > 1 &&
            !isSingleTaskNuanceSentence(lower)

        return when {
            likelyMultiClause -> IntentClassification(UserIntentType.COMPOUND_MULTI_TASK, normalized)
            containsAny(lower, listOf("یادم بنداز", "یادآوری", "ریماندر", "ریمایندر", "فراموش نکنم", "یادم نره")) ->
                IntentClassification(UserIntentType.REMINDER_REQUEST, normalized)
            else -> IntentClassification(UserIntentType.SIMPLE_SINGLE_TASK, normalized)
        }
    }

    private fun isInlineSubtaskCreation(lower: String): Boolean {
        val inlineMarkers = listOf(
            "با زیرتسک", "با زیر تسک", "با زیرمرحله", "با زیر مرحله",
            "زیرتسک:", "زیر تسک:", "زیرتسک ها:", "زیرتسک‌ها:", "زیر تسک ها:", "زیر تسک‌ها:",
            "زیرمراحل:", "زیر مراحل:", "چک لیست:", "مراحل:", "شامل:", "شامل "
        )
        return inlineMarkers.any { it in lower }
    }

    private fun isSingleTaskNuanceSentence(lower: String): Boolean {
        val nuanceJoiners = listOf(" چون ", " اگر ", " اگه ", " تا اینکه ", " برای اینکه ", " وگرنه ")
        val actionVerbs = listOf("برم", "زنگ بزن", "بخرم", "پرداخت", "بفرست", "ارسال", "آماده کن", "تکمیل", "ثبت")
        val actionCount = actionVerbs.count { it in lower }
        return nuanceJoiners.any { it in " $lower " } && actionCount <= 1
    }

    private fun isComplexGoalOrProject(lower: String): Boolean {
        val goalPrefixes = listOf(
            "می خوام برای", "می خواهم برای", "میخوام برای",
            "می خوام آماده", "می خواهم آماده", "میخوام آماده",
            "آماده بشم برای", "آماده شوم برای", "آماده شدن برای",
            "برنامه ریزی برای", "یک برنامه برای", "یه برنامه برای",
            "می خوام یاد بگیرم", "می خواهم یاد بگیرم", "میخوام یاد بگیرم",
            "هدفم ", "چطور برای ", "کمکم کن برای "
        )
        val broadTopics = listOf(
            "امتحان", "پایان ترم", "آزمون", "کنکور", "مصاحبه", "ارائه بزرگ",
            "پروژه", "یادگیری", "زبان", "ورزش و رژیم", "مهاجرت", "پایان نامه"
        )
        val hasGoalFrame = goalPrefixes.any { it in lower }
        val hasBroadTopic = broadTopics.any { it in lower } && (
            "آماده" in lower || "برنامه" in lower || "مرحله" in lower || "شروع" in lower || "می خوام" in lower || "میخواهم" in lower || "میخوام" in lower
        )
        return hasGoalFrame || hasBroadTopic
    }

    private fun isPlanConfirmPhrase(lower: String): Boolean {
        val exactConfirm = setOf(
            "تایید", "تأیید", "تاییده", "تأییده", "بله", "آره", "اره", "اوکی", "ok", "باشه",
            "خوبه", "عالیه", "قبوله", "ثبت کن", "ذخیره کن", "تایید و ثبت", "تأیید و ثبت"
        )
        if (lower in exactConfirm) return true
        return containsAny(lower, listOf("تایید می کنم", "تأیید می کنم", "تایید میکنم", "ثبتش کن", "نهایی کن", "همینه خوبه"))
    }

    private fun isPlanRejectPhrase(lower: String): Boolean =
        containsAny(lower, listOf("لغو", "کنسل", "بی خیال", "نمی خوام", "نمیخوام", "انصراف", "حذف پیش نویس"))

    private fun isPlanModifyPhrase(lower: String): Boolean =
        containsAny(lower, listOf("تغییر بده", "عوض کن", "اصلاح کن", "ویرایش کن", "بشه ", "بکن ", "جاش "))

    fun detectReferencedStepIndex(lower: String): Int? {
        val normalized = PersianTextNormalizer.toAsciiDigits(lower)
        val ordinalMap = listOf(
            listOf("مرحله 1", "مرحله اول", "قدم اول", "گام اول", "بخش اول") to 1,
            listOf("مرحله 2", "مرحله دوم", "قدم دوم", "گام دوم", "بخش دوم") to 2,
            listOf("مرحله 3", "مرحله سوم", "قدم سوم", "گام سوم", "بخش سوم") to 3,
            listOf("مرحله 4", "مرحله چهارم", "قدم چهارم", "گام چهارم", "بخش چهارم") to 4,
            listOf("مرحله 5", "مرحله پنجم", "قدم پنجم", "گام پنجم", "بخش پنجم") to 5
        )
        for ((patterns, idx) in ordinalMap) {
            if (patterns.any { it in normalized }) return idx
        }
        val numMatch = Regex("(?:مرحله|قدم|گام|بخش)\\s*([1-5۱-۵])").find(normalized)
        return numMatch?.groupValues?.getOrNull(1)?.let { PersianTextNormalizer.toAsciiDigits(it).toIntOrNull() }
    }

    private fun isPureGreetingOrSmallTalk(lower: String): Boolean {
        val trimmed = lower.trim('؟', '?', '!', '.', '،', ' ')
        val exactGreetings = setOf(
            "سلام", "سلام خوبی", "خوبی", "حالت چطوره", "چطوری", "درود",
            "صبح بخیر", "عصر بخیر", "شب بخیر", "مرسی", "ممنون", "ممنونم",
            "دستت درد نکنه", "دمت گرم", "عالی بود", "خداحافظ", "فعلا"
        )
        if (trimmed in exactGreetings) return true
        val hasActionKeyword = containsAny(
            lower,
            listOf(
                "یادم", "یادآور", "تسک", "کار", "یادداشت", "بخر", "برم", "زنگ", "تماس",
                "پرداخت", "قبض", "گزارش", "جلسه", "دکتر", "ساعت", "فردا", "امروز",
                "امتحان", "پروژه", "ثبت", "برنامه", "انجام", "حذف", "ویرایش"
            )
        )
        if (!hasActionKeyword && trimmed.length <= 42 && (
                "سلام" in trimmed || "چطور" in trimmed || "کمک" in trimmed ||
                    "میتونی" in trimmed || "می تونی" in trimmed || "کی هستی" in trimmed || "خسته" in trimmed
            )
        ) {
            return true
        }
        return false
    }

    private fun containsAny(text: String, keywords: List<String>): Boolean =
        keywords.any { it in text }
}
