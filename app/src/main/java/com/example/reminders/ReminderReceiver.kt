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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

class ReminderReceiver : BroadcastReceiver() {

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

        val ownerId = ActiveOwnerResolver.resolveActiveOwnerId(appContext)
        val db = AppDatabase.getInstance(appContext)
        val prefsRepo = UserPreferencesRepository(appContext, ownerId)
        val firestoreSync = if (ownerId.isNotBlank()) FirestoreSyncRepository.createIfAvailable(appContext) else null
        val repo = ZehnYarRepository(db, prefsRepo, firestoreSync, ownerId, appContext)
        val scheduler = ReminderScheduler(appContext)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val lock = reminderLocks.computeIfAbsent(reminderId) { Mutex() }
                lock.withLock {
                    val reminder = repo.getReminderById(reminderId) ?: run {
                        scheduler.cancelReminder(reminderId)
                        return@withLock
                    }
                    val prefs = prefsRepo.getSnapshot()

                    when (intent.action) {
                        ReminderConstants.ACTION_DISMISS -> {
                            dismissNotification(appContext, reminderId.toInt())
                            ReminderAlarmBus.emitDismissed(reminderId)
                        }

                        ReminderConstants.ACTION_SNOOZE -> {
                            val snoozeMins = intent.getIntExtra(ReminderConstants.EXTRA_SNOOZE_MINUTES, 10)
                                .coerceIn(1, 240)
                            val snoozedUtc = System.currentTimeMillis() + snoozeMins * 60_000L
                            val updated = reminder.copy(
                                triggerAtUtc = snoozedUtc,
                                baseTriggerAtUtc = reminder.effectiveBaseTriggerAtUtc(),
                                snoozeCount = reminder.snoozeCount + 1,
                                isFired = false,
                                isActive = true
                            )
                            scheduler.cancelReminder(reminder.id)
                            repo.updateReminder(updated)
                            val mode = runCatching { ReminderAlertMode.valueOf(updated.alertMode) }
                                .getOrDefault(prefs.reminderAlertMode)
                            scheduler.scheduleReminder(updated, mode)
                            dismissNotification(appContext, reminderId.toInt())
                            ReminderAlarmBus.emitDismissed(reminderId)
                        }

                        ReminderConstants.ACTION_COMPLETE -> {
                            repo.updateReminder(reminder.copy(isActive = false, isFired = true))
                            scheduler.cancelReminder(reminder.id)
                            reminder.taskId?.let { tId ->
                                val outcome = repo.completeTaskByIdDetailed(tId)
                                outcome?.canceledReminderIds?.forEach { scheduler.cancelReminder(it) }
                                outcome?.createdReminders?.forEach { nextRem ->
                                    val mode = runCatching { ReminderAlertMode.valueOf(nextRem.alertMode) }
                                        .getOrDefault(prefs.reminderAlertMode)
                                    scheduler.scheduleReminder(nextRem, mode)
                                }
                            }
                            dismissNotification(appContext, reminderId.toInt())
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

                            // Guard against rapid duplicate broadcasts (<15s) for reminders
                            val now = System.currentTimeMillis()
                            val lastFiredAt = recentTriggerTimestamps[reminderId]
                            if (lastFiredAt != null && now - lastFiredAt < 15_000L) {
                                return@withLock
                            }

                            val linkedTask = reminder.taskId?.let { repo.getTaskById(it) }
                            if (linkedTask?.status == TaskStatus.DONE.name) {
                                repo.updateReminder(reminder.copy(isActive = false, isFired = true))
                                scheduler.cancelReminder(reminder.id)
                                return@withLock
                            }

                            val tzId = reminder.scheduledTimeZoneId.ifBlank { prefs.timeZoneId }
                            val isUrgentOrImportant = reminder.isImportant ||
                                reminder.priority == TaskPriority.URGENT.name ||
                                reminder.priority == TaskPriority.HIGH.name

                            if (prefs.quietHoursEnabled &&
                                !isUrgentOrImportant &&
                                isInQuietHours(tzId, prefs.quietHoursStart, prefs.quietHoursEnd)
                            ) {
                                val deferredUtc = now + 60 * 60_000L
                                val deferred = reminder.copy(
                                    triggerAtUtc = deferredUtc,
                                    baseTriggerAtUtc = reminder.effectiveBaseTriggerAtUtc()
                                )
                                repo.updateReminder(deferred)
                                val mode = runCatching { ReminderAlertMode.valueOf(deferred.alertMode) }
                                    .getOrDefault(prefs.reminderAlertMode)
                                scheduler.scheduleReminder(deferred, mode)
                                return@withLock
                            }

                            recentTriggerTimestamps[reminderId] = now
                            val delivered = ReminderNotificationPresenter.showReminderNotification(
                                context = appContext,
                                reminder = reminder,
                                linkedTask = linkedTask,
                                prefs = prefs
                            )

                            if (repeatRule != RecurrenceRule.NONE) {
                                var nextUtc = JalaliCalendar.addRecurrenceUtc(
                                    baseUtcMillis = reminder.effectiveBaseTriggerAtUtc(),
                                    ruleName = repeatRule.name,
                                    interval = reminder.repeatInterval.coerceAtLeast(1),
                                    timeZoneId = tzId
                                )
                                var guard = 0
                                while (nextUtc <= now + 10_000L && guard < 500) {
                                    nextUtc = JalaliCalendar.addRecurrenceUtc(
                                        baseUtcMillis = nextUtc,
                                        ruleName = repeatRule.name,
                                        interval = reminder.repeatInterval.coerceAtLeast(1),
                                        timeZoneId = tzId
                                    )
                                    guard++
                                }
                                val next = reminder.copy(
                                    triggerAtUtc = nextUtc,
                                    baseTriggerAtUtc = nextUtc,
                                    isFired = false
                                )
                                repo.updateReminder(next)
                                val mode = runCatching { ReminderAlertMode.valueOf(next.alertMode) }
                                    .getOrDefault(prefs.reminderAlertMode)
                                scheduler.scheduleReminder(next, mode)
                            } else if (delivered) {
                                repo.updateReminder(reminder.copy(isFired = true, isActive = false))
                            }

                            ReminderAlarmBus.emitTriggered(reminder.id)
                        }
                    }
                }
            } finally {
                runCatching {
                    if (cpuWakeLock?.isHeld == true) cpuWakeLock.release()
                }
                pendingResult?.finish()
            }
        }
    }

    private fun isInQuietHours(tzId: String, quietStart: Int, quietEnd: Int): Boolean {
        val cal = Calendar.getInstance(JalaliCalendar.resolveTimeZone(tzId))
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        return if (quietStart > quietEnd) {
            hour >= quietStart || hour < quietEnd
        } else {
            hour in quietStart until quietEnd
        }
    }

    private fun dismissNotification(context: Context, id: Int) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(id)
    }

    private companion object {
        private val reminderLocks = ConcurrentHashMap<Long, Mutex>()
        private val recentTriggerTimestamps = ConcurrentHashMap<Long, Long>()
    }
}
