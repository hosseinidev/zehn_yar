package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import com.example.reminders.ReminderAlarmBus
import com.example.reminders.ReminderConstants
import com.example.reminders.ReminderReceiver
import com.example.reminders.ReminderScheduler
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4AlarmDeliveryTest {

    private lateinit var context: Context
    private lateinit var singletonDb: AppDatabase
    private lateinit var nm: NotificationManager
    private lateinit var scheduler: ReminderScheduler

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        singletonDb = AppDatabase.getInstance(context)
        nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        scheduler = ReminderScheduler(context)
        ReminderAlarmBus.clearQueue()
        shadowOf(nm).setNotificationsEnabled(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        }
        scheduler.ensureNotificationChannel(ReminderAlertMode.SOUND_AND_VIBRATE)
    }

    @After
    fun tearDown() {
        ReminderAlarmBus.clearQueue()
        runBlocking {
            singletonDb.reminderDao().getAllRemindersOnce("").forEach {
                scheduler.cancelReminder(it.id)
                singletonDb.reminderDao().deleteReminderByIdForOwner(it.id, "")
            }
            singletonDb.notificationDeliveryLogDao().pruneOlderThan(Long.MAX_VALUE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        }
        shadowOf(nm).setNotificationsEnabled(true)
    }

    private suspend fun waitForAsync(condition: suspend () -> Boolean) {
        repeat(60) {
            if (condition()) return
            delay(50)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `ReminderAlarmBus queues multiple simultaneous alarms FIFO and dismiss advances queue`() {
        ReminderAlarmBus.clearQueue()
        ReminderAlarmBus.emitTriggered(101L)
        ReminderAlarmBus.emitTriggered(102L)
        ReminderAlarmBus.emitTriggered(101L) // duplicate id does not double-queue

        assertEquals(listOf(101L, 102L), ReminderAlarmBus.activeQueue.value)

        ReminderAlarmBus.emitDismissed(101L)
        assertEquals(listOf(102L), ReminderAlarmBus.activeQueue.value)

        ReminderAlarmBus.emitDismissed(102L)
        assertTrue(ReminderAlarmBus.activeQueue.value.isEmpty())
    }

    @Test
    fun `blocked notification still emits foreground queue without marking recentTriggerTimestamps, then recovers cleanly with FLAG_ONLY_ALERT_ONCE cleared`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "")
        val repo = ZehnYarRepository(singletonDb, prefsRepo, ownerId = "")
        val now = System.currentTimeMillis()
        val remId = repo.createReminder(
            ReminderEntity(
                title = "یادآور حیاتی تست",
                triggerAtUtc = now + 60_000L,
                baseTriggerAtUtc = now + 60_000L,
                repeatRule = RecurrenceRule.NONE.name,
                alertMode = ReminderAlertMode.SOUND_AND_VIBRATE.name,
                isActive = true,
                isFired = false
            )
        )

        // Block notification permission first
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        }
        nm.cancelAll()

        val receiver = ReminderReceiver()
        receiver.onReceive(
            context,
            Intent(context, ReminderReceiver::class.java).apply {
                action = ReminderConstants.ACTION_TRIGGER
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, remId)
            }
        )

        waitForAsync {
            ReminderAlarmBus.activeQueue.value.contains(remId) &&
                prefsRepo.getSnapshot().lastNotificationSkipReasonFa.isNotBlank()
        }

        // Foreground dialog queue received the trigger even while notification was denied
        assertTrue(ReminderAlarmBus.activeQueue.value.contains(remId))
        assertTrue(shadowOf(nm).allNotifications.isEmpty())
        val afterBlocked = repo.getReminderById(remId)!!
        assertTrue(afterBlocked.isActive)
        assertFalse(afterBlocked.isFired)
        assertTrue(prefsRepo.getSnapshot().lastNotificationSkipReasonFa.isNotBlank())

        // Grant permission immediately (< 15s) and re-trigger: recentTriggerTimestamps MUST NOT suppress recovery!
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        }
        scheduler.ensureNotificationChannel(ReminderAlertMode.SOUND_AND_VIBRATE)
        ReminderAlarmBus.clearQueue()

        receiver.onReceive(
            context,
            Intent(context, ReminderReceiver::class.java).apply {
                action = ReminderConstants.ACTION_TRIGGER
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, remId)
            }
        )

        waitForAsync { repo.getReminderById(remId)?.isFired == true }

        val posted = shadowOf(nm).allNotifications
        assertTrue(posted.isNotEmpty())
        assertEquals(0, posted.first().flags and Notification.FLAG_ONLY_ALERT_ONCE)
        val afterRecovered = repo.getReminderById(remId)!!
        assertTrue(afterRecovered.isFired)
        assertFalse(afterRecovered.isActive)
        assertEquals("", prefsRepo.getSnapshot().lastNotificationSkipReasonFa)
    }
}
