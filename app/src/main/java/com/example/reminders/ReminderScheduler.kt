package com.example.reminders

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import com.example.R
import com.example.core.data.db.ReminderEntity
import com.example.core.data.prefs.ReminderAlertMode

object ReminderConstants {
    const val CHANNEL_ID = "zehnyar_smart_reminders"
    const val CHANNEL_VIBRATE = "zehnyar_alert_vibrate"
    const val CHANNEL_SILENT = "zehnyar_alert_silent"
    const val CHANNEL_URGENT = "zehnyar_alert_urgent"
    const val ACTION_TRIGGER = "com.example.action.REMINDER_TRIGGER"
    const val ACTION_SNOOZE = "com.example.action.REMINDER_SNOOZE"
    const val ACTION_COMPLETE = "com.example.action.REMINDER_COMPLETE"
    const val EXTRA_REMINDER_ID = "extra_reminder_id"
    const val EXTRA_OPEN_TASK_ID = "extra_open_task_id"
    const val EXTRA_OPEN_REMINDER_ID = "extra_open_reminder_id"

    fun channelIdFor(mode: ReminderAlertMode): String = when (mode) {
        ReminderAlertMode.SOUND_AND_VIBRATE -> CHANNEL_ID
        ReminderAlertMode.VIBRATE_ONLY -> CHANNEL_VIBRATE
        ReminderAlertMode.SILENT_BANNER -> CHANNEL_SILENT
        ReminderAlertMode.PERSISTENT_URGENT -> CHANNEL_URGENT
    }
}

class ReminderScheduler(private val context: Context) {

    fun ensureNotificationChannel(mode: ReminderAlertMode = ReminderAlertMode.SOUND_AND_VIBRATE) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channelId = ReminderConstants.channelIdFor(mode)
            if (manager.getNotificationChannel(channelId) == null) {
                val (importance, nameSuffix, vibrate, _) = when (mode) {
                    ReminderAlertMode.SOUND_AND_VIBRATE -> Quad(NotificationManager.IMPORTANCE_HIGH, "کامل", true, false)
                    ReminderAlertMode.VIBRATE_ONLY -> Quad(NotificationManager.IMPORTANCE_DEFAULT, "فقط لرزش", true, false)
                    ReminderAlertMode.SILENT_BANNER -> Quad(NotificationManager.IMPORTANCE_LOW, "بی‌صدا", false, false)
                    ReminderAlertMode.PERSISTENT_URGENT -> Quad(NotificationManager.IMPORTANCE_HIGH, "فوری و پیگیر", true, true)
                }
                val channel = NotificationChannel(
                    channelId,
                    "${context.getString(R.string.reminder_channel_name)} ($nameSuffix)",
                    importance
                ).apply {
                    description = context.getString(R.string.reminder_channel_desc)
                    enableVibration(vibrate)
                    if (vibrate && mode == ReminderAlertMode.PERSISTENT_URGENT) {
                        vibrationPattern = longArrayOf(0, 450, 220, 450, 220, 600)
                    }
                    when (mode) {
                        ReminderAlertMode.VIBRATE_ONLY,
                        ReminderAlertMode.SILENT_BANNER -> setSound(null, null)
                        ReminderAlertMode.PERSISTENT_URGENT -> {
                            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                            setSound(
                                alarmUri,
                                AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_ALARM)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                    .build()
                            )
                        }
                        ReminderAlertMode.SOUND_AND_VIBRATE -> Unit
                    }
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    fun scheduleReminder(
        reminder: ReminderEntity,
        defaultAlertMode: ReminderAlertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
        allowMissedCatchUp: Boolean = false
    ) {
        if (!reminder.isActive) return
        val now = System.currentTimeMillis()
        if (!allowMissedCatchUp && reminder.triggerAtUtc <= now - 30_000L) return

        val resolvedMode = runCatching {
            ReminderAlertMode.valueOf(reminder.alertMode)
        }.getOrDefault(defaultAlertMode)

        ensureNotificationChannel(resolvedMode)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = buildTriggerPendingIntent(reminder.id)
        val triggerAt = reminder.triggerAtUtc.coerceAtLeast(now + 2_000L)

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

    fun rescheduleAllPending(
        reminders: List<ReminderEntity>,
        defaultAlertMode: ReminderAlertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
        allowMissedCatchUp: Boolean = false
    ) {
        reminders.forEach { reminder ->
            cancelReminder(reminder.id)
            scheduleReminder(reminder, defaultAlertMode, allowMissedCatchUp)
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
