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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.TimeZone

class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getLongExtra(ReminderConstants.EXTRA_REMINDER_ID, -1L)
        if (reminderId <= 0L) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val db = AppDatabase.getInstance(appContext)
        val prefsRepo = UserPreferencesRepository(appContext)
        val repo = ZehnYarRepository(db, prefsRepo)
        val scheduler = ReminderScheduler(appContext)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val reminder = repo.getReminderById(reminderId) ?: return@launch
                when (intent.action) {
                    ReminderConstants.ACTION_SNOOZE -> {
                        val snoozedUtc = System.currentTimeMillis() + 15 * 60_000L
                        val updated = reminder.copy(
                            triggerAtUtc = snoozedUtc,
                            snoozeCount = reminder.snoozeCount + 1,
                            isFired = false,
                            isActive = true
                        )
                        repo.updateReminder(updated)
                        scheduler.scheduleReminder(updated)
                        dismissNotification(appContext, reminderId.toInt())
                    }

                    ReminderConstants.ACTION_COMPLETE -> {
                        repo.updateReminder(reminder.copy(isActive = false, isFired = true))
                        reminder.taskId?.let { repo.completeTaskById(it) }
                        dismissNotification(appContext, reminderId.toInt())
                    }

                    ReminderConstants.ACTION_TRIGGER -> {
                        if (!reminder.isActive) return@launch
                        val prefs = prefsRepo.getSnapshot()
                        // Quiet hours protection for non-important reminders (when enabled)
                        if (prefs.quietHoursEnabled &&
                            !reminder.isImportant &&
                            isInQuietHours(prefs.timeZoneId, prefs.quietHoursStart, prefs.quietHoursEnd)
                        ) {
                            val deferredUtc = System.currentTimeMillis() + 60 * 60_000L
                            val deferred = reminder.copy(triggerAtUtc = deferredUtc)
                            repo.updateReminder(deferred)
                            scheduler.scheduleReminder(deferred)
                            return@launch
                        }

                        showNotification(appContext, reminder.id, reminder.title, reminder.message, prefs)

                        val repeatRule = runCatching { RecurrenceRule.valueOf(reminder.repeatRule) }
                            .getOrDefault(RecurrenceRule.NONE)
                        if (repeatRule != RecurrenceRule.NONE) {
                            val stepMs = when (repeatRule) {
                                RecurrenceRule.DAILY -> 86_400_000L
                                RecurrenceRule.WEEKLY -> 7 * 86_400_000L
                                RecurrenceRule.MONTHLY -> 30 * 86_400_000L
                                RecurrenceRule.NONE -> 0L
                            }
                            val next = reminder.copy(
                                triggerAtUtc = reminder.triggerAtUtc + stepMs,
                                isFired = false
                            )
                            repo.updateReminder(next)
                            scheduler.scheduleReminder(next)
                        } else {
                            repo.updateReminder(reminder.copy(isFired = true, isActive = false))
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun isInQuietHours(tzId: String, quietStart: Int, quietEnd: Int): Boolean {
        val cal = Calendar.getInstance(TimeZone.getTimeZone(tzId))
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        return if (quietStart > quietEnd) {
            hour >= quietStart || hour < quietEnd
        } else {
            hour in quietStart until quietEnd
        }
    }

    private fun showNotification(
        context: Context,
        reminderId: Long,
        title: String,
        message: String,
        prefs: UserPreferences
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val mode = prefs.reminderAlertMode
        ReminderScheduler(context).ensureNotificationChannel(mode)
        val channelId = ReminderConstants.channelIdFor(mode)

        val openAppIntent = PendingIntent.getActivity(
            context,
            reminderId.toInt(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = PendingIntent.getBroadcast(
            context,
            (reminderId * 10 + 1).toInt(),
            Intent(context, ReminderReceiver::class.java).apply {
                action = ReminderConstants.ACTION_SNOOZE
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminderId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val doneIntent = PendingIntent.getBroadcast(
            context,
            (reminderId * 10 + 2).toInt(),
            Intent(context, ReminderReceiver::class.java).apply {
                action = ReminderConstants.ACTION_COMPLETE
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminderId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val bodyText = message.ifBlank {
            prefs.customReminderMessage.ifBlank { "وقت انجام این کار است — فقط قدم اول را بردار." }
        }

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setPriority(
                when (mode) {
                    ReminderAlertMode.SILENT_BANNER -> NotificationCompat.PRIORITY_LOW
                    ReminderAlertMode.VIBRATE_ONLY -> NotificationCompat.PRIORITY_DEFAULT
                    ReminderAlertMode.SOUND_AND_VIBRATE -> NotificationCompat.PRIORITY_HIGH
                    ReminderAlertMode.PERSISTENT_URGENT -> NotificationCompat.PRIORITY_MAX
                }
            )
            .setSilent(mode == ReminderAlertMode.SILENT_BANNER)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)
            .addAction(0, context.getString(R.string.action_snooze_15), snoozeIntent)
            .addAction(0, context.getString(R.string.action_mark_done), doneIntent)

        if (mode == ReminderAlertMode.PERSISTENT_URGENT) {
            builder.setCategory(NotificationCompat.CATEGORY_ALARM)
        }

        val notification = builder.build().apply {
            if (mode == ReminderAlertMode.PERSISTENT_URGENT) {
                flags = flags or Notification.FLAG_INSISTENT
            }
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(reminderId.toInt(), notification)
    }

    private fun dismissNotification(context: Context, id: Int) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(id)
    }
}
