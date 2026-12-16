package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiProviderRouter
import com.example.core.ai.AiToolCall
import com.example.core.ai.AssistantToolExecutor
import com.example.core.ai.FirebaseAiProvider
import com.example.core.ai.agent.AgentCoordinator
import com.example.core.ai.agent.AgentExecutionState
import com.example.core.data.db.AppDatabase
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase41ReminderIntentVerificationTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var repo: ZehnYarRepository
    private lateinit var scheduler: ReminderScheduler
    private val tehranTz = "Asia/Tehran"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefsRepo = UserPreferencesRepository(context, "p41_rem_intent_u1")
        repo = ZehnYarRepository(db, prefsRepo, ownerId = "p41_rem_intent_u1")
        scheduler = ReminderScheduler(context)

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork
        if (network != null) {
            val caps = ShadowNetworkCapabilities.newInstance()
            Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            Shadows.shadowOf(cm).setNetworkCapabilities(network, caps)
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            repo.getAllRemindersOnce().forEach { scheduler.cancelReminder(it.id) }
        }
        db.close()
    }

    private fun fixedTehranMillis(hour: Int, minute: Int): Long =
        Calendar.getInstance(TimeZone.getTimeZone(tehranTz)).apply {
            set(2026, Calendar.DECEMBER, 14, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun `paired create_task and untimed create_reminder ask for clock time instead of inventing 09_00 or false SUCCEEDED`() = runBlocking {
        val fakeCloudFirebase = FirebaseAiProvider(
            customStreamExecutor = { _, request, _, _ ->
                // Simulate cloud model emitting BOTH create_task and create_reminder without hour24
                """
                {
                  "assistantReplyFa": "باشه، یادآور فردا ثبت شد.",
                  "toolCalls": [
                    {"toolName": "create_task", "title": "تماس با علی", "dayOffset": 1, "hour24": null},
                    {"toolName": "create_reminder", "title": "تماس با علی", "dayOffset": 1, "hour24": null}
                  ]
                }
                """.trimIndent()
            }
        )
        val coordinator = AgentCoordinator(
            repo = repo,
            aiRouter = AiProviderRouter(context, repo, fakeCloudFirebase),
            toolExecutor = AssistantToolExecutor(repo, scheduler, AdaptivePlannerEngine()),
            reminderScheduler = scheduler,
            plannerEngine = AdaptivePlannerEngine()
        )
        val onlinePrefs = UserPreferences(
            activeProvider = AiProviderId.FIREBASE_GEMINI,
            firebaseGeminiEnabled = true,
            autoFailoverEnabled = false,
            timeZoneId = tehranTz
        )
        val now7Am = fixedTehranMillis(7, 0)

        val turn1 = coordinator.handleTextTurn("فردا یادم بنداز به علی زنگ بزنم", onlinePrefs, now7Am)
        assertEquals(AgentExecutionState.NEEDS_MORE_INFO, turn1.state)
        assertEquals(AgentExecutionState.AWAITING_MISSING_SLOT, turn1.detailedStatus)
        assertTrue(turn1.replyFa.contains("چه ساعتی"))
        assertTrue("No fake 09:00 task may be created before clock hour is confirmed", repo.getActiveTasksOnce().isEmpty())
        assertTrue("No fake reminder may be created without clock hour", repo.getPendingReminders().isEmpty())
        val pending = repo.getLatestActivePendingAction(nowUtc = now7Am + 1_000L)
        assertNotNull(pending)
        assertEquals("hour24", pending!!.missingFieldsCsv)

        // Follow-up clock time completes the reminder + task cleanly at 08:15 tomorrow
        val turn2 = coordinator.handleTextTurn("۸:۱۵", onlinePrefs, now7Am + 10_000L)
        assertEquals(AgentExecutionState.SUCCEEDED, turn2.state)
        val tasks = repo.getActiveTasksOnce()
        val rems = repo.getPendingReminders()
        assertEquals(1, tasks.size)
        assertEquals(1, rems.size)
        assertEquals(8 to 15, JalaliCalendar.getLocalTimeParts(tasks.first().scheduledAtUtc!!, tehranTz))
        assertEquals(8 to 15, JalaliCalendar.getLocalTimeParts(rems.first().triggerAtUtc, tehranTz))
        assertNull(repo.getLatestActivePendingAction(nowUtc = now7Am + 15_000L))
    }

    @Test
    fun `ExecutionAndValidationLayer rejects missing reminder hour and never fabricates 09_00 schedule on paired task`() = runBlocking {
        val coordinator = AgentCoordinator(
            repo = repo,
            aiRouter = AiProviderRouter(context, repo),
            toolExecutor = AssistantToolExecutor(repo, scheduler, AdaptivePlannerEngine()),
            reminderScheduler = scheduler,
            plannerEngine = AdaptivePlannerEngine()
        )
        val layer = coordinator.getValidationLayerForTest()
        val now7Am = fixedTehranMillis(7, 0)
        val prefs = UserPreferences(timeZoneId = tehranTz)

        val (report, verification) = layer.executeAndVerifyTools(
            toolCalls = listOf(
                AiToolCall(toolName = "create_task", title = "تماس با علی", dayOffset = 1, hour24 = null),
                AiToolCall(toolName = "create_reminder", title = "تماس با علی", dayOffset = 1, hour24 = null)
            ),
            prefs = prefs,
            nowUtc = now7Am,
            userPromptText = "فردا یادم بنداز به علی زنگ بزنم"
        )

        assertFalse("Verification MUST be false when create_reminder lacks explicit clock time", verification.verified)
        assertEquals(AgentExecutionState.AWAITING_MISSING_SLOT, verification.executionStatus)
        assertTrue(report.pendingMissingTimeReminders.isNotEmpty())
        assertTrue(verification.createdReminderIds.isEmpty())

        // Even if the task row was saved alongside the draft reminder, its scheduledAtUtc MUST be null (never 09:00!)
        val tasks = repo.getActiveTasksOnce()
        assertEquals(1, tasks.size)
        assertNull("Paired untimed task must NOT fabricate a 09:00 scheduledAtUtc", tasks.first().scheduledAtUtc)
    }
}
