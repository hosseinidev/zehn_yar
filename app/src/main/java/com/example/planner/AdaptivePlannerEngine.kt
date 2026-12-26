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
        nowUtc: Long = System.currentTimeMillis(),
        existingSlots: List<DailyPlanSlotEntity> = emptyList()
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

        val existingByTaskId = existingSlots
            .filter { it.jalaliDateKey == dateKey && it.taskId != null }
            .associateBy { it.taskId!! }

        val activeTasks = tasks.filter { it.status != TaskStatus.DONE.name }

        // Keep today's completed tasks visible in the timeline without counting them against remaining focus budget
        val completedTodayTasks = tasks.filter { task ->
            if (task.status != TaskStatus.DONE.name) return@filter false
            val completedInToday = task.completedAtUtc != null && task.completedAtUtc in todayStart..todayEnd
            val scheduledInToday = task.scheduledAtUtc != null && task.scheduledAtUtc in todayStart..todayEnd
            val inExistingToday = task.id in existingByTaskId
            completedInToday || scheduledInToday || inExistingToday
        }

        val slots = mutableListOf<DailyPlanSlotEntity>()
        val warnings = mutableListOf<String>()
        val occupiedRanges = mutableListOf<IntRange>()

        for (doneTask in completedTodayTasks) {
            val prevSlot = existingByTaskId[doneTask.id]
            val startMin = when {
                prevSlot != null -> prevSlot.startMinuteOfDay
                doneTask.scheduledAtUtc != null && doneTask.scheduledAtUtc in todayStart..todayEnd -> {
                    val c = Calendar.getInstance(tz).apply { timeInMillis = doneTask.scheduledAtUtc }
                    c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
                }
                else -> workStartMin
            }
            val dur = prevSlot?.durationMinutes ?: (doneTask.estimatedMinutes ?: 25).coerceIn(10, 180)
            if (!doneTask.isFixedEvent && startMin >= cursorStartMin) {
                occupiedRanges.add(startMin until (startMin + dur))
            }
            slots.add(
                DailyPlanSlotEntity(
                    jalaliDateKey = dateKey,
                    taskId = doneTask.id,
                    title = doneTask.title,
                    startMinuteOfDay = startMin,
                    durationMinutes = dur,
                    slotType = if (doneTask.isFixedEvent) "FIXED_EVENT" else "TASK",
                    isCompleted = true,
                    isAdaptiveRescheduled = prevSlot?.isAdaptiveRescheduled ?: false,
                    reasonFa = "تکمیل‌شده در برنامه امروز"
                )
            )
        }

        // 1. Fixed events scheduled for today ONLY (locked; future-day fixed events stay on future days)
        val overdueFixed = activeTasks.filter {
            it.isFixedEvent && it.scheduledAtUtc != null && it.scheduledAtUtc < todayStart
        }
        if (overdueFixed.isNotEmpty()) {
            val names = overdueFixed.take(3).joinToString("، ") { "«${it.title}»" }
            warnings.add("رویداد ثابت معوقه ($names) نیاز به بررسی یا تعیین زمان جدید دارد.")
        }

        val fixedToday = activeTasks
            .filter { it.isFixedEvent && it.scheduledAtUtc != null && it.scheduledAtUtc in todayStart..todayEnd }
            .sortedBy { it.scheduledAtUtc }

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

        if (workEndMin <= workStartMin) {
            warnings.add("بازه ساعت کاری تنظیم‌شده نامعتبر است؛ لطفاً ساعت پایان را بعد از ساعت شروع قرار بده.")
            val pendingFlexCount = activeTasks.count { t ->
                !t.isFixedEvent && (t.scheduledAtUtc == null || t.scheduledAtUtc <= todayEnd)
            }
            return DailyPlanBuildResult(
                jalaliDateKey = dateKey,
                slots = slots.sortedBy { it.startMinuteOfDay },
                unscheduledOverflowCount = pendingFlexCount,
                conflictWarningsFa = warnings
            )
        }

        // 2. Flexible tasks for today or overdue ONLY (exclude tasks scheduled for future days and future-day fixed events)
        val fixedIds = fixedToday.map { it.id }.toSet()
        val flexCandidates = activeTasks
            .filter { t ->
                if (t.id in fixedIds) return@filter false
                if (t.isFixedEvent) return@filter false
                val sched = t.scheduledAtUtc
                if (sched != null && sched > todayEnd) return@filter false
                true
            }
            .sortedWith(
                compareByDescending<TaskEntity> { existingByTaskId[it.id]?.isAdaptiveRescheduled == true && (existingByTaskId[it.id]?.startMinuteOfDay ?: 0) >= workStartMin }
                    .thenByDescending { isOverdueOrToday(it, todayEnd) }
                    .thenByDescending { energyAffinityScore(it, prefs.currentEnergyLevel) }
                    .thenByDescending { priorityWeight(it.priority) }
                    .thenBy { it.estimatedMinutes ?: 25 }
            )

        var scheduledFocusMinutes = 0
        var overflowCount = 0

        // First place user-preserved / shifted flexible slots that remain valid today without overlaps
        val placedIds = mutableSetOf<Long>()
        for (task in flexCandidates) {
            val prev = existingByTaskId[task.id] ?: continue
            if (prev.slotType != "TASK" && prev.slotType != "FLEXIBLE_BLOCK") continue
            val taskDur = (task.estimatedMinutes ?: prev.durationMinutes).coerceIn(10, 90)
            val preservedStart = when {
                prev.isAdaptiveRescheduled && prev.startMinuteOfDay >= cursorStartMin -> prev.startMinuteOfDay
                task.scheduledAtUtc != null && task.scheduledAtUtc in todayStart..todayEnd -> {
                    val c = Calendar.getInstance(tz).apply { timeInMillis = task.scheduledAtUtc }
                    c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
                }
                else -> prev.startMinuteOfDay
            }
            val minAllowedStart = if (!prev.isAdaptiveRescheduled && task.scheduledAtUtc != null && task.scheduledAtUtc in todayStart..todayEnd) {
                workStartMin
            } else {
                cursorStartMin
            }
            val fitsWindow = preservedStart in minAllowedStart until workEndMin && preservedStart + taskDur <= workEndMin + 60
            val candidateRange = preservedStart until (preservedStart + taskDur)
            val hasConflict = occupiedRanges.any { rangesOverlap(it, candidateRange) }
            if (fitsWindow && !hasConflict && scheduledFocusMinutes + taskDur <= prefs.maxDailyFocusMinutes) {
                occupiedRanges.add(candidateRange)
                scheduledFocusMinutes += taskDur
                placedIds.add(task.id)
                slots.add(
                    DailyPlanSlotEntity(
                        jalaliDateKey = dateKey,
                        taskId = task.id,
                        title = task.title,
                        startMinuteOfDay = preservedStart,
                        durationMinutes = taskDur,
                        slotType = "TASK",
                        isAdaptiveRescheduled = prev.isAdaptiveRescheduled,
                        reasonFa = prev.reasonFa.ifBlank { "چینش متعادل در بازه آزاد امروز" }
                    )
                )
            }
        }

        var cursor = cursorStartMin
        for (task in flexCandidates) {
            if (task.id in placedIds) continue
            val taskDur = (task.estimatedMinutes ?: defaultMinutesForEnergy(prefs.currentEnergyLevel)).coerceIn(10, 90)
            if (scheduledFocusMinutes + taskDur > prefs.maxDailyFocusMinutes) {
                overflowCount++
                continue
            }

            // If task has an explicit future clock time later today, try honoring it first
            val explicitStartToday = task.scheduledAtUtc
                ?.takeIf { it in todayStart..todayEnd }
                ?.let { sched ->
                    val c = Calendar.getInstance(tz).apply { timeInMillis = sched }
                    val minOfDay = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
                    if (minOfDay >= workStartMin && minOfDay + taskDur <= workEndMin + 60 &&
                        occupiedRanges.none { rangesOverlap(it, minOfDay until (minOfDay + taskDur)) }
                    ) minOfDay else null
                }

            val freeStart = explicitStartToday ?: findNextFreeSlot(cursor, taskDur, workEndMin, occupiedRanges)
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
            if (breakDur > 0 && breakStart + breakDur <= workEndMin && occupiedRanges.none { rangesOverlap(it, breakStart until (breakStart + breakDur)) }) {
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
                if (explicitStartToday == null) {
                    cursor = breakStart + breakDur
                }
            } else if (explicitStartToday == null) {
                cursor = freeStart + taskDur
            }
        }

        if (cursorStartMin >= workEndMin && overflowCount > 0) {
            warnings.add("ساعت کاری امروز به پایان رسیده؛ کارهای باقی‌مانده با آرامش برای فردا آماده هستند.")
        } else if (overflowCount > 0 && findNextFreeSlot(cursorStartMin, 15, workEndMin, occupiedRanges) == null) {
            warnings.add("ظرفیت ساعات کاری امروز تکمیل است؛ کارهای باقی‌مانده با آرامش برای فردا آماده هستند.")
        } else if (overflowCount > 0 && scheduledFocusMinutes == 0) {
            warnings.add("مدت‌زمان کارها بیشتر از سقف تمرکز روزانه تنظیم‌شده است؛ سقف روزانه یا مدت کارها را تنظیم کن.")
        } else if (overflowCount > 0) {
            warnings.add("سقف تمرکز روزانه تکمیل شد؛ کارهای اضافه با آرامش برای فردا آماده هستند.")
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

    companion object {
        fun selectTodayFocusCandidates(
            tasks: List<TaskEntity>,
            nowUtc: Long,
            timeZoneId: String,
            prioritizeUrgentFirst: Boolean
        ): List<TaskEntity> {
            val todayEnd = JalaliCalendar.endOfDayUtcMillis(nowUtc, timeZoneId)
            val eligible = tasks.filter { task ->
                if (task.status == TaskStatus.DONE.name) return@filter false
                val sched = task.scheduledAtUtc
                sched == null || sched <= todayEnd
            }
            return eligible.sortedWith(
                compareByDescending<TaskEntity> {
                    val t = it.scheduledAtUtc ?: it.deadlineUtc
                    t != null && t <= todayEnd
                }
                    .thenByDescending {
                        if (prioritizeUrgentFirst) {
                            runCatching { TaskPriority.valueOf(it.priority).weight }.getOrDefault(2)
                        } else {
                            0
                        }
                    }
                    .thenBy { it.scheduledAtUtc ?: Long.MAX_VALUE }
                    .thenBy { it.deadlineUtc ?: Long.MAX_VALUE }
            )
        }

        fun countCompletedToday(
            tasks: List<TaskEntity>,
            nowUtc: Long,
            timeZoneId: String
        ): Int {
            val todayStart = JalaliCalendar.startOfDayUtcMillis(nowUtc, timeZoneId)
            val todayEnd = JalaliCalendar.endOfDayUtcMillis(nowUtc, timeZoneId)
            return tasks.count { task ->
                if (task.status != TaskStatus.DONE.name) return@count false
                val doneAt = task.completedAtUtc ?: return@count false
                doneAt in todayStart..todayEnd
            }
        }
    }
}
