package com.example.planner

import com.example.core.data.db.DailyPlanSlotEntity
import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.UserPreferences
import com.example.core.time.JalaliCalendar
import java.util.Calendar

data class DailyPlanBuildResult(
    val jalaliDateKey: String,
    val slots: List<DailyPlanSlotEntity>,
    val unscheduledOverflowCount: Int,
    val conflictWarningsFa: List<String>
)

/**
 * ADHD-aware adaptive daily planner:
 * - Never moves fixed appointments without explicit user consent.
 * - Prevents over-scheduling beyond user's maxDailyFocusMinutes.
 * - Inserts gentle breathing/break buffers between focus blocks.
 * - Adapts task order to user's self-reported energy level and remaining hours today.
 */
class AdaptivePlannerEngine {

    fun buildAdaptivePlan(
        tasks: List<TaskEntity>,
        prefs: UserPreferences,
        nowUtc: Long = System.currentTimeMillis()
    ): DailyPlanBuildResult {
        val tz = JalaliCalendar.resolveTimeZone(prefs.timeZoneId)
        val dateKey = JalaliCalendar.fromUtcMillis(nowUtc, prefs.timeZoneId).toKey()
        val todayStart = JalaliCalendar.startOfDayUtcMillis(nowUtc, prefs.timeZoneId)
        val todayEnd = JalaliCalendar.endOfDayUtcMillis(nowUtc, prefs.timeZoneId)

        val calNow = Calendar.getInstance(tz).apply { timeInMillis = nowUtc }
        val currentMinuteOfDay = calNow.get(Calendar.HOUR_OF_DAY) * 60 + calNow.get(Calendar.MINUTE)
        val workStartMin = prefs.workStartHour * 60
        val workEndMin = prefs.workEndHour * 60
        val cursorStartMin = maxOf(workStartMin, ((currentMinuteOfDay + 14) / 15) * 15)

        val activeTasks = tasks.filter { it.status != TaskStatus.DONE.name }

        // 1. Fixed events scheduled for today (locked)
        val fixedToday = activeTasks
            .filter { it.isFixedEvent && it.scheduledAtUtc != null && it.scheduledAtUtc in todayStart..todayEnd }
            .sortedBy { it.scheduledAtUtc }

        val slots = mutableListOf<DailyPlanSlotEntity>()
        val warnings = mutableListOf<String>()
        val occupiedRanges = mutableListOf<IntRange>()

        for (fixed in fixedToday) {
            val c = Calendar.getInstance(tz).apply { timeInMillis = fixed.scheduledAtUtc!! }
            val startMin = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
            val dur = (fixed.estimatedMinutes ?: 45).coerceIn(15, 180)
            val range = startMin until (startMin + dur)
            if (occupiedRanges.any { rangesOverlap(it, range) }) {
                warnings.add("تداخل زمانی در برنامه قطعی «${fixed.title}» مشاهده شد.")
            }
            occupiedRanges.add(range)
            slots.add(
                DailyPlanSlotEntity(
                    jalaliDateKey = dateKey,
                    taskId = fixed.id,
                    title = fixed.title,
                    startMinuteOfDay = startMin,
                    durationMinutes = dur,
                    slotType = "FIXED_EVENT",
                    reasonFa = "قرار یا رویداد ثابت (جابه‌جا نمی‌شود)"
                )
            )
        }

        // 2. Flexible tasks: overdue + today + prioritized backlog
        val fixedIds = fixedToday.map { it.id }.toSet()
        val flexCandidates = activeTasks
            .filter { t -> t.id !in fixedIds }
            .sortedWith(
                compareByDescending<TaskEntity> { isOverdueOrToday(it, todayEnd) }
                    .thenByDescending { energyAffinityScore(it, prefs.currentEnergyLevel) }
                    .thenByDescending { priorityWeight(it.priority) }
                    .thenBy { it.estimatedMinutes ?: 25 }
            )

        var scheduledFocusMinutes = 0
        var overflowCount = 0
        var cursor = cursorStartMin

        for (task in flexCandidates) {
            val taskDur = (task.estimatedMinutes ?: defaultMinutesForEnergy(prefs.currentEnergyLevel)).coerceIn(10, 90)
            if (scheduledFocusMinutes + taskDur > prefs.maxDailyFocusMinutes) {
                overflowCount++
                continue
            }
            val freeStart = findNextFreeSlot(cursor, taskDur, workEndMin, occupiedRanges)
            if (freeStart == null) {
                overflowCount++
                continue
            }
            occupiedRanges.add(freeStart until (freeStart + taskDur))
            scheduledFocusMinutes += taskDur

            val isOverdue = task.scheduledAtUtc != null && task.scheduledAtUtc < nowUtc
            val reason = when {
                isOverdue -> "انتقال هوشمند از کارهای معوقه با تمرکز ملایم"
                prefs.currentEnergyLevel == EnergyLevel.LOW -> "انتخاب‌شده متناسب با انرژی کم برای شروع آسان"
                else -> "چینش متعادل در بازه آزاد امروز"
            }

            slots.add(
                DailyPlanSlotEntity(
                    jalaliDateKey = dateKey,
                    taskId = task.id,
                    title = task.title,
                    startMinuteOfDay = freeStart,
                    durationMinutes = taskDur,
                    slotType = "TASK",
                    isAdaptiveRescheduled = isOverdue,
                    reasonFa = reason
                )
            )

            // Add gentle ADHD break buffer after focus block if space allows
            val breakStart = freeStart + taskDur
            val breakDur = prefs.preferredBreakMinutes
            if (breakStart + breakDur <= workEndMin && occupiedRanges.none { rangesOverlap(it, breakStart until (breakStart + breakDur)) }) {
                occupiedRanges.add(breakStart until (breakStart + breakDur))
                slots.add(
                    DailyPlanSlotEntity(
                        jalaliDateKey = dateKey,
                        taskId = null,
                        title = "استراحت کوتاه و نوشیدن آب",
                        startMinuteOfDay = breakStart,
                        durationMinutes = breakDur,
                        slotType = "BREAK",
                        reasonFa = "جلوگیری از خستگی ذهنی"
                    )
                )
                cursor = breakStart + breakDur
            } else {
                cursor = freeStart + taskDur
            }
        }

        if (cursorStartMin >= workEndMin && overflowCount > 0) {
            warnings.add("ساعت کاری امروز به پایان رسیده؛ کارهای باقی‌مانده با آرامش برای فردا آماده هستند.")
        } else if (overflowCount > 0 && findNextFreeSlot(cursorStartMin, 15, workEndMin, occupiedRanges) == null) {
            warnings.add("ظرفیت ساعات کاری امروز تکمیل است؛ کارهای باقی‌مانده با آرامش برای فردا آماده هستند.")
        }

        return DailyPlanBuildResult(
            jalaliDateKey = dateKey,
            slots = slots.sortedBy { it.startMinuteOfDay },
            unscheduledOverflowCount = overflowCount,
            conflictWarningsFa = warnings
        )
    }

