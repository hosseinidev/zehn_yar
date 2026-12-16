package com.example

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.ReminderLinkType
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.UnifiedReminderService
import com.example.core.data.repo.ZehnYarRepository
import com.example.reminders.ReminderConstants
import com.example.reminders.ReminderReceiver
import com.example.reminders.ReminderScheduler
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4RecurringReminderTest {

    private lateinit var context: Context
    private lateinit var singletonDb: AppDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var repo: ZehnYarRepository
    private lateinit var scheduler: ReminderScheduler
    private lateinit var service: UnifiedReminderService

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        singletonDb = AppDatabase.getInstance(context)
        prefsRepo = UserPreferencesRepository(context, "")
        repo = ZehnYarRepository(singletonDb, prefsRepo, ownerId = "")
        scheduler = ReminderScheduler(context)
        service = UnifiedReminderService(context, repo, prefsRepo, scheduler)
    }

    @After
    fun tearDown() {
        runBlocking {
            singletonDb.taskDao().getAllTasksIncludingDeletedOnce("").forEach {
                singletonDb.reminderDao().deleteRemindersForTaskForOwner(it.id, "")
                singletonDb.taskDao().deleteTaskByIdForOwner(it.id, "")
            }
            singletonDb.reminderDao().getAllRemindersOnce("").forEach {
                scheduler.cancelReminder(it.id)
                singletonDb.reminderDao().deleteReminderByIdForOwner(it.id, "")
            }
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
    fun `completing recurring task disables only active reminders and reopening restores disabledByTaskCompletion`() = runBlocking {
        val now = System.currentTimeMillis()
        val t0 = now + 3_600_000L
        val taskId = repo.createTask(
            TaskEntity(
                title = "ورزش صبحگاهی",
                scheduledAtUtc = t0,
                recurrenceRule = RecurrenceRule.DAILY.name,
                recurrenceInterval = 1,
                scheduledTimeZoneId = "Asia/Tehran"
            )
        )
        val activeRemId = repo.createReminder(
            ReminderEntity(
                taskId = taskId,
                title = "یادآور فعال",
                triggerAtUtc = t0,
                baseTriggerAtUtc = t0,
                repeatRule = RecurrenceRule.DAILY.name,
                offsetMinutesBeforeTask = 0,
                scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name,
                isActive = true
            )
        )
        val userOffRemId = repo.createReminder(
            ReminderEntity(
                taskId = taskId,
                title = "یادآور خاموش کاربر",
                triggerAtUtc = t0 - 600_000L,
                baseTriggerAtUtc = t0 - 600_000L,
                isActive = false,
                disabledByTaskCompletion = false
            )
        )

        val outcome = repo.completeTaskByIdDetailed(taskId)!!
        assertEquals(TaskStatus.DONE.name, repo.getTaskById(taskId)!!.status)
        val nextTask = outcome.nextRecurringTask!!
        val nextRems = repo.getRemindersForTask(nextTask.id)
        assertEquals(2, nextRems.size)
        assertEquals(1, nextRems.count { it.isActive && !it.isFired })
        assertEquals(1, nextRems.count { !it.isActive })

        val completedActiveRem = repo.getReminderById(activeRemId)!!
        assertFalse(completedActiveRem.isActive)
        assertTrue(completedActiveRem.disabledByTaskCompletion)
        assertFalse(repo.getReminderById(userOffRemId)!!.disabledByTaskCompletion)

        // Reopen restores only disabledByTaskCompletion reminder
        val reArmed = repo.reopenTaskById(repo.getTaskById(taskId)!!)
        assertTrue(reArmed.any { it.id == activeRemId })
        assertTrue(repo.getReminderById(activeRemId)!!.isActive)
        assertFalse(repo.getReminderById(userOffRemId)!!.isActive)
    }

    @Test
    fun `snooze preserves baseTriggerAtUtc, reschedule adjusts only RELATIVE_TO_TASK, and standalone recurring complete advances`() = runBlocking {
        val now = System.currentTimeMillis()
        val t0 = now + 3_600_000L
        val prefs = UserPreferences(timeZoneId = "Asia/Tehran")
        val taskId = repo.createTask(TaskEntity(title = "جلسه هماهنگی", scheduledAtUtc = t0))
        val relRemId = repo.createReminder(
            ReminderEntity(
                taskId = taskId,
                title = "یادآور نسبی",
                triggerAtUtc = t0 - 15 * 60_000L,
                baseTriggerAtUtc = t0 - 15 * 60_000L,
                offsetMinutesBeforeTask = 15,
                scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name,
                isActive = true
            )
        )
        val indRemId = repo.createReminder(
            ReminderEntity(
                taskId = taskId,
                title = "یادآور مستقل",
                triggerAtUtc = t0 + 1_800_000L,
                baseTriggerAtUtc = t0 + 1_800_000L,
                offsetMinutesBeforeTask = null,
                scheduleLinkType = ReminderLinkType.INDEPENDENT.name,
                isActive = true
            )
        )

        val snoozed = service.snoozeReminder(relRemId, 10)!!
        assertEquals(1, snoozed.snoozeCount)
        assertTrue(snoozed.isSnoozed)
        assertEquals(t0 - 15 * 60_000L, snoozed.baseTriggerAtUtc)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        assertTrue(shadowOf(alarmManager).scheduledAlarms.any { it.triggerAtTime == snoozed.triggerAtUtc })

        val movedTaskTime = t0 + 7_200_000L
        service.rescheduleTaskRemindersForNewTime(taskId, movedTaskTime, prefs)
        val updatedRel = repo.getReminderById(relRemId)!!
        val untouchedInd = repo.getReminderById(indRemId)!!
        assertEquals(movedTaskTime - 15 * 60_000L, updatedRel.triggerAtUtc)
        assertEquals(t0 + 1_800_000L, untouchedInd.triggerAtUtc)

        // Standalone recurring ACTION_COMPLETE advances to future
        val standaloneId = repo.createReminder(
            ReminderEntity(
                taskId = null,
                title = "یادآور روزانه مستقل",
                triggerAtUtc = t0,
                baseTriggerAtUtc = t0,
                repeatRule = RecurrenceRule.DAILY.name,
                repeatInterval = 1,
                scheduledTimeZoneId = "Asia/Tehran"
            )
        )
        ReminderReceiver().onReceive(
            context,
            Intent(context, ReminderReceiver::class.java).apply {
                action = ReminderConstants.ACTION_COMPLETE
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, standaloneId)
            }
        )
        waitForAsync { (repo.getReminderById(standaloneId)?.triggerAtUtc ?: 0L) > t0 + 10_000L }
        val advanced = repo.getReminderById(standaloneId)!!
        assertTrue(advanced.isActive)
        assertFalse(advanced.isFired)
        assertTrue(advanced.triggerAtUtc > t0 + 3_600_000L)
        assertNotNull(repo.getReminderById(standaloneId))
    }
}
