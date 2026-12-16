package com.example.core.ai.agent

import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.planner.DailyPlanBuildResult
import com.example.reminders.ReminderScheduler

class SchedulingAgent(
    private val repo: ZehnYarRepository,
    private val plannerEngine: AdaptivePlannerEngine
) {
    fun computeScheduledAtUtc(
        step: PlannedTaskStep,
        prefs: UserPreferences,
        nowUtc: Long = System.currentTimeMillis()
    ): Long? {
        val day = step.dayOffset
        val hour = step.hour24
        if (day == null && hour == null) return null

        val effectiveDay = day ?: 0
        val effectiveHour = (hour ?: prefs.workStartHour.coerceIn(7, 11)).coerceIn(0, 23)
        val effectiveMin = (step.minute ?: 0).coerceIn(0, 59)

        return JalaliCalendar.combineDayOffsetAndTime(
            baseUtcMillis = nowUtc,
            dayOffset = effectiveDay,
            hour24 = effectiveHour,
            minute = effectiveMin,
            timeZoneId = prefs.timeZoneId
        )
    }

    suspend fun refreshTodayAdaptivePlan(
        prefs: UserPreferences,
        nowUtc: Long = System.currentTimeMillis()
    ): DailyPlanBuildResult = repo.rebuildTodayAdaptivePlan(
        plannerEngine = plannerEngine,
        nowUtc = nowUtc,
        overridePrefs = prefs
    )
}

class ReminderAgent(
    private val repo: ZehnYarRepository,
    private val reminderScheduler: ReminderScheduler
) {
    suspend fun scheduleForTaskIfTimed(
        task: TaskEntity,
        triggerAtUtc: Long?,
        hasExplicitClockHour: Boolean,
        prefs: UserPreferences,
        nowUtc: Long = System.currentTimeMillis()
    ): Long? {
        if (!hasExplicitClockHour || triggerAtUtc == null || triggerAtUtc <= nowUtc + 30_000L) {
            return null
        }
        val leadMs = prefs.reminderLeadMinutes.coerceIn(0, 120) * 60_000L
        val candidate = triggerAtUtc - leadMs
        val effectiveTrigger = if (candidate > nowUtc + 45_000L) candidate else triggerAtUtc

        val reminder = ReminderEntity(
            taskId = task.id,
            title = "یادآوری: ${task.title}",
            message = task.nextStepHint.ifBlank {
                task.description.take(120).ifBlank {
                    prefs.customReminderMessage.ifBlank { "وقت انجام «${task.title}» رسیده است." }
                }
            },
            triggerAtUtc = effectiveTrigger,
            repeatRule = RecurrenceRule.NONE.name,
            repeatInterval = 1,
            priority = task.priority,
            alertMode = prefs.reminderAlertMode.name,
            offsetMinutesBeforeTask = prefs.reminderLeadMinutes.coerceIn(0, 120),
            scheduledTimeZoneId = prefs.timeZoneId,
            isImportant = task.priority == "URGENT" || task.priority == "HIGH",
            isActive = true,
            isFired = false
        )
        val newId = repo.createReminder(reminder)
        reminderScheduler.ensureNotificationChannel(prefs.reminderAlertMode)
        repo.getReminderById(newId)?.let { saved ->
            val schedOutcome = reminderScheduler.scheduleReminder(saved, prefs.reminderAlertMode)
            repo.updateReminderSchedulingStatus(
                reminderId = newId,
                state = schedOutcome.stateCode,
                scheduledAtUtc = schedOutcome.scheduledForUtc,
                error = schedOutcome.errorMessageFa
            )
        }
        return newId
    }
}
