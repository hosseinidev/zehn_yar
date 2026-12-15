package com.example.reminders

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferences
import com.example.core.time.JalaliCalendar

object ReminderNotificationPresenter {

    fun canDisplayNotification(context: Context, mode: ReminderAlertMode): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return false
        }
        ReminderScheduler(context).ensureNotificationChannel(mode)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val channel = nm?.getNotificationChannel(ReminderConstants.channelIdFor(mode))
            if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) {
                return false
            }
        }
        return true
    }

    fun showReminderNotification(
        context: Context,
        reminder: ReminderEntity,
        linkedTask: TaskEntity?,
        prefs: UserPreferences,
        isCatchUp: Boolean = false
    ): Boolean {
        val mode = runCatching { ReminderAlertMode.valueOf(reminder.alertMode) }
            .getOrDefault(prefs.reminderAlertMode)
        if (!canDisplayNotification(context, mode)) {
            return false
        }

        val priorityEnum = runCatching { TaskPriority.valueOf(reminder.priority) }
            .getOrDefault(if (reminder.isImportant) TaskPriority.HIGH else TaskPriority.MEDIUM)
        val taskStatusEnum = linkedTask?.let { t ->
            runCatching { TaskStatus.valueOf(t.status) }.getOrNull()
        }

        val channelId = ReminderConstants.channelIdFor(mode)
        val tzId = reminder.scheduledTimeZoneId.ifBlank { prefs.timeZoneId }
        val dueTimeFa = JalaliCalendar.formatDateTimeFa(
            reminder.triggerAtUtc,
            tzId,
            prefs.usePersianDigits
        )

        val cleanTitle = reminder.title.removePrefix("یادآوری: ").trim()
            .ifBlank { linkedTask?.title?.takeIf { it.isNotBlank() } ?: "یادآور ذهن‌یار" }

        val shortDescription = reminder.message.trim().ifBlank {
            linkedTask?.description?.trim()?.take(140).orEmpty()
        }.ifBlank {
            prefs.customReminderMessage.ifBlank { "وقت انجام این کار است — فقط قدم اول را بردار." }
        }

        val importanceLabel = when {
            priorityEnum == TaskPriority.URGENT -> "فوری"
            reminder.isImportant || priorityEnum == TaskPriority.HIGH -> "مهم (${priorityEnum.labelFa})"
            else -> priorityEnum.labelFa
        }
        val statusLabel = taskStatusEnum?.labelFa ?: if (reminder.isActive) "فعال" else "ارسال‌شده"
        val catchUpPrefix = if (isCatchUp) "یادآور معوق • " else ""

        val richBody = buildString {
            append(shortDescription)
            append("\n")
            append("زمان سررسید: $dueTimeFa")
            append("\n")
            append("اهمیت: $importanceLabel • وضعیت: $statusLabel")
        }

        val compactSubText = "$dueTimeFa • $importanceLabel • $statusLabel"

        val priorityPrefix = when {
            priorityEnum == TaskPriority.URGENT -> "🔴 فوری • "
            reminder.isImportant || priorityEnum == TaskPriority.HIGH -> "🟠 مهم • "
            else -> ""
        }

        // Open details activity PendingIntent
        val detailsIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(ReminderConstants.EXTRA_OPEN_REMINDER_ID, reminder.id)
            reminder.taskId?.let { putExtra(ReminderConstants.EXTRA_OPEN_TASK_ID, it) }
        }
        val detailsPendingIntent = PendingIntent.getActivity(
            context,
            (reminder.id * 10 + 0).toInt(),
            detailsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Direct reschedule editor PendingIntent
        val rescheduleIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(ReminderConstants.EXTRA_OPEN_REMINDER_ID, reminder.id)
            putExtra(ReminderConstants.EXTRA_RESCHEDULE_MODE, true)
        }
        val reschedulePendingIntent = PendingIntent.getActivity(
            context,
            (reminder.id * 10 + 6).toInt(),
            rescheduleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val donePendingIntent = PendingIntent.getBroadcast(
            context,
            (reminder.id * 10 + 2).toInt(),
            Intent(context, ReminderReceiver::class.java).apply {
                action = ReminderConstants.ACTION_COMPLETE
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminder.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snooze5PendingIntent = buildSnoozePendingIntent(context, reminder.id, 5, 1)
        val snooze10PendingIntent = buildSnoozePendingIntent(context, reminder.id, 10, 3)
        val snooze30PendingIntent = buildSnoozePendingIntent(context, reminder.id, 30, 7)

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("$catchUpPrefix$priorityPrefix$cleanTitle")
            .setContentText(shortDescription)
            .setSubText(compactSubText)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle("$catchUpPrefix$priorityPrefix$cleanTitle")
                    .bigText(richBody)
            )
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setWhen(reminder.triggerAtUtc)
            .setShowWhen(true)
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
                    mode == ReminderAlertMode.PERSISTENT_URGENT || priorityEnum == TaskPriority.URGENT -> NotificationCompat.PRIORITY_MAX
                    else -> NotificationCompat.PRIORITY_HIGH
                }
            )
            .setCategory(
                if (mode == ReminderAlertMode.PERSISTENT_URGENT) NotificationCompat.CATEGORY_ALARM
                else NotificationCompat.CATEGORY_REMINDER
            )
            .setSilent(mode == ReminderAlertMode.SILENT_BANNER)
            .setAutoCancel(true)
            .setContentIntent(detailsPendingIntent)
            // Primary 3 actions shown in standard phone shade + full suite available
            .addAction(0, context.getString(R.string.action_mark_done), donePendingIntent)
            .addAction(0, context.getString(R.string.action_snooze_10), snooze10PendingIntent)
            .addAction(0, context.getString(R.string.action_reschedule), reschedulePendingIntent)
            .addAction(0, context.getString(R.string.action_snooze_5), snooze5PendingIntent)
            .addAction(0, context.getString(R.string.action_snooze_30), snooze30PendingIntent)
            .addAction(0, context.getString(R.string.action_view_details), detailsPendingIntent)

        val notification = builder.build().apply {
            if (mode == ReminderAlertMode.PERSISTENT_URGENT) {
                flags = flags or Notification.FLAG_INSISTENT
            }
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(reminder.id.toInt(), notification)
        return true
    }

    fun showTestNotification(context: Context, prefs: UserPreferences): Boolean {
        val now = System.currentTimeMillis()
        val dummy = ReminderEntity(
            id = 999_991L,
            taskId = null,
            title = "آزمایش یادآور قفل‌صفحه ذهن‌یار",
            message = "اعلان‌های یادآور با نمایش کامل، اولویت بالا و دکمه‌های تعاملی آماده کار در پس‌زمینه هستند.",
            triggerAtUtc = now,
            priority = TaskPriority.HIGH.name,
            alertMode = prefs.reminderAlertMode.name,
            scheduledTimeZoneId = prefs.timeZoneId,
            isImportant = true,
            isActive = true
        )
        return showReminderNotification(
            context = context,
            reminder = dummy,
            linkedTask = null,
            prefs = prefs,
            isCatchUp = false
        )
    }

    private fun buildSnoozePendingIntent(
        context: Context,
        reminderId: Long,
        minutes: Int,
        requestOffset: Int
    ): PendingIntent = PendingIntent.getBroadcast(
        context,
        (reminderId * 10 + requestOffset).toInt(),
        Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_SNOOZE
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminderId)
            putExtra(ReminderConstants.EXTRA_SNOOZE_MINUTES, minutes)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}