    private fun findNextFreeSlot(
        startMin: Int,
        durationMin: Int,
        endLimitMin: Int,
        occupied: List<IntRange>
    ): Int? {
        var candidate = startMin
        while (candidate + durationMin <= endLimitMin) {
            val candidateRange = candidate until (candidate + durationMin)
            val conflicting = occupied.firstOrNull { rangesOverlap(it, candidateRange) }
            if (conflicting == null) {
                return candidate
            }
            candidate = conflicting.last + 1
        }
        return null
    }

    private fun rangesOverlap(a: IntRange, b: IntRange): Boolean =
        a.first <= b.last && b.first <= a.last

    private fun isOverdueOrToday(task: TaskEntity, todayEnd: Long): Boolean {
        val t = task.scheduledAtUtc ?: task.deadlineUtc ?: return false
        return t <= todayEnd
    }

    private fun priorityWeight(priority: String): Int =
        runCatching { TaskPriority.valueOf(priority).weight }.getOrDefault(2)

    private fun energyAffinityScore(task: TaskEntity, userEnergy: EnergyLevel): Int {
        val taskEnergy = runCatching { EnergyLevel.valueOf(task.energyRequired) }.getOrDefault(EnergyLevel.MEDIUM)
        val est = task.estimatedMinutes ?: 25
        return when (userEnergy) {
            EnergyLevel.LOW -> if (taskEnergy == EnergyLevel.LOW || est <= 20) 3 else 1
            EnergyLevel.MEDIUM -> if (taskEnergy != EnergyLevel.HIGH) 2 else 1
            EnergyLevel.HIGH -> if (taskEnergy == EnergyLevel.HIGH) 3 else 2
        }
    }

    private fun defaultMinutesForEnergy(energy: EnergyLevel): Int = when (energy) {
        EnergyLevel.LOW -> 20
        EnergyLevel.MEDIUM -> 30
        EnergyLevel.HIGH -> 45
    }
}
