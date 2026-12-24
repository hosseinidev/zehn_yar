package com.example

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.example.core.ai.configureAppCheck
import com.example.reminders.ReminderAlarmBus
import com.google.firebase.FirebaseApp
import java.util.concurrent.atomic.AtomicInteger

/**
 * Custom Application ensuring FirebaseApp and App Check are safely initialized
 * even when the process is woken up directly by background BroadcastReceivers or WorkManager,
 * and tracking foreground activity count for [ReminderAlarmBus].
 */
class ZehnYarApplication : Application() {

    private val startedActivities = AtomicInteger(0)

    override fun onCreate() {
        super.onCreate()
        runCatching {
            if (FirebaseApp.getApps(this).isEmpty()) {
                FirebaseApp.initializeApp(this)
            }
        }
        runCatching {
            configureAppCheck(this, null)
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

            override fun onActivityStarted(activity: Activity) {
                if (startedActivities.incrementAndGet() > 0) {
                    ReminderAlarmBus.setAppForeground(true)
                }
            }

            override fun onActivityResumed(activity: Activity) {
                ReminderAlarmBus.setAppForeground(true)
            }

            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivityStopped(activity: Activity) {
                if (startedActivities.updateAndGet { (it - 1).coerceAtLeast(0) } == 0) {
                    ReminderAlarmBus.setAppForeground(false)
                }
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
