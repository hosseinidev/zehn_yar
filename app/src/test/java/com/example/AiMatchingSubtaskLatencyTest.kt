package com.example

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiModelCapabilityRegistry
import com.example.core.ai.AiProviderRouter
import com.example.core.ai.AiToolCall
import com.example.core.ai.AssistantToolExecutor
import com.example.core.ai.ContextBudgetMode
import com.example.core.ai.FirebaseAiProvider
import com.example.core.ai.OfflinePersianNlpEngine
import com.example.core.ai.PersianTemporalResolver
import com.example.core.ai.agent.AgentCoordinator
import com.example.core.ai.agent.AgentExecutionState
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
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
class AiMatchingSubtaskLatencyTest {

    private lateinit var context: Application
    private lateinit var db: AppDatabase
    private val tz = "Asia/Tehran"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun morning8AmUtc(): Long =
        Calendar.getInstance(TimeZone.getTimeZone(tz)).apply {
            set(2026, Calendar.DECEMBER, 25, 8, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun `bare leading hour like '9 به علی زنگ بزنم' parses 09_00, strips leading 9, and avoids false positives on quantities or negation`() {
        val now = morning8AmUtc()
        val resolver = PersianTemporalResolver(clock = { now }, timeZoneId = tz)
        val nlp = OfflinePersianNlpEngine()

        // 1. Bare leading Arabic/Persian digit before action
        val res1 = resolver.resolve("9 به علی زنگ بزنم")
        assertEquals(9, res1.hour24)
        assertEquals(0, res1.minute)
        assertTrue(res1.isExplicitTime)

        val res2 = resolver.resolve("۹ به علی زنگ بزنم")
        assertEquals(9, res2.hour24)
        assertEquals(0, res2.minute)

        val parsed = nlp.parseUtterance("9 به علی زنگ بزنم", nowUtc = now, timeZoneId = tz)
        assertEquals(1, parsed.toolCalls.size)
        val call = parsed.toolCalls.first()
        assertEquals(9, call.hour24)
        assertEquals(0, call.minute)
        assertFalse("Bare hour should be stripped from title: '${call.title}'", call.title.orEmpty().startsWith("9"))
        assertTrue("Expected call action title, got '${call.title}'", "علی" in call.title.orEmpty())
        assertTrue("Actionable call task should include contextual subSteps", call.subSteps.isNotEmpty())

        // 2. Tomorrow bare hour & trailing bare hour
        val resTomorrow = resolver.resolve("فردا 10 جلسه")
        assertEquals(1, resTomorrow.dayOffset)
        assertEquals(10, resTomorrow.hour24)

        val resTrailing = resolver.resolve("به علی زنگ بزنم 11")
        assertEquals(11, resTrailing.hour24)

        // 3. Guards: quantities, labels, and bare "نه" ("no") must NEVER be parsed as clock hours
        assertNull(resolver.resolve("2 کیلو سیب بخرم").hour24)
        assertNull(resolver.resolve("30 دقیقه ورزش").hour24)
        assertNull(resolver.resolve("پروژه 2 رو انجام بدم").hour24)
        assertNull(resolver.resolve("2 قرص بخورم").hour24)
        assertNull(resolver.resolve("نه به علی زنگ نزنم").hour24)
    }

    @Test
    fun `explicit inline Persian subtasks create 1 task with persisted subSteps instead of splitting into separate tasks`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "sub_u1")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "sub_u1")
        val scheduler = ReminderScheduler(context)
        val planner = AdaptivePlannerEngine()
        val executor = AssistantToolExecutor(repo, scheduler, planner)
        val coordinator = AgentCoordinator(repo, AiProviderRouter(context, repo), executor, scheduler, planner)
        val offlinePrefs = UserPreferences(activeProvider = AiProviderId.OFFLINE_NLP, autoFailoverEnabled = false, timeZoneId = tz)

