package com.example

import com.example.core.ai.AiJsonParser
import com.example.core.ai.OfflinePersianNlpEngine
import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.prefs.UserPreferences
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZehnYarDomainTest {

    @Test
    fun `jalali conversion roundtrip is accurate`() {
        val (jy, jm, jd) = JalaliCalendar.gregorianToJalali(2025, 3, 21)
        assertEquals(Triple(1404, 1, 1), Triple(jy, jm, jd))
        val (gy, gm, gd) = JalaliCalendar.jalaliToGregorian(1404, 1, 1)
        assertEquals(Triple(2025, 3, 21), Triple(gy, gm, gd))
    }

    @Test
    fun `persian digit conversion handles mixed text`() {
        assertEquals("ساعت ۱۰:۳۰", JalaliCalendar.toPersianDigits("ساعت 10:30"))
        assertEquals("1405-09-20", JalaliCalendar.toEnglishDigits("۱۴۰۵-۰۹-۲۰"))
    }

    @Test
    fun `offline persian nlp splits multi-task compound sentence`() {
        val nlp = OfflinePersianNlpEngine()
        val reply = nlp.parseUtterance(
            "فردا صبح باید برم دکتر، بعدش هم به علی زنگ بزنم. راستی یادم بنداز قبض اینترنت رو هم پرداخت کنم."
        )
        assertTrue(reply.toolCalls.size >= 3)
        val first = reply.toolCalls[0]
        assertEquals("create_task", first.toolName)
        assertEquals(1, first.dayOffset)
        assertEquals(9, first.hour24)
        assertTrue(reply.toolCalls.any { it.toolName == "create_reminder" })
    }

    @Test
    fun `offline persian nlp does not guess missing duration`() {
        val nlp = OfflinePersianNlpEngine()
        val reply = nlp.parseUtterance("فردا ساعت ۱۰ جلسه دارم، قبلش باید گزارش رو آماده کنم. یادم بنداز ساعت ۸ شروعش کنم")
        assertTrue(reply.toolCalls.isNotEmpty())
        assertTrue(reply.toolCalls.all { it.estimatedMinutes == null })
    }

    @Test
    fun `adaptive planner locks fixed events and respects focus budget`() {
        val planner = AdaptivePlannerEngine()
        val prefs = UserPreferences(
            timeZoneId = "UTC",
            workStartHour = 8,
            workEndHour = 20,
            maxDailyFocusMinutes = 60,
            preferredBreakMinutes = 15,
            currentEnergyLevel = EnergyLevel.LOW
        )
        val baseMorningUtc = JalaliCalendar.combineDayOffsetAndTime(
            baseUtcMillis = 1_765_350_000_000L, // fixed reference
            dayOffset = 0,
            hour24 = 7,
            minute = 0,
            timeZoneId = "UTC"
        )
        val fixedMeetingTime = JalaliCalendar.combineDayOffsetAndTime(
            baseUtcMillis = baseMorningUtc,
            dayOffset = 0,
            hour24 = 10,
            minute = 0,
            timeZoneId = "UTC"
        )
        val tasks = listOf(
            TaskEntity(
                id = 1,
                title = "جلسه مهم",
                isFixedEvent = true,
                scheduledAtUtc = fixedMeetingTime,
                estimatedMinutes = 45,
                priority = TaskPriority.HIGH.name
            ),
            TaskEntity(
                id = 2,
                title = "کار سبک",
                estimatedMinutes = 30,
                energyRequired = EnergyLevel.LOW.name
            ),
            TaskEntity(
                id = 3,
                title = "کار سنگین",
                estimatedMinutes = 50,
                energyRequired = EnergyLevel.HIGH.name
            )
        )

        val result = planner.buildAdaptivePlan(tasks, prefs, nowUtc = baseMorningUtc)
        val fixedSlot = result.slots.first { it.taskId == 1L }
        assertEquals("FIXED_EVENT", fixedSlot.slotType)
        assertEquals(10 * 60, fixedSlot.startMinuteOfDay)
        // Only 1 flexible task fits in 60-min budget alongside 30m + 50m
        assertEquals(1, result.unscheduledOverflowCount)
        assertTrue(result.slots.any { it.slotType == "BREAK" })
    }
}
