package com.example.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.core.data.db.AppDatabase
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val db = AppDatabase.getInstance(appContext)
        val repo = ZehnYarRepository(db, UserPreferencesRepository(appContext))
        val scheduler = ReminderScheduler(appContext)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val pending = repo.getPendingReminders()
                pending.forEach { scheduler.scheduleReminder(it) }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