        val outcome = coordinator.handleTextTurn(
            "خرید با زیرتسک: نان، شیر، تخم مرغ",
            offlinePrefs,
            morning8AmUtc()
        )
        assertEquals(AgentExecutionState.SUCCEEDED, outcome.state)
        val tasks = repo.getActiveTasksOnce()
        assertEquals("Inline subtask list must create exactly 1 parent task", 1, tasks.size)
        val subSteps = repo.getSubStepsOnce(tasks.first().id).map { it.title }
        assertEquals(3, subSteps.size)
        assertTrue(subSteps.containsAll(listOf("نان", "شیر", "تخم مرغ")))
    }

    @Test
    fun `Tier 4 Persian colloquial fuzzy matching matches synonyms while keeping whole-number digit safety`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "fuzz_u1")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "fuzz_u1")
        val scheduler = ReminderScheduler(context)
        val planner = AdaptivePlannerEngine()
        val executor = AssistantToolExecutor(repo, scheduler, planner)
        val prefs = UserPreferences(timeZoneId = tz)

        val callTaskId = repo.createTask(TaskEntity(title = "به علی زنگ بزنم"))
        val p20Id = repo.createTask(TaskEntity(title = "پروژه 20"))

        // Synonym & order variation: "تماس با علی" -> expands "به علی زنگ بزنم"
        val expandRes = executor.executeTools(
            listOf(
                AiToolCall(
                    toolName = "expand_task",
                    searchQuery = "تماس با علی",
                    subSteps = listOf("یادداشت موضوع تماس")
                )
            ),
            prefs
        )
        assertTrue(expandRes.executedSummariesFa.any { "بسط" in it })
        assertEquals(listOf("یادداشت موضوع تماس"), repo.getSubStepsOnce(callTaskId).map { it.title })

        // Digit safety: "پروژه 2" must still NOT match "پروژه 20"
        val wrongDigit = executor.executeTools(
            listOf(AiToolCall(toolName = "complete_task", searchQuery = "پروژه 2")),
            prefs
        )
        assertEquals(TaskStatus.TODO.name, repo.getTaskById(p20Id)?.status)
        assertTrue(wrongDigit.dynamicFindingsFa.any { "پیدا نشد" in it })

        // Complete via colloquial phrasing
        val doneRes = executor.executeTools(
            listOf(AiToolCall(toolName = "complete_task", searchQuery = "تماس با علی")),
            prefs
        )
        assertEquals(TaskStatus.DONE.name, repo.getTaskById(callTaskId)?.status)
        assertTrue(doneRes.executedSummariesFa.isNotEmpty())
    }

    @Test
    fun `fast action turn routes hydrogen default to flash-lite with compact budget and fails over cleanly`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "fast_u1")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "fast_u1")
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork
        if (network != null) {
            val netCaps = ShadowNetworkCapabilities.newInstance()
            Shadows.shadowOf(netCaps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            Shadows.shadowOf(cm).setNetworkCapabilities(network, netCaps)
        }

        var capturedModel = ""
        var capturedMode: ContextBudgetMode? = null
        var capturedPromptLen = 0
        val fakeFirebase = FirebaseAiProvider(
            customStreamExecutor = { modelId, req, _, _ ->
                capturedModel = modelId
                capturedMode = req.contextBudgetMode
                capturedPromptLen = req.promptWithContext.length
                """{"assistantReplyFa":"ثبت شد","toolCalls":[{"toolName":"create_task","title":"به علی زنگ بزنم","hour24":9,"minute":0,"subSteps":["یادداشت نکات"]}]}"""
            }
        )
        val router = AiProviderRouter(context, repo, firebaseProviderOverride = fakeFirebase)
        val prefs = UserPreferences(
            activeProvider = AiProviderId.FIREBASE_GEMINI,
            firebaseGeminiEnabled = true,
            firebaseModelId = "gemini-4-hydrogen",
            autoFailoverEnabled = true
        )

        val routed = router.sendTurn("9 به علی زنگ بزنم", prefs)
        assertEquals("gemini-3.5-flash-lite", capturedModel)
        assertEquals(ContextBudgetMode.FAST_ACTION, capturedMode)
        assertTrue("Expected compact prompt < 400 chars, got $capturedPromptLen", capturedPromptLen < 400)
        assertEquals("gemini-4-hydrogen", routed.result.requestedModelId)
        assertEquals("gemini-3.5-flash-lite", routed.result.actualResponderModelId)

        // Verify compactOutputBudget caps tokens to 2048 for low latency
        val caps = AiModelCapabilityRegistry.resolve(AiProviderId.FIREBASE_GEMINI, "gemini-3.5-flash-lite")
        val compactParams = AiModelCapabilityRegistry.buildCompatibleParams(caps, requireStructuredOutput = true, compactOutputBudget = true)
        assertEquals(2048, compactParams.maxOutputTokens)
        val normalParams = AiModelCapabilityRegistry.buildCompatibleParams(caps, requireStructuredOutput = true, compactOutputBudget = false)
        assertEquals(4096, normalParams.maxOutputTokens)
    }
}
