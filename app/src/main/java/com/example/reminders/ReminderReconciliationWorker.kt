package com.example.reminders

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.remote.FirestoreSyncRepository
import com.example.core.data.repo.ActiveOwnerResolver
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import java.util.Calendar

object ReminderReconciler {

    suspend fun reconcileAll(
        context: Context,
        deliverMissedNotifications: Boolean = true,
        nowMillis: Long = System.currentTimeMillis(),
        targetOwnerId: String? = null,
        enableCloudSync: Boolean = true
    ): Int {
        val ownerId = targetOwnerId ?: ActiveOwnerResolver.resolveActiveOwnerId(context)
        val db = AppDatabase.getInstance(context)
        val prefsRepo = UserPreferencesRepository(context, ownerId)
        val firestoreSync = if (enableCloudSync && ownerId.isNotBlank()) {
            FirestoreSyncRepository.createIfAvailable(context)
        } else {
            null
        }
        val repo = ZehnYarRepository(db, prefsRepo, firestoreSync, ownerId, context)
        val scheduler = ReminderScheduler(context)
        val prefs = prefsRepo.getSnapshot()

        // Ensure alarms belonging to inactive accounts are canceled
        repo.getActiveRemindersForOtherOwners().forEach { other ->
            scheduler.cancelReminder(other.id)
        }

        val pending = repo.getPendingReminders().sortedBy { it.triggerAtUtc }
        var reconciledCount = 0
        var catchUpDeliveredCount = 0
        val hourlyCap = prefs.maxRemindersPerHour.coerceIn(1, 5)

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
                val isUrgentOrImportant = rem.isImportant ||
                    rem.priority == TaskPriority.URGENT.name ||
                    rem.priority == TaskPriority.HIGH.name
                val quietNow = prefs.quietHoursEnabled &&
                    isInQuietHours(nowMillis, tzId, prefs.quietHoursStart, prefs.quietHoursEnd)
                val allowedByQuiet = !quietNow || isUrgentOrImportant
                val allowedByRateCap = catchUpDeliveredCount < hourlyCap || rem.priority == TaskPriority.URGENT.name

                if (rule != RecurrenceRule.NONE) {
                    if (deliverMissedNotifications &&
                        !rem.isFired &&
                        rem.triggerAtUtc >= nowMillis - 12 * 3_600_000L &&
                        allowedByQuiet &&
                        allowedByRateCap
                    ) {
                        val delivered = ReminderNotificationPresenter.showReminderNotification(
                            context = context,
                            reminder = rem,
                            linkedTask = linkedTask,
                            prefs = prefs,
                            isCatchUp = true
                        )
                        if (delivered) catchUpDeliveredCount++
                    }
                    var nextUtc = rem.effectiveBaseTriggerAtUtc()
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
                    val advanced = rem.copy(
                        triggerAtUtc = nextUtc,
                        baseTriggerAtUtc = nextUtc,
                        isFired = false
                    )
                    repo.updateReminder(advanced)
                    scheduler.scheduleReminder(advanced, mode)
                } else if (rem.triggerAtUtc >= nowMillis - 7L * 86_400_000L) {
                    if (deliverMissedNotifications && !rem.isFired) {
                        if (allowedByQuiet && allowedByRateCap) {
                            val delivered = ReminderNotificationPresenter.showReminderNotification(
                                context = context,
                                reminder = rem,
                                linkedTask = linkedTask,
                                prefs = prefs,
                                isCatchUp = true
                            )
                            if (delivered) {
                                catchUpDeliveredCount++
                                repo.updateReminder(rem.copy(isFired = true, isActive = false))
                            } else {
                                scheduler.scheduleReminder(rem, mode, allowMissedCatchUp = true)
                            }
                        } else {
                            // Quiet hours or hourly notification cap active: defer non-urgent catch-up gently
                            val deferred = rem.copy(
                                triggerAtUtc = nowMillis + 60 * 60_000L,
                                baseTriggerAtUtc = rem.effectiveBaseTriggerAtUtc()
                            )
                            repo.updateReminder(deferred)
                            scheduler.scheduleReminder(deferred, mode)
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

    private fun isInQuietHours(nowMillis: Long, tzId: String, quietStart: Int, quietEnd: Int): Boolean {
        val cal = Calendar.getInstance(JalaliCalendar.resolveTimeZone(tzId)).apply {
            timeInMillis = nowMillis
        }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        return if (quietStart > quietEnd) {
            hour >= quietStart || hour < quietEnd
        } else {
            hour in quietStart until quietEnd
        }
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
