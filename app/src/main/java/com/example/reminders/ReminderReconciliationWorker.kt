package com.example.reminders

import android.content.Context
import android.util.Log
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
import kotlinx.coroutines.sync.withLock

data class ReconcileOutcome(
    val reconciledCount: Int,
    val failedSchedulingCount: Int
)

object ReminderReconciler {

    private const val TAG = "ReminderReconciler"

    suspend fun reconcileAll(
        context: Context,
        deliverMissedNotifications: Boolean = true,
        nowMillis: Long = System.currentTimeMillis(),
        targetOwnerId: String? = null,
        enableCloudSync: Boolean = true
    ): Int = reconcileAllDetailed(
        context = context,
        deliverMissedNotifications = deliverMissedNotifications,
        nowMillis = nowMillis,
        targetOwnerId = targetOwnerId,
        enableCloudSync = enableCloudSync
    ).reconciledCount

    suspend fun reconcileAllDetailed(
        context: Context,
        deliverMissedNotifications: Boolean = true,
        nowMillis: Long = System.currentTimeMillis(),
        targetOwnerId: String? = null,
        enableCloudSync: Boolean = true
    ): ReconcileOutcome {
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

        // Ensure alarms and tray notifications belonging to inactive accounts are canceled (FIX-01)
        repo.getAllRemindersForOtherOwners().forEach { other ->
            scheduler.cancelReminder(other.id)
        }

        val deliveryLogDao = db.notificationDeliveryLogDao()
        val hourWindowStart = nowMillis - 3_600_000L
        deliveryLogDao.pruneOlderThan(hourWindowStart)
        var deliveredInHourCount = deliveryLogDao.countDeliveredSince(ownerId, hourWindowStart)

        val pending = repo.getPendingReminders().sortedBy { it.triggerAtUtc }
        var reconciledCount = 0
        var failedSchedulingCount = 0
        val hourlyCap = prefs.maxRemindersPerHour.coerceIn(1, 5)

        for (candidate in pending) {
            ReminderLockRegistry.mutexFor(candidate.id).withLock {
                val rem = repo.getReminderById(candidate.id) ?: return@withLock
                if (!rem.isActive) return@withLock

                val linkedTask = rem.taskId?.let { repo.getTaskById(it) }
                if (linkedTask?.status == TaskStatus.DONE.name) {
                    repo.updateReminder(
                        rem.copy(
                            isActive = false,
                            isFired = true,
                            isSnoozed = false,
                            disabledByTaskCompletion = true
                        )
                    )
                    scheduler.cancelReminder(rem.id)
                    reconciledCount++
                    return@withLock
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
                    val quietNow = !rem.isTestReminder && prefs.quietHoursEnabled &&
                        ReminderQuietHoursPolicy.isInQuietHours(nowMillis, tzId, prefs.quietHoursStart, prefs.quietHoursEnd)
                    val allowedByQuiet = !quietNow || isUrgentOrImportant
                    val allowedByRateCap = rem.isTestReminder ||
                        deliveredInHourCount < hourlyCap ||
                        rem.priority == TaskPriority.URGENT.name

                    if (rule != RecurrenceRule.NONE) {
                        val safeInterval = rem.repeatInterval.coerceAtLeast(1)
                        val preservedBase = rem.effectiveBaseTriggerAtUtc()
                        val inCatchUpWindow = rem.triggerAtUtc >= nowMillis - 12 * 3_600_000L

                        if (deliverMissedNotifications && !rem.isFired && inCatchUpWindow) {
                            if (!allowedByQuiet) {
                                val deferredUtc = ReminderQuietHoursPolicy.nextAllowedTimeUtc(
                                    nowMillis = nowMillis,
                                    tzId = tzId,
                                    quietStart = prefs.quietHoursStart,
                                    quietEnd = prefs.quietHoursEnd
                                )
                                val deferred = rem.copy(
                                    triggerAtUtc = deferredUtc,
                                    baseTriggerAtUtc = preservedBase,
                                    isSnoozed = true,
                                    isFired = false
                                )
                                val schedOutcome = scheduler.scheduleReminder(deferred, mode)
                                repo.updateReminder(
                                    deferred.copy(
                                        schedulingState = schedOutcome.stateCode,
                                        lastScheduledAtUtc = schedOutcome.scheduledForUtc,
                                        lastScheduleError = schedOutcome.errorMessageFa
                                    )
                                )
                                reconciledCount++
                                return@withLock
                            }

                            if (!allowedByRateCap) {
                                val deferred = rem.copy(
                                    triggerAtUtc = nowMillis + 60 * 60_000L,
                                    baseTriggerAtUtc = preservedBase,
                                    isSnoozed = true,
                                    isFired = false
                                )
                                val schedOutcome = scheduler.scheduleReminder(deferred, mode)
                                repo.updateReminder(
                                    deferred.copy(
                                        schedulingState = schedOutcome.stateCode,
                                        lastScheduledAtUtc = schedOutcome.scheduledForUtc,
                                        lastScheduleError = schedOutcome.errorMessageFa
                                    )
                                )
                                reconciledCount++
                                return@withLock
                            }

                            val notifOutcome = ReminderNotificationPresenter.showReminderNotificationDetailed(
                                context = context,
                                reminder = rem,
                                linkedTask = linkedTask,
                                prefs = prefs,
                                isCatchUp = true,
                                allowFullScreenIntent = !rem.isTestReminder,
                                allowFullScreenIntentForTest = rem.isTestReminder
                            )
                            val delivered = notifOutcome.delivered

                            prefsRepo.recordReminderDeliveryTelemetry(
                                triggeredAtUtc = nowMillis,
                                notificationRequestedAtUtc = nowMillis,
                                channelId = notifOutcome.channelId,
                                skipReasonFa = notifOutcome.skipReasonFa,
                                fsiUsed = notifOutcome.usedFullScreenIntent,
                                fsiDeniedReason = notifOutcome.fsiDeniedReason
                            )

                            ReminderAlarmBus.emitTriggered(rem.id)

                            if (delivered) {
                                if (!rem.isTestReminder) {
                                    deliveryLogDao.insertLog(ownerId, rem.id, nowMillis)
                                    deliveredInHourCount++
                                }
                            } else {
                                // Notifications are currently blocked by system permission/channel; retain catch-up in DB
                                // while ensuring the next future cadence alarm is armed in AlarmManager.
                                val futureWake = if (rem.isSnoozed && preservedBase > nowMillis + 10_000L) {
                                    preservedBase
                                } else {
                                    JalaliCalendar.advanceRecurrenceToFutureUtc(
                                        baseUtcMillis = preservedBase,
                                        ruleName = rule.name,
                                        interval = safeInterval,
                                        afterUtcMillis = nowMillis + 10_000L,
                                        timeZoneId = tzId
                                    )
                                }
                                scheduler.scheduleReminder(rem.copy(triggerAtUtc = futureWake), mode)
                                reconciledCount++
                                return@withLock
                            }
                        }

                        val nextUtc = if (rem.isSnoozed && preservedBase > nowMillis + 10_000L) {
                            preservedBase
                        } else {
                            JalaliCalendar.advanceRecurrenceToFutureUtc(
                                baseUtcMillis = preservedBase,
                                ruleName = rule.name,
                                interval = safeInterval,
                                afterUtcMillis = nowMillis + 10_000L,
                                timeZoneId = tzId
                            )
                        }
                        val advanced = rem.copy(
                            triggerAtUtc = nextUtc,
                            baseTriggerAtUtc = nextUtc,
                            isSnoozed = false,
                            isFired = false
                        )
                        val schedOutcome = scheduler.scheduleReminder(advanced, mode)
                        repo.updateReminder(
                            advanced.copy(
                                schedulingState = schedOutcome.stateCode,
                                lastScheduledAtUtc = schedOutcome.scheduledForUtc,
                                lastScheduleError = schedOutcome.errorMessageFa
                            )
                        )
                    } else if (rem.triggerAtUtc >= nowMillis - 7L * 86_400_000L) {
                        if (deliverMissedNotifications && !rem.isFired) {
                            if (allowedByQuiet && allowedByRateCap) {
                                val notifOutcome = ReminderNotificationPresenter.showReminderNotificationDetailed(
                                    context = context,
                                    reminder = rem,
                                    linkedTask = linkedTask,
                                    prefs = prefs,
                                    isCatchUp = true,
                                    allowFullScreenIntent = !rem.isTestReminder,
                                    allowFullScreenIntentForTest = rem.isTestReminder
                                )
                                val delivered = notifOutcome.delivered
                                prefsRepo.recordReminderDeliveryTelemetry(
                                    triggeredAtUtc = nowMillis,
                                    notificationRequestedAtUtc = nowMillis,
                                    channelId = notifOutcome.channelId,
                                    skipReasonFa = notifOutcome.skipReasonFa,
                                    fsiUsed = notifOutcome.usedFullScreenIntent,
                                    fsiDeniedReason = notifOutcome.fsiDeniedReason
                                )
                                ReminderAlarmBus.emitTriggered(rem.id)
                                if (delivered || rem.isTestReminder) {
                                    if (delivered && !rem.isTestReminder) {
                                        deliveryLogDao.insertLog(ownerId, rem.id, nowMillis)
                                        deliveredInHourCount++
                                    }
                                    repo.updateReminder(
                                        rem.copy(
                                            isFired = true,
                                            isActive = false,
                                            isSnoozed = false
                                        )
                                    )
                                } else {
                                    scheduler.scheduleReminder(rem, mode, allowMissedCatchUp = true)
                                }
                            } else {
                                val deferredUtc = if (!allowedByQuiet) {
                                    ReminderQuietHoursPolicy.nextAllowedTimeUtc(
                                        nowMillis = nowMillis,
                                        tzId = tzId,
                                        quietStart = prefs.quietHoursStart,
                                        quietEnd = prefs.quietHoursEnd
                                    )
                                } else {
                                    nowMillis + 60 * 60_000L
                                }
                                val deferred = rem.copy(
                                    triggerAtUtc = deferredUtc,
                                    baseTriggerAtUtc = rem.effectiveBaseTriggerAtUtc(),
                                    isSnoozed = true
                                )
                                val schedOutcome = scheduler.scheduleReminder(deferred, mode)
                                repo.updateReminder(
                                    deferred.copy(
                                        schedulingState = schedOutcome.stateCode,
                                        lastScheduledAtUtc = schedOutcome.scheduledForUtc,
                                        lastScheduleError = schedOutcome.errorMessageFa
                                    )
                                )
                            }
                        } else if (!rem.isFired) {
                            scheduler.scheduleReminder(rem, mode, allowMissedCatchUp = true)
                        } else {
                            repo.updateReminder(rem.copy(isActive = false))
                        }
                    } else {
                        repo.updateReminder(rem.copy(isActive = false, isSnoozed = false))
                        scheduler.cancelReminder(rem.id)
                    }
                    reconciledCount++
                } else {
                    val schedOutcome = scheduler.scheduleReminder(rem, mode)
                    if (schedOutcome.stateCode == "FAILED") {
                        failedSchedulingCount++
                        Log.w(TAG, "Reminder schedule retry failed id=${rem.id}")
                    }
                    if (!schedOutcome.isExact || schedOutcome.securityExceptionOccurred || schedOutcome.stateCode == "FAILED") {
                        prefsRepo.recordReminderSchedulingTelemetry(
                            scheduledAtUtc = nowMillis,
                            isExact = schedOutcome.isExact,
                            errorFa = schedOutcome.errorMessageFa
                        )
                    }
                    repo.updateReminderSchedulingStatus(
                        reminderId = rem.id,
                        state = schedOutcome.stateCode,
                        scheduledAtUtc = schedOutcome.scheduledForUtc,
                        error = schedOutcome.errorMessageFa
                    )
                    reconciledCount++
                }
            }
        }
        val persistedFailed = repo.countFailedActiveReminders()
        val totalFailed = maxOf(failedSchedulingCount, persistedFailed)
        return ReconcileOutcome(
            reconciledCount = reconciledCount,
            failedSchedulingCount = totalFailed
        )
    }
}

class ReminderReconciliationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return runCatching {
            val outcome = ReminderReconciler.reconcileAllDetailed(
                context = applicationContext,
                deliverMissedNotifications = true
            )
            if (outcome.failedSchedulingCount > 0) {
                Log.w("ReminderReconcileWorker", "Retrying work due to ${outcome.failedSchedulingCount} FAILED reminder schedules")
                Result.retry()
            } else {
                Result.success()
            }
        }.getOrElse { err ->
            Log.e("ReminderReconcileWorker", "Reconciliation worker error: ${err.javaClass.simpleName}")
            Result.retry()
        }
    }
}
