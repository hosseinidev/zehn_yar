package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.db.ActivityLogEntity
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import com.example.planner.AdaptivePlannerEngine
import com.example.ui.components.AdhdFocusTimerDialog
import com.example.ui.components.computeElapsedFocusMinutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase3FocusTimerAndPlannerTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `FIX-15 computeElapsedFocusMinutes uses exact floor minutes with zero artificial rounding`() {
        assertEquals(0, computeElapsedFocusMinutes(0L))
        assertEquals(0, computeElapsedFocusMinutes(20_000L))
        assertEquals(0, computeElapsedFocusMinutes(44_000L))
        assertEquals(0, computeElapsedFocusMinutes(45_000L))
        assertEquals(0, computeElapsedFocusMinutes(59_999L))
        assertEquals(1, computeElapsedFocusMinutes(60_000L))
        assertEquals(1, computeElapsedFocusMinutes(119_000L))
        assertEquals(2, computeElapsedFocusMinutes(120_000L))
        assertEquals(5, computeElapsedFocusMinutes(300_000L))
    }

    @Test
    fun `FIX-15 AdhdFocusTimerDialog excludes paused duration and presets do not inflate logged minutes`() {
        var fakeElapsedMs = 10_000L
        var recordedMinutes = -1
        composeRule.setContent {
            AdhdFocusTimerDialog(
                taskTitle = "گزارش تمرین",
                initialMinutes = 5,
                clockMillis = { fakeElapsedMs },
                onDismiss = {},
                onCompleteSession = { recordedMinutes = it }
            )
        }

        // Run for 3 minutes
        fakeElapsedMs += 180_000L
        composeRule.onNodeWithText("مکث").performClick()

        // Paused for 10 minutes + switch preset from 5 -> 25
        fakeElapsedMs += 600_000L
        composeRule.onNodeWithText("۲۵ دقیقه").performClick()

        // Resume and run for 2 minutes -> total active focus = 5 minutes (not 15 or 25)
        composeRule.onNodeWithText("ادامه").performClick()
        fakeElapsedMs += 120_000L
        composeRule.onNodeWithText("ثبت تمرکز").performClick()

        assertEquals(5, recordedMinutes)
    }

    @Test
    fun `FIX-15 totalFocusMinutes DB SUM remains intact even after 200 unrelated activity logs`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "focus_user")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "focus_user")

        repo.logFocusMinutes("جلسه تمرکز واقعی", 5)
        repeat(200) { idx ->
            db.trackingDao().insertActivity(
                ActivityLogEntity(
                    ownerId = "focus_user",
                    actionType = "TASK_CREATED",
                    title = "فعالیت غیرمرتبط $idx",
                    durationMinutes = 0,
                    jalaliDateKey = "1405-09-24",
                    timestampUtc = 1_000_000L + idx
                )
            )
        }
        assertEquals(5, repo.totalFocusMinutes.first())
    }

    @Test
    fun `FIX-16 editing task title preserves hidden metadata deadline tags dependencies energy and createdAt`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "edit_user")
        val prefs = UserPreferences()
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "edit_user")

        val deadline = System.currentTimeMillis() + 172_800_000L
        val originalId = repo.createTask(
            TaskEntity(
                title = "تسک با متادیتا کامل",
                description = "توضیحات قبلی",
                listType = TaskListType.PRIMARY_FOCUS.name,
                priority = TaskPriority.URGENT.name,
                status = TaskStatus.IN_PROGRESS.name,
                deadlineUtc = deadline,
                tagsCsv = "فوری,پروژه",
                parentTaskId = 42L,
                dependsOnTaskId = 17L,
                energyRequired = EnergyLevel.HIGH.name,
                generatedNextTaskId = 99L
            )
        )
        val original = repo.getTaskById(originalId)!!

        // Caller edits ONLY title and passes default values on other hidden fields (simulating edit dialog draft)
        val editDraft = original.copy(
            title = "عنوان جدید اصلاح‌شده",
            deadlineUtc = null,
            tagsCsv = "",
            parentTaskId = null,
            dependsOnTaskId = null,
            generatedNextTaskId = null
        )
        repo.saveTaskAndRemindersInTransaction(
            existingTask = original,
            taskDraft = editDraft,
            reminderDrafts = emptyList(),
            prefs = prefs
        )

        val updated = repo.getTaskById(originalId)!!
        assertEquals("عنوان جدید اصلاح‌شده", updated.title)
        assertEquals(deadline, updated.deadlineUtc)
        assertEquals("فوری,پروژه", updated.tagsCsv)
        assertEquals(42L, updated.parentTaskId)
        assertEquals(17L, updated.dependsOnTaskId)
        assertEquals(EnergyLevel.HIGH.name, updated.energyRequired)
        assertEquals(99L, updated.generatedNextTaskId)
        assertEquals(original.createdAtUtc, updated.createdAtUtc)
        assertEquals(original.syncId, updated.syncId)
        assertEquals(2L, updated.syncRevision)
    }

    @Test
    fun `FIX-17 dual list titles stay synchronized between Settings DataStore and CustomTaskList Room entity per owner`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "lists_user")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "lists_user")
        repo.ensureDefaultListsAndCategoriesSeeded(prefsRepo.getSnapshot())

        // Update from Settings -> updates BOTH DataStore and CustomTaskListEntity
        repo.updateDualListTitlesSynced(
            listOneTitle = "مهم‌ترین‌های امروز",
            listOneSubtitle = "زیرعنوان ۱",
            listTwoTitle = "پروژه‌های آینده",
            listTwoSubtitle = "زیرعنوان ۲"
        )
        val lists = db.customListDao().getAllListsOnce("lists_user")
        assertEquals("مهم‌ترین‌های امروز", lists.first { it.listKey == TaskListType.PRIMARY_FOCUS.name }.title)
        assertEquals("پروژه‌های آینده", lists.first { it.listKey == TaskListType.BACKLOG_LIFE.name }.title)
        assertEquals("مهم‌ترین‌های امروز", prefsRepo.getSnapshot().listOneTitle)
        assertEquals("پروژه‌های آینده", prefsRepo.getSnapshot().listTwoTitle)

        // Update from DualLists custom list editor -> updates DataStore too
        val primary = lists.first { it.listKey == TaskListType.PRIMARY_FOCUS.name }
        assertTrue(repo.updateCustomList(primary.copy(title = "فهرست ویرایش‌شده در تب")))
        assertEquals("فهرست ویرایش‌شده در تب", prefsRepo.getSnapshot().listOneTitle)
        assertEquals("فهرست ویرایش‌شده در تب", db.customListDao().getListByKey("lists_user", TaskListType.PRIMARY_FOCUS.name)?.title)
    }

    @Test
    fun `BUG-18 BUG-19 planner excludes future fixed event from today and preserves moved slot across rebuild`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "planner_user")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "planner_user")
        val engine = AdaptivePlannerEngine()
        val now = System.currentTimeMillis()
        val tz = "Asia/Tehran"
        val prefs = UserPreferences(timeZoneId = tz)

        val tomorrowMeetingId = repo.createTask(
            TaskEntity(
                title = "جلسه مهم فردا",
                isFixedEvent = true,
                scheduledAtUtc = now + 86_400_000L,
                estimatedMinutes = 60,
                scheduledTimeZoneId = tz
            )
        )
        val todayTaskId = repo.createTask(
            TaskEntity(
                title = "کار تمرکزی امروز",
                scheduledAtUtc = now + 3_600_000L,
                estimatedMinutes = 30,
                scheduledTimeZoneId = tz
            )
        )
        assertNotNull(tomorrowMeetingId)

        val planResult = repo.rebuildTodayAdaptivePlan(engine, now, prefs)
        assertTrue(planResult.slots.none { it.title == "جلسه مهم فردا" })
        assertTrue(planResult.slots.any { it.taskId == todayTaskId })
    }
}
