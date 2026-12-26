package com.example.reminders

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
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

data class NotificationDispatchOutcome(
    val delivered: Boolean,
    val channelId: String,
    val skipReasonFa: String = "",
    val usedFullScreenIntent: Boolean = false,
    val fullScreenPermissionMissing: Boolean = false,
    val fsiDeniedReason: String = ""
)

object ReminderNotificationPresenter {

    @Volatile
    internal var fullScreenIntentPermissionOverrideForTest: Boolean? = null

    fun diagnoseNotificationPermission(context: Context, mode: ReminderAlertMode): NotificationDispatchOutcome {
        val initialChannelId = ReminderConstants.resolvedChannelIdFor(context, mode)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            val reason = "مجوز ارسال اعلان (POST_NOTIFICATIONS) هنوز داده نشده است."
            return NotificationDispatchOutcome(
                delivered = false,
                channelId = initialChannelId,
                skipReasonFa = reason,
                fsiDeniedReason = reason
            )
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            val reason = "اعلان‌های برنامه در تنظیمات سیستم غیرفعال است."
            return NotificationDispatchOutcome(
                delivered = false,
                channelId = initialChannelId,
                skipReasonFa = reason,
                fsiDeniedReason = reason
            )
        }
        val channelId = ReminderScheduler(context).ensureNotificationChannel(mode)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val channel = nm?.getNotificationChannel(channelId)
            if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) {
                val reason = "کانال اعلان «${channel.name}» در تنظیمات گوشی مسدود شده است."
                return NotificationDispatchOutcome(
                    delivered = false,
                    channelId = channelId,
                    skipReasonFa = reason,
                    fsiDeniedReason = reason
                )
            }
        }
        return NotificationDispatchOutcome(delivered = true, channelId = channelId, skipReasonFa = "")
    }

    fun canDisplayNotification(context: Context, mode: ReminderAlertMode): Boolean =
        diagnoseNotificationPermission(context, mode).delivered

    fun showReminderNotification(
        context: Context,
        reminder: ReminderEntity,
        linkedTask: TaskEntity?,
        prefs: UserPreferences,
        isCatchUp: Boolean = false,
        allowFullScreenIntent: Boolean = false,
        allowFullScreenIntentForTest: Boolean = false
    ): Boolean = showReminderNotificationDetailed(
        context = context,
        reminder = reminder,
        linkedTask = linkedTask,
        prefs = prefs,
        isCatchUp = isCatchUp,
        allowFullScreenIntent = allowFullScreenIntent,
        allowFullScreenIntentForTest = allowFullScreenIntentForTest
    ).delivered

    fun showReminderNotificationDetailed(
        context: Context,
        reminder: ReminderEntity,
        linkedTask: TaskEntity?,
        prefs: UserPreferences,
        isCatchUp: Boolean = false,
        allowFullScreenIntent: Boolean = false,
        allowFullScreenIntentForTest: Boolean = false
    ): NotificationDispatchOutcome {
        val mode = runCatching { ReminderAlertMode.valueOf(reminder.alertMode) }
            .getOrDefault(prefs.reminderAlertMode)
        val permissionDiagnosis = diagnoseNotificationPermission(context, mode)
        if (!permissionDiagnosis.delivered) {
            return permissionDiagnosis
        }

        val priorityEnum = runCatching { TaskPriority.valueOf(reminder.priority) }
            .getOrDefault(if (reminder.isImportant) TaskPriority.HIGH else TaskPriority.MEDIUM)
        val taskStatusEnum = linkedTask?.let { t ->
            runCatching { TaskStatus.valueOf(t.status) }.getOrNull()
        }

        val channelId = permissionDiagnosis.channelId.ifBlank {
            ReminderConstants.resolvedChannelIdFor(context, mode)
        }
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
            putExtra(ReminderConstants.EXTRA_OWNER_ID, reminder.ownerId)
            reminder.taskId?.let { putExtra(ReminderConstants.EXTRA_OPEN_TASK_ID, it) }
        }
        val detailsPendingIntent = PendingIntent.getActivity(
            context,
            ReminderConstants.requestCodeFor(reminder.id, 0),
            detailsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Direct reschedule editor PendingIntent
        val rescheduleIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(ReminderConstants.EXTRA_OPEN_REMINDER_ID, reminder.id)
            putExtra(ReminderConstants.EXTRA_OWNER_ID, reminder.ownerId)
            putExtra(ReminderConstants.EXTRA_RESCHEDULE_MODE, true)
        }
        val reschedulePendingIntent = PendingIntent.getActivity(
            context,
            ReminderConstants.requestCodeFor(reminder.id, 6),
            rescheduleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val donePendingIntent = PendingIntent.getBroadcast(
            context,
            ReminderConstants.requestCodeFor(reminder.id, 2),
            Intent(context, ReminderReceiver::class.java).apply {
                action = ReminderConstants.ACTION_COMPLETE
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminder.id)
                putExtra(ReminderConstants.EXTRA_OWNER_ID, reminder.ownerId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snooze5PendingIntent = buildSnoozePendingIntent(context, reminder.id, reminder.ownerId, 5, 1)
        val snooze10PendingIntent = buildSnoozePendingIntent(context, reminder.id, reminder.ownerId, 10, 3)
        val snooze30PendingIntent = buildSnoozePendingIntent(context, reminder.id, reminder.ownerId, 30, 7)

        val fsiEligibleChannel = mode == ReminderAlertMode.SOUND_AND_VIBRATE ||
            mode == ReminderAlertMode.PERSISTENT_URGENT ||
            mode == ReminderAlertMode.VIBRATE_ONLY
        val appInForeground = ReminderAlarmBus.isForegroundNow()
        val fsiRequested = if (reminder.isTestReminder) {
            allowFullScreenIntentForTest
        } else {
            allowFullScreenIntent && !appInForeground
        }
        val wantsFsi = fsiEligibleChannel && fsiRequested
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val fsiPermittedOnDevice = ReminderScheduler(context).canUseFullScreenIntent()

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
            .setOnlyAlertOnce(false)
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
                    wantsFsi && !fsiPermittedOnDevice -> NotificationCompat.PRIORITY_MAX
                    mode == ReminderAlertMode.SILENT_BANNER -> NotificationCompat.PRIORITY_DEFAULT
                    mode == ReminderAlertMode.PERSISTENT_URGENT || priorityEnum == TaskPriority.URGENT -> NotificationCompat.PRIORITY_MAX
                    else -> NotificationCompat.PRIORITY_HIGH
                }
            )
            .setCategory(
                if (mode == ReminderAlertMode.PERSISTENT_URGENT || wantsFsi) {
                    NotificationCompat.CATEGORY_ALARM
                } else {
                    NotificationCompat.CATEGORY_REMINDER
                }
            )
            .setSilent(mode == ReminderAlertMode.SILENT_BANNER)
            .setAutoCancel(true)
            .setContentIntent(detailsPendingIntent)

        var usedFullScreenIntent = false
        var fullScreenPermissionMissing = false
        var fsiDeniedReason = ""
        if (wantsFsi && fsiPermittedOnDevice) {
            val alarmIntent = Intent(context, ReminderAlarmActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminder.id)
                putExtra(ReminderConstants.EXTRA_OWNER_ID, reminder.ownerId)
            }
            val alarmPendingIntent = PendingIntent.getActivity(
                context,
                ReminderConstants.requestCodeFor(reminder.id, 8),
                alarmIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.setFullScreenIntent(alarmPendingIntent, true)
            usedFullScreenIntent = true
        } else if (wantsFsi && !fsiPermittedOnDevice) {
            fullScreenPermissionMissing = true
            fsiDeniedReason = "مجوز نمایش تمام‌صفحه (USE_FULL_SCREEN_INTENT) غیرفعال است"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val fsiSettingsIntent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                    data = Uri.parse("package:${context.packageName}")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                val fsiSettingsPendingIntent = PendingIntent.getActivity(
                    context,
                    ReminderConstants.requestCodeFor(reminder.id, 4),
                    fsiSettingsIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(
                    0,
                    context.getString(R.string.action_allow_fullscreen_intent),
                    fsiSettingsPendingIntent
                )
            }
        } else {
            fsiDeniedReason = when {
                !fsiEligibleChannel -> "حالت اعلان بی‌صدا است (فقط نوتیفیکیشن آرام)"
                !reminder.isTestReminder && appInForeground -> "اپ در پیش‌زمینه است؛ پنجره داخلی نمایش داده می‌شود"
                reminder.isTestReminder && !allowFullScreenIntentForTest -> "نمایش تمام‌صفحه برای این تست غیرفعال شده بود"
                else -> "ارسال تمام‌صفحه برای این رویداد درخواست نشد"
            }
        }

        // Primary 3 actions shown in standard phone shade + full suite available
        builder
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

        nm.notify(ReminderConstants.notificationIdFor(reminder.id), notification)
        return NotificationDispatchOutcome(
            delivered = true,
            channelId = channelId,
            skipReasonFa = "",
            usedFullScreenIntent = usedFullScreenIntent,
            fullScreenPermissionMissing = fullScreenPermissionMissing,
            fsiDeniedReason = fsiDeniedReason
        )
    }

    fun showTestNotificationDetailed(
        context: Context,
        prefs: UserPreferences,
        allowFullScreenIntentForTest: Boolean = true
    ): NotificationDispatchOutcome {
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
            isActive = true,
            isTestReminder = true
        )
        return showReminderNotificationDetailed(
            context = context,
            reminder = dummy,
            linkedTask = null,
            prefs = prefs,
            isCatchUp = false,
            allowFullScreenIntent = false,
            allowFullScreenIntentForTest = allowFullScreenIntentForTest
        )
    }

    fun showTestNotification(
        context: Context,
        prefs: UserPreferences,
        allowFullScreenIntentForTest: Boolean = true
    ): Boolean = showTestNotificationDetailed(
        context = context,
        prefs = prefs,
        allowFullScreenIntentForTest = allowFullScreenIntentForTest
    ).delivered

    private fun buildSnoozePendingIntent(
        context: Context,
        reminderId: Long,
        ownerId: String,
        minutes: Int,
        requestOffset: Int
    ): PendingIntent = PendingIntent.getBroadcast(
        context,
        ReminderConstants.requestCodeFor(reminderId, requestOffset),
        Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_SNOOZE
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminderId)
            putExtra(ReminderConstants.EXTRA_OWNER_ID, ownerId)
            putExtra(ReminderConstants.EXTRA_SNOOZE_MINUTES, minutes)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}
