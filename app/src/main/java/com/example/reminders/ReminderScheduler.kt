package com.example.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.MainActivity
import com.example.R
import com.example.core.data.db.ReminderEntity
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.time.JalaliCalendar
import kotlinx.coroutines.sync.Mutex
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object ReminderConstants {
    // Versioned v2 channels ensure existing installs get VISIBILITY_PUBLIC + proper alarm sound importance
    const val CHANNEL_ID = "zehnyar_smart_reminders_v2"
    const val CHANNEL_VIBRATE = "zehnyar_alert_vibrate_v2"
    const val CHANNEL_SILENT = "zehnyar_alert_silent_v2"
    const val CHANNEL_URGENT = "zehnyar_alert_urgent_v2"

    const val ACTION_TRIGGER = "com.example.action.REMINDER_TRIGGER"
    const val ACTION_SNOOZE = "com.example.action.REMINDER_SNOOZE"
    const val ACTION_COMPLETE = "com.example.action.REMINDER_COMPLETE"
    const val ACTION_DISMISS = "com.example.action.REMINDER_DISMISS"

    const val EXTRA_REMINDER_ID = "extra_reminder_id"
    const val EXTRA_SNOOZE_MINUTES = "extra_snooze_minutes"
    const val EXTRA_IS_PREVIEW = "extra_is_preview"
    const val EXTRA_OPEN_TASK_ID = "extra_open_task_id"
    const val EXTRA_OPEN_REMINDER_ID = "extra_open_reminder_id"
    const val EXTRA_RESCHEDULE_MODE = "extra_reschedule_mode"
    const val EXTRA_ALLOW_FSI_FOR_TEST = "extra_allow_fsi_for_test"
    const val EXTRA_OWNER_ID = "extra_owner_id"

    const val WORK_PERIODIC_RECONCILE = "zehnyar_periodic_reminder_reconcile"
    const val WORK_IMMEDIATE_RECONCILE = "zehnyar_immediate_reminder_reconcile"

    private const val CHANNEL_PREFS_NAME = "zehnyar_channel_registry"

    fun channelIdFor(mode: ReminderAlertMode): String = when (mode) {
        ReminderAlertMode.SOUND_AND_VIBRATE -> CHANNEL_ID
        ReminderAlertMode.VIBRATE_ONLY -> CHANNEL_VIBRATE
        ReminderAlertMode.SILENT_BANNER -> CHANNEL_SILENT
        ReminderAlertMode.PERSISTENT_URGENT -> CHANNEL_URGENT
    }

    fun resolvedChannelIdFor(context: Context, mode: ReminderAlertMode): String {
        val prefs = context.applicationContext.getSharedPreferences(CHANNEL_PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString("ch_${mode.name}", null)?.takeIf { it.isNotBlank() }
            ?: channelIdFor(mode)
    }

    internal fun saveResolvedChannelId(
        context: Context,
        mode: ReminderAlertMode,
        channelId: String,
        migratedFrom: String? = null,
        mismatchReason: String = ""
    ) {
        context.applicationContext.getSharedPreferences(CHANNEL_PREFS_NAME, Context.MODE_PRIVATE).edit().apply {
            putString("ch_${mode.name}", channelId)
            if (migratedFrom != null) {
                putString("migrated_from_${mode.name}", migratedFrom)
                putString("mismatch_reason_${mode.name}", mismatchReason)
            }
            apply()
        }
    }

    internal fun getMigratedFromChannelId(context: Context, mode: ReminderAlertMode): String? =
        context.applicationContext.getSharedPreferences(CHANNEL_PREFS_NAME, Context.MODE_PRIVATE)
            .getString("migrated_from_${mode.name}", null)

    internal fun clearChannelRegistryForTest(context: Context) {
        context.applicationContext.getSharedPreferences(CHANNEL_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().apply()
    }

    /**
     * Generates a deterministic, strictly positive, non-overflowing PendingIntent request code
     * partitioned into 16 disjoint action slots (each holding 67M+ IDs without collision).
     */
    fun requestCodeFor(reminderId: Long, actionSlot: Int): Int {
        val safeSlot = actionSlot and 0x0F
        val idPart = if (reminderId in 0L..0x03FFFFFFL) {
            reminderId.toInt()
        } else {
            val mixed = (reminderId xor (reminderId ushr 32)) * 0x45d9f3bL
            ((mixed xor (mixed ushr 16)) and 0x03FFFFFFL).toInt()
        }
        return (safeSlot shl 26) or idPart
    }

    /** Positive notification ID aligned with slot 0 so standard IDs equal reminderId.toInt(). */
    fun notificationIdFor(reminderId: Long): Int = requestCodeFor(reminderId, 0)
}

data class ReminderCapabilities(
    val postNotificationsGranted: Boolean,
    val exactAlarmsAllowed: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val fullScreenIntentAllowed: Boolean = true,
    val notificationPolicyAccessGranted: Boolean = true
) {
    val isFullyReadyForLockScreen: Boolean
        get() = postNotificationsGranted && exactAlarmsAllowed && fullScreenIntentAllowed
}

data class ReminderScheduleOutcome(
    val scheduled: Boolean,
    val isExact: Boolean,
    val usedAlarmClock: Boolean,
    val stateCode: String,
    val scheduledForUtc: Long? = null,
    val errorMessageFa: String = "",
    val securityExceptionOccurred: Boolean = false
)

data class NotificationChannelHealth(
    val channelId: String,
    val nameFa: String,
    val exists: Boolean,
    val importance: Int,
    val isBlocked: Boolean,
    val userMuted: Boolean = false,
    val migratedFromChannelId: String? = null,
    val mismatchReasonFa: String = ""
)

object ReminderLockRegistry {
    private val locks = ConcurrentHashMap<Long, Mutex>()
    fun mutexFor(reminderId: Long): Mutex = locks.computeIfAbsent(reminderId) { Mutex() }
}

object ReminderQuietHoursPolicy {
    fun isInQuietHours(nowMillis: Long, tzId: String, quietStart: Int, quietEnd: Int): Boolean {
        if (quietStart == quietEnd) return false
        val cal = Calendar.getInstance(JalaliCalendar.resolveTimeZone(tzId)).apply {
            timeInMillis = nowMillis
        }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        return if (quietStart > quietEnd) {
            hour >= quietStart || hour < quietEnd
        } else {
            hour in quietStart until quietEnd
        }
    }

    fun nextAllowedTimeUtc(nowMillis: Long, tzId: String, quietStart: Int, quietEnd: Int): Long {
        if (!isInQuietHours(nowMillis, tzId, quietStart, quietEnd)) return nowMillis
        val tz = JalaliCalendar.resolveTimeZone(tzId)
        val cal = Calendar.getInstance(tz).apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, quietEnd.coerceIn(0, 23))
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= nowMillis) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }
}

