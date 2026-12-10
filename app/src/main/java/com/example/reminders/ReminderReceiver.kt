package com.example.reminders

import android.Manifest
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
                        // Quiet hours protection for non-important reminders
                        if (!reminder.isImportant && isInQuietHours(prefs.timeZoneId, prefs.quietHoursStart, prefs.quietHoursEnd)) {
                            val deferredUtc = System.currentTimeMillis() + 60 * 60_000L
                            val deferred = reminder.copy(triggerAtUtc = deferredUtc)
                            repo.updateReminder(deferred)
                            scheduler.scheduleReminder(deferred)
                            return@launch
                        }

                        showNotification(appContext, reminder.id, reminder.title, reminder.message)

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

    private fun showNotification(context: Context, reminderId: Long, title: String, message: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ReminderScheduler(context).ensureNotificationChannel()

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

        val bodyText = message.ifBlank { "وقت انجام این کار است — فقط قدم اول را بردار." }

        val notification = NotificationCompat.Builder(context, ReminderConstants.CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)
            .addAction(0, context.getString(R.string.action_snooze_15), snoozeIntent)
            .addAction(0, context.getString(R.string.action_mark_done), doneIntent)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(reminderId.toInt(), notification)
    }

    private fun dismissNotification(context: Context, id: Int) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(id)
    }
}
