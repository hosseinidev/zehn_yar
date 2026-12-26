package com.example.reminders

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

class ReminderReceiver : BroadcastReceiver() {

    internal suspend fun executeTriggerThroughReceiver(
        context: Context,
        intent: Intent
    ): NotificationDispatchOutcome? {
        val reminderId = intent.getLongExtra(ReminderConstants.EXTRA_REMINDER_ID, -1L)
        if (reminderId <= 0L) return null
        val waiter = CompletableDeferred<NotificationDispatchOutcome?>()
        dispatchWaiters[reminderId] = waiter
        return try {
            onReceive(context, intent)
            withTimeoutOrNull(10_000L) { waiter.await() }
        } finally {
            dispatchWaiters.remove(reminderId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getLongExtra(ReminderConstants.EXTRA_REMINDER_ID, -1L)
        if (reminderId <= 0L) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val cpuWakeLock = runCatching {
            powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "zehnyar:reminder_cpu")?.apply {
                setReferenceCounted(false)
                acquire(20_000L)
            }
        }.getOrNull()

        val ownerId = intent.getStringExtra(ReminderConstants.EXTRA_OWNER_ID)
            ?.takeIf { it.isNotBlank() }
            ?: ActiveOwnerResolver.resolveActiveOwnerId(appContext)
        val db = AppDatabase.getInstance(appContext)
        val prefsRepo = UserPreferencesRepository(appContext, ownerId)
        val firestoreSync = if (ownerId.isNotBlank()) FirestoreSyncRepository.createIfAvailable(appContext) else null
        val repo = ZehnYarRepository(db, prefsRepo, firestoreSync, ownerId, appContext)
        val scheduler = ReminderScheduler(appContext)

        CoroutineScope(Dispatchers.IO).launch {
            var dispatchedOutcome: NotificationDispatchOutcome? = null
            try {
                ReminderLockRegistry.mutexFor(reminderId).withLock {
                    val reminder = repo.getReminderById(reminderId) ?: run {
                        scheduler.cancelReminder(reminderId)
                        return@withLock
                    }
                    val prefs = prefsRepo.getSnapshot()

                    when (intent.action) {
                        ReminderConstants.ACTION_DISMISS -> {
                            dismissNotification(appContext, ReminderConstants.notificationIdFor(reminderId))
                            ReminderAlarmBus.emitDismissed(reminderId)
                        }

                        ReminderConstants.ACTION_SNOOZE -> {
                            recentTriggerTimestamps.remove(reminderId)
                            val snoozeMins = intent.getIntExtra(ReminderConstants.EXTRA_SNOOZE_MINUTES, 10)
                                .coerceIn(1, 240)
                            val snoozedUtc = System.currentTimeMillis() + snoozeMins * 60_000L
                            val updated = reminder.copy(
                                triggerAtUtc = snoozedUtc,
                                baseTriggerAtUtc = reminder.effectiveBaseTriggerAtUtc(),
                                snoozeCount = reminder.snoozeCount + 1,
                                isSnoozed = true,
                                isFired = false,
                                isActive = true
                            )
                            scheduler.cancelReminder(reminder.id)
                            val mode = runCatching { ReminderAlertMode.valueOf(updated.alertMode) }
                                .getOrDefault(prefs.reminderAlertMode)
                            val schedOutcome = scheduler.scheduleReminder(updated, mode)
                            repo.updateReminder(
                                updated.copy(
                                    schedulingState = schedOutcome.stateCode,
                                    lastScheduledAtUtc = schedOutcome.scheduledForUtc,
                                    lastScheduleError = schedOutcome.errorMessageFa
                                )
                            )
                            dismissNotification(appContext, ReminderConstants.notificationIdFor(reminderId))
                            ReminderAlarmBus.emitDismissed(reminderId)
                        }

                        ReminderConstants.ACTION_COMPLETE -> {
                            val now = System.currentTimeMillis()
                            val linkedTaskId = reminder.taskId
                            if (linkedTaskId != null) {
                                // Complete the linked task FIRST so active reminders remain eligible in canceledReminderIds
                                // and recurring next-task reminders preserve shouldBeActive = true (FIX-05).
                                val outcome = repo.completeTaskByIdDetailed(linkedTaskId)
                                if (outcome != null) {
                                    val latestRem = repo.getReminderById(reminder.id)
                                    if (latestRem != null && (latestRem.isActive || latestRem.isSnoozed || !latestRem.isFired)) {
                                        repo.updateReminder(
                                            latestRem.copy(
                                                isActive = false,
                                                isFired = true,
                                                isSnoozed = false
                                            )
                                        )
                                    }
                                    scheduler.cancelReminder(reminder.id, ownerId)
                                    outcome.canceledReminderIds.forEach { scheduler.cancelReminder(it, ownerId) }
                                    outcome.createdReminders.forEach { nextRem ->
                                        val mode = runCatching { ReminderAlertMode.valueOf(nextRem.alertMode) }
                                            .getOrDefault(prefs.reminderAlertMode)
                                        val schedOutcome = scheduler.scheduleReminder(nextRem, mode)
                                        repo.updateReminderSchedulingStatus(
                                            reminderId = nextRem.id,
                                            state = schedOutcome.stateCode,
                                            scheduledAtUtc = schedOutcome.scheduledForUtc,
                                            error = schedOutcome.errorMessageFa
                                        )
                                    }
                                }
                            } else {
                                // Standalone reminder (FIX-06): if recurring, advance to next occurrence; otherwise finalize.
                                val repeatRule = runCatching { RecurrenceRule.valueOf(reminder.repeatRule) }
                                    .getOrDefault(RecurrenceRule.NONE)
                                scheduler.cancelReminder(reminder.id)
                                if (repeatRule != RecurrenceRule.NONE) {
                                    val tzId = reminder.scheduledTimeZoneId.ifBlank { prefs.timeZoneId }
                                    val safeInterval = reminder.repeatInterval.coerceAtLeast(1)
                                    val preservedBase = reminder.effectiveBaseTriggerAtUtc()
                                    val nextUtc = if (reminder.isSnoozed && preservedBase > now + 10_000L) {
                                        preservedBase
                                    } else {
                                        val oneStep = JalaliCalendar.addRecurrenceUtc(
                                            baseUtcMillis = preservedBase,
                                            ruleName = repeatRule.name,
                                            interval = safeInterval,
                                            timeZoneId = tzId
                                        )
                                        JalaliCalendar.advanceRecurrenceToFutureUtc(
                                            baseUtcMillis = oneStep,
                                            ruleName = repeatRule.name,
                                            interval = safeInterval,
                                            afterUtcMillis = now + 10_000L,
                                            timeZoneId = tzId
                                        )
                                    }
                                    val nextRem = reminder.copy(
                                        triggerAtUtc = nextUtc,
                                        baseTriggerAtUtc = nextUtc,
                                        isActive = true,
                                        isFired = false,
                                        isSnoozed = false,
                                        disabledByTaskCompletion = false
                                    )
                                    val mode = runCatching { ReminderAlertMode.valueOf(nextRem.alertMode) }
                                        .getOrDefault(prefs.reminderAlertMode)
                                    val schedOutcome = scheduler.scheduleReminder(nextRem, mode)
                                    repo.updateReminder(
                                        nextRem.copy(
                                            schedulingState = schedOutcome.stateCode,
                                            lastScheduledAtUtc = schedOutcome.scheduledForUtc,
                                            lastScheduleError = schedOutcome.errorMessageFa
                                        )
                                    )
                                } else {
                                    repo.updateReminder(
                                        reminder.copy(
                                            isActive = false,
                                            isFired = true,
                                            isSnoozed = false
                                        )
                                    )
                                }
                            }
                            dismissNotification(appContext, ReminderConstants.notificationIdFor(reminderId))
                            ReminderAlarmBus.emitDismissed(reminderId)
                        }

                        ReminderConstants.ACTION_TRIGGER -> {
                            if (!reminder.isActive) return@withLock
                            val repeatRule = runCatching { RecurrenceRule.valueOf(reminder.repeatRule) }
                                .getOrDefault(RecurrenceRule.NONE)

                            // Deduplicate non-recurring reminders that already fired
                            if (repeatRule == RecurrenceRule.NONE && reminder.isFired) {
                                return@withLock
                            }

                            // Guard against rapid duplicate broadcasts (<15s) only after a confirmed notification delivery
                            val now = System.currentTimeMillis()
                            val lastFiredAt = recentTriggerTimestamps[reminderId]
                            if (lastFiredAt != null && now - lastFiredAt < 15_000L) {
                                return@withLock
                            }

                            val linkedTask = reminder.taskId?.let { repo.getTaskById(it) }
                            if (linkedTask?.status == TaskStatus.DONE.name) {
                                repo.updateReminder(
                                    reminder.copy(
                                        isActive = false,
                                        isFired = true,
                                        isSnoozed = false,
                                        disabledByTaskCompletion = true
                                    )
                                )
                                scheduler.cancelReminder(reminder.id)
                                return@withLock
                            }

                            val tzId = reminder.scheduledTimeZoneId.ifBlank { prefs.timeZoneId }
                            val isUrgentOrImportant = reminder.isImportant ||
                                reminder.priority == TaskPriority.URGENT.name ||
                                reminder.priority == TaskPriority.HIGH.name

                            if (!reminder.isTestReminder &&
                                prefs.quietHoursEnabled &&
                                !isUrgentOrImportant &&
                                ReminderQuietHoursPolicy.isInQuietHours(now, tzId, prefs.quietHoursStart, prefs.quietHoursEnd)
                            ) {
                                val deferredUtc = ReminderQuietHoursPolicy.nextAllowedTimeUtc(
                                    nowMillis = now,
                                    tzId = tzId,
                                    quietStart = prefs.quietHoursStart,
                                    quietEnd = prefs.quietHoursEnd
                                )
                                val deferred = reminder.copy(
                                    triggerAtUtc = deferredUtc,
                                    baseTriggerAtUtc = reminder.effectiveBaseTriggerAtUtc(),
                                    isSnoozed = false,
                                    isFired = false
                                )
                                val mode = runCatching { ReminderAlertMode.valueOf(deferred.alertMode) }
                                    .getOrDefault(prefs.reminderAlertMode)
                                val schedOutcome = scheduler.scheduleReminder(deferred, mode)
                                val quietEndLabel = "%02d:00".format(prefs.quietHoursEnd.coerceIn(0, 23)).let {
                                    if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(it) else it
                                }
                                repo.updateReminder(
                                    deferred.copy(
                                        schedulingState = "DEFERRED_QUIET_HOURS",
                                        lastScheduledAtUtc = schedOutcome.scheduledForUtc,
                                        lastScheduleError = schedOutcome.errorMessageFa.ifBlank {
                                            "به دلیل ساعات سکوت تا $quietEndLabel به تعویق افتاد."
                                        }
                                    )
                                )
                                return@withLock
                            }

                            if (!reminder.isTestReminder && !isUrgentOrImportant && prefs.maxRemindersPerHour > 0) {
                                val deliveredInLastHour = db.notificationDeliveryLogDao()
                                    .countDeliveredSince(ownerId, now - 3_600_000L)
                                if (deliveredInLastHour >= prefs.maxRemindersPerHour) {
                                    val deferredUtc = now + 15 * 60_000L
                                    val deferred = reminder.copy(
                                        triggerAtUtc = deferredUtc,
                                        baseTriggerAtUtc = reminder.effectiveBaseTriggerAtUtc(),
                                        isSnoozed = false,
                                        isFired = false
                                    )
                                    val mode = runCatching { ReminderAlertMode.valueOf(deferred.alertMode) }
                                        .getOrDefault(prefs.reminderAlertMode)
                                    val schedOutcome = scheduler.scheduleReminder(deferred, mode)
                                    repo.updateReminder(
                                        deferred.copy(
                                            schedulingState = schedOutcome.stateCode,
                                            lastScheduledAtUtc = schedOutcome.scheduledForUtc,
                                            lastScheduleError = schedOutcome.errorMessageFa
                                        )
                                    )
                                    return@withLock
                                }
                            }

                            val allowTestFsi = if (intent.hasExtra(ReminderConstants.EXTRA_ALLOW_FSI_FOR_TEST)) {
                                intent.getBooleanExtra(ReminderConstants.EXTRA_ALLOW_FSI_FOR_TEST, false)
                            } else {
                                reminder.isTestReminder
                            }
                            val appInForeground = ReminderAlarmBus.isForegroundNow()
                            val notifOutcome = ReminderNotificationPresenter.showReminderNotificationDetailed(
                                context = appContext,
                                reminder = reminder,
                                linkedTask = linkedTask,
                                prefs = prefs,
                                allowFullScreenIntent = !reminder.isTestReminder && !appInForeground,
                                allowFullScreenIntentForTest = allowTestFsi
                            )
                            dispatchedOutcome = notifOutcome
                            val delivered = notifOutcome.delivered

                            // Update dedup guard strictly after delivery succeeded so blocked notifications can recover
                            if (delivered) {
                                recentTriggerTimestamps[reminderId] = now
                                if (!reminder.isTestReminder) {
                                    val deliveryLogDao = db.notificationDeliveryLogDao()
                                    deliveryLogDao.pruneOlderThan(now - 3_600_000L)
                                    deliveryLogDao.insertLog(ownerId, reminder.id, now)
                                }
                                prefsRepo.recordReminderDeliveryTelemetry(
                                    triggeredAtUtc = now,
                                    notificationRequestedAtUtc = now,
                                    channelId = notifOutcome.channelId,
                                    skipReasonFa = notifOutcome.skipReasonFa,
                                    fsiUsed = notifOutcome.usedFullScreenIntent,
                                    fsiDeniedReason = notifOutcome.fsiDeniedReason
                                )
                            } else {
                                prefsRepo.recordReminderDeliveryTelemetry(
                                    triggeredAtUtc = null,
                                    notificationRequestedAtUtc = null,
                                    channelId = notifOutcome.channelId,
                                    skipReasonFa = notifOutcome.skipReasonFa,
                                    fsiUsed = false,
                                    fsiDeniedReason = notifOutcome.fsiDeniedReason
                                )
                            }

                            // Foreground in-app alarm dialog fires when app is visible (or queued for return if no FSI launched)
                            if (appInForeground || !notifOutcome.usedFullScreenIntent) {
                                ReminderAlarmBus.emitTriggered(reminder.id)
                            }

                            val mode = runCatching { ReminderAlertMode.valueOf(reminder.alertMode) }
                                .getOrDefault(prefs.reminderAlertMode)

                            if (repeatRule != RecurrenceRule.NONE) {
                                val preservedBase = reminder.effectiveBaseTriggerAtUtc()
                                val safeInterval = reminder.repeatInterval.coerceAtLeast(1)
                                val nextUtc = if (reminder.isSnoozed && preservedBase > now + 10_000L) {
                                    preservedBase
                                } else {
                                    val oneStep = JalaliCalendar.addRecurrenceUtc(
                                        baseUtcMillis = preservedBase,
                                        ruleName = repeatRule.name,
                                        interval = safeInterval,
                                        timeZoneId = tzId
                                    )
                                    JalaliCalendar.advanceRecurrenceToFutureUtc(
                                        baseUtcMillis = oneStep,
                                        ruleName = repeatRule.name,
                                        interval = safeInterval,
                                        afterUtcMillis = now + 10_000L,
                                        timeZoneId = tzId
                                    )
                                }

                                if (delivered) {
                                    val next = reminder.copy(
                                        triggerAtUtc = nextUtc,
                                        baseTriggerAtUtc = nextUtc,
                                        isSnoozed = false,
                                        isFired = false
                                    )
                                    val schedOutcome = scheduler.scheduleReminder(next, mode)
                                    if (!schedOutcome.isExact || schedOutcome.securityExceptionOccurred || schedOutcome.stateCode == "FAILED") {
                                        prefsRepo.recordReminderSchedulingTelemetry(
                                            scheduledAtUtc = now,
                                            isExact = schedOutcome.isExact,
                                            errorFa = schedOutcome.errorMessageFa
                                        )
                                    }
                                    repo.updateReminder(
                                        next.copy(
                                            schedulingState = schedOutcome.stateCode,
                                            lastScheduledAtUtc = schedOutcome.scheduledForUtc,
                                            lastScheduleError = schedOutcome.errorMessageFa
                                        )
                                    )
                                } else {
                                    // Delivery blocked (permission/channel disabled): preserve missed trigger for reconciler catch-up
                                    // while keeping scheduling metadata aligned with AlarmManager.
                                    val schedOutcome = scheduler.scheduleReminder(reminder.copy(triggerAtUtc = nextUtc), mode)
                                    repo.updateReminderSchedulingStatus(
                                        reminderId = reminder.id,
                                        state = schedOutcome.stateCode,
                                        scheduledAtUtc = schedOutcome.scheduledForUtc,
                                        error = schedOutcome.errorMessageFa
                                    )
                                }
                            } else if (delivered || reminder.isTestReminder) {
                                repo.updateReminder(
                                    reminder.copy(
                                        isFired = true,
                                        isActive = false,
                                        isSnoozed = false
                                    )
                                )
                            }
                        }
                    }
                }
            } finally {
                dispatchWaiters.remove(reminderId)?.complete(dispatchedOutcome)
                runCatching {
                    if (cpuWakeLock?.isHeld == true) cpuWakeLock.release()
                }
                pendingResult?.finish()
            }
        }
    }

    private fun dismissNotification(context: Context, id: Int) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(id)
    }

    private companion object {
        private val recentTriggerTimestamps = ConcurrentHashMap<Long, Long>()
        private val dispatchWaiters = ConcurrentHashMap<Long, CompletableDeferred<NotificationDispatchOutcome?>>()
    }
}
