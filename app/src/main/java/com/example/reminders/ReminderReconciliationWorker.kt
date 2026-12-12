package com.example.reminders

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar

object ReminderReconciler {

    suspend fun reconcileAll(
        context: Context,
        deliverMissedNotifications: Boolean = true,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        val db = AppDatabase.getInstance(context)
        val prefsRepo = UserPreferencesRepository(context)
        val repo = ZehnYarRepository(db, prefsRepo)
        val scheduler = ReminderScheduler(context)
        val prefs = prefsRepo.getSnapshot()

        val pending = repo.getPendingReminders()
        var reconciledCount = 0

        for (rem in pending) {
            if (!rem.isActive) continue

            val linkedTask = rem.taskId?.let { repo.getTaskById(it) }
            if (linkedTask?.status == TaskStatus.DONE.name) {
                repo.updateReminder(rem.copy(isActive = false, isFired = true))
                scheduler.cancelReminder(rem.id)
                reconciledCount++
                continue
            }

            val rule = runCatching { RecurrenceRule.valueOf(rem.repeatRule) }
                .getOrDefault(RecurrenceRule.NONE)
            val tzId = rem.scheduledTimeZoneId.ifBlank { prefs.timeZoneId }
            val mode = runCatching { ReminderAlertMode.valueOf(rem.alertMode) }
                .getOrDefault(prefs.reminderAlertMode)

            if (rem.triggerAtUtc <= nowMillis - 30_000L) {
                if (rule != RecurrenceRule.NONE) {
                    if (deliverMissedNotifications && !rem.isFired && rem.triggerAtUtc >= nowMillis - 12 * 3_600_000L) {
                        ReminderNotificationPresenter.showReminderNotification(
                            context = context,
                            reminder = rem,
                            linkedTask = linkedTask,
                            prefs = prefs,
                            isCatchUp = true
                        )
                    }
                    var nextUtc = rem.triggerAtUtc
                    var guard = 0
                    while (nextUtc <= nowMillis + 10_000L && guard < 500) {
                        nextUtc = JalaliCalendar.addRecurrenceUtc(
                            baseUtcMillis = nextUtc,
                            ruleName = rule.name,
                            interval = rem.repeatInterval.coerceAtLeast(1),
                            timeZoneId = tzId
                        )
                        guard++
                    }
                    val advanced = rem.copy(triggerAtUtc = nextUtc, isFired = false)
                    repo.updateReminder(advanced)
                    scheduler.scheduleReminder(advanced, mode)
                } else if (rem.triggerAtUtc >= nowMillis - 7L * 86_400_000L) {
                    if (deliverMissedNotifications && !rem.isFired) {
                        val delivered = ReminderNotificationPresenter.showReminderNotification(
                            context = context,
                            reminder = rem,
                            linkedTask = linkedTask,
                            prefs = prefs,
                            isCatchUp = true
                        )
                        if (delivered) {
                            repo.updateReminder(rem.copy(isFired = true, isActive = false))
                        } else {
                            scheduler.scheduleReminder(rem, mode, allowMissedCatchUp = true)
                        }
                    } else if (!rem.isFired) {
                        scheduler.scheduleReminder(rem, mode, allowMissedCatchUp = true)
                    } else {
                        repo.updateReminder(rem.copy(isActive = false))
                    }
                } else {
                    repo.updateReminder(rem.copy(isActive = false))
                    scheduler.cancelReminder(rem.id)
                }
                reconciledCount++
            } else {
                scheduler.scheduleReminder(rem, mode)
                reconciledCount++
            }
        }
        return reconciledCount
    }
}

class ReminderReconciliationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return runCatching {
            ReminderReconciler.reconcileAll(
                context = applicationContext,
                deliverMissedNotifications = true
            )
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }
}
