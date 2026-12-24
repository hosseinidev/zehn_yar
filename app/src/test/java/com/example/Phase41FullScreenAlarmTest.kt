package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.UnifiedReminderService
import com.example.core.data.repo.ZehnYarRepository
import com.example.reminders.ReminderAlarmActivity
import com.example.reminders.ReminderAlarmBus
import com.example.reminders.ReminderConstants
import com.example.reminders.ReminderNotificationPresenter
import com.example.reminders.ReminderReceiver
import com.example.reminders.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase41FullScreenAlarmTest {

    private lateinit var context: Application
    private lateinit var db: AppDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var repo: ZehnYarRepository
    private lateinit var scheduler: ReminderScheduler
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
        scheduler = ReminderScheduler(context)
        notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancelAll()
        ReminderAlarmBus.clearQueue()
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
        ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest = null
        ReminderAlarmBus.clearQueue()
        notificationManager.cancelAll()
    }

    @Test
    fun `manifest declares controlled USE_FULL_SCREEN_INTENT permission`() {
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val permissions = pkgInfo.requestedPermissions?.toList().orEmpty()
        assertTrue(
            "USE_FULL_SCREEN_INTENT must be declared for lockscreen reminder alarms",
            "android.permission.USE_FULL_SCREEN_INTENT" in permissions
        )
    }

    @Test
    fun `reminder attaches ReminderAlarmActivity fullScreenIntent across SOUND VIBRATE and URGENT modes when permitted`() = runBlocking {
        ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest = true
        val now = System.currentTimeMillis()

        val modes = listOf(
            ReminderAlertMode.SOUND_AND_VIBRATE,
            ReminderAlertMode.VIBRATE_ONLY,
            ReminderAlertMode.PERSISTENT_URGENT
        )

        modes.forEachIndexed { idx, mode ->
            val remId = repo.createReminder(
                ReminderEntity(
                    title = "یادآور تمام‌صفحه $idx",
                    message = "تست حالت ${mode.name}",
                    triggerAtUtc = now + 60_000L + idx * 1_000L,
                    priority = TaskPriority.URGENT.name,
                    alertMode = mode.name,
                    scheduledTimeZoneId = "Asia/Tehran",
                    isActive = true,
                    isTestReminder = false
                )
            )
            val rem = repo.getReminderById(remId)!!
            val outcome = ReminderNotificationPresenter.showReminderNotificationDetailed(
                context = context,
                reminder = rem,
                linkedTask = null,
                prefs = prefsRepo.getSnapshot(),
                isCatchUp = false,
                allowFullScreenIntent = true
            )
            assertTrue(outcome.delivered)
            assertTrue(outcome.usedFullScreenIntent)
            assertFalse(outcome.fullScreenPermissionMissing)

            val posted = Shadows.shadowOf(notificationManager).getNotification(remId.toInt())
            assertNotNull("Expected notification for mode $mode", posted)
            assertNotNull("fullScreenIntent must be set for mode $mode", posted!!.fullScreenIntent)
            val savedIntent = Shadows.shadowOf(posted.fullScreenIntent).savedIntent
            assertEquals(ReminderAlarmActivity::class.java.name, savedIntent.component?.className)
            assertEquals(remId, savedIntent.getLongExtra(ReminderConstants.EXTRA_REMINDER_ID, -1L))
        }
    }

    @Test
    fun `denied FSI permission on API 34+ omits fullScreenIntent uses high importance and adds settings action`() = runBlocking {
        ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest = false
        val now = System.currentTimeMillis()
        val remId = repo.createReminder(
            ReminderEntity(
                title = "یادآور بدون مجوز تمام‌صفحه",
                message = "بررسی دکمه تنظیمات",
                triggerAtUtc = now + 60_000L,
                priority = TaskPriority.HIGH.name,
                alertMode = ReminderAlertMode.PERSISTENT_URGENT.name,
                scheduledTimeZoneId = "Asia/Tehran",
                isActive = true,
                isTestReminder = false
            )
        )
        val rem = repo.getReminderById(remId)!!
        val outcome = ReminderNotificationPresenter.showReminderNotificationDetailed(
            context = context,
            reminder = rem,
            linkedTask = null,
            prefs = prefsRepo.getSnapshot(),
            isCatchUp = false,
            allowFullScreenIntent = true
        )

        assertTrue(outcome.delivered)
        assertFalse(outcome.usedFullScreenIntent)
        assertTrue(outcome.fullScreenPermissionMissing)

        val posted = Shadows.shadowOf(notificationManager).getNotification(remId.toInt())!!
        assertNull("fullScreenIntent must be null when FSI permission is denied", posted.fullScreenIntent)
        val channel = notificationManager.getNotificationChannel(ReminderConstants.CHANNEL_URGENT)
        assertNotNull(channel)
        assertTrue(channel!!.importance >= NotificationManager.IMPORTANCE_HIGH)

        val allowAction = posted.actions.orEmpty().firstOrNull {
            it.title.toString() == "اجازه نمایش تمام‌صفحه"
        }
        assertNotNull("Heads-up fallback must include settings action to grant FSI", allowAction)
        val settingsIntent = Shadows.shadowOf(allowAction!!.actionIntent).savedIntent
        assertEquals(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, settingsIntent.action)
    }

    @Test
    fun `test notifications execute FSI when allowFullScreenIntentForTest is true while SILENT_BANNER omits FSI and health report exposes FSI status`() = runBlocking {
        ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest = true
        val testOutcomeWithFsi = ReminderNotificationPresenter.showTestNotificationDetailed(
            context = context,
            prefs = prefsRepo.getSnapshot(),
            allowFullScreenIntentForTest = true
        )
        val testNotifWithFsi = Shadows.shadowOf(notificationManager).getNotification(999_991)
        assertNotNull(testNotifWithFsi)
        assertTrue(testOutcomeWithFsi.usedFullScreenIntent)
        assertNotNull("Test notification must attach fullScreenIntent when allowFullScreenIntentForTest=true", testNotifWithFsi!!.fullScreenIntent)

        val testOutcomeOptOut = ReminderNotificationPresenter.showTestNotificationDetailed(
            context = context,
            prefs = prefsRepo.getSnapshot(),
            allowFullScreenIntentForTest = false
        )
        val testNotifOptOut = Shadows.shadowOf(notificationManager).getNotification(999_991)
        assertFalse(testOutcomeOptOut.usedFullScreenIntent)
        assertNull("Test notification must omit fullScreenIntent when allowFullScreenIntentForTest=false", testNotifOptOut!!.fullScreenIntent)

        val silentId = repo.createReminder(
            ReminderEntity(
                title = "یادآور بی‌صدا",
                triggerAtUtc = System.currentTimeMillis() + 60_000L,
                alertMode = ReminderAlertMode.SILENT_BANNER.name,
                scheduledTimeZoneId = "Asia/Tehran",
                isActive = true
            )
        )
        val silentOutcome = ReminderNotificationPresenter.showReminderNotificationDetailed(
            context = context,
            reminder = repo.getReminderById(silentId)!!,
            linkedTask = null,
            prefs = prefsRepo.getSnapshot(),
            allowFullScreenIntent = true
        )
        assertFalse(silentOutcome.usedFullScreenIntent)
        assertNull(Shadows.shadowOf(notificationManager).getNotification(silentId.toInt())?.fullScreenIntent)

        ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest = false
        val service = UnifiedReminderService(context, repo, prefsRepo, scheduler)
        val report = service.inspectHealthReport()
        assertFalse(report.fullScreenIntentAllowed)
        assertFalse(scheduler.checkCapabilities().isFullyReadyForLockScreen)
    }

    @Test
    fun `ReminderReceiver still emits ReminderAlarmBus event even when POST_NOTIFICATIONS is denied`() = runBlocking {
        Shadows.shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val remId = repo.createReminder(
            ReminderEntity(
                title = "یادآور بدون مجوز اعلان",
                message = "نباید گم شود",
                triggerAtUtc = System.currentTimeMillis() + 60_000L,
                priority = TaskPriority.URGENT.name,
                alertMode = ReminderAlertMode.SOUND_AND_VIBRATE.name,
                scheduledTimeZoneId = "Asia/Tehran",
                isActive = true
            )
        )

        ReminderReceiver().onReceive(
            context,
            Intent(context, ReminderReceiver::class.java).apply {
                action = ReminderConstants.ACTION_TRIGGER
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, remId)
            }
        )

        val deadline = System.currentTimeMillis() + 3_500L
        while (remId !in ReminderAlarmBus.activeQueue.value && System.currentTimeMillis() < deadline) {
            Thread.sleep(25L)
        }
        assertTrue(
            "ReminderAlarmBus must emit & enqueue triggered ID even if POST_NOTIFICATIONS is denied",
            remId in ReminderAlarmBus.activeQueue.value
        )
        assertNull(Shadows.shadowOf(notificationManager).getNotification(remId.toInt()))
    }
}
