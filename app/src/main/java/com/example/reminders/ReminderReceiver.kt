package com.example.reminders

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Calendar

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

        val db = AppDatabase.getInstance(appContext)
        val prefsRepo = UserPreferencesRepository(appContext)
        val repo = ZehnYarRepository(db, prefsRepo)
        val scheduler = ReminderScheduler(appContext)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val reminder = repo.getReminderById(reminderId) ?: return@launch
                val prefs = prefsRepo.getSnapshot()
                when (intent.action) {
                    ReminderConstants.ACTION_DISMISS -> {
                        dismissNotification(appContext, reminderId.toInt())
                        ReminderAlarmBus.emitDismissed(reminderId)
                    }

                    ReminderConstants.ACTION_SNOOZE -> {
                        val snoozeMins = intent.getIntExtra(ReminderConstants.EXTRA_SNOOZE_MINUTES, 15)
                            .coerceIn(1, 240)
                        val snoozedUtc = System.currentTimeMillis() + snoozeMins * 60_000L
                        val updated = reminder.copy(
                            triggerAtUtc = snoozedUtc,
                            snoozeCount = reminder.snoozeCount + 1,
                            isFired = false,
                            isActive = true
                        )
                        repo.updateReminder(updated)
                        scheduler.scheduleReminder(updated, prefs.reminderAlertMode)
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
                        if (!reminder.isActive) return@launch
                        val tzId = reminder.scheduledTimeZoneId.ifBlank { prefs.timeZoneId }
                        val isUrgentOrImportant = reminder.isImportant ||
                            reminder.priority == TaskPriority.URGENT.name ||
                            reminder.priority == TaskPriority.HIGH.name

                        if (prefs.quietHoursEnabled &&
                            !isUrgentOrImportant &&
                            isInQuietHours(tzId, prefs.quietHoursStart, prefs.quietHoursEnd)
                        ) {
                            val deferredUtc = System.currentTimeMillis() + 60 * 60_000L
                            val deferred = reminder.copy(triggerAtUtc = deferredUtc)
                            repo.updateReminder(deferred)
                            scheduler.scheduleReminder(deferred, prefs.reminderAlertMode)
                            return@launch
                        }

                        val mode = runCatching { ReminderAlertMode.valueOf(reminder.alertMode) }
                            .getOrDefault(prefs.reminderAlertMode)
                        if (mode != ReminderAlertMode.SILENT_BANNER) {
                            wakeScreenBrieflyIfNeeded(powerManager)
                        }

                        showNotification(appContext, reminder, prefs)
                        ReminderAlarmBus.emitTriggered(reminder.id)

                        val repeatRule = runCatching { RecurrenceRule.valueOf(reminder.repeatRule) }
                            .getOrDefault(RecurrenceRule.NONE)
                        if (repeatRule != RecurrenceRule.NONE) {
                            var nextUtc = JalaliCalendar.addRecurrenceUtc(
                                baseUtcMillis = reminder.triggerAtUtc,
                                ruleName = repeatRule.name,
                                interval = reminder.repeatInterval.coerceAtLeast(1),
                                timeZoneId = tzId
                            )
                            val now = System.currentTimeMillis()
                            while (nextUtc <= now + 10_000L) {
                                nextUtc = JalaliCalendar.addRecurrenceUtc(
                                    baseUtcMillis = nextUtc,
                                    ruleName = repeatRule.name,
                                    interval = reminder.repeatInterval.coerceAtLeast(1),
                                    timeZoneId = tzId
                                )
                            }
                            val next = reminder.copy(
                                triggerAtUtc = nextUtc,
                                isFired = false
                            )
                            repo.updateReminder(next)
                            scheduler.scheduleReminder(next, prefs.reminderAlertMode)
                        } else {
                            repo.updateReminder(reminder.copy(isFired = true, isActive = false))
                        }
                    }
                }
            } finally {
                runCatching {
                    if (cpuWakeLock?.isHeld == true) cpuWakeLock.release()
                }
                pendingResult.finish()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun wakeScreenBrieflyIfNeeded(powerManager: PowerManager?) {
        if (powerManager == null || powerManager.isInteractive) return
        runCatching {
            val screenLock = powerManager.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
                "zehnyar:reminder_screen"
            )
            screenLock.acquire(3_500L)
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

    private fun showNotification(
        context: Context,
        reminder: ReminderEntity,
        prefs: UserPreferences
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val mode = runCatching { ReminderAlertMode.valueOf(reminder.alertMode) }
            .getOrDefault(prefs.reminderAlertMode)
        val priorityEnum = runCatching { TaskPriority.valueOf(reminder.priority) }
            .getOrDefault(if (reminder.isImportant) TaskPriority.HIGH else TaskPriority.MEDIUM)

        ReminderScheduler(context).ensureNotificationChannel(mode)
        val channelId = ReminderConstants.channelIdFor(mode)

        val detailActivityIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(ReminderConstants.EXTRA_OPEN_REMINDER_ID, reminder.id)
            reminder.taskId?.let { putExtra(ReminderConstants.EXTRA_OPEN_TASK_ID, it) }
        }

        val alarmScreenIntent = Intent(context, ReminderAlarmActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminder.id)
        }

        val alarmPendingIntent = PendingIntent.getActivity(
            context,
            (reminder.id * 10 + 4).toInt(),
            alarmScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openAppIntent = PendingIntent.getActivity(
            context,
            reminder.id.toInt(),
            detailActivityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = PendingIntent.getBroadcast(
            context,
            (reminder.id * 10 + 1).toInt(),
            Intent(context, ReminderReceiver::class.java).apply {
                action = ReminderConstants.ACTION_SNOOZE
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminder.id)
                putExtra(ReminderConstants.EXTRA_SNOOZE_MINUTES, 15)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val doneIntent = PendingIntent.getBroadcast(
            context,
            (reminder.id * 10 + 2).toInt(),
            Intent(context, ReminderReceiver::class.java).apply {
                action = ReminderConstants.ACTION_COMPLETE
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminder.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = PendingIntent.getBroadcast(
            context,
            (reminder.id * 10 + 5).toInt(),
            Intent(context, ReminderReceiver::class.java).apply {
                action = ReminderConstants.ACTION_DISMISS
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminder.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val bodyText = reminder.message.ifBlank {
            prefs.customReminderMessage.ifBlank { "وقت انجام این کار است — فقط قدم اول را بردار." }
        }
        val priorityPrefix = when {
            priorityEnum == TaskPriority.URGENT -> "🔴 فوری • "
            reminder.isImportant || priorityEnum == TaskPriority.HIGH -> "🟠 مهم • "
            else -> ""
        }

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("$priorityPrefix${reminder.title}")
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setColor(
                when (priorityEnum) {
                    TaskPriority.URGENT -> 0xFFDC2626.toInt()
                    TaskPriority.HIGH -> 0xFFF59E0B.toInt()
                    else -> 0xFF2563EB.toInt()
                }
            )
            .setPriority(
                when {
                    mode == ReminderAlertMode.SILENT_BANNER -> NotificationCompat.PRIORITY_DEFAULT
                    mode == ReminderAlertMode.VIBRATE_ONLY -> NotificationCompat.PRIORITY_HIGH
                    mode == ReminderAlertMode.PERSISTENT_URGENT || priorityEnum == TaskPriority.URGENT -> NotificationCompat.PRIORITY_MAX
                    else -> NotificationCompat.PRIORITY_HIGH
                }
            )
            .setSilent(mode == ReminderAlertMode.SILENT_BANNER)
            .setAutoCancel(true)
            .setContentIntent(if (mode != ReminderAlertMode.SILENT_BANNER) alarmPendingIntent else openAppIntent)
            .addAction(0, context.getString(R.string.action_snooze_15), snoozeIntent)
            .addAction(0, context.getString(R.string.action_mark_done), doneIntent)
            .addAction(0, context.getString(R.string.action_dismiss), dismissIntent)

        if (mode != ReminderAlertMode.SILENT_BANNER) {
            builder.setCategory(NotificationCompat.CATEGORY_ALARM)
            builder.setFullScreenIntent(alarmPendingIntent, true)
        } else {
            builder.setCategory(NotificationCompat.CATEGORY_REMINDER)
        }

        val notification = builder.build().apply {
            if (mode == ReminderAlertMode.PERSISTENT_URGENT) {
                flags = flags or Notification.FLAG_INSISTENT
            }
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(reminder.id.toInt(), notification)
    }

    private fun dismissNotification(context: Context, id: Int) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(id)
    }
}
