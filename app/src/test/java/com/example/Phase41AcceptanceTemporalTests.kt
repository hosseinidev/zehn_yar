package com.example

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

/**
 * 14 individual standalone Persian temporal acceptance tests (P4.1 — gap #7).
 */
class Phase41AcceptanceTemporalTests {

    private val tz = "Asia/Tehran"

    private fun baseNow2Pm(): Long =
        Calendar.getInstance(TimeZone.getTimeZone(tz)).apply {
            set(2026, Calendar.DECEMBER, 14, 14, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun `01 resolves exact colon time 18_30 with dayOffset 0 when in future`() {
        val resolver = PersianTemporalResolver(clock = ::baseNow2Pm, timeZoneId = tz)
        val res = resolver.resolve("ساعت ۱۸:۳۰ به علی زنگ بزن")
        assertEquals(0, res.dayOffset)
        assertEquals(18, res.hour24)
        assertEquals(30, res.minute)
        assertTrue(res.isExplicitTime)
    }

    @Test
    fun `02 resolves tomorrow morning eight and a quarter to dayOffset 1 and 08_15`() {
        val resolver = PersianTemporalResolver(clock = ::baseNow2Pm, timeZoneId = tz)
        val res = resolver.resolve("فردا ساعت هشت و ربع صبح جلسه")
        assertEquals(1, res.dayOffset)
        assertEquals(8, res.hour24)
        assertEquals(15, res.minute)
    }

    @Test
    fun `03 resolves quarter to nine as 08_45`() {
        val resolver = PersianTemporalResolver(clock = ::baseNow2Pm, timeZoneId = tz)
        val res = resolver.resolve("فردا یک ربع به نه دارو بخور")
        assertEquals(1, res.dayOffset)
        assertEquals(8, res.hour24)
        assertEquals(45, res.minute)
    }

    @Test
    fun `04 resolves ten thirty at night to 22_30`() {
        val resolver = PersianTemporalResolver(clock = ::baseNow2Pm, timeZoneId = tz)
        val res = resolver.resolve("ساعت ده و نیم شب گزارش بفرست")
        assertEquals(22, res.hour24)
        assertEquals(30, res.minute)
    }

    @Test
    fun `05 resolves afternoon period on tomorrow 5 asr to 17_00`() {
        val resolver = PersianTemporalResolver(clock = ::baseNow2Pm, timeZoneId = tz)
        val res = resolver.resolve("فردا ۵ عصر کلاس")
        assertEquals(1, res.dayOffset)
        assertEquals(17, res.hour24)
        assertEquals(0, res.minute)
    }

    @Test
    fun `06 resolves relative offset two hours from now accurately`() {
        val now = baseNow2Pm()
        val resolver = PersianTemporalResolver(clock = { now }, timeZoneId = tz)
        val res = resolver.resolve("دو ساعت دیگه پیگیری")
        assertTrue(res.isRelativeDelta)
        assertEquals(16, res.hour24)
        assertEquals(0, res.minute)
        assertEquals(now + 2 * 3_600_000L, res.resolvedTriggerAtUtc)
    }

    @Test
    fun `07 resolves relative offset half hour from now as 14_30`() {
        val now = baseNow2Pm()
        val resolver = PersianTemporalResolver(clock = { now }, timeZoneId = tz)
        val res = resolver.resolve("نیم ساعت دیگه ایمیل بزن")
        assertTrue(res.isRelativeDelta)
        assertEquals(14, res.hour24)
        assertEquals(30, res.minute)
        assertEquals(now + 30 * 60_000L, res.resolvedTriggerAtUtc)
    }

    @Test
    fun `08 resolves day after tomorrow morning 9 as dayOffset 2 and 09_00`() {
        val resolver = PersianTemporalResolver(clock = ::baseNow2Pm, timeZoneId = tz)
        val res = resolver.resolve("پس‌فردا ۹ صبح آزمایش")
        assertEquals(2, res.dayOffset)
        assertEquals(9, res.hour24)
        assertEquals(0, res.minute)
    }

    @Test
    fun `09 resolves daily recurrence at 07_30`() {
        val resolver = PersianTemporalResolver(clock = ::baseNow2Pm, timeZoneId = tz)
        val res = resolver.resolve("هر روز ساعت ۷:۳۰ ورزش")
        assertEquals(RecurrenceRule.DAILY.name, res.recurrenceRule)
        assertEquals(7, res.hour24)
        assertEquals(30, res.minute)
    }

    @Test
    fun `10 resolves every N days recurrence plus 45-minute duration`() {
        val resolver = PersianTemporalResolver(clock = ::baseNow2Pm, timeZoneId = tz)
        val res = resolver.resolve("هر ۳ روز ساعت ۱۸:۴۵ به مدت ۴۵ دقیقه مطالعه")
        assertEquals(RecurrenceRule.CUSTOM_DAYS.name, res.recurrenceRule)
        assertEquals(3, res.recurrenceInterval)
        assertEquals(18, res.hour24)
        assertEquals(45, res.minute)
        assertEquals(45, res.durationMinutes)
    }

    @Test
    fun `11 classifies bare time 8_15 as pure temporal follow-up without creating task`() {
        val resolver = PersianTemporalResolver(clock = ::baseNow2Pm, timeZoneId = tz)
        assertTrue(resolver.isPureTemporalFollowUp("۸:۱۵"))
        assertFalse(resolver.isPureTemporalFollowUp("ساعت ۸:۱۵ به علی زنگ بزن"))
        val nlpReply = OfflinePersianNlpEngine().parseUtterance("۸:۱۵", baseNow2Pm(), tz)
        assertTrue(nlpReply.toolCalls.isEmpty())
        assertNotNull(nlpReply.followUpQuestionFa)
    }

    @Test
    fun `12 rejects invalid hour 25_00 with explicit invalidTimeToken`() {
        val resolver = PersianTemporalResolver(clock = ::baseNow2Pm, timeZoneId = tz)
        val res = resolver.resolve("ساعت ۲۵:۰۰ یادم بنداز")
        assertEquals("25:00", res.invalidTimeToken)
        assertNotNull(res.clarificationNeededFa)
    }

    @Test
    fun `13 rejects invalid minute 10_75 with explicit invalidTimeToken`() {
        val resolver = PersianTemporalResolver(clock = ::baseNow2Pm, timeZoneId = tz)
        val res = resolver.resolve("فردا ساعت ۱۰:۷۵ یادم بنداز")
        assertEquals("10:75", res.invalidTimeToken)
        assertNotNull(res.clarificationNeededFa)
    }

    @Test
    fun `14 rolls past time today cleanly to tomorrow and keeps task and reminder timestamps aligned`() {
        val now = baseNow2Pm() // 14:00
        val resolver = PersianTemporalResolver(clock = { now }, timeZoneId = tz)
        val (taskUtc, remUtc) = resolver.computeUnifiedScheduleAndReminderUtc(
            dayOffset = null,
            hour24 = 13,
            minute = 0,
            leadMinutes = 15,
            nowUtc = now,
            tzId = tz
        )
        assertNotNull(taskUtc)
        assertNotNull(remUtc)
        assertEquals(13 to 0, JalaliCalendar.getLocalTimeParts(taskUtc!!, tz))
        assertEquals(12 to 45, JalaliCalendar.getLocalTimeParts(remUtc!!, tz))
        assertTrue("Rolled reminder must stay in the future", remUtc > now)
        val todayDay = JalaliCalendar.fromUtcMillis(now, tz).toEpochDay()
        val taskDay = JalaliCalendar.fromUtcMillis(taskUtc, tz).toEpochDay()
        assertEquals(todayDay + 1L, taskDay)
    }
}
