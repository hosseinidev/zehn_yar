package com.example.reminders

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.R
import com.example.core.data.db.ReminderEntity

object ReminderConstants {
    const val CHANNEL_ID = "zehnyar_smart_reminders"
    const val ACTION_TRIGGER = "com.example.action.REMINDER_TRIGGER"
    const val ACTION_SNOOZE = "com.example.action.REMINDER_SNOOZE"
    const val ACTION_COMPLETE = "com.example.action.REMINDER_COMPLETE"
    const val EXTRA_REMINDER_ID = "extra_reminder_id"
}

class ReminderScheduler(private val context: Context) {

    fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val existing = manager.getNotificationChannel(ReminderConstants.CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    ReminderConstants.CHANNEL_ID,
                    context.getString(R.string.reminder_channel_name),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = context.getString(R.string.reminder_channel_desc)
                    enableVibration(true)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    fun scheduleReminder(reminder: ReminderEntity) {
        if (!reminder.isActive) return
        ensureNotificationChannel()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = buildTriggerPendingIntent(reminder.id)
        val triggerAt = reminder.triggerAtUtc.coerceAtLeast(System.currentTimeMillis() + 5_000L)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        }
    }

    fun cancelReminder(reminderId: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(buildTriggerPendingIntent(reminderId))
    }

    private fun buildTriggerPendingIntent(reminderId: Long): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_TRIGGER
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminderId)
        }
        return PendingIntent.getBroadcast(
            context,
            reminderId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