class ReminderScheduler(private val context: Context) {

    fun checkCapabilities(): ReminderCapabilities {
        val postGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val exactAllowed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }

        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryIgnored = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && pm != null) {
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } else {
            true
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val fsiAllowed = canUseFullScreenIntent()
        val policyGranted = isNotificationPolicyAccessGranted()

        return ReminderCapabilities(
            postNotificationsGranted = postGranted,
            exactAlarmsAllowed = exactAllowed,
            batteryOptimizationIgnored = batteryIgnored,
            fullScreenIntentAllowed = fsiAllowed,
            notificationPolicyAccessGranted = policyGranted
        )
    }

    fun canUseFullScreenIntent(): Boolean {
        ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest?.let { return it }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return nm.canUseFullScreenIntent()
    }

    fun isNotificationPolicyAccessGranted(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return nm.isNotificationPolicyAccessGranted
    }

    fun openFullScreenIntentSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                data = Uri.parse("package:${context.packageName}")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            val launched = runCatching { context.startActivity(intent) }.isSuccess
            if (!launched) openNotificationSettings()
        } else {
            openNotificationSettings()
        }
    }

    fun openNotificationPolicySettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            val launched = runCatching { context.startActivity(intent) }.isSuccess
            if (!launched) openNotificationSettings()
        } else {
            openNotificationSettings()
        }
    }

    fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            runCatching { context.startActivity(intent) }
        }
    }

    fun openBatteryOptimizationSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            runCatching { context.startActivity(intent) }
        }
    }

    fun openNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { context.startActivity(intent) }
    }

    fun openChannelSettings(channelId: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            val launched = runCatching { context.startActivity(intent) }.isSuccess
            if (!launched) openNotificationSettings()
        } else {
            openNotificationSettings()
        }
    }

    fun inspectChannelStatuses(): List<NotificationChannelHealth> {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        return ReminderAlertMode.entries.map { mode ->
            val channelId = ensureNotificationChannel(mode)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
                val ch = nm.getNotificationChannel(channelId)
                val userMuted = ch != null && ch.importance == NotificationManager.IMPORTANCE_NONE
                val migratedFrom = ReminderConstants.getMigratedFromChannelId(context, mode)
                val mismatch = if (ch != null && !userMuted) detectChannelMismatch(ch, mode) else ""
                NotificationChannelHealth(
                    channelId = channelId,
                    nameFa = mode.labelFa,
                    exists = ch != null,
                    importance = ch?.importance ?: NotificationManager.IMPORTANCE_NONE,
                    isBlocked = ch == null || userMuted,
                    userMuted = userMuted,
                    migratedFromChannelId = migratedFrom,
                    mismatchReasonFa = mismatch
                )
            } else {
                NotificationChannelHealth(
                    channelId = channelId,
                    nameFa = mode.labelFa,
                    exists = true,
                    importance = NotificationManager.IMPORTANCE_HIGH,
                    isBlocked = false
                )
            }
        }
    }

    fun schedulePeriodicReconciliation() {
        runCatching {
            val request = PeriodicWorkRequestBuilder<ReminderReconciliationWorker>(
                6, TimeUnit.HOURS
            ).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                ReminderConstants.WORK_PERIODIC_RECONCILE,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }

    fun enqueueImmediateReconciliation() {
        runCatching {
            val request = OneTimeWorkRequestBuilder<ReminderReconciliationWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                ReminderConstants.WORK_IMMEDIATE_RECONCILE,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }

    fun ensureNotificationChannel(mode: ReminderAlertMode = ReminderAlertMode.SOUND_AND_VIBRATE): String {
        val currentId = ReminderConstants.resolvedChannelIdFor(context, mode)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return currentId

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val existing = manager.getNotificationChannel(currentId)
        if (existing == null) {
            createConfiguredChannel(manager, currentId, mode)
            return currentId
        }

        // Preserve user mute (IMPORTANCE_NONE) — never delete or bypass user-disabled channels; surface channel settings link instead
        if (existing.importance == NotificationManager.IMPORTANCE_NONE) {
            return currentId
        }

        val mismatch = detectChannelMismatch(existing, mode)
        if (mismatch.isNotBlank()) {
            val nextId = nextVersionedChannelId(currentId)
            if (manager.getNotificationChannel(nextId) == null) {
                createConfiguredChannel(manager, nextId, mode)
            }
            ReminderConstants.saveResolvedChannelId(
                context = context,
                mode = mode,
                channelId = nextId,
                migratedFrom = currentId,
                mismatchReason = mismatch
            )
            return nextId
        }
        return currentId
    }

    private fun detectChannelMismatch(channel: NotificationChannel, mode: ReminderAlertMode): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return ""
        if (channel.importance == NotificationManager.IMPORTANCE_NONE) return ""
        val reasons = mutableListOf<String>()
        when (mode) {
            ReminderAlertMode.SILENT_BANNER -> {
                if (channel.importance > NotificationManager.IMPORTANCE_DEFAULT ||
                    channel.importance < NotificationManager.IMPORTANCE_LOW
                ) {
                    reasons += "importance نامتناسب با حالت بی‌صدا (${channel.importance})"
                }
                if (channel.sound != null) {
                    reasons += "وجود صدا در کانال بی‌صدا"
                }
            }
            ReminderAlertMode.VIBRATE_ONLY -> {
                if (channel.importance < NotificationManager.IMPORTANCE_HIGH) {
                    reasons += "importance پایین‌تر از HIGH (${channel.importance})"
                }
                if (channel.sound != null) {
                    reasons += "وجود صدا در کانال فقط لرزش"
                }
            }
            ReminderAlertMode.SOUND_AND_VIBRATE,
            ReminderAlertMode.PERSISTENT_URGENT -> {
                if (channel.importance < NotificationManager.IMPORTANCE_HIGH) {
                    reasons += "importance پایین‌تر از HIGH (${channel.importance})"
                }
                if (channel.sound == null) {
                    reasons += "نبود صدای زنگ روی کانال"
                }
            }
        }
        return reasons.joinToString(" و ")
    }

    internal fun nextVersionedChannelId(currentId: String): String {
        val match = Regex("^(.*)_v(\\d+)$").find(currentId)
        return if (match != null) {
            val base = match.groupValues[1]
            val nextVer = (match.groupValues[2].toIntOrNull() ?: 2) + 1
            "${base}_v$nextVer"
        } else {
            "${currentId}_v2"
        }
    }

    private fun createConfiguredChannel(
        manager: NotificationManager,
        channelId: String,
        mode: ReminderAlertMode
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val (importance, nameSuffix, vibrate, bypassDnd) = when (mode) {
            ReminderAlertMode.SOUND_AND_VIBRATE -> Quad(NotificationManager.IMPORTANCE_HIGH, "صدا و لرزش", true, false)
            ReminderAlertMode.VIBRATE_ONLY -> Quad(NotificationManager.IMPORTANCE_HIGH, "فقط لرزش", true, false)
            ReminderAlertMode.SILENT_BANNER -> Quad(NotificationManager.IMPORTANCE_DEFAULT, "بی‌صدا", false, false)
            ReminderAlertMode.PERSISTENT_URGENT -> Quad(NotificationManager.IMPORTANCE_HIGH, "آلارم فوری", true, true)
        }
        val channel = NotificationChannel(
            channelId,
            "${context.getString(R.string.reminder_channel_name)} ($nameSuffix)",
            importance
        ).apply {
            description = context.getString(R.string.reminder_channel_desc)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            enableLights(true)
            enableVibration(vibrate)
            setShowBadge(true)
            if (bypassDnd && manager.isNotificationPolicyAccessGranted) {
                setBypassDnd(true)
            }
            if (vibrate) {
                vibrationPattern = if (mode == ReminderAlertMode.PERSISTENT_URGENT) {
                    longArrayOf(0, 500, 220, 500, 220, 700)
                } else {
                    longArrayOf(0, 260, 140, 320)
                }
            }
            when (mode) {
                ReminderAlertMode.VIBRATE_ONLY,
                ReminderAlertMode.SILENT_BANNER -> setSound(null, null)
                ReminderAlertMode.PERSISTENT_URGENT -> {
                    val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                        ?: Settings.System.DEFAULT_ALARM_ALERT_URI
                    setSound(
                        alarmUri,
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                }
                ReminderAlertMode.SOUND_AND_VIBRATE -> {
                    val chimeUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                        ?: Settings.System.DEFAULT_NOTIFICATION_URI
                    setSound(
                        chimeUri,
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                }
            }
        }
        manager.createNotificationChannel(channel)
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    fun scheduleReminder(
        reminder: ReminderEntity,
        defaultAlertMode: ReminderAlertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
        allowMissedCatchUp: Boolean = false
    ): ReminderScheduleOutcome {
        if (!reminder.isActive) {
            return ReminderScheduleOutcome(
                scheduled = false,
                isExact = false,
                usedAlarmClock = false,
                stateCode = "INACTIVE",
                errorMessageFa = "یادآور غیرفعال است."
            )
        }
        val now = System.currentTimeMillis()
        if (!allowMissedCatchUp && reminder.triggerAtUtc <= now - 30_000L) {
            return ReminderScheduleOutcome(
                scheduled = false,
                isExact = false,
                usedAlarmClock = false,
                stateCode = "EXPIRED",
                errorMessageFa = "زمان یادآور گذشته است."
            )
        }

        val resolvedMode = runCatching {
            ReminderAlertMode.valueOf(reminder.alertMode)
        }.getOrDefault(defaultAlertMode)

        ensureNotificationChannel(resolvedMode)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerPendingIntent = buildTriggerPendingIntent(
            reminderId = reminder.id,
            allowFsiForTest = reminder.isTestReminder,
            ownerId = reminder.ownerId
        )
        val triggerAt = reminder.triggerAtUtc.coerceAtLeast(now + 2_000L)

        val useAlarmClock = resolvedMode == ReminderAlertMode.PERSISTENT_URGENT ||
            resolvedMode == ReminderAlertMode.SOUND_AND_VIBRATE ||
            reminder.isImportant

        return try {
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
            if (canExact && useAlarmClock) {
                exactAlarmSecurityExceptionHookForTest?.invoke()
                // setAlarmClock wakes Doze aggressively on screen-off & displays system alarm indicator
                val showIntent = PendingIntent.getActivity(
                    context,
                    ReminderConstants.requestCodeFor(reminder.id, 9),
                    Intent(context, ReminderAlarmActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                        putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminder.id)
                        putExtra(ReminderConstants.EXTRA_OWNER_ID, reminder.ownerId)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                alarmManager.setAlarmClock(
                    AlarmManager.AlarmClockInfo(triggerAt, showIntent),
                    triggerPendingIntent
                )
                ReminderScheduleOutcome(
                    scheduled = true,
                    isExact = true,
                    usedAlarmClock = true,
                    stateCode = "SCHEDULED_EXACT",
                    scheduledForUtc = triggerAt
                )
            } else if (canExact) {
                exactAlarmSecurityExceptionHookForTest?.invoke()
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, triggerPendingIntent)
                ReminderScheduleOutcome(
                    scheduled = true,
                    isExact = true,
                    usedAlarmClock = false,
                    stateCode = "SCHEDULED_EXACT",
                    scheduledForUtc = triggerAt
                )
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, triggerPendingIntent)
                ReminderScheduleOutcome(
                    scheduled = true,
                    isExact = false,
                    usedAlarmClock = false,
                    stateCode = "SCHEDULED_INEXACT",
                    scheduledForUtc = triggerAt,
                    errorMessageFa = "مجوز آلارم دقیق فعال نیست؛ با زمان‌بندی تقریبی ثبت شد."
                )
            }
        } catch (se: SecurityException) {
            android.util.Log.w("ReminderScheduler", "SecurityException scheduling exact alarm for id=${reminder.id}: ${se.message}")
            val errDetail = "خطای SecurityException هنگام تنظیم آلارم دقیق (${se.javaClass.simpleName}): با زمان‌بندی تقریبی ثبت شد."
            return try {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, triggerPendingIntent)
                ReminderScheduleOutcome(
                    scheduled = true,
                    isExact = false,
                    usedAlarmClock = false,
                    stateCode = "SCHEDULED_INEXACT",
                    scheduledForUtc = triggerAt,
                    errorMessageFa = errDetail,
                    securityExceptionOccurred = true
                )
            } catch (e: Exception) {
                ReminderScheduleOutcome(
                    scheduled = false,
                    isExact = false,
                    usedAlarmClock = false,
                    stateCode = "FAILED",
                    errorMessageFa = "خطای SecurityException و شکست زمان‌بندی جایگزین: ${e.localizedMessage ?: se.localizedMessage.orEmpty()}",
                    securityExceptionOccurred = true
                )
            }
        } catch (e: Exception) {
            ReminderScheduleOutcome(
                scheduled = false,
                isExact = false,
                usedAlarmClock = false,
                stateCode = "FAILED",
                errorMessageFa = e.localizedMessage ?: "خطا در زمان‌بندی آلارم"
            )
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

    fun cancelReminder(reminderId: Long, ownerId: String = "") {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(buildTriggerPendingIntent(reminderId, ownerId = ownerId))
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancel(ReminderConstants.notificationIdFor(reminderId))
        ReminderAlarmBus.emitDismissed(reminderId)
    }

    private fun buildTriggerPendingIntent(
        reminderId: Long,
        allowFsiForTest: Boolean = false,
        ownerId: String = ""
    ): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_TRIGGER
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminderId)
            putExtra(ReminderConstants.EXTRA_ALLOW_FSI_FOR_TEST, allowFsiForTest)
            if (ownerId.isNotBlank()) putExtra(ReminderConstants.EXTRA_OWNER_ID, ownerId)
        }
        return PendingIntent.getBroadcast(
            context,
            ReminderConstants.requestCodeFor(reminderId, 10),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        @Volatile
        internal var exactAlarmSecurityExceptionHookForTest: (() -> Unit)? = null
    }
}
