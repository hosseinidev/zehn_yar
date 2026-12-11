package com.example.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_TIMEZONE_CHANGED &&
            action != Intent.ACTION_TIME_CHANGED
        ) return

        val pendingResult: BroadcastReceiver.PendingResult? = goAsync()
        val appContext = context.applicationContext
        val db = AppDatabase.getInstance(appContext)
        val prefsRepo = UserPreferencesRepository(appContext)
        val repo = ZehnYarRepository(db, prefsRepo)
        val scheduler = ReminderScheduler(appContext)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = prefsRepo.getSnapshot()
                val remindersToSchedule = if (action == Intent.ACTION_TIMEZONE_CHANGED && prefs.autoSyncDeviceTimeZone) {
                    val previousZone = prefsRepo.getLastSyncedTimeZone().ifBlank { prefs.timeZoneId }
                    val newZoneId = JalaliCalendar.deviceZoneId()
                    prefsRepo.syncStoredTimeZoneIfAuto(newZoneId)
                    repo.reanchorSchedulesForTimeZoneChange(newZoneId, previousZone)
                } else {
                    repo.getPendingReminders()
                }

                val now = System.currentTimeMillis()
                remindersToSchedule.forEach { rem ->
                    val rule = runCatching { RecurrenceRule.valueOf(rem.repeatRule) }
                        .getOrDefault(RecurrenceRule.NONE)
                    if (rem.triggerAtUtc <= now - 30_000L) {
                        if (rule != RecurrenceRule.NONE) {
                            val tzId = rem.scheduledTimeZoneId.ifBlank { prefs.timeZoneId }
                            var nextUtc = rem.triggerAtUtc
                            var guards = 0
                            while (nextUtc <= now + 10_000L && guards < 500) {
                                nextUtc = JalaliCalendar.addRecurrenceUtc(
                                    baseUtcMillis = nextUtc,
                                    ruleName = rule.name,
                                    interval = rem.repeatInterval.coerceAtLeast(1),
                                    timeZoneId = tzId
                                )
                                guards++
                            }
                            val advanced = rem.copy(triggerAtUtc = nextUtc, isFired = false)
                            repo.updateReminder(advanced)
                            scheduler.scheduleReminder(advanced, prefs.reminderAlertMode)
                        } else if (rem.triggerAtUtc >= now - 7L * 86_400_000L) {
                            // Catch up recently missed one-off alarm once after device reboot
                            scheduler.scheduleReminder(rem, prefs.reminderAlertMode, allowMissedCatchUp = true)
                        } else {
                            // Expire very stale (>7d) one-off reminder so AlarmManager stays clean
                            repo.updateReminder(rem.copy(isActive = false))
                        }
                    } else {
                        scheduler.scheduleReminder(rem, prefs.reminderAlertMode)
                    }
                }
            } finally {
                pendingResult?.finish()
            }
        }
    }
}
