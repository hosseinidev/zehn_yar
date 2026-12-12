package com.example

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiProviderRouter
import com.example.core.ai.AiToolCall
import com.example.core.ai.AssistantToolExecutor
import com.example.core.ai.OfflinePersianNlpEngine
import com.example.core.ai.agent.AgentCoordinator
import com.example.core.ai.agent.AgentExecutionState
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.ReminderConstants
import com.example.reminders.ReminderReceiver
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase14AgentAndEvalTest {

    private lateinit var context: Application
    private lateinit var db: AppDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var repo: ZehnYarRepository
    private lateinit var scheduler: ReminderScheduler
    private lateinit var plannerEngine: AdaptivePlannerEngine
    private lateinit var toolExecutor: AssistantToolExecutor
    private lateinit var coordinator: AgentCoordinator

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
        plannerEngine = AdaptivePlannerEngine()
        toolExecutor = AssistantToolExecutor(repo, scheduler, plannerEngine)
        coordinator = AgentCoordinator(
            repo = repo,
            aiRouter = AiProviderRouter(context, repo),
            toolExecutor = toolExecutor,
            reminderScheduler = scheduler,
            plannerEngine = plannerEngine
        )
    }

    @Test
    fun `16-step end to end workflow clarify preview in-place edit confirm schedule verify and complete via notification`() = runBlocking {
        val prefs = UserPreferences(
            timeZoneId = "Asia/Tehran",
            activeProvider = AiProviderId.OFFLINE_NLP,
            autoFailoverEnabled = false,
            quietHoursEnabled = false
        )
        val now = System.currentTimeMillis()

        // Step 1-2: Broad Persian goal -> NEEDS_MORE_INFO with clarifying questions (DB untouched)
        val turn1 = coordinator.handleTextTurn("می‌خواهم برای امتحان پایان‌ترم آماده شوم", prefs, now)
        assertEquals(AgentExecutionState.NEEDS_MORE_INFO, turn1.state)
        assertNotNull(turn1.clarification)
        assertTrue(turn1.clarification!!.questionsFa.isNotEmpty())
        assertTrue(repo.getActiveTasksOnce().isEmpty())

        // Step 3-4: Provide timeline + daily budget + preferred hour -> AWAITING_CONFIRMATION draft plan (DB still clean)
        val turn2 = coordinator.handleTextTurn(
            "۵ روز وقت دارم، روزی ۲ ساعت، ساعت 17 تمرکز کنم روی فصل‌های اصلی",
            prefs,
            now
        )
        assertEquals(AgentExecutionState.AWAITING_CONFIRMATION, turn2.state)
        assertNotNull(turn2.proposedPlan)
        assertTrue(turn2.proposedPlan!!.steps.size >= 3)
        assertTrue("DB must stay empty until user confirms draft", repo.getActiveTasksOnce().isEmpty())

        // Step 5-6: Modify step 2 in-place without duplicating draft steps or DB records
        val stepCountBeforeEdit = turn2.proposedPlan!!.steps.size
        val turn3 = coordinator.handleTextTurn(
            "مرحله دوم رو تغییر بده به مرور خلاصه فصل دوم، ۴۵ دقیقه",
            prefs,
            now
        )
        assertEquals(AgentExecutionState.AWAITING_CONFIRMATION, turn3.state)
        assertNotNull(turn3.proposedPlan)
        assertEquals(stepCountBeforeEdit, turn3.proposedPlan!!.steps.size)
        val modifiedStep2 = turn3.proposedPlan!!.steps.first { it.stepIndex == 2 }
        assertTrue("Step 2 title should reflect user edit: ${modifiedStep2.title}", "مرور خلاصه فصل دوم" in modifiedStep2.title)
        assertEquals(45, modifiedStep2.estimatedMinutes)
        assertTrue(repo.getActiveTasksOnce().isEmpty())

        // Step 7-10: Confirm draft -> persists tasks + dependencies + subSteps + reminders + read-back verification
        val turn4 = coordinator.confirmCurrentProposedPlan(prefs, now)
        assertEquals(AgentExecutionState.SUCCEEDED, turn4.state)
        assertNotNull(turn4.verification)
        assertTrue(turn4.verification!!.verified)
        assertEquals(stepCountBeforeEdit, turn4.verification!!.createdTaskIds.size)

        val persistedTasks = repo.getActiveTasksOnce().sortedBy { it.id }
        assertEquals(stepCountBeforeEdit, persistedTasks.size)
        val persistedStep1 = persistedTasks[0]
        val persistedStep2 = persistedTasks[1]
        assertTrue("مرور خلاصه فصل دوم" in persistedStep2.title)
        assertEquals(persistedStep1.id, persistedStep2.dependsOnTaskId)

        val pendingRems = repo.getPendingReminders()
        assertTrue("Reminders should be persisted and scheduled", pendingRems.isNotEmpty())
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        assertTrue(Shadows.shadowOf(alarmManager).scheduledAlarms.isNotEmpty())

        // Step 11-12: Adaptive daily planner builds slots for confirmed tasks
        val planBuild = plannerEngine.buildAdaptivePlan(persistedTasks, prefs, nowUtc = now)
        assertTrue(planBuild.slots.isNotEmpty())

        // Step 13-16: Fire notification for step 2 reminder and complete it via notification ACTION_COMPLETE
        val step2Reminder = pendingRems.first { it.taskId == persistedStep2.id }
        val receiver = ReminderReceiver()
        receiver.onReceive(context, Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_TRIGGER
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, step2Reminder.id)
        })
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = Shadows.shadowOf(nm)
        waitUntil { shadowNm.getNotification(step2Reminder.id.toInt()) != null }

        receiver.onReceive(context, Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_COMPLETE
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, step2Reminder.id)
        })
        waitUntil {
            val reloaded = runBlocking { repo.getTaskById(persistedStep2.id) }
            reloaded?.status == TaskStatus.DONE.name
        }
        assertNull(shadowNm.getNotification(step2Reminder.id.toInt()))
    }

    @Test
    fun `eval long nuanced Persian sentence creates 1 crisp task with full description instead of raw sentence dump`() = runBlocking {
        val prefs = UserPreferences(timeZoneId = "Asia/Tehran", activeProvider = AiProviderId.OFFLINE_NLP)
        val input = "فردا ساعت ۵ عصر حتماً به مهندس رضایی زنگ بزن اگر فایل قرارداد آماده بود باهاش هماهنگ کن چون سه‌شنبه جلسه نهایی داریم"
        val nlp = OfflinePersianNlpEngine()
        val reply = nlp.parseUtterance(input, nowUtc = 1_765_350_000_000L, timeZoneId = "Asia/Tehran")

        assertEquals("Single nuanced sentence should NOT over-split", 1, reply.toolCalls.size)
        val call = reply.toolCalls.first()
        assertEquals("create_task", call.toolName)
        assertNotNull(call.title)
        assertTrue("Title must be concise (<=48 chars), got: '${call.title}'", call.title!!.length <= 48)
        assertFalse("Temporal phrase should not leak into concise title: '${call.title}'", "فردا" in call.title!! || "ساعت ۵" in call.title!!)
        assertTrue("Details/conditions must be preserved in description", "قرارداد" in call.description.orEmpty() && "سه‌شنبه" in call.description.orEmpty())
        assertEquals(17, call.hour24)

        // End-to-end execution sanity
        val outcome = coordinator.handleTextTurn(input, prefs)
        assertEquals(AgentExecutionState.SUCCEEDED, outcome.state)
        assertEquals(1, repo.getActiveTasksOnce().size)
    }

    @Test
    fun `eval compound multi-task utterance splits into 3 clean items without fake clock hour`() = runBlocking {
        val prefs = UserPreferences(timeZoneId = "Asia/Tehran", activeProvider = AiProviderId.OFFLINE_NLP)
        val input = "فردا صبح باید برم دکتر، بعدش به علی زنگ بزنم، قبض اینترنت هم یادم بنداز"
        val outcome = coordinator.handleTextTurn(input, prefs)
        assertEquals(AgentExecutionState.SUCCEEDED, outcome.state)

        val tasks = repo.getActiveTasksOnce()
        assertEquals("Expected 3 distinct items persisted", 3, tasks.size)
        // "قبض اینترنت هم یادم بنداز" had NO explicit clock hour -> must NOT invent a fake alarm notification!
        val billTask = tasks.firstOrNull { "قبض" in it.title }
        assertNotNull(billTask)
        assertNull("Unscheduled reminder clause must NOT invent a bogus clock time", billTask!!.scheduledAtUtc)
        val billReminders = repo.getRemindersForTask(billTask.id)
        assertTrue("No bogus reminder alarm should fire when hour wasn't specified", billReminders.isEmpty())
    }

    @Test
    fun `eval relative clock utterance at 9pm for 10pm targets 22_00 and never invents 20_00`() {
        val nlp = OfflinePersianNlpEngine()
        // Base time: 20:57 Tehran time
        val baseUtc = JalaliCalendar.jalaliDateToUtcMillis(1405, 5, 10, 20, 57, "Asia/Tehran")
        val reply = nlp.parseUtterance(
            rawInput = "الان ساعت ۹ شب یه یادآوری بزار برای ۱۰ شب",
            nowUtc = baseUtc,
            timeZoneId = "Asia/Tehran"
        )
        assertTrue(reply.toolCalls.isNotEmpty())
        val call = reply.toolCalls.first()
        assertEquals(22, call.hour24)
        assertEquals(0, call.minute)
    }

    @Test
    fun `eval pure greeting creates zero tasks zero notes and zero reminders`() = runBlocking {
        val prefs = UserPreferences(timeZoneId = "Asia/Tehran", activeProvider = AiProviderId.OFFLINE_NLP)
        val outcome = coordinator.handleTextTurn("سلام خوبی؟ چطوری؟", prefs)
        assertEquals(AgentExecutionState.SUCCEEDED, outcome.state)
        assertTrue(repo.getActiveTasksOnce().isEmpty())
        assertTrue(repo.getPendingReminders().isEmpty())
        assertTrue(repo.searchNotes("").isEmpty())
        assertTrue(outcome.replyFa.isNotBlank())
    }

    @Test
    fun `validation layer rejects hallucinated tool names out-of-range clock hours and clips giant paragraph titles`() {
        val validationLayer = coordinator.getValidationLayerForTest()
        val calls = listOf(
            AiToolCall(toolName = "hack_system", title = "evil"),
            AiToolCall(toolName = "create_reminder", title = "تست ساعت غلط", hour24 = 29, minute = 0),
            AiToolCall(
                toolName = "create_task",
                title = "این یک متن بسیار طولانی و انشایی است که مدل نباید عیناً به عنوان عنوان ذخیره کند چون کل جمله داخل لیست کارها خیلی بدنما می‌شود و باید خلاصه شود",
                hour24 = 15,
                minute = 30
            )
        )
        val result = validationLayer.validateToolCalls(calls)
        assertFalse(result.isValid)
        assertEquals(2, result.rejectedReasonsFa.size)
        assertEquals(1, result.validToolCalls.size)
        val sanitized = result.validToolCalls.first()
        assertTrue("Oversized title should be clipped cleanly", sanitized.title!!.length <= 52)
        assertTrue("Full paragraph preserved inside description", sanitized.description!!.length > 60)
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
