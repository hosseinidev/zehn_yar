package com.example

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiTurnRequest
import com.example.core.ai.OfflinePersianNlpEngine
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.BootCompletedReceiver
import com.example.reminders.ReminderScheduler
import com.example.ui.MainUiState
import com.example.ui.MainViewModel
import com.example.ui.components.LiquidJalaliDatePickerDialog
import com.example.ui.components.LiquidTimePickerDialog
import com.example.ui.components.ListsAndCategoriesManagerSheet
import com.example.ui.components.QuickAddNoteSheet
import com.example.ui.components.ReminderDraft
import com.example.ui.components.ReminderEditorSheet
import com.example.ui.components.TaskEditorSheet
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.example.ui.screens.AssistantScreen
import com.example.ui.screens.DualListsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TodayScreen
import com.example.ui.screens.TrackingScreen
import com.example.ui.theme.LiquidAmbientBackground
import com.example.ui.theme.LiquidGlassCard
import com.example.ui.theme.LiquidGlassPill
import com.example.ui.theme.ZehnYarTheme
import com.example.ui.theme.readableAccentColor
import com.example.voice.OfflineModelDownloadState
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ComprehensiveQaTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var repo: ZehnYarRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = AppDatabase.getInstance(context)
        runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            db.clearAllTables()
        }
        prefsRepo = UserPreferencesRepository(context)
        repo = ZehnYarRepository(db, prefsRepo)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        Shadows.shadowOf(alarmManager).scheduledAlarms.clear()
    }

    @Test
    fun `jalali calendar leap year esfand and month boundary transitions are exact`() {
        // 1403 is a Jalali leap year (30 Esfand), 1404 is non-leap (29 Esfand)
        assertEquals(30, JalaliCalendar.getJalaliMonthDays(1403, 12))
        assertEquals(29, JalaliCalendar.getJalaliMonthDays(1404, 12))
        assertEquals(31, JalaliCalendar.getJalaliMonthDays(1404, 6))
        assertEquals(30, JalaliCalendar.getJalaliMonthDays(1404, 7))

        // Monthly recurrence from 30 Bahman 1403 lands on 30 Esfand 1403
        val bahman30Leap = JalaliCalendar.jalaliDateToUtcMillis(1403, 11, 30, 14, 45, "Asia/Tehran")
        val nextLeap = JalaliCalendar.addRecurrenceUtc(bahman30Leap, "MONTHLY", 1, "Asia/Tehran")
        val leapDate = JalaliCalendar.fromUtcMillis(nextLeap, "Asia/Tehran")
        assertEquals(Triple(1403, 12, 30), Triple(leapDate.year, leapDate.month, leapDate.day))
        assertEquals(14 to 45, JalaliCalendar.getLocalTimeParts(nextLeap, "Asia/Tehran"))

        // Monthly recurrence from 30 Bahman 1404 clamps cleanly to 29 Esfand 1404
        val bahman30NonLeap = JalaliCalendar.jalaliDateToUtcMillis(1404, 11, 30, 0, 0, "Asia/Tehran")
        val nextNonLeap = JalaliCalendar.addRecurrenceUtc(bahman30NonLeap, "MONTHLY", 1, "Asia/Tehran")
        val nonLeapDate = JalaliCalendar.fromUtcMillis(nextNonLeap, "Asia/Tehran")
        assertEquals(Triple(1404, 12, 29), Triple(nonLeapDate.year, nonLeapDate.month, nonLeapDate.day))
        assertEquals(0 to 0, JalaliCalendar.getLocalTimeParts(nextNonLeap, "Asia/Tehran"))

        // 23:59 boundary roundtrip
        val endOfDay = JalaliCalendar.jalaliDateToUtcMillis(1405, 1, 1, 23, 59, "Asia/Tehran")
        assertEquals(23 to 59, JalaliCalendar.getLocalTimeParts(endOfDay, "Asia/Tehran"))
        val parsed = JalaliCalendar.fromUtcMillis(endOfDay, "Asia/Tehran")
        assertEquals(Triple(1405, 1, 1), Triple(parsed.year, parsed.month, parsed.day))
    }

    @Test
    fun `offline persian nlp respects explicit timezone and survives empty punctuation input`() = runBlocking {
        val nlp = OfflinePersianNlpEngine()
        val request = AiTurnRequest(
            userMessage = "دوشنبه ساعت ۱۸ باشگاه برم و یادم بنداز آب بخورم",
            systemInstruction = "",
            promptWithContext = "دوشنبه ساعت ۱۸ باشگاه برم و یادم بنداز آب بخورم",
            preferredModelId = "persian-offline-parser-v1",
            timeZoneId = "America/New_York"
        )
        val result = nlp.generateStructuredReply(request)
        assertTrue(result is com.example.core.ai.AiProviderResult.Success)
        val success = result as com.example.core.ai.AiProviderResult.Success
        assertTrue(success.structured.toolCalls.isNotEmpty())
        val firstCall = success.structured.toolCalls.first()
        assertNotNull(firstCall.dayOffset)
        assertEquals(18, firstCall.hour24)

        val emptyReply = nlp.parseUtterance("   ... ؟   ")
        assertTrue(emptyReply.toolCalls.isEmpty())
        assertTrue(emptyReply.assistantReplyFa.isNotBlank())
    }

    @Test
    fun `timezone reanchoring preserves UTC instant for fixed unrepeated appointments and remaps wall clock for recurring routines`() = runBlocking {
        val fixedMeetingUtc = JalaliCalendar.jalaliDateToUtcMillis(1405, 3, 25, 14, 0, "Asia/Tehran")
        val dailyHabitUtc = JalaliCalendar.jalaliDateToUtcMillis(1405, 3, 25, 9, 30, "Asia/Tehran")

        val fixedTaskId = repo.createTask(
            TaskEntity(
                title = "قرار پزشک بین‌المللی",
                scheduledAtUtc = fixedMeetingUtc,
                isFixedEvent = true,
                recurrenceRule = RecurrenceRule.NONE.name,
                scheduledTimeZoneId = "Asia/Tehran"
            )
        )
        val recurringTaskId = repo.createTask(
            TaskEntity(
                title = "روتین صبحگاهی",
                scheduledAtUtc = dailyHabitUtc,
                isFixedEvent = false,
                recurrenceRule = RecurrenceRule.DAILY.name,
                recurrenceInterval = 1,
                scheduledTimeZoneId = "Asia/Tehran"
            )
        )
        val fixedRemId = repo.createReminder(
            ReminderEntity(
                taskId = fixedTaskId,
                title = "یادآوری قرار پزشک",
                message = "زمان قرار",
                triggerAtUtc = fixedMeetingUtc - 30 * 60_000L,
                scheduledTimeZoneId = "Asia/Tehran"
            )
        )
        val routineRemId = repo.createReminder(
            ReminderEntity(
                taskId = recurringTaskId,
                title = "یادآوری روتین",
                message = "شروع",
                triggerAtUtc = dailyHabitUtc,
                repeatRule = RecurrenceRule.DAILY.name,
                scheduledTimeZoneId = "Asia/Tehran"
            )
        )

        // Legacy v1 task missing scheduledTimeZoneId relies cleanly on fallbackOldZoneId
        val legacyTaskId = repo.createTask(
            TaskEntity(
                title = "تسک قدیمی بدون منطقه زمانی",
                scheduledAtUtc = dailyHabitUtc,
                isFixedEvent = false,
                recurrenceRule = RecurrenceRule.NONE.name,
                scheduledTimeZoneId = ""
            )
        )
        // Force blank zone in DB like pre-v2 record
        val legacyLoaded = repo.getTaskById(legacyTaskId)!!
        db.taskDao().updateTask(legacyLoaded.copy(scheduledTimeZoneId = ""))

        repo.reanchorSchedulesForTimeZoneChange(
            newZoneId = "Europe/Berlin",
            fallbackOldZoneId = "Asia/Tehran"
        )

        val fixedAfter = repo.getTaskById(fixedTaskId)!!
        assertEquals(fixedMeetingUtc, fixedAfter.scheduledAtUtc)
        assertEquals("Europe/Berlin", fixedAfter.scheduledTimeZoneId)

        val fixedRemAfter = repo.getReminderById(fixedRemId)!!
        assertEquals(fixedMeetingUtc - 30 * 60_000L, fixedRemAfter.triggerAtUtc)
        assertEquals("Europe/Berlin", fixedRemAfter.scheduledTimeZoneId)

        val routineAfter = repo.getTaskById(recurringTaskId)!!
        assertEquals(9 to 30, JalaliCalendar.getLocalTimeParts(routineAfter.scheduledAtUtc!!, "Europe/Berlin"))
        assertEquals("Europe/Berlin", routineAfter.scheduledTimeZoneId)

        val routineRemAfter = repo.getReminderById(routineRemId)!!
        assertEquals(9 to 30, JalaliCalendar.getLocalTimeParts(routineRemAfter.triggerAtUtc, "Europe/Berlin"))

        val legacyAfter = repo.getTaskById(legacyTaskId)!!
        assertEquals(9 to 30, JalaliCalendar.getLocalTimeParts(legacyAfter.scheduledAtUtc!!, "Europe/Berlin"))
    }

    @Test
    fun `dst spring forward and fall back keep local wall clock in america new york`() {
        val nyTz = TimeZone.getTimeZone("America/New_York")
        // Spring forward in 2026 is March 8 (02:00 -> 03:00)
        val beforeSpring = Calendar.getInstance(nyTz).apply {
            set(2026, Calendar.MARCH, 7, 9, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val afterSpring = JalaliCalendar.addRecurrenceUtc(beforeSpring, "DAILY", 1, "America/New_York")
        assertEquals(9 to 30, JalaliCalendar.getLocalTimeParts(afterSpring, "America/New_York"))

        // Fall back in 2026 is Nov 1 (02:00 -> 01:00)
        val beforeFall = Calendar.getInstance(nyTz).apply {
            set(2026, Calendar.OCTOBER, 31, 9, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val afterFall = JalaliCalendar.addRecurrenceUtc(beforeFall, "DAILY", 1, "America/New_York")
        assertEquals(9 to 30, JalaliCalendar.getLocalTimeParts(afterFall, "America/New_York"))
    }

    @Test
    fun `task completion cancels alarms spawns next recurring reminder and reopen restores future alarms`() = runBlocking {
        val scheduler = ReminderScheduler(context)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAlarm = Shadows.shadowOf(alarmManager)

        val futureTaskUtc = System.currentTimeMillis() + 3 * 3600_000L
        val taskId = repo.createTask(
            TaskEntity(
                title = "مطالعه روزانه کتاب",
                scheduledAtUtc = futureTaskUtc,
                recurrenceRule = RecurrenceRule.DAILY.name,
                recurrenceInterval = 1,
                priority = TaskPriority.HIGH.name,
                scheduledTimeZoneId = "Asia/Tehran"
            )
        )
        val remId = repo.createReminder(
            ReminderEntity(
                taskId = taskId,
                title = "یادآوری مطالعه",
                message = "شروع مطالعه",
                triggerAtUtc = futureTaskUtc - 15 * 60_000L,
                repeatRule = RecurrenceRule.DAILY.name,
                repeatInterval = 1,
                offsetMinutesBeforeTask = 15,
                scheduledTimeZoneId = "Asia/Tehran",
                isActive = true
            )
        )
        val createdRem = repo.getReminderById(remId)!!
        scheduler.scheduleReminder(createdRem)
        assertTrue(shadowAlarm.scheduledAlarms.isNotEmpty())

        // Complete task -> old alarm canceled, next recurring occurrence + carried-over reminder created
        val outcome = repo.completeTaskByIdDetailed(taskId)
        assertNotNull(outcome)
        assertEquals(listOf(remId), outcome!!.canceledReminderIds)
        assertNotNull(outcome.nextRecurringTask)
        assertEquals(1, outcome.createdReminders.size)

        val carriedRem = outcome.createdReminders.first()
        val expectedNextTaskUtc = outcome.nextRecurringTask!!.scheduledAtUtc!!
        assertEquals(expectedNextTaskUtc - 15 * 60_000L, carriedRem.triggerAtUtc)
        assertEquals(15, carriedRem.offsetMinutesBeforeTask)
        assertTrue(carriedRem.isActive)

        // Cancel old & schedule new alarm via scheduler
        outcome.canceledReminderIds.forEach { scheduler.cancelReminder(it) }
        outcome.createdReminders.forEach { scheduler.scheduleReminder(it) }
        assertEquals(1, shadowAlarm.scheduledAlarms.size)

        // Reopening original future task reactivates its future reminder
        val completedTask = repo.getTaskById(taskId)!!
        val reactivated = repo.reopenTaskById(completedTask)
        assertEquals(1, reactivated.size)
        assertTrue(reactivated.first().isActive)
        assertEquals(TaskStatus.TODO.name, repo.getTaskById(taskId)?.status)

        // Delete task cascades reminders cleanly
        repo.deleteTaskById(taskId)
        assertTrue(repo.getRemindersForTask(taskId).isEmpty())
    }

    @Test
    fun `boot receiver advances missed recurring reminders catches up recent alarms and expires stale ones`() = runBlocking {
        val now = System.currentTimeMillis()
        val recurringMissedId = repo.createReminder(
            ReminderEntity(
                title = "یادآوری روزانه عقب‌افتاده",
                message = "ویتامین",
                triggerAtUtc = now - 3L * 86_400_000L,
                repeatRule = RecurrenceRule.DAILY.name,
                repeatInterval = 1,
                scheduledTimeZoneId = "Asia/Tehran",
                isActive = true
            )
        )
        val recentMissedId = repo.createReminder(
            ReminderEntity(
                title = "یادآوری ۲ ساعت قبل",
                message = "تماس کوتاه",
                triggerAtUtc = now - 2L * 3600_000L,
                repeatRule = RecurrenceRule.NONE.name,
                scheduledTimeZoneId = "Asia/Tehran",
                isActive = true
            )
        )
        val staleMissedId = repo.createReminder(
            ReminderEntity(
                title = "یادآوری ۱۰ روز پیش",
                message = "منقضی",
                triggerAtUtc = now - 10L * 86_400_000L,
                repeatRule = RecurrenceRule.NONE.name,
                scheduledTimeZoneId = "Asia/Tehran",
                isActive = true
            )
        )

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val receiver = BootCompletedReceiver()
        receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        // Allow receiver's Dispatchers.IO coroutine to finish updating DB and scheduling alarms
        val deadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < deadline) {
            val r1 = repo.getReminderById(recurringMissedId)
            val r3 = repo.getReminderById(staleMissedId)
            val alarmsReady = Shadows.shadowOf(alarmManager).scheduledAlarms.size >= 2
            if (r1 != null && r1.triggerAtUtc > now && r3 != null && !r3.isActive && alarmsReady) break
            kotlinx.coroutines.delay(40L)
        }

        val recurringAfter = repo.getReminderById(recurringMissedId)!!
        assertTrue(recurringAfter.isActive)
        assertTrue(recurringAfter.triggerAtUtc > now)

        val recentAfter = repo.getReminderById(recentMissedId)!!
        assertTrue(recentAfter.isActive)

        val staleAfter = repo.getReminderById(staleMissedId)!!
        assertFalse(staleAfter.isActive)

        val scheduledCount = Shadows.shadowOf(alarmManager).scheduledAlarms.size
        assertTrue("Expected catch-up and advanced recurring alarms", scheduledCount >= 2)
    }

    @Test
    fun `concurrent coroutine repository writes maintain full data integrity`() = runBlocking {
        val createdIds = (1..12).map { idx ->
            async {
                repo.createTask(
                    TaskEntity(
                        title = "تسک هم‌زمان $idx",
                        listType = TaskListType.PRIMARY_FOCUS.name,
                        priority = TaskPriority.MEDIUM.name
                    )
                )
            }
        }.awaitAll()

        assertEquals(12, createdIds.distinct().size)
        val allActive = repo.getActiveTasksOnce()
        assertEquals(12, allActive.size)
    }

    @Test
    fun `adaptive planner emits workday capacity overflow warning when day is full`() {
        val planner = AdaptivePlannerEngine()
        val prefs = UserPreferences(
            timeZoneId = "UTC",
            workStartHour = 9,
            workEndHour = 10,
            maxDailyFocusMinutes = 120,
            preferredBreakMinutes = 10,
            currentEnergyLevel = EnergyLevel.HIGH
        )
        val refMorning = JalaliCalendar.combineDayOffsetAndTime(1_765_350_000_000L, 0, 8, 0, "UTC")
        val tasks = listOf(
            TaskEntity(
                id = 1,
                title = "جلسه ۱ ساعته",
                isFixedEvent = true,
                scheduledAtUtc = JalaliCalendar.combineDayOffsetAndTime(refMorning, 0, 9, 0, "UTC"),
                estimatedMinutes = 60,
                priority = TaskPriority.URGENT.name
            ),
            TaskEntity(
                id = 2,
                title = "کار سرریز",
                estimatedMinutes = 30,
                priority = TaskPriority.HIGH.name
            )
        )
        val result = planner.buildAdaptivePlan(tasks, prefs, nowUtc = refMorning)
        assertEquals(1, result.unscheduledOverflowCount)
        assertTrue(result.conflictWarningsFa.any { it.contains("ظرفیت ساعات کاری") })
    }

    @Test
    fun `task editor sheet validates blank title scrolls to recurrence and reminder buttons under 1_4 fontScale`() {
        var savedTitle: String? = null
        var savedRecurrence: RecurrenceRule? = null

        composeRule.setContent {
            ZehnYarTheme(isRtl = true, fontScale = 1.4f) {
                Box(modifier = Modifier.size(width = 360.dp, height = 560.dp)) {
                    TaskEditorSheet(
                        prefs = UserPreferences(timeZoneId = "Asia/Tehran"),
                        defaultListKey = TaskListType.PRIMARY_FOCUS.name,
                        customLists = emptyList(),
                        categories = emptyList(),
                        onOpenListsManager = {},
                        onDismiss = {},
                        onSave = { title, _, _, _, _, _, _, _, rec, _, _, _ ->
                            savedTitle = title
                            savedRecurrence = rec
                        }
                    )
                }
            }
        }

        composeRule.waitForIdle()
        // Empty title disables save button
        composeRule.onNodeWithTag("save_task_editor_button").assertIsDisplayed().assertIsNotEnabled()

        // Scroll inside task_editor_scroll_container all the way down to recurrence and reminder controls
        composeRule.onNodeWithTag("recurrence_chip_CUSTOM_DAYS").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("task_editor_add_reminder_button").performScrollTo().assertIsDisplayed()

        // Scroll back to title field, fill valid title, and click sticky save button
        composeRule.onNodeWithTag("task_editor_title_input").performScrollTo().performTextInput("آزمایش اسکرول و ثبت")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("save_task_editor_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals("آزمایش اسکرول و ثبت", savedTitle)
        assertEquals(RecurrenceRule.CUSTOM_DAYS, savedRecurrence)
    }

    @Test
    fun `quick note sheet validates blank content and scrolls cleanly at 1_4 fontScale`() {
        var noteSaved = false

        composeRule.setContent {
            ZehnYarTheme(isRtl = true, fontScale = 1.4f) {
                QuickAddNoteSheet(
                    onDismiss = {},
                    onSave = { _, _, _ -> noteSaved = true }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("save_quick_note_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("quick_note_content_input").performScrollTo().performTextInput("متن تست یادداشت")
        composeRule.onNodeWithTag("save_quick_note_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertTrue(noteSaved)
    }

    @Test
    fun `reminder editor sheet validates scroll and submits draft at 1_4 fontScale`() {
        var savedDraft: ReminderDraft? = null

        composeRule.setContent {
            ZehnYarTheme(isRtl = true, fontScale = 1.4f) {
                Box(modifier = Modifier.size(width = 360.dp, height = 560.dp)) {
                    ReminderEditorSheet(
                        prefs = UserPreferences(timeZoneId = "Asia/Tehran"),
                        initialDraft = ReminderDraft(),
                        onDismiss = {},
                        onSave = { draft, _ -> savedDraft = draft }
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("save_reminder_editor_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("reminder_editor_pick_time_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("reminder_editor_title_input").performScrollTo().performTextInput("یادآور مهم تست")
        composeRule.onNodeWithTag("save_reminder_editor_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals("یادآور مهم تست", savedDraft?.title)
    }

    @Test
    fun `lists manager and pickers render and scroll cleanly at 1_4 fontScale`() {
        var createdListTitle = ""
        composeRule.setContent {
            ZehnYarTheme(isRtl = true, fontScale = 1.4f) {
                ListsAndCategoriesManagerSheet(
                    customLists = emptyList(),
                    categories = emptyList(),
                    onCreateList = { t, _, _ -> createdListTitle = t },
                    onUpdateList = {},
                    onMoveListOrder = { _, _ -> },
                    onDeleteList = {},
                    onCreateCategory = { _, _ -> },
                    onUpdateCategory = { _, _, _ -> },
                    onMoveCategoryOrder = { _, _ -> },
                    onDeleteCategory = {},
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("new_list_title_input").performScrollTo().performTextInput("کارهای آزمایشی")
        composeRule.onNodeWithTag("save_custom_list_button").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals("کارهای آزمایشی", createdListTitle)
    }

    @Test
    fun `jalali date and time pickers scroll cleanly and select values at 1_4 fontScale`() {
        var pickedDate: Triple<Int, Int, Int>? = null
        composeRule.setContent {
            ZehnYarTheme(isRtl = true, fontScale = 1.4f) {
                LiquidJalaliDatePickerDialog(
                    initialUtcMillis = JalaliCalendar.jalaliDateToUtcMillis(1405, 1, 10, 12, 0, "Asia/Tehran"),
                    timeZoneId = "Asia/Tehran",
                    onDismiss = {},
                    onDateSelected = { y, m, d -> pickedDate = Triple(y, m, d) }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("jalali_day_15").performScrollTo().performClick()
        composeRule.onNodeWithTag("confirm_jalali_date_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(Triple(1405, 1, 15), pickedDate)
    }

    @Test
    fun `time picker toggles keyboard input and confirms selected hour`() {
        var pickedTime: Pair<Int, Int>? = null
        composeRule.setContent {
            ZehnYarTheme(isRtl = true, fontScale = 1.4f) {
                LiquidTimePickerDialog(
                    initialHour24 = 20,
                    initialMinute = 15,
                    onDismiss = {},
                    onTimeSelected = { h, m -> pickedTime = h to m }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("time_picker_toggle_input_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_time_picker_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(20 to 15, pickedTime)
    }

    @Test
    fun `dual lists screen preserves selected reminders tab when custom lists change`() {
        val stateHolder = androidx.compose.runtime.mutableStateOf(
            MainUiState(
                prefs = UserPreferences(timeZoneId = "Asia/Tehran"),
                customLists = listOf(
                    com.example.core.data.db.CustomTaskListEntity(
                        id = 1L,
                        listKey = TaskListType.PRIMARY_FOCUS.name,
                        title = "فهرست اول",
                        subtitle = "",
                        colorHex = 0xFF2563EBL,
                        sortOrder = 0,
                        isDefault = true
                    )
                )
            )
        )

        composeRule.setContent {
            ZehnYarTheme(isRtl = true) {
                DualListsScreen(
                    uiState = stateHolder.value,
                    onToggleTaskDone = {},
                    onEditTask = {},
                    onMoveToList = { _, _ -> },
                    onMoveToCategory = { _, _ -> },
                    onPostponeTask = {},
                    onDeleteTask = {},
                    onAddSubStep = { _, _ -> },
                    onToggleSubStep = {},
                    onBreakDownWithAi = {},
                    onOpenListsManager = {},
                    onOpenAddTask = {},
                    onOpenAddReminder = {},
                    onEditReminder = {},
                    onToggleReminderActive = {},
                    onSnoozeReminder = {},
                    onDeleteReminder = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dual_list_tab_reminders").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("add_reminder_button").assertIsDisplayed()

        // Mutate customLists (simulates creating a new custom list in DB while on Reminders tab)
        stateHolder.value = stateHolder.value.copy(
            customLists = stateHolder.value.customLists + com.example.core.data.db.CustomTaskListEntity(
                id = 2L,
                listKey = "custom_2",
                title = "فهرست جدید",
                subtitle = "",
                colorHex = 0xFF10B981L,
                sortOrder = 1,
                isDefault = false
            )
        )
        composeRule.waitForIdle()
        // Tab must stay on Reminders!
        composeRule.onNodeWithTag("add_reminder_button").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w360dp-h700dp")
    fun `compact phone shell renders bottom navigation bar without navigation rail`() {
        val vm = MainViewModel(context, userId = "", enableCloudSync = false)
        composeRule.setContent {
            ZehnYarTheme(isRtl = true) {
                ZehnYarAppShell(viewModel = vm, isSignedIn = false, userEmail = null)
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_tab_today").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("rail_tab_today").fetchSemanticsNodes().size)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w900dp-h700dp")
    fun `expanded tablet shell renders side navigation rail without bottom navigation bar`() {
        val vm = MainViewModel(context, userId = "", enableCloudSync = false)
        composeRule.setContent {
            ZehnYarTheme(isRtl = true) {
                ZehnYarAppShell(viewModel = vm, isSignedIn = false, userEmail = null)
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rail_tab_today").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("nav_tab_today").fetchSemanticsNodes().size)
    }

    @Test
    fun `persian and english digit formatting preference switches cleanly`() {
        val utc = JalaliCalendar.jalaliDateToUtcMillis(1405, 4, 15, 9, 5, "Asia/Tehran")
        val persianTime = JalaliCalendar.formatTime24h(utc, "Asia/Tehran", usePersianDigits = true)
        val latinTime = JalaliCalendar.formatTime24h(utc, "Asia/Tehran", usePersianDigits = false)
        assertEquals("۰۹:۰۵", persianTime)
        assertEquals("09:05", latinTime)
    }

    @Test
    fun `dark theme liquid glass containers expose bright readable local content color`() {
        var backgroundContentLuminance = 0f
        var cardContentLuminance = 0f
        var pillUnselectedLuminance = 0f
        var pillSelectedLuminance = 0f
        var adaptedAccentLuminance = 0f

        composeRule.setContent {
            ZehnYarTheme(darkTheme = true, isRtl = true) {
                LiquidAmbientBackground {
                    backgroundContentLuminance = LocalContentColor.current.luminance()
                    adaptedAccentLuminance = readableAccentColor(Color(0xFF1D4ED8)).luminance()
                    LiquidGlassCard {
                        cardContentLuminance = LocalContentColor.current.luminance()
                        LiquidGlassPill(selected = false) {
                            pillUnselectedLuminance = LocalContentColor.current.luminance()
                        }
                        LiquidGlassPill(selected = true) {
                            pillSelectedLuminance = LocalContentColor.current.luminance()
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue("Background LocalContentColor should be bright in dark mode, was $backgroundContentLuminance", backgroundContentLuminance > 0.70f)
        assertTrue("LiquidGlassCard LocalContentColor should be bright in dark mode, was $cardContentLuminance", cardContentLuminance > 0.70f)
        assertTrue("Unselected LiquidGlassPill LocalContentColor should be bright in dark mode, was $pillUnselectedLuminance", pillUnselectedLuminance > 0.70f)
        assertTrue("Selected LiquidGlassPill LocalContentColor should be bright in dark mode, was $pillSelectedLuminance", pillSelectedLuminance > 0.70f)
        assertTrue("Adapted dark-mode accent luminance should be readable, was $adaptedAccentLuminance", adaptedAccentLuminance > 0.30f)
    }

    @Test
    fun `settings screen renders cleanly in dark theme`() {
        val sampleState = MainUiState(
            prefs = UserPreferences(timeZoneId = "Asia/Tehran"),
            tasks = listOf(
                TaskEntity(
                    id = 1L,
                    title = "جلسه هماهنگی",
                    priority = TaskPriority.URGENT.name,
                    listType = TaskListType.PRIMARY_FOCUS.name
                )
            ),
            reminders = listOf(
                ReminderEntity(
                    id = 1L,
                    title = "یادآوری دارو",
                    triggerAtUtc = System.currentTimeMillis() + 3_600_000L,
                    isImportant = true
                )
            )
        )

        composeRule.setContent {
            ZehnYarTheme(darkTheme = true, isRtl = true) {
                Box(modifier = Modifier.size(390.dp, 844.dp)) {
                    SettingsScreen(
                        prefs = sampleState.prefs,
                        isSignedIn = false,
                        userEmail = null,
                        offlineModelState = OfflineModelDownloadState.NotDownloaded,
                        onBack = {},
                        onSignOut = {},
                        onSetOfflineDictationImmediate = {},
                        onSelectActiveProviderImmediate = {},
                        onDownloadOfflineVoice = {},
                        onDeleteOfflineVoice = {},
                        onFetchModels = { _, _, _ -> Result.success(emptyList()) },
                        onSavePersonalizationSettings = { _, _, _, _, _, _, _, _, _, _, _ -> },
                        onSaveAlertSettings = { _, _, _, _, _, _ -> },
                        onSaveAiSettings = { _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
                        onSaveScheduleSettings = { _, _, _, _, _, _, _, _ -> },
                        onClearAllLogs = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_lazy_column").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_back_button").assertIsDisplayed()
    }

    @Test
    fun `today screen composes cleanly in dark theme`() {
        val state = MainUiState(
            prefs = UserPreferences(timeZoneId = "Asia/Tehran"),
            tasks = listOf(
                TaskEntity(
                    id = 1L,
                    title = "بررسی کارهای امروز",
                    priority = TaskPriority.HIGH.name,
                    listType = TaskListType.PRIMARY_FOCUS.name
                )
            ),
            reminders = listOf(
                ReminderEntity(
                    id = 1L,
                    title = "یادآور عصر",
                    triggerAtUtc = System.currentTimeMillis() + 3_600_000L,
                    isImportant = true
                )
            )
        )
        composeRule.setContent {
            ZehnYarTheme(darkTheme = true, isRtl = true) {
                LiquidAmbientBackground {
                    TodayScreen(
                        uiState = state,
                        onOpenAssistant = {},
                        onOpenInsights = {},
                        onOpenSettings = {},
                        onOpenQuickAddTask = {},
                        onSelectEnergy = {},
                        onRegeneratePlan = {},
                        onTogglePlanSlot = {},
                        onToggleTaskDone = {},
                        onPostponeOverdue = {},
                        onLogFocusMinutes = { _, _ -> }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("today_talk_assistant_card").assertIsDisplayed()
        composeRule.onNodeWithTag("today_lazy_column").performScrollToNode(hasTestTag("energy_chip_LOW"))
        composeRule.onNodeWithTag("energy_chip_LOW").assertIsDisplayed()
    }

    @Test
    fun `assistant screen renders in dark theme`() {
        val state = MainUiState(prefs = UserPreferences(timeZoneId = "Asia/Tehran"))
        composeRule.setContent {
            ZehnYarTheme(darkTheme = true, isRtl = true) {
                LiquidAmbientBackground {
                    AssistantScreen(
                        uiState = state,
                        onSendMessage = {},
                        onSendVoiceAudio = { _, _ -> },
                        onSetOfflineDictation = {},
                        onDownloadOfflineModel = {},
                        onDeleteOfflineModel = {},
                        onStartVoice = {},
                        onStopVoice = {},
                        onCancelVoice = {},
                        onConsumeVoiceResult = {},
                        onSpeakText = { _, _ -> },
                        onDismissTtsError = {},
                        onConfirmPending = {},
                        onCancelPending = {},
                        onClearChat = {},
                        onOpenSettings = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("assistant_chat_lazy_column").assertIsDisplayed()
        composeRule.onNodeWithTag("assistant_text_input").assertIsDisplayed()
    }

    @Test
    fun `tracking screen renders in dark theme`() {
        val state = MainUiState(prefs = UserPreferences(timeZoneId = "Asia/Tehran"))
        composeRule.setContent {
            ZehnYarTheme(darkTheme = true, isRtl = true) {
                TrackingScreen(
                    uiState = state,
                    onBack = {},
                    onDeleteMemoryFact = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracking_lazy_column").assertIsDisplayed()
    }
}
