package com.example

import android.app.AlarmManager
import android.content.Context
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.UnifiedReminderService
import com.example.core.data.repo.ZehnYarRepository
import com.example.reminders.ReminderScheduler
import com.example.ui.MainViewModel
import com.example.ui.components.ReminderDraft
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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
class Phase4TaskReminderIntegrationTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var repo: ZehnYarRepository
    private lateinit var scheduler: ReminderScheduler
    private lateinit var service: UnifiedReminderService

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefsRepo = UserPreferencesRepository(context, "p4_task_rem_user")
        repo = ZehnYarRepository(db, prefsRepo, ownerId = "p4_task_rem_user")
        scheduler = ReminderScheduler(context)
        service = UnifiedReminderService(context, repo, prefsRepo, scheduler)
    }

    @After
    fun tearDown() {
        runBlocking {
            repo.getAllRemindersOnce().forEach { scheduler.cancelReminder(it.id) }
        }
        db.close()
    }

    @Test
    fun `scheduling untimed task auto-creates reminder and explicit removal sets reminderDisabledByUser`() = runBlocking {
        val now = System.currentTimeMillis()
        // 1. Create untimed task
        val createOutcome = service.saveTaskWithReminders(
            existingTask = null,
            title = "تحویل پروژه",
            description = "",
            listKey = TaskListType.PRIMARY_FOCUS.name,
            category = "کار",
            priority = TaskPriority.HIGH,
            estimatedMinutes = 45,
            scheduledAtUtc = null,
            isFixedEvent = false,
            recurrenceRule = RecurrenceRule.NONE,
            recurrenceInterval = 1,
            nextStepHint = "",
            reminderDrafts = emptyList(),
            explicitlyRemovedAllReminders = false
        )
        assertTrue(createOutcome.remindersToSchedule.isEmpty())
        val untimedTask = repo.getTaskById(createOutcome.taskId)!!
        assertFalse(untimedTask.reminderDisabledByUser)

        // 2. Edit existing untimed task and assign future scheduledAtUtc -> auto-creates linked reminder
        val futureSched = now + 2 * 3_600_000L
        val schedOutcome = service.saveTaskWithReminders(
            existingTask = untimedTask,
            title = untimedTask.title,
            description = "",
            listKey = untimedTask.listType,
            category = untimedTask.category,
            priority = TaskPriority.HIGH,
            estimatedMinutes = 45,
            scheduledAtUtc = futureSched,
            isFixedEvent = true,
            recurrenceRule = RecurrenceRule.NONE,
            recurrenceInterval = 1,
            nextStepHint = "",
            reminderDrafts = emptyList(),
            explicitlyRemovedAllReminders = false
        )
        assertEquals(1, schedOutcome.remindersToSchedule.size)
        val autoReminders = repo.getRemindersForTask(untimedTask.id)
        assertEquals(1, autoReminders.size)
        assertTrue(autoReminders.first().isActive)

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        assertTrue(shadowOf(alarmManager).scheduledAlarms.any { it.triggerAtTime == autoReminders.first().triggerAtUtc })

        // 3. Explicitly remove all reminders -> sets reminderDisabledByUser = true
        val removedOutcome = service.saveTaskWithReminders(
            existingTask = repo.getTaskById(untimedTask.id)!!,
            title = untimedTask.title,
            description = "",
            listKey = untimedTask.listType,
            category = untimedTask.category,
            priority = TaskPriority.HIGH,
            estimatedMinutes = 45,
            scheduledAtUtc = futureSched,
            isFixedEvent = true,
            recurrenceRule = RecurrenceRule.NONE,
            recurrenceInterval = 1,
            nextStepHint = "",
            reminderDrafts = emptyList(),
            explicitlyRemovedAllReminders = true
        )
        assertTrue(removedOutcome.canceledReminderIds.contains(autoReminders.first().id))
        assertTrue(repo.getRemindersForTask(untimedTask.id).isEmpty())
        assertTrue(repo.getTaskById(untimedTask.id)!!.reminderDisabledByUser)

        // 4. Subsequent edit without reminder drafts respects reminderDisabledByUser = true
        val reEditOutcome = service.saveTaskWithReminders(
            existingTask = repo.getTaskById(untimedTask.id)!!,
            title = "تحویل پروژه نهایی",
            description = "بروزرسانی",
            listKey = untimedTask.listType,
            category = untimedTask.category,
            priority = TaskPriority.HIGH,
            estimatedMinutes = 60,
            scheduledAtUtc = futureSched + 3_600_000L,
            isFixedEvent = true,
            recurrenceRule = RecurrenceRule.NONE,
            recurrenceInterval = 1,
            nextStepHint = "",
            reminderDrafts = emptyList(),
            explicitlyRemovedAllReminders = false
        )
        assertTrue(reEditOutcome.remindersToSchedule.isEmpty())
        assertTrue(repo.getTaskById(untimedTask.id)!!.reminderDisabledByUser)

        // 5. Re-attaching explicit reminder draft clears reminderDisabledByUser
        service.saveTaskWithReminders(
            existingTask = repo.getTaskById(untimedTask.id)!!,
            title = "تحویل پروژه نهایی",
            description = "",
            listKey = untimedTask.listType,
            category = untimedTask.category,
            priority = TaskPriority.HIGH,
            estimatedMinutes = 60,
            scheduledAtUtc = futureSched + 3_600_000L,
            isFixedEvent = true,
            recurrenceRule = RecurrenceRule.NONE,
            recurrenceInterval = 1,
            nextStepHint = "",
            reminderDrafts = listOf(
                ReminderDraft(
                    title = "تحویل پروژه نهایی",
                    triggerAtUtc = futureSched + 3_000_000L,
                    offsetMinutesBeforeTask = 10
                )
            ),
            explicitlyRemovedAllReminders = false
        )
        assertFalse(repo.getTaskById(untimedTask.id)!!.reminderDisabledByUser)
        assertEquals(1, repo.getRemindersForTask(untimedTask.id).size)
    }

    @Test
    fun `MainViewModel uiState excludes test reminders while health report counts them`() = runBlocking {
        val singletonDb = AppDatabase.getInstance(context)
        val owner = "vm_filter_user"
        val vm = MainViewModel(context, owner, enableCloudSync = false)
        try {
            val now = System.currentTimeMillis()
            val userTaskId = vm.repo.createTask(TaskEntity(title = "کار عادی"))
            val userRemId = vm.repo.createReminder(
                ReminderEntity(
                    taskId = userTaskId,
                    title = "یادآور عادی",
                    triggerAtUtc = now + 300_000L,
                    isTestReminder = false
                )
            )
            vm.scheduleRealTestReminder60s()

            // Wait for StateFlow & test reminder insertion
            var foundHealth = false
            repeat(50) {
                shadowOf(Looper.getMainLooper()).idle()
                vm.refreshReminderHealthReport()
                val st = vm.uiState.first()
                if (st.reminders.any { it.id == userRemId } && st.reminderHealthReport.activeTestReminderCount >= 1) {
                    foundHealth = true
                    return@repeat
                }
                delay(40)
            }
            assertTrue(foundHealth)

            val ui = vm.uiState.first()
            assertTrue(ui.reminders.none { it.isTestReminder })
            assertTrue(ui.remindersByTaskId.values.flatten().none { it.isTestReminder })
            assertTrue(ui.reminders.any { it.id == userRemId })
            assertEquals(1, ui.reminderHealthReport.activeTestReminderCount)

            vm.cleanupTestReminders()
            var cleanedUp = false
            repeat(50) {
                shadowOf(Looper.getMainLooper()).idle()
                vm.refreshReminderHealthReport()
                if (vm.uiState.first().reminderHealthReport.activeTestReminderCount == 0) {
                    cleanedUp = true
                    return@repeat
                }
                delay(40)
            }
            assertTrue(cleanedUp)
        } finally {
            vm.teardownSessionForSignOut()
            singletonDb.taskDao().getAllTasksIncludingDeletedOnce(owner).forEach {
                singletonDb.reminderDao().deleteRemindersForTaskForOwner(it.id, owner)
                singletonDb.taskDao().deleteTaskByIdForOwner(it.id, owner)
            }
            singletonDb.reminderDao().getAllRemindersOnce(owner).forEach {
                scheduler.cancelReminder(it.id)
                singletonDb.reminderDao().deleteReminderByIdForOwner(it.id, owner)
            }
        }
    }
}
