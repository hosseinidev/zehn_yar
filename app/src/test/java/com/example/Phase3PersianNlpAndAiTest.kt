package com.example

import android.content.Context
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiToolCall
import com.example.core.ai.AssistantToolExecutor
import com.example.core.ai.OfflinePersianNlpEngine
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ActiveOwnerResolver
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.ReminderScheduler
import com.example.ui.MainViewModel
import kotlinx.coroutines.delay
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase3PersianNlpAndAiTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private val nlp = OfflinePersianNlpEngine()
    private val tz = "Asia/Tehran"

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

    private fun tehranTimeUtc(hour: Int, minute: Int = 0): Long {
        return Calendar.getInstance(TimeZone.getTimeZone(tz)).apply {
            set(2026, Calendar.MAY, 10, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun `FIX-11 parses single-digit minutes, midnight tonight, noon, and invalid clock hours accurately`() {
        val middayRef = tehranTimeUtc(14, 0)

        // Single-digit minute: ساعت ۹:۵ -> 09:05
        val r905 = nlp.parseUtterance("جلسه ساعت ۹:۵", nowUtc = middayRef, timeZoneId = tz)
        assertEquals(9, r905.toolCalls.first().hour24)
        assertEquals(5, r905.toolCalls.first().minute)

        // Midnight tonight during daytime: امشب ساعت ۱۲ -> 00:00 next day
        val rTonight12 = nlp.parseUtterance("امشب ساعت ۱۲ قرص بخورم", nowUtc = middayRef, timeZoneId = tz)
        assertEquals(0, rTonight12.toolCalls.first().hour24)
        assertEquals(0, rTonight12.toolCalls.first().minute)
        assertEquals(1, rTonight12.toolCalls.first().dayOffset)

        // Emshab 12:30 -> 00:30 tomorrow
        val rTonight1230 = nlp.parseUtterance("امشب ساعت ۱۲:۳۰ یادم بنداز", nowUtc = middayRef, timeZoneId = tz)
        assertEquals(0, rTonight1230.toolCalls.first().hour24)
        assertEquals(30, rTonight1230.toolCalls.first().minute)
        assertEquals(1, rTonight1230.toolCalls.first().dayOffset)

        // Noon -> 12:00
        val rNoon = nlp.parseUtterance("ناهار ساعت ۱۲ ظهر", nowUtc = middayRef, timeZoneId = tz)
        assertEquals(12, rNoon.toolCalls.first().hour24)

        // Project number preserved + valid clock parsed
        val rProj2 = nlp.parseUtterance("پروژه ۲ رو ساعت ۱۰ انجام بدم", nowUtc = middayRef, timeZoneId = tz)
        assertEquals(10, rProj2.toolCalls.first().hour24)
        assertTrue(rProj2.toolCalls.first().title.orEmpty().contains("2") || rProj2.toolCalls.first().title.orEmpty().contains("۲"))

        // Invalid hour/minute creates ZERO tasks
        val rInvalid25 = nlp.parseUtterance("قرار ساعت ۲۵", nowUtc = middayRef, timeZoneId = tz)
        assertTrue(rInvalid25.toolCalls.isEmpty())
        val rInvalid75 = nlp.parseUtterance("جلسه ساعت ۱۰:۷۵", nowUtc = middayRef, timeZoneId = tz)
        assertTrue(rInvalid75.toolCalls.isEmpty())
    }

    @Test
    fun `FIX-12 strict whole-number entity resolution prevents Project 2 from touching Project 20 and isolates owner IDs`() = runBlocking {
        val prefsA = UserPreferencesRepository(context, "nlp_a")
        val prefsB = UserPreferencesRepository(context, "nlp_b")
        val repoA = ZehnYarRepository(db, prefsA, ownerId = "nlp_a")
        val repoB = ZehnYarRepository(db, prefsB, ownerId = "nlp_b")
        val scheduler = ReminderScheduler(context)
        val executorA = AssistantToolExecutor(repoA, scheduler, AdaptivePlannerEngine())
        val prefs = UserPreferences()

        val id20 = repoA.createTask(TaskEntity(title = "پروژه 20"))
        val otherOwnerTaskId = repoB.createTask(TaskEntity(title = "کار محرمانه کاربر ب"))

        // 1. Only Project 20 exists, user says complete "پروژه 2" -> MUST NOT match Project 20!
        val res1 = executorA.executeTools(listOf(AiToolCall(toolName = "complete_task", searchQuery = "پروژه ۲")), prefs)
        assertEquals(TaskStatus.TODO.name, repoA.getTaskById(id20)?.status)
        assertTrue(res1.dynamicFindingsFa.any { it.contains("پیدا نشد") })

        // 2. Foreign owner targetTaskId -> MUST NOT execute and MUST NOT leak title
        val resForeign = executorA.executeTools(listOf(AiToolCall(toolName = "complete_task", targetTaskId = otherOwnerTaskId)), prefs)
        assertEquals(TaskStatus.TODO.name, repoB.getTaskById(otherOwnerTaskId)?.status)
        assertTrue(resForeign.executedSummariesFa.isEmpty())

        // 3. Ambiguous candidates ("گزارش مالی", "گزارش هفتگی") -> asks clarification, sets NO pending delete
        repoA.createTask(TaskEntity(title = "گزارش مالی"))
        repoA.createTask(TaskEntity(title = "گزارش هفتگی"))
        val resAmbig = executorA.executeTools(listOf(AiToolCall(toolName = "delete_task", searchQuery = "گزارش")), prefs)
        assertNull(resAmbig.pendingConfirmation)
        assertTrue(resAmbig.dynamicFindingsFa.any { it.contains("چند کار مشابه") || it.contains("نام دقیق‌تر") })

        // 4. Project 1, Project 2, Project 20 all exist -> completes ONLY Project 2
        val id1 = repoA.createTask(TaskEntity(title = "پروژه 1"))
        val id2 = repoA.createTask(TaskEntity(title = "پروژه 2"))
        executorA.executeTools(listOf(AiToolCall(toolName = "complete_task", searchQuery = "پروژه ۲")), prefs)
        assertEquals(TaskStatus.TODO.name, repoA.getTaskById(id1)?.status)
        assertEquals(TaskStatus.DONE.name, repoA.getTaskById(id2)?.status)
        assertEquals(TaskStatus.TODO.name, repoA.getTaskById(id20)?.status)
    }

    @Test
    fun `FIX-13 negated modification clauses and compound sentences never create tasks or mutate protected items`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "neg_user")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "neg_user")
        val executor = AssistantToolExecutor(repo, ReminderScheduler(context), AdaptivePlannerEngine())
        val prefs = UserPreferences()

        repo.createTask(TaskEntity(title = "خرید نان"))
        val milkId = repo.createTask(TaskEntity(title = "خرید شیر"))
        val reportId = repo.createTask(TaskEntity(title = "گزارش"))
        val countBefore = repo.getActiveTasksOnce().size

        // Pure negated command: "خرید نان رو تکمیل نکن"
        val negParsed = nlp.parseUtterance("خرید نان رو تکمیل نکن", timeZoneId = tz)
        assertTrue(negParsed.toolCalls.isEmpty())
        assertEquals(countBefore, repo.getActiveTasksOnce().size)

        // Negated postpone / delete commands
        listOf(
            "گزارش رو حذف نکن",
            "این کار رو عقب ننداز",
            "این کار رو به فردا منتقل نکن",
            "برنامه جدید نساز"
        ).forEach { cmd ->
            val p = nlp.parseUtterance(cmd, timeZoneId = tz)
            assertTrue("Expected zero tool calls for: $cmd", p.toolCalls.isEmpty())
        }

        // Compound sentence: "خرید نان رو انجام دادم ولی خرید شیر رو حذف نکن"
        val compound = nlp.parseUtterance("خرید نان رو انجام دادم ولی خرید شیر رو حذف نکن", timeZoneId = tz)
        assertEquals(1, compound.toolCalls.size)
        assertEquals("complete_task", compound.toolCalls.first().toolName)
        val exec = executor.executeTools(compound.toolCalls, prefs)
        assertNull(exec.pendingConfirmation)
        assertEquals(TaskStatus.DONE.name, repo.getActiveTasksOnce().firstOrNull { it.title == "خرید نان" }?.status
            ?: repo.getAllTasksOnce().first { it.title == "خرید نان" }.status)
        assertNotNull(repo.getTaskById(milkId))
        assertNotNull(repo.getTaskById(reportId))
    }

    @Test
    fun `FIX-14 memory epoch invalidates delayed AI saveMemoryFact and MainViewModel clearAllAssistantMemoryAndChat cancels active job`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "")
        val initialEpoch = repo.currentMemoryEpoch()

        // Simulate clearing chat & memory while an old AI turn holds stale initialEpoch
        repo.clearAssistantHistoryAndAllMemory()
        assertTrue(repo.currentMemoryEpoch() > initialEpoch)
        val staleRowId = repo.saveMemoryFact("کلمه کلیدی قدیمی", "نباید ذخیره شود", expectedEpoch = initialEpoch)
        assertEquals(0L, staleRowId)
        assertTrue(repo.getTopMemoryFacts().isEmpty())

        // Verify ViewModel full memory clear cancels active job & leaves state clean
        val vm = MainViewModel(context, "", enableCloudSync = false)
        shadowOf(Looper.getMainLooper()).idle()
        vm.sendUserMessage("سلام")
        vm.clearAllAssistantMemoryAndChat()
        delay(200)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(vm.uiState.value.chatMessages.isEmpty())
        assertTrue(vm.uiState.value.memoryFacts.isEmpty())
        assertNull(vm.uiState.value.pendingConfirmation)
        assertNull(vm.uiState.value.activeProposedPlan)
        assertNull(vm.uiState.value.activeClarification)
    }

    @Test
    fun `BUG-05 stale AI summary never overwrites newer user note edit and BUG-07 duplicate category rename does not crash`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "notes_user")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "notes_user")
        val prefs = UserPreferences()
        repo.ensureDefaultListsAndCategoriesSeeded(prefs)

        val noteId = repo.createNote(NoteEntity(title = "یادداشت جلسه", content = "نسخه ۱"))
        val oldUpdatedAt = db.noteDao().getNoteByIdForOwner(noteId, "notes_user")!!.updatedAtUtc
        delay(5)
        repo.updateNote(db.noteDao().getNoteByIdForOwner(noteId, "notes_user")!!.copy(content = "نسخه جدید کاربر"))

        val applied = repo.updateNoteSummaryOnly(noteId, expectedUpdatedAtUtc = oldUpdatedAt, summary = "خلاصه قدیمی")
        assertFalse(applied)
        assertEquals("", db.noteDao().getNoteByIdForOwner(noteId, "notes_user")!!.summary)

        // BUG-07 duplicate category rename is safe and non-crashing
        val cats = db.taskCategoryDao().getAllCategoriesOnce("notes_user")
        val first = cats[0]
        val second = cats[1]
        assertFalse(repo.updateCategory(first, second.name, first.colorHex))
        assertEquals(first.name, db.taskCategoryDao().getAllCategoriesOnce("notes_user").first { it.id == first.id }.name)
    }
}
