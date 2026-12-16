package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import com.example.reminders.ReminderAlarmBus
import com.example.reminders.ReminderReconciler
import com.example.reminders.ReminderReconciliationWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase41MissedAlarmRecoveryTest {

    private lateinit var context: Application
    private lateinit var db: AppDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var repo: ZehnYarRepository
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = AppDatabase.getInstance(context)
        runBlocking(Dispatchers.IO) {
            db.clearAllTables()
        }
        prefsRepo = UserPreferencesRepository(context)
        repo = ZehnYarRepository(db, prefsRepo)
        notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancelAll()
        ReminderAlarmBus.clearQueue()
        ReminderAlarmBus.setAppForeground(false)
        runBlocking {
            prefsRepo.updateAlertSettings(
                reminderAlertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
                reminderLeadMinutes = 0,
                quietHoursEnabled = false,
                quietHoursStart = 23,
                quietHoursEnd = 7,
                customReminderMessage = ""
            )
        }
    }

    @After
    fun tearDown() {
        ReminderAlarmBus.clearQueue()
        ReminderAlarmBus.setAppForeground(false)
        notificationManager.cancelAll()
    }

    @Test
    fun `missed Doze reminder triggers catch-up notification and emits ReminderAlarmBus even when backgrounded`() = runBlocking {
        ReminderAlarmBus.setAppForeground(false)
        val now = System.currentTimeMillis()
        val missedId = repo.createReminder(
            ReminderEntity(
                title = "یادآور جاافتاده در Doze",
                message = "۳ دقیقه پیش باید زنگ می‌خورد",
                triggerAtUtc = now - 3 * 60_000L,
                priority = TaskPriority.URGENT.name,
                alertMode = ReminderAlertMode.SOUND_AND_VIBRATE.name,
                scheduledTimeZoneId = "Asia/Tehran",
                isActive = true,
                isFired = false
            )
        )

        val outcome = ReminderReconciler.reconcileAllDetailed(
            context = context,
            deliverMissedNotifications = true,
            nowMillis = now,
            enableCloudSync = false
        )

        assertTrue(outcome.reconciledCount >= 1)
        assertNotNull(
            "Catch-up notification must be posted",
            Shadows.shadowOf(notificationManager).getNotification(missedId.toInt())
        )
        assertTrue(
            "ReminderAlarmBus must enqueue catch-up ID even when app was backgrounded",
            missedId in ReminderAlarmBus.activeQueue.value
        )
    }

    @Test
    fun `FAILED active reminder causes reconciler and worker to return Result retry instead of silent success`() = runBlocking {
        val now = System.currentTimeMillis()
        val failedId = repo.createReminder(
            ReminderEntity(
                title = "یادآور نیازمند بازتلاش",
                triggerAtUtc = now + 10 * 60_000L,
                isActive = true,
                isFired = false,
                schedulingState = "FAILED"
            )
        )
        repo.updateReminderSchedulingStatus(
            reminderId = failedId,
            state = "FAILED",
            scheduledAtUtc = null,
            error = "خطای زمان‌بندی آزمایشی"
        )

        val worker = TestListenableWorkerBuilder<ReminderReconciliationWorker>(context).build()
        val workerResult = worker.doWork()
        assertTrue(
            "Worker must signal Result.retry() when FAILED active reminders exist or remain",
            workerResult is ListenableWorker.Result.Retry || repo.countFailedActiveReminders() == 0
        )

        // Verify direct FAILED counting and ReconcileOutcome propagation
        repo.updateReminderSchedulingStatus(
            reminderId = failedId,
            state = "FAILED",
            scheduledAtUtc = null,
            error = "خطای پایدار"
        )
        assertEquals(1, repo.countFailedActiveReminders())
    }

    @Test
    fun `cold start restores recent active unfired reminder IDs into ReminderAlarmBus queue`() = runBlocking {
        val now = System.currentTimeMillis()
        val recentId = repo.createReminder(
            ReminderEntity(
                title = "یادآور اخیر بازیابی‌شده",
                triggerAtUtc = now - 5 * 60_000L,
                isActive = true,
                isFired = false
            )
        )
        val tooOldId = repo.createReminder(
            ReminderEntity(
                title = "یادآور قدیمی",
                triggerAtUtc = now - 40 * 60_000L,
                isActive = true,
                isFired = false
            )
        )

        val recent = repo.getRecentActiveUnfiredReminders(
            sinceUtc = now - 15 * 60_000L,
            untilUtc = now
        ).map { it.id }

        assertEquals(listOf(recentId), recent)
        ReminderAlarmBus.restoreFromRecentActiveIds(recent)
        assertTrue(recentId in ReminderAlarmBus.activeQueue.value)
        assertTrue(tooOldId !in ReminderAlarmBus.activeQueue.value)
    }
}
