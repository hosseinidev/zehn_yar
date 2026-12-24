package com.example

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import com.example.reminders.ReminderConstants
import com.example.reminders.ReminderReceiver
import com.example.reminders.ReminderReconciler
import com.example.reminders.ReminderReconciliationWorker
import com.example.reminders.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase13NotificationSystemTest {

    private lateinit var context: Application
    private lateinit var db: AppDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var repo: ZehnYarRepository
    private lateinit var scheduler: ReminderScheduler
    private lateinit var notificationManager: NotificationManager
    private lateinit var alarmManager: AlarmManager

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
        alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        notificationManager.cancelAll()
        Shadows.shadowOf(alarmManager).scheduledAlarms.clear()
        runBlocking {
            prefsRepo.updateAlertSettings(
                reminderAlertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
                reminderLeadMinutes = 0,
                quietHoursEnabled = false,
                quietHoursStart = 23,
                quietHoursEnd = 7,
                customReminderMessage = "فقط قدم اول را بردار"
            )
        }
    }

    @org.junit.After
    fun tearDown() {
        com.example.reminders.ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest = null
    }

    @Test
    fun `manifest declares USE_FULL_SCREEN_INTENT for controlled reminder alarms`() {
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val requested = pkgInfo.requestedPermissions?.toList().orEmpty()
        assertTrue(
            "USE_FULL_SCREEN_INTENT must be declared for Option A lockscreen reminder alarms",
            "android.permission.USE_FULL_SCREEN_INTENT" in requested
        )
    }

    @Test
    fun `reminder attaches ReminderAlarmActivity fullScreenIntent when permitted and delivers rich public notification`() = runBlocking {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        Shadows.shadowOf(powerManager).setIsInteractive(false)
        com.example.reminders.ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest = true

        val now = System.currentTimeMillis()
        val taskId = repo.createTask(
            TaskEntity(
                title = "ارسال گزارش فصلی",
                description = "جدول هزینه‌های سه‌ماهه پیوست شود",
                priority = TaskPriority.URGENT.name,
                scheduledAtUtc = now + 300_000L,
                scheduledTimeZoneId = "Asia/Tehran"
            )
        )
        val remId = repo.createReminder(
            ReminderEntity(
                taskId = taskId,
                title = "یادآوری: ارسال گزارش فصلی",
                message = "فایل PDF را به ایمیل مالی بفرست",
                triggerAtUtc = now + 60_000L,
                priority = TaskPriority.URGENT.name,
                alertMode = ReminderAlertMode.SOUND_AND_VIBRATE.name,
                scheduledTimeZoneId = "Asia/Tehran",
                isImportant = true,
                isActive = true
            )
        )

        val triggerIntent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_TRIGGER
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, remId)
        }
        ReminderReceiver().onReceive(context, triggerIntent)

        val shadowNm = Shadows.shadowOf(notificationManager)
        waitUntil { shadowNm.allNotifications.isNotEmpty() }

        val posted = shadowNm.getNotification(remId.toInt())
        assertNotNull("Expected lockscreen notification to be posted while screen is off", posted)
        assertNotNull("fullScreenIntent must be set for ReminderReceiver alarm when permitted", posted!!.fullScreenIntent)
        val fsiTargetIntent = Shadows.shadowOf(posted.fullScreenIntent).savedIntent
        assertEquals(
            com.example.reminders.ReminderAlarmActivity::class.java.name,
            fsiTargetIntent.component?.className
        )
        assertEquals(remId, fsiTargetIntent.getLongExtra(ReminderConstants.EXTRA_REMINDER_ID, -1L))
        assertEquals(Notification.VISIBILITY_PUBLIC, posted.visibility)

        val extras = posted.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        assertTrue("Notification title should contain reminder title: $title", "ارسال گزارش فصلی" in title)
        assertTrue("BigText should include description", "ایمیل مالی" in bigText)
        assertTrue("BigText should include due time label", "زمان سررسید:" in bigText)
        assertTrue("BigText should include importance & status", "اهمیت:" in bigText && "وضعیت:" in bigText)

        val channel = notificationManager.getNotificationChannel(ReminderConstants.CHANNEL_ID)
        assertNotNull(channel)
        assertTrue(channel!!.importance >= NotificationManager.IMPORTANCE_HIGH)
        assertEquals(Notification.VISIBILITY_PUBLIC, channel.lockscreenVisibility)

        val actionTitles = posted.actions.orEmpty().map { it.title.toString() }
        assertTrue("Expected انجام شد action", "انجام شد" in actionTitles)
        assertTrue("Expected ۱۰ دقیقه دیگر action", "۱۰ دقیقه دیگر" in actionTitles)
        assertTrue("Expected تغییر زمان action", "تغییر زمان" in actionTitles)
        assertTrue("Expected ۵ دقیقه دیگر action", "۵ دقیقه دیگر" in actionTitles)
        assertTrue("Expected ۳۰ دقیقه دیگر action", "۳۰ دقیقه دیگر" in actionTitles)
        assertTrue("Expected مشاهده جزئیات action", "مشاهده جزئیات" in actionTitles)

        val rescheduleAction = posted.actions.first { it.title.toString() == "تغییر زمان" }
        val rescheduleIntent = Shadows.shadowOf(rescheduleAction.actionIntent).savedIntent
        assertTrue(rescheduleIntent.getBooleanExtra(ReminderConstants.EXTRA_RESCHEDULE_MODE, false))
        assertEquals(remId, rescheduleIntent.getLongExtra(ReminderConstants.EXTRA_OPEN_REMINDER_ID, -1L))
    }

    @Test
    fun `denied fullScreenIntent falls back to high importance notification and test notification supports allowFullScreenIntentForTest`() = runBlocking {
        com.example.reminders.ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest = false
        val now = System.currentTimeMillis()
        val remId = repo.createReminder(
            ReminderEntity(
                title = "یادآوری بدون FSI",
                message = "نیاز به مجوز تمام‌صفحه",
                triggerAtUtc = now + 60_000L,
                priority = TaskPriority.HIGH.name,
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
        val shadowNm = Shadows.shadowOf(notificationManager)
        waitUntil { shadowNm.getNotification(remId.toInt()) != null }

        val postedDenied = shadowNm.getNotification(remId.toInt())!!
        assertNull("fullScreenIntent must be null when canUseFullScreenIntent() == false", postedDenied.fullScreenIntent)
        val actionTitles = postedDenied.actions.orEmpty().map { it.title.toString() }
        assertTrue("اجازه نمایش تمام‌صفحه action should be shown when FSI denied", "اجازه نمایش تمام‌صفحه" in actionTitles)
        val settingsAction = postedDenied.actions.first { it.title.toString() == "اجازه نمایش تمام‌صفحه" }
        val settingsIntent = Shadows.shadowOf(settingsAction.actionIntent).savedIntent
        assertEquals(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, settingsIntent.action)

        // Test notifications genuinely execute FSI when permitted and allowFullScreenIntentForTest = true
        com.example.reminders.ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest = true
        val fsiTestOutcome = com.example.reminders.ReminderNotificationPresenter.showTestNotificationDetailed(
            context = context,
            prefs = prefsRepo.getSnapshot(),
            allowFullScreenIntentForTest = true
        )
        val testNotifWithFsi = shadowNm.getNotification(999_991)
        assertNotNull(testNotifWithFsi)
        assertTrue(fsiTestOutcome.usedFullScreenIntent)
        assertNotNull("Test notification with allowFullScreenIntentForTest=true must attach fullScreenIntent", testNotifWithFsi!!.fullScreenIntent)
        val fsiTarget = Shadows.shadowOf(testNotifWithFsi.fullScreenIntent).savedIntent
        assertEquals(com.example.reminders.ReminderAlarmActivity::class.java.name, fsiTarget.component?.className)

        // Explicit opt-out via allowFullScreenIntentForTest = false omits FSI
        val noFsiTestOutcome = com.example.reminders.ReminderNotificationPresenter.showTestNotificationDetailed(
            context = context,
            prefs = prefsRepo.getSnapshot(),
            allowFullScreenIntentForTest = false
        )
        val testNotifWithoutFsi = shadowNm.getNotification(999_991)
        assertFalse(noFsiTestOutcome.usedFullScreenIntent)
        assertNull("Test notification with allowFullScreenIntentForTest=false must omit fullScreenIntent", testNotifWithoutFsi!!.fullScreenIntent)
    }

    @Test
    fun `snooze and complete notification actions reschedule cancel and update DB cleanly`() = runBlocking {
        val now = System.currentTimeMillis()
        val taskId = repo.createTask(
            TaskEntity(
                title = "تماس با بانک",
                priority = TaskPriority.HIGH.name,
                status = TaskStatus.TODO.name,
                scheduledAtUtc = now + 60_000L,
                scheduledTimeZoneId = "Asia/Tehran"
            )
        )
        val remId = repo.createReminder(
            ReminderEntity(
                taskId = taskId,
                title = "یادآوری: تماس با بانک",
                message = "پیگیری کارت جدید",
                triggerAtUtc = now + 60_000L,
                priority = TaskPriority.HIGH.name,
                scheduledTimeZoneId = "Asia/Tehran",
                isActive = true
            )
        )

        val receiver = ReminderReceiver()
        receiver.onReceive(context, Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_TRIGGER
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, remId)
        })
        val shadowNm = Shadows.shadowOf(notificationManager)
        waitUntil { shadowNm.getNotification(remId.toInt()) != null }

        // Snooze 30 minutes
        receiver.onReceive(context, Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_SNOOZE
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, remId)
            putExtra(ReminderConstants.EXTRA_SNOOZE_MINUTES, 30)
        })
        waitUntil {
            val r = runBlocking { repo.getReminderById(remId) }
            r != null && r.snoozeCount == 1 && shadowNm.getNotification(remId.toInt()) == null
        }

        val snoozed = repo.getReminderById(remId)!!
        assertTrue(snoozed.isActive)
        assertFalse(snoozed.isFired)
        assertTrue(snoozed.triggerAtUtc >= now + 28 * 60_000L)
        assertTrue(Shadows.shadowOf(alarmManager).scheduledAlarms.isNotEmpty())

        // Complete via notification action -> marks task DONE, cancels alarm & clears notification
        receiver.onReceive(context, Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_COMPLETE
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, remId)
        })
        waitUntil {
            val t = runBlocking { repo.getTaskById(taskId) }
            t?.status == TaskStatus.DONE.name
        }
        val remAfter = repo.getReminderById(remId)!!
        assertFalse(remAfter.isActive)
        assertEquals(0, Shadows.shadowOf(alarmManager).scheduledAlarms.size)
    }

    @Test
    fun `canceling reminder cancels both AlarmManager and displayed shade notification`() = runBlocking {
        val now = System.currentTimeMillis()
        val remId = repo.createReminder(
            ReminderEntity(
                title = "یادآوری قابل لغو",
                message = "تست پاکسازی",
                triggerAtUtc = now + 120_000L,
                scheduledTimeZoneId = "Asia/Tehran",
                isActive = true
            )
        )
        val entity = repo.getReminderById(remId)!!
        scheduler.scheduleReminder(entity)
        assertEquals(1, Shadows.shadowOf(alarmManager).scheduledAlarms.size)

        com.example.reminders.ReminderNotificationPresenter.showReminderNotification(
            context = context,
            reminder = entity,
            linkedTask = null,
            prefs = prefsRepo.getSnapshot()
        )
        val shadowNm = Shadows.shadowOf(notificationManager)
        assertNotNull(shadowNm.getNotification(remId.toInt()))

        scheduler.cancelReminder(remId)
        assertEquals(0, Shadows.shadowOf(alarmManager).scheduledAlarms.size)
        assertNull(shadowNm.getNotification(remId.toInt()))
    }

    @Test
    fun `reconciler worker delivers missed recent reminder once prevents duplicates and cleans done tasks`() = runBlocking {
        val now = System.currentTimeMillis()
        val doneTaskId = repo.createTask(
            TaskEntity(title = "کار تمام‌شده", status = TaskStatus.DONE.name)
        )
        val staleTaskRemId = repo.createReminder(
            ReminderEntity(
                taskId = doneTaskId,
                title = "یادآوری کار تکمیل‌شده",
                triggerAtUtc = now + 3600_000L,
                scheduledTimeZoneId = "Asia/Tehran",
                isActive = true
            )
        )
        val recentMissedId = repo.createReminder(
            ReminderEntity(
                title = "یادآور جاافتاده ۲ ساعته",
                message = "نباید گم شود",
                triggerAtUtc = now - 2 * 3600_000L,
                scheduledTimeZoneId = "Asia/Tehran",
                isActive = true,
                isFired = false
            )
        )

        val worker = TestListenableWorkerBuilder<ReminderReconciliationWorker>(context).build()
        val result = worker.doWork()
        assertTrue(result is ListenableWorker.Result.Success)

        val shadowNm = Shadows.shadowOf(notificationManager)
        assertNotNull(shadowNm.getNotification(recentMissedId.toInt()))
        val recentAfter = repo.getReminderById(recentMissedId)!!
        assertTrue(recentAfter.isFired)
        assertFalse(recentAfter.isActive)

        val doneRemAfter = repo.getReminderById(staleTaskRemId)!!
        assertFalse(doneRemAfter.isActive)

        // Second reconciliation pass must NOT duplicate already-fired notification
        notificationManager.cancelAll()
        ReminderReconciler.reconcileAll(context, deliverMissedNotifications = true)
        assertNull(shadowNm.getNotification(recentMissedId.toInt()))
    }

    @Test
    fun `quiet hours defers non-urgent reminder while letting urgent reminders alert immediately`() = runBlocking {
        val tz = TimeZone.getDefault().id
        val currentHour = Calendar.getInstance(TimeZone.getTimeZone(tz)).get(Calendar.HOUR_OF_DAY)
        val qStart = currentHour
        val qEnd = (currentHour + 2) % 24
        prefsRepo.updateAlertSettings(
            reminderAlertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
            reminderLeadMinutes = 0,
            quietHoursEnabled = true,
            quietHoursStart = qStart,
            quietHoursEnd = qEnd,
            customReminderMessage = ""
        )

        val now = System.currentTimeMillis()
        val normalRemId = repo.createReminder(
            ReminderEntity(
                title = "یادآوری عادی در ساعت سکوت",
                triggerAtUtc = now,
                priority = TaskPriority.LOW.name,
                isImportant = false,
                scheduledTimeZoneId = tz,
                isActive = true
            )
        )
        val urgentRemId = repo.createReminder(
            ReminderEntity(
                title = "یادآوری فوری دارو",
                triggerAtUtc = now,
                priority = TaskPriority.URGENT.name,
                isImportant = true,
                scheduledTimeZoneId = tz,
                isActive = true
            )
        )

        val receiver = ReminderReceiver()
        receiver.onReceive(context, Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_TRIGGER
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, normalRemId)
        })
        receiver.onReceive(context, Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_TRIGGER
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, urgentRemId)
        })

        val shadowNm = Shadows.shadowOf(notificationManager)
        waitUntil {
            val n = runBlocking { repo.getReminderById(normalRemId) }
            n != null && n.triggerAtUtc > now + 30 * 60_000L && shadowNm.getNotification(urgentRemId.toInt()) != null
        }

        assertNull("Non-urgent reminder should be deferred during quiet hours", shadowNm.getNotification(normalRemId.toInt()))
        assertNotNull("Urgent reminder must still deliver during quiet hours", shadowNm.getNotification(urgentRemId.toInt()))
    }

    @Test
    fun `concurrent reminders at identical timestamp post separate notifications without collision`() = runBlocking {
        val now = System.currentTimeMillis()
        val rem1 = repo.createReminder(
            ReminderEntity(
                title = "یادآور اول همزمان",
                triggerAtUtc = now + 10_000L,
                repeatRule = RecurrenceRule.NONE.name,
                scheduledTimeZoneId = "Asia/Tehran",
                isActive = true
            )
        )
        val rem2 = repo.createReminder(
            ReminderEntity(
                title = "یادآور دوم همزمان",
                triggerAtUtc = now + 10_000L,
                repeatRule = RecurrenceRule.NONE.name,
                scheduledTimeZoneId = "Asia/Tehran",
                isActive = true
            )
        )

        val receiver = ReminderReceiver()
        receiver.onReceive(context, Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_TRIGGER
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, rem1)
        })
        receiver.onReceive(context, Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_TRIGGER
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, rem2)
        })

        val shadowNm = Shadows.shadowOf(notificationManager)
        waitUntil {
            shadowNm.getNotification(rem1.toInt()) != null && shadowNm.getNotification(rem2.toInt()) != null
        }
        assertEquals(2, shadowNm.allNotifications.size)
    }

    private fun waitUntil(timeoutMs: Long = 3_500L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(30L)
        }
        assertTrue("Condition was not satisfied within ${timeoutMs}ms", condition())
    }
}
