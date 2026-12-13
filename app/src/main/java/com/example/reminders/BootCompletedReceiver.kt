package com.example.reminders

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.core.data.db.AppDatabase
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ActiveOwnerResolver
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != Intent.ACTION_TIMEZONE_CHANGED &&
            action != Intent.ACTION_TIME_CHANGED &&
            action != AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        ) return

        val pendingResult: BroadcastReceiver.PendingResult? = goAsync()
        val appContext = context.applicationContext
        val ownerId = ActiveOwnerResolver.resolveActiveOwnerId(appContext)
        val db = AppDatabase.getInstance(appContext)
        val prefsRepo = UserPreferencesRepository(appContext, ownerId)
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = ownerId, appContext = appContext)
        val scheduler = ReminderScheduler(appContext)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = prefsRepo.getSnapshot()
                if (action == Intent.ACTION_TIMEZONE_CHANGED && prefs.autoSyncDeviceTimeZone) {
                    val previousZone = prefsRepo.getLastSyncedTimeZone().ifBlank { prefs.timeZoneId }
                    val newZoneId = JalaliCalendar.deviceZoneId()
                    prefsRepo.syncStoredTimeZoneIfAuto(newZoneId)
                    repo.reanchorSchedulesForTimeZoneChange(newZoneId, previousZone)
                }

                ReminderReconciler.reconcileAll(
                    context = appContext,
                    deliverMissedNotifications = action != Intent.ACTION_TIMEZONE_CHANGED,
                    targetOwnerId = ownerId
                )
                scheduler.schedulePeriodicReconciliation()
            } finally {
                pendingResult?.finish()
            }
        }
    }
}
