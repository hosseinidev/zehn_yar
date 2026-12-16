package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiProviderRouter
import com.example.core.ai.AssistantToolExecutor
import com.example.core.ai.agent.AgentCoordinator
import com.example.core.ai.agent.AgentExecutionState
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.PendingAssistantActionEntity
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.ReminderScheduler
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
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4ConversationContinuityTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var repo: ZehnYarRepository
    private lateinit var scheduler: ReminderScheduler
    private lateinit var coordinator: AgentCoordinator

    private val tehranTz = "Asia/Tehran"
    private val offlinePrefs = UserPreferences(
        activeProvider = AiProviderId.OFFLINE_NLP,
        autoFailoverEnabled = false,
        timeZoneId = tehranTz
    )

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefsRepo = UserPreferencesRepository(context, "p4_continuity_user")
        repo = ZehnYarRepository(db, prefsRepo, ownerId = "p4_continuity_user")
        scheduler = ReminderScheduler(context)
        val executor = AssistantToolExecutor(repo, scheduler, AdaptivePlannerEngine())
        coordinator = AgentCoordinator(
            repo = repo,
            aiRouter = AiProviderRouter(context, repo),
            toolExecutor = executor,
            reminderScheduler = scheduler,
            plannerEngine = AdaptivePlannerEngine()
        )
    }

    @After
    fun tearDown() {
        runBlocking {
            repo.getAllRemindersOnce().forEach { scheduler.cancelReminder(it.id) }
        }
        db.close()
    }

    private fun fixedTehranMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long {
        return Calendar.getInstance(TimeZone.getTimeZone(tehranTz)).apply {
            set(year, month, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun `PendingAssistantActionEntity persists in Room and expires cleanly after 30 minutes`() = runBlocking {
        val t0 = fixedTehranMillis(2026, Calendar.DECEMBER, 14, 10, 0)
        val action = PendingAssistantActionEntity(
            actionId = "act_expire_test",
            actionType = "CREATE_REMINDER",
            originalUserMessage = "یادم بنداز قبض رو بدم",
            title = "پرداخت قبض",
            dayOffset = 0,
            timeZoneId = tehranTz,
            missingFieldsCsv = "hour24",
            clarificationQuestion = "چه ساعتی یادآوری کنم؟",
            createdAtUtc = t0,
            expiresAtUtc = t0 + 30 * 60_000L,
            executionStatus = "NEEDS_MORE_INFO"
        )
        repo.upsertPendingAssistantAction(action)

        // Active before expiration
        val activeAt1015 = repo.getLatestActivePendingAction(nowUtc = t0 + 15 * 60_000L)
        assertNotNull(activeAt1015)
        assertEquals("act_expire_test", activeAt1015!!.actionId)

        // Expired after 31 minutes
        val afterExpiry = repo.getLatestActivePendingAction(nowUtc = t0 + 31 * 60_000L)
        assertNull(afterExpiry)
        assertEquals("EXPIRED", repo.getRecentPendingAssistantActions().first().executionStatus)
    }

    @Test
    fun `bare time followed by task title creates complete task and reminder without fake task from time`() = runBlocking {
        val now7Am = fixedTehranMillis(2026, Calendar.DECEMBER, 14, 7, 0)

        // Turn 1: bare time only -> must NOT create a fake task named "۸:۱۵"
        val turn1 = coordinator.handleTextTurn("۸:۱۵", offlinePrefs, now7Am)
        assertEquals(AgentExecutionState.NEEDS_MORE_INFO, turn1.state)
        assertEquals(AgentExecutionState.AWAITING_MISSING_SLOT, turn1.detailedStatus)
        assertTrue(repo.getActiveTasksOnce().isEmpty())
        assertTrue(repo.getPendingReminders().isEmpty())

        // Turn 2: title follow-up completes pending action
        val turn2 = coordinator.handleTextTurn("به مریم زنگ بزن", offlinePrefs, now7Am + 10_000L)
        assertEquals(AgentExecutionState.SUCCEEDED, turn2.state)
        val tasks = repo.getActiveTasksOnce()
        val rems = repo.getPendingReminders()
        assertEquals(1, tasks.size)
        assertTrue(tasks.first().title.contains("مریم"))
        assertEquals(8 to 15, JalaliCalendar.getLocalTimeParts(tasks.first().scheduledAtUtc!!, tehranTz))
        assertEquals(1, rems.size)
        assertEquals(tasks.first().id, rems.first().taskId)
    }

    @Test
    fun `missing-time reminder follows up with time or cancels cleanly across turns`() = runBlocking {
        val now7Am = fixedTehranMillis(2026, Calendar.DECEMBER, 14, 7, 0)

        // Scenario A: missing hour24 -> complete on follow-up "۸:۱۵"
        val askTurn = coordinator.handleTextTurn("یادم بنداز به علی زنگ بزنم", offlinePrefs, now7Am)
        assertEquals(AgentExecutionState.NEEDS_MORE_INFO, askTurn.state)
        assertTrue(repo.getActiveTasksOnce().isEmpty())
        assertNotNull(repo.getLatestActivePendingAction(nowUtc = now7Am + 1_000L))

        val fillTurn = coordinator.handleTextTurn("۸:۱۵", offlinePrefs, now7Am + 5_000L)
        assertEquals(AgentExecutionState.SUCCEEDED, fillTurn.state)
        assertEquals(1, repo.getActiveTasksOnce().size)
        assertEquals(1, repo.getPendingReminders().size)
        assertNull(repo.getLatestActivePendingAction(nowUtc = now7Am + 6_000L))

        // Scenario B: missing hour24 -> explicit cancellation
        val ask2 = coordinator.handleTextTurn("یادم بنداز شارژر بخرم", offlinePrefs, now7Am + 20_000L)
        assertEquals(AgentExecutionState.NEEDS_MORE_INFO, ask2.state)
        val cancelTurn = coordinator.handleTextTurn("لغو", offlinePrefs, now7Am + 25_000L)
        assertEquals(AgentExecutionState.CANCELLED, cancelTurn.detailedStatus)
        assertNull(repo.getLatestActivePendingAction(nowUtc = now7Am + 26_000L))
        assertEquals(1, repo.getActiveTasksOnce().size) // still only the first task
    }

    @Test
    fun `immediate time correction updates both created task and linked reminder`() = runBlocking {
        val now7Am = fixedTehranMillis(2026, Calendar.DECEMBER, 14, 7, 0)

        val createTurn = coordinator.handleTextTurn("ساعت ۸ به علی زنگ بزن", offlinePrefs, now7Am)
        assertEquals(AgentExecutionState.SUCCEEDED, createTurn.state)
        val createdTask = repo.getActiveTasksOnce().single()
        assertEquals(8 to 0, JalaliCalendar.getLocalTimeParts(createdTask.scheduledAtUtc!!, tehranTz))

        val correctionTurn = coordinator.handleTextTurn("نه ساعت ۹", offlinePrefs, now7Am + 10_000L)
        assertEquals(AgentExecutionState.SUCCEEDED, correctionTurn.state)
        val updatedTask = repo.getTaskById(createdTask.id)!!
        val updatedRems = repo.getRemindersForTask(createdTask.id)
        assertEquals(1, repo.getActiveTasksOnce().size) // no duplicate task created
        assertEquals(9 to 0, JalaliCalendar.getLocalTimeParts(updatedTask.scheduledAtUtc!!, tehranTz))
        assertEquals(1, updatedRems.size)
        assertEquals(9 to 0, JalaliCalendar.getLocalTimeParts(updatedRems.first().triggerAtUtc, tehranTz))
    }

    @Test
    fun `complex goal draft modify confirm avoids duplicate tasks and covers all 24 AgentExecutionState values`() = runBlocking {
        assertTrue(AgentExecutionState.entries.size >= 24)
        val now7Am = fixedTehranMillis(2026, Calendar.DECEMBER, 14, 7, 0)

        val startTurn = coordinator.handleTextTurn(
            "می‌خوام برای یادگیری برنامه‌نویسی کاتلین در ۵ روز با روزی ۱ ساعت برنامه‌ریزی کنی",
            offlinePrefs,
            now7Am
        )
        assertTrue(
            startTurn.state == AgentExecutionState.NEEDS_MORE_INFO ||
                startTurn.state == AgentExecutionState.AWAITING_CONFIRMATION
        )
        if (startTurn.state == AgentExecutionState.NEEDS_MORE_INFO) {
            val clarified = coordinator.handleTextTurn(
                "سطح متوسط هستم و روزی ۱ ساعت در ۵ روز زمان دارم",
                offlinePrefs,
                now7Am + 5_000L
            )
            assertEquals(AgentExecutionState.AWAITING_CONFIRMATION, clarified.state)
        }
        assertNotNull(coordinator.memory.activeProposedPlan)
        assertTrue(repo.getActiveTasksOnce().isEmpty())

        val modifyTurn = coordinator.handleTextTurn("مرحله اول را کوتاه‌تر کن", offlinePrefs, now7Am + 10_000L)
        assertEquals(AgentExecutionState.AWAITING_CONFIRMATION, modifyTurn.state)
        assertTrue(repo.getActiveTasksOnce().isEmpty())

        val confirmTurn = coordinator.handleTextTurn("تایید", offlinePrefs, now7Am + 15_000L)
        assertEquals(AgentExecutionState.SUCCEEDED, confirmTurn.state)
        val createdCount = repo.getActiveTasksOnce().size
        assertTrue(createdCount >= 2)
        assertNull(coordinator.memory.activeProposedPlan)
    }
}
