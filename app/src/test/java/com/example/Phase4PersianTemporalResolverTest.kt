package com.example

import com.example.core.ai.AiToolCall
import com.example.core.ai.OfflinePersianNlpEngine
import com.example.core.ai.PersianTemporalResolver
import com.example.core.data.db.RecurrenceRule
import com.example.core.time.JalaliCalendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class Phase4PersianTemporalResolverTest {

    private fun fixedTehranMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long {
        return Calendar.getInstance(TimeZone.getTimeZone("Asia/Tehran")).apply {
            set(year, month, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun `resolves colloquial Persian times, relative deltas, invalid times, and 30s cutoff`() {
        val now2Pm = fixedTehranMillis(2026, Calendar.DECEMBER, 14, 14, 0)
        val resolver = PersianTemporalResolver(clock = { now2Pm }, timeZoneId = "Asia/Tehran")

        // Relative offsets
        val twoHours = resolver.resolve("دو ساعت دیگه به علی زنگ بزن")
        assertTrue(twoHours.isRelativeDelta)
        assertEquals(16, twoHours.hour24)
        assertEquals(0, twoHours.minute)
        assertEquals(now2Pm + 2 * 3_600_000L, twoHours.resolvedTriggerAtUtc)

        val halfHour = resolver.resolve("نیم ساعت دیگه دارو بخور")
        assertTrue(halfHour.isRelativeDelta)
        assertEquals(14, halfHour.hour24)
        assertEquals(30, halfHour.minute)

        // Colloquial clock fractions + period words
        val eightQuarter = resolver.resolve("فردا ساعت هشت و ربع جلسه")
        assertEquals(1, eightQuarter.dayOffset)
        assertEquals(8, eightQuarter.hour24)
        assertEquals(15, eightQuarter.minute)

        val quarterToNine = resolver.resolve("فردا یک ربع به نه به دکتر زنگ بزن")
        assertEquals(1, quarterToNine.dayOffset)
        assertEquals(8, quarterToNine.hour24)
        assertEquals(45, quarterToNine.minute)

        val eightHalfNight = resolver.resolve("هشت و نیم شب تماس با مریم")
        assertEquals(20, eightHalfNight.hour24)
        assertEquals(30, eightHalfNight.minute)

        // Unified task & reminder 30s cutoff rollover for past time today (13:00 when now is 14:00 -> rolls to tomorrow)
        val (taskUtc, remUtc) = resolver.computeUnifiedScheduleAndReminderUtc(
            dayOffset = null,
            hour24 = 13,
            minute = 0,
            leadMinutes = 10,
            nowUtc = now2Pm,
            tzId = "Asia/Tehran"
        )
        assertNotNull(taskUtc)
        assertNotNull(remUtc)
        assertEquals(13 to 0, JalaliCalendar.getLocalTimeParts(taskUtc!!, "Asia/Tehran"))
        assertEquals(12 to 50, JalaliCalendar.getLocalTimeParts(remUtc!!, "Asia/Tehran"))
        assertTrue(remUtc > now2Pm)

        // Reject invalid hour / minute strictly
        assertEquals("۲۵:۰۰".let { "25:00" }, resolver.resolve("ساعت ۲۵:۰۰ یادم بنداز").invalidTimeToken)
        assertEquals("10:75", resolver.resolve("فردا ساعت ۱۰:۷۵").invalidTimeToken)
    }

    @Test
    fun `smart comma splitting keeps trailing time attached, splits multi-action, and reconciles AI toolCalls`() {
        val now2Pm = fixedTehranMillis(2026, Calendar.DECEMBER, 14, 14, 0)
        val resolver = PersianTemporalResolver(clock = { now2Pm }, timeZoneId = "Asia/Tehran")

        // Single task with comma-separated time modifier stays ONE clause
        val singleClauses = resolver.splitClausesSmart("یادم بنداز فردا به علی زنگ بزنم، ساعت ۸:۱۵")
        assertEquals(1, singleClauses.size)

        // Two distinct actions split cleanly into TWO clauses
        val twoClauses = resolver.splitClausesSmart("فردا ساعت ۸:۱۵ به علی زنگ بزنم، ساعت ۱۰ هم برم دکتر")
        assertEquals(2, twoClauses.size)

        // Bare time is recognized as pure temporal follow-up and must NEVER create a fake task in offline parser
        assertTrue(resolver.isPureTemporalFollowUp("8:15"))
        assertTrue(resolver.isPureTemporalFollowUp("ساعت هشت و ربع"))
        assertFalse(resolver.isPureTemporalFollowUp("فردا ساعت ۸:۱۵ به علی زنگ بزن"))

        val nlp = OfflinePersianNlpEngine()
        val bareReply = nlp.parseUtterance("8:15", now2Pm, "Asia/Tehran")
        assertTrue(bareReply.toolCalls.isEmpty())
        assertNotNull(bareReply.followUpQuestionFa)

        // Deterministic reconciliation overrides hallucinated/nulled hour/minute/recurrence in AI tool call
        val brokenAiCall = AiToolCall(
            toolName = "create_task",
            title = "تماس با علی",
            dayOffset = null,
            hour24 = null,
            minute = null,
            recurrenceRule = null
        )
        val reconciled = resolver.reconcileToolCallWithUserText(
            call = brokenAiCall,
            userClauseText = "هر ۳ روز ساعت ۱۸:۴۵ به مدت ۴۵ دقیقه به علی زنگ بزنم",
            nowUtc = now2Pm,
            tzId = "Asia/Tehran"
        )
        assertEquals(18, reconciled.hour24)
        assertEquals(45, reconciled.minute)
        assertEquals(45, reconciled.estimatedMinutes)
        assertEquals(RecurrenceRule.CUSTOM_DAYS.name, reconciled.recurrenceRule)
        assertEquals(3, reconciled.recurrenceInterval)
        assertNull(resolver.resolve("هر ۳ روز ساعت ۱۸:۴۵").invalidTimeToken)
    }
}
