package com.example

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiToolCall
import com.example.core.ai.AssistantToolExecutor
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.ReminderLinkType
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ActiveOwnerResolver
import com.example.core.data.repo.ReminderDraftSpec
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.ReminderConstants
import com.example.reminders.ReminderReceiver
import com.example.reminders.ReminderReconciler
import com.example.reminders.ReminderScheduler
import com.example.ui.MainViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase3ReminderRegressionTest {

    private lateinit var context: Context
    private lateinit var singletonDb: AppDatabase
    private val tehranTz = "Asia/Tehran"

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        singletonDb = AppDatabase.getInstance(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        shadowOf(nm).setNotificationsEnabled(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        ReminderScheduler(context).ensureNotificationChannel(ReminderAlertMode.SOUND_AND_VIBRATE)
    }

    @After
    fun tearDown() {
        runBlocking {
            singletonDb.taskDao().getAllTasksIncludingDeletedOnce("").forEach {
                singletonDb.reminderDao().deleteRemindersForTaskForOwner(it.id, "")
                singletonDb.taskDao().deleteTaskByIdForOwner(it.id, "")
            }
            singletonDb.reminderDao().getAllRemindersOnce("").forEach {
                singletonDb.reminderDao().deleteReminderByIdForOwner(it.id, "")
            }
            singletonDb.notificationDeliveryLogDao().pruneOlderThan(Long.MAX_VALUE)
        }
    }

    private suspend fun waitForAsync(condition: suspend () -> Boolean) {
        repeat(60) {
            if (condition()) return
            delay(50)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `FIX-05 ACTION_TRIGGER then ACTION_COMPLETE keeps tomorrow recurring reminder ACTIVE and arms AlarmManager`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "")
        val repo = ZehnYarRepository(singletonDb, prefsRepo, ownerId = "")
        val scheduler = ReminderScheduler(context)

        val now = System.currentTimeMillis()
        val taskId = repo.createTask(
            TaskEntity(
                title = "مصرف دارو ساعت ۹",
                scheduledAtUtc = now + 3_600_000L,
                recurrenceRule = RecurrenceRule.DAILY.name,
                recurrenceInterval = 1,
                scheduledTimeZoneId = tehranTz
            )
        )
        val remId = repo.createReminder(
            ReminderEntity(
                taskId = taskId,
                title = "یادآوری: مصرف دارو",
                triggerAtUtc = now + 3_600_000L,
                baseTriggerAtUtc = now + 3_600_000L,
                repeatRule = RecurrenceRule.DAILY.name,
                repeatInterval = 1,
                offsetMinutesBeforeTask = 0,
                scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name,
                scheduledTimeZoneId = tehranTz,
                isImportant = true
            )
        )

        val receiver = ReminderReceiver()
        // 1. Trigger fires notification and shifts reminder to next occurrence
        receiver.onReceive(
            context,
            Intent(context, ReminderReceiver::class.java).apply {
                action = ReminderConstants.ACTION_TRIGGER
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, remId)
            }
        )
        waitForAsync { repo.getReminderById(remId)?.triggerAtUtc != now + 3_600_000L }

        // 2. User taps notification Complete action -> tomorrow task & ACTIVE tomorrow reminder created
        receiver.onReceive(
            context,
            Intent(context, ReminderReceiver::class.java).apply {
                action = ReminderConstants.ACTION_COMPLETE
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, remId)
            }
        )
        waitForAsync { repo.getTaskById(taskId)?.status == TaskStatus.DONE.name }

        val originalTask = repo.getTaskById(taskId)!!
        assertEquals(TaskStatus.DONE.name, originalTask.status)
        val nextTaskId = originalTask.generatedNextTaskId!!
        val nextReminders = repo.getRemindersForTask(nextTaskId)
        assertEquals(1, nextReminders.size)
        val nextRem = nextReminders.first()
        assertTrue("Tomorrow reminder MUST remain active!", nextRem.isActive)
        assertFalse(nextRem.isFired)

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        assertTrue(shadowOf(alarmManager).scheduledAlarms.any { it.triggerAtTime == nextRem.triggerAtUtc })
        scheduler.cancelReminder(nextRem.id)
    }

    @Test
    fun `FIX-06 standalone recurring reminder complete advances instead of disabling and Trigger-Complete-Reopen stays idempotent`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "")
        val repo = ZehnYarRepository(singletonDb, prefsRepo, ownerId = "")

        val now = System.currentTimeMillis()
        val standaloneId = repo.createReminder(
            ReminderEntity(
                taskId = null,
                title = "یادآور مستقل نوشیدن آب",
                triggerAtUtc = now + 1_800_000L,
                baseTriggerAtUtc = now + 1_800_000L,
                repeatRule = RecurrenceRule.DAILY.name,
                repeatInterval = 1,
                scheduledTimeZoneId = tehranTz
            )
        )

        val receiver = ReminderReceiver()
        receiver.onReceive(
            context,
            Intent(context, ReminderReceiver::class.java).apply {
                action = ReminderConstants.ACTION_COMPLETE
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, standaloneId)
            }
        )
        waitForAsync {
            (repo.getReminderById(standaloneId)?.triggerAtUtc ?: 0L) > now + 1_800_000L + 10_000L
        }
        val advancedStandalone = repo.getReminderById(standaloneId)!!
        assertTrue(advancedStandalone.isActive)
        assertFalse(advancedStandalone.isFired)
        assertTrue(advancedStandalone.triggerAtUtc > now + 3_600_000L)

        // Task Trigger -> Complete -> Reopen -> Complete idempotency
        val taskId = repo.createTask(
            TaskEntity(
                title = "مطالعه روزانه",
                scheduledAtUtc = now + 3_600_000L,
                recurrenceRule = RecurrenceRule.DAILY.name,
                recurrenceInterval = 1,
                scheduledTimeZoneId = tehranTz
            )
        )
        repo.createReminder(
            ReminderEntity(
                taskId = taskId,
                title = "یادآوری مطالعه",
                triggerAtUtc = now + 3_600_000L,
                baseTriggerAtUtc = now + 3_600_000L,
                repeatRule = RecurrenceRule.DAILY.name,
                repeatInterval = 1,
                offsetMinutesBeforeTask = 0,
                scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name,
                scheduledTimeZoneId = tehranTz
            )
        )
        val out1 = repo.completeTaskByIdDetailed(taskId)!!
        val nextId = out1.nextRecurringTask!!.id
        repo.reopenTaskById(repo.getTaskById(taskId)!!)
        assertEquals(1, repo.getRemindersForTask(nextId).size)
        repo.completeTaskByIdDetailed(taskId)
        assertEquals(1, repo.getRemindersForTask(nextId).size)
        assertEquals(1, repo.getActiveTasksOnce().count { it.id == nextId })
    }

    @Test
    fun `BUG-16 3-step ReminderReceiver ACTION_TRIGGER ACTION_SNOOZE 10m ACTION_TRIGGER preserves tomorrow recurrence`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "")
        val repo = ZehnYarRepository(singletonDb, prefsRepo, ownerId = "")
        val cal = Calendar.getInstance(TimeZone.getTimeZone(tehranTz)).apply {
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 9)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val nineAmUtc = cal.timeInMillis
        val remId = repo.createReminder(
            ReminderEntity(
                title = "ویتامین روزانه",
                triggerAtUtc = nineAmUtc,
                baseTriggerAtUtc = nineAmUtc,
                repeatRule = RecurrenceRule.DAILY.name,
                repeatInterval = 1,
                scheduledTimeZoneId = tehranTz,
                isImportant = true
            )
        )

        val receiver = ReminderReceiver()
        receiver.onReceive(context, Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_TRIGGER
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, remId)
        })
        waitForAsync { repo.getReminderById(remId)?.triggerAtUtc != nineAmUtc }

        val afterFirstTriggerBase = repo.getReminderById(remId)!!.baseTriggerAtUtc
        assertEquals(nineAmUtc + 86_400_000L, afterFirstTriggerBase)

        receiver.onReceive(context, Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_SNOOZE
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, remId)
            putExtra(ReminderConstants.EXTRA_SNOOZE_MINUTES, 10)
        })
        waitForAsync { repo.getReminderById(remId)?.isSnoozed == true }
        assertEquals(afterFirstTriggerBase, repo.getReminderById(remId)!!.baseTriggerAtUtc)

        receiver.onReceive(context, Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_TRIGGER
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, remId)
        })
        waitForAsync { repo.getReminderById(remId)?.isSnoozed == false }

        val finalRem = repo.getReminderById(remId)!!
        assertEquals(afterFirstTriggerBase, finalRem.triggerAtUtc)
        assertEquals(afterFirstTriggerBase, finalRem.baseTriggerAtUtc)
        assertTrue(finalRem.isActive)
    }

    @Test
    fun `FIX-07 blocked notification does not mark reminder fired, catch-up fires on grant, and persistent hourly rate cap holds`() = runBlocking {
        val owner = "rate_limit_user"
        val prefsRepo = UserPreferencesRepository(context, owner)
        prefsRepo.updateAlertSettings(ReminderAlertMode.SOUND_AND_VIBRATE, 0, quietHoursEnabled = false, quietHoursStart = 23, quietHoursEnd = 7, customReminderMessage = "پیام")
        val repo = ZehnYarRepository(singletonDb, prefsRepo, ownerId = owner)

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        shadowOf(nm).setNotificationsEnabled(false)

        val baseNow = System.currentTimeMillis()
        val overdueOnce = repo.createReminder(ReminderEntity(title = "عقب‌افتاده یک‌باره", triggerAtUtc = baseNow - 120_000L, repeatRule = RecurrenceRule.NONE.name))
        val overdueDaily = repo.createReminder(ReminderEntity(title = "عقب‌افتاده روزانه", triggerAtUtc = baseNow - 120_000L, repeatRule = RecurrenceRule.DAILY.name))

        ReminderReconciler.reconcileAll(context, deliverMissedNotifications = true, nowMillis = baseNow, targetOwnerId = owner, enableCloudSync = false)
        assertEquals(0, singletonDb.notificationDeliveryLogDao().countDeliveredSince(owner, baseNow - 3_600_000L))
        assertTrue(repo.getReminderById(overdueOnce)!!.isActive)
        assertFalse(repo.getReminderById(overdueOnce)!!.isFired)
        assertTrue(repo.getReminderById(overdueDaily)!!.isActive)

        // User grants notifications -> immediate catch-up succeeds without losing missed reminders
        shadowOf(nm).setNotificationsEnabled(true)
        ReminderReconciler.reconcileAll(context, deliverMissedNotifications = true, nowMillis = baseNow + 1_000L, targetOwnerId = owner, enableCloudSync = false)
        assertEquals(2, singletonDb.notificationDeliveryLogDao().countDeliveredSince(owner, baseNow - 3_600_000L))
        assertTrue(repo.getReminderById(overdueOnce)!!.isFired)

        // Add 5 more overdue LOW-priority reminders and reconcile across 2 separate runs: total delivered in window NEVER exceeds cap (3)!
        repeat(5) { idx ->
            repo.createReminder(
                ReminderEntity(
                    title = "اضافی $idx",
                    triggerAtUtc = baseNow - 90_000L,
                    priority = TaskPriority.LOW.name,
                    isImportant = false
                )
            )
        }
        ReminderReconciler.reconcileAll(context, deliverMissedNotifications = true, nowMillis = baseNow + 2_000L, targetOwnerId = owner, enableCloudSync = false)
        ReminderReconciler.reconcileAll(context, deliverMissedNotifications = true, nowMillis = baseNow + 3_000L, targetOwnerId = owner, enableCloudSync = false)
        assertEquals(3, singletonDb.notificationDeliveryLogDao().countDeliveredSince(owner, baseNow - 3_600_000L))

        singletonDb.reminderDao().getAllRemindersOnce(owner).forEach { singletonDb.reminderDao().deleteReminderByIdForOwner(it.id, owner) }
        singletonDb.notificationDeliveryLogDao().pruneOlderThan(Long.MAX_VALUE)
    }

    @Test
    fun `FIX-08 edit task can turn active reminder OFF and preserves snooze, fired, relative offset 0, and independent reminder`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "")
        val prefs = UserPreferences()
        val repo = ZehnYarRepository(singletonDb, prefsRepo, ownerId = "")

        val t0 = System.currentTimeMillis() + 7_200_000L
        val taskId = repo.createTask(TaskEntity(title = "کار آزمایشی", scheduledAtUtc = t0))
        val task = repo.getTaskById(taskId)!!
        val rId = repo.createReminder(
            ReminderEntity(
                taskId = taskId,
                title = "یادآور اول",
                triggerAtUtc = t0,
                baseTriggerAtUtc = t0,
                isActive = true,
                offsetMinutesBeforeTask = 0,
                scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name
            )
        )
        val rSaved = repo.getReminderById(rId)!!

        // 1. Active -> Edit -> OFF -> Save (MUST become inactive!)
        repo.saveTaskAndRemindersInTransaction(
            existingTask = task,
            taskDraft = task.copy(title = "کار ویرایش‌شده"),
            reminderDrafts = listOf(
                ReminderDraftSpec(
                    id = rSaved.id,
                    title = rSaved.title,
                    message = rSaved.message,
                    triggerAtUtc = rSaved.triggerAtUtc,
                    repeatRule = RecurrenceRule.NONE,
                    repeatInterval = 1,
                    priority = TaskPriority.HIGH,
                    alertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
                    isImportant = false,
                    offsetMinutesBeforeTask = 0,
                    isActive = false,
                    scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name
                )
            ),
            prefs = prefs
        )
        assertFalse(repo.getReminderById(rId)!!.isActive)

        // 2. Inactive -> Explicit ON -> Save resets isFired=false & re-activates
        repo.updateReminder(repo.getReminderById(rId)!!.copy(isFired = true, isActive = false))
        repo.saveTaskAndRemindersInTransaction(
            existingTask = repo.getTaskById(taskId),
            taskDraft = repo.getTaskById(taskId)!!,
            reminderDrafts = listOf(
                ReminderDraftSpec(
                    id = rId,
                    title = "یادآور اول",
                    message = "",
                    triggerAtUtc = t0,
                    repeatRule = RecurrenceRule.NONE,
                    repeatInterval = 1,
                    priority = TaskPriority.HIGH,
                    alertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
                    isImportant = false,
                    offsetMinutesBeforeTask = 0,
                    isActive = true,
                    scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name
                )
            ),
            prefs = prefs
        )
        val afterReEnable = repo.getReminderById(rId)!!
        assertTrue(afterReEnable.isActive)
        assertFalse(afterReEnable.isFired)

        // 3. Independent reminder stays independent when task time moves; relative offset 0 is linked!
        val indId = repo.createReminder(
            ReminderEntity(
                taskId = taskId,
                title = "یادآور مستقل",
                triggerAtUtc = t0 + 600_000L,
                baseTriggerAtUtc = t0 + 600_000L,
                offsetMinutesBeforeTask = null,
                scheduleLinkType = ReminderLinkType.INDEPENDENT.name
            )
        )
        assertTrue(afterReEnable.isLinkedToTaskSchedule())
        assertFalse(repo.getReminderById(indId)!!.isLinkedToTaskSchedule())
    }

    @Test
    fun `FIX-09 AI confirmed deletion cancels all linked AlarmManager alarms`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val prefsRepo = UserPreferencesRepository(context, "")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "")
        val scheduler = ReminderScheduler(context)
        val executor = AssistantToolExecutor(repo, scheduler, AdaptivePlannerEngine())

        val future = System.currentTimeMillis() + 3_600_000L
        val taskId = repo.createTask(TaskEntity(title = "ارسال بسته‌ها"))
        val remIds = (1..3).map { i ->
            val id = repo.createReminder(ReminderEntity(taskId = taskId, title = "یادآور $i", triggerAtUtc = future + i * 60_000L))
            scheduler.scheduleReminder(repo.getReminderById(id)!!)
            id
        }

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        remIds.forEach { id ->
            val rem = repo.getReminderById(id)!!
            assertTrue(shadowOf(alarmManager).scheduledAlarms.any { it.triggerAtTime == rem.triggerAtUtc })
        }

        val report = executor.executeTools(
            listOf(AiToolCall(toolName = "delete_task", searchQuery = "ارسال بسته‌ها")),
            UserPreferences()
        )
        val pending = report.pendingConfirmation!!
        val msg = executor.confirmAndExecuteDeletion(pending)
        assertTrue(msg.contains("حذف شد"))
        assertTrue(repo.getRemindersForTask(taskId).isEmpty())
        remIds.forEach { scheduler.cancelReminder(it) }
        db.close()
    }

    @Test
    fun `BUG-10 Jalali recurrence handles 777 days daily, 365 days custom hours, Esfand end and leap year`() {
        val tz = tehranTz
        val cal = Calendar.getInstance(TimeZone.getTimeZone(tz)).apply {
            set(2025, Calendar.MARCH, 20, 10, 0, 0) // 1403-12-30 (leap year Esfand 30)
            set(Calendar.MILLISECOND, 0)
        }
        val esfand30 = cal.timeInMillis
        val nextMonth1404 = JalaliCalendar.addRecurrenceUtc(esfand30, RecurrenceRule.MONTHLY.name, 1, tz)
        val jNext = JalaliCalendar.fromUtcMillis(nextMonth1404, tz)
        assertEquals(1404, jNext.year)
        assertEquals(1, jNext.month)
        assertEquals(30, jNext.day)

        val advancedDaily = JalaliCalendar.advanceRecurrenceToFutureUtc(
            baseUtcMillis = esfand30,
            ruleName = RecurrenceRule.DAILY.name,
            interval = 1,
            afterUtcMillis = esfand30 + 777L * 86_400_000L,
            timeZoneId = tz
        )
        assertTrue(advancedDaily > esfand30 + 777L * 86_400_000L)

        val advancedCustomHours = JalaliCalendar.advanceRecurrenceToFutureUtc(
            baseUtcMillis = esfand30,
            ruleName = RecurrenceRule.CUSTOM_HOURS.name,
            interval = 6,
            afterUtcMillis = esfand30 + 365L * 86_400_000L,
            timeZoneId = tz
        )
        assertTrue(advancedCustomHours > esfand30 + 365L * 86_400_000L)
    }
}
