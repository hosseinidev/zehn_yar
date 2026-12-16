package com.example

import android.app.AlarmManager
import android.content.Context
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiProviderRouter
import com.example.core.ai.AssistantToolExecutor
import com.example.core.ai.OfflinePersianNlpEngine
import com.example.core.ai.agent.AgentCoordinator
import com.example.core.ai.agent.AgentExecutionState
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.DailyPlanSlotEntity
import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.ReminderLinkType
import com.example.core.data.db.SyncState
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.remote.FirestoreNoteRecord
import com.example.core.data.remote.FirestoreTaskRecord
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.security.SecureKeyVault
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.ReminderReconciler
import com.example.reminders.ReminderScheduler
import com.example.ui.MainViewModel
import com.example.ui.components.AdhdFocusTimerDialog
import com.example.ui.components.ReminderDraft
import com.example.ui.theme.ZehnYarTheme
import com.example.voice.PersianVoiceManager
import kotlinx.coroutines.Dispatchers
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
class BugFixesRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = AppDatabase.getInstance(context)
        runBlocking(Dispatchers.IO) {
            db.clearAllTables()
        }
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        Shadows.shadowOf(alarmManager).scheduledAlarms.clear()
    }

    private fun createManagedViewModel(userId: String): Pair<ViewModelStore, MainViewModel> {
        val store = ViewModelStore()
        val vm = ViewModelProvider(
            store,
            MainViewModel.provideFactory(context, userId = userId, enableCloudSync = false)
        )[MainViewModel::class.java]
        return store to vm
    }

    private fun waitUntilMain(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (predicate()) return
            Thread.sleep(25L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Condition was not satisfied within ${timeoutMs}ms", predicate())
    }

    @Test
    fun `BUG-02 migration 2 to 3 preserves v2 rows and populates ownerId syncId baseTriggerAtUtc`() = runBlocking {
        val dbName = "mig_v2_v3_${System.currentTimeMillis()}.db"
        val sqliteHelper = object : android.database.sqlite.SQLiteOpenHelper(context, dbName, null, 2) {
            override fun onCreate(sqDb: android.database.sqlite.SQLiteDatabase) {
                sqDb.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `custom_task_lists` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `listKey` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `subtitle` TEXT NOT NULL,
                        `colorHex` INTEGER NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        `isDefault` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                sqDb.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_custom_task_lists_listKey` ON `custom_task_lists` (`listKey`)")
                sqDb.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `task_categories` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `colorHex` INTEGER NOT NULL,
                        `sortOrder` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                sqDb.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_task_categories_name` ON `task_categories` (`name`)")
                sqDb.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tasks` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `listType` TEXT NOT NULL,
                        `priority` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `scheduledAtUtc` INTEGER,
                        `deadlineUtc` INTEGER,
                        `estimatedMinutes` INTEGER,
                        `isFixedEvent` INTEGER NOT NULL,
                        `category` TEXT NOT NULL,
                        `tagsCsv` TEXT NOT NULL,
                        `parentTaskId` INTEGER,
                        `dependsOnTaskId` INTEGER,
                        `recurrenceRule` TEXT NOT NULL,
                        `recurrenceInterval` INTEGER NOT NULL DEFAULT 1,
                        `scheduledTimeZoneId` TEXT NOT NULL DEFAULT '',
                        `nextStepHint` TEXT NOT NULL,
                        `energyRequired` TEXT NOT NULL,
                        `createdAtUtc` INTEGER NOT NULL,
                        `updatedAtUtc` INTEGER NOT NULL,
                        `completedAtUtc` INTEGER
                    )
                    """.trimIndent()
                )
                sqDb.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reminders` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `taskId` INTEGER,
                        `title` TEXT NOT NULL,
                        `message` TEXT NOT NULL,
                        `triggerAtUtc` INTEGER NOT NULL,
                        `repeatRule` TEXT NOT NULL,
                        `repeatInterval` INTEGER NOT NULL DEFAULT 1,
                        `isImportant` INTEGER NOT NULL,
                        `priority` TEXT NOT NULL DEFAULT 'HIGH',
                        `alertMode` TEXT NOT NULL DEFAULT 'SOUND_AND_VIBRATE',
                        `offsetMinutesBeforeTask` INTEGER,
                        `scheduledTimeZoneId` TEXT NOT NULL DEFAULT '',
                        `snoozeCount` INTEGER NOT NULL,
                        `isActive` INTEGER NOT NULL,
                        `isFired` INTEGER NOT NULL,
                        `createdAtUtc` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `sub_steps` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `taskId` INTEGER NOT NULL, `title` TEXT NOT NULL, `isDone` INTEGER NOT NULL, `orderIndex` INTEGER NOT NULL, FOREIGN KEY(`taskId`) REFERENCES `tasks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                sqDb.execSQL("CREATE INDEX IF NOT EXISTS `index_sub_steps_taskId` ON `sub_steps` (`taskId`)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `notes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `content` TEXT NOT NULL, `category` TEXT NOT NULL, `tagsCsv` TEXT NOT NULL, `linkedTaskId` INTEGER, `summary` TEXT NOT NULL, `isPinned` INTEGER NOT NULL, `createdAtUtc` INTEGER NOT NULL, `updatedAtUtc` INTEGER NOT NULL)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `daily_plan_slots` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `jalaliDateKey` TEXT NOT NULL, `taskId` INTEGER, `title` TEXT NOT NULL, `startMinuteOfDay` INTEGER NOT NULL, `durationMinutes` INTEGER NOT NULL, `slotType` TEXT NOT NULL, `isCompleted` INTEGER NOT NULL, `isAdaptiveRescheduled` INTEGER NOT NULL, `reasonFa` TEXT NOT NULL)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `memory_facts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `factKey` TEXT NOT NULL, `content` TEXT NOT NULL, `sourceType` TEXT NOT NULL, `linkedEntityId` INTEGER, `createdAtUtc` INTEGER NOT NULL, `lastAccessedUtc` INTEGER NOT NULL)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `chat_messages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `role` TEXT NOT NULL, `text` TEXT NOT NULL, `actionSummary` TEXT NOT NULL, `providerName` TEXT NOT NULL, `isOfflineFallback` INTEGER NOT NULL, `timestampUtc` INTEGER NOT NULL)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `activity_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `actionType` TEXT NOT NULL, `title` TEXT NOT NULL, `entityId` INTEGER, `durationMinutes` INTEGER NOT NULL, `jalaliDateKey` TEXT NOT NULL, `timestampUtc` INTEGER NOT NULL)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `ai_usage_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `inputChars` INTEGER NOT NULL, `outputChars` INTEGER NOT NULL, `latencyMs` INTEGER NOT NULL, `success` INTEGER NOT NULL, `errorSummary` TEXT NOT NULL, `timestampUtc` INTEGER NOT NULL)")

                sqDb.execSQL("INSERT INTO custom_task_lists (listKey, title, subtitle, colorHex, sortOrder, isDefault) VALUES ('PRIMARY_FOCUS', 'اصلی', '', 1, 0, 1)")
                sqDb.execSQL("INSERT INTO task_categories (name, colorHex, sortOrder) VALUES ('عمومی', 1, 0)")
                sqDb.execSQL("INSERT INTO tasks (title, description, listType, priority, status, isFixedEvent, category, tagsCsv, recurrenceRule, recurrenceInterval, scheduledTimeZoneId, nextStepHint, energyRequired, createdAtUtc, updatedAtUtc) VALUES ('تسک نسخه ۲', '', 'PRIMARY_FOCUS', 'HIGH', 'TODO', 0, 'عمومی', '', 'NONE', 1, 'Asia/Tehran', '', 'MEDIUM', 1234, 1234)")
                sqDb.execSQL("INSERT INTO reminders (taskId, title, message, triggerAtUtc, repeatRule, repeatInterval, isImportant, priority, alertMode, scheduledTimeZoneId, snoozeCount, isActive, isFired, createdAtUtc) VALUES (1, 'یادآور ۲', '', 987654321, 'DAILY', 1, 1, 'HIGH', 'SOUND_AND_VIBRATE', 'Asia/Tehran', 0, 1, 0, 1234)")
                sqDb.execSQL("INSERT INTO notes (title, content, category, tagsCsv, summary, isPinned, createdAtUtc, updatedAtUtc) VALUES ('یادداشت ۲', 'متن', 'ایده', '', '', 0, 1234, 1234)")
            }

            override fun onUpgrade(db: android.database.sqlite.SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        sqliteHelper.writableDatabase.close()

        val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()
        val migratedTasks = upgraded.taskDao().getActiveTasksOnce("")
        val migratedNotes = upgraded.noteDao().getAllNotesIncludingDeletedOnce("")
        val migratedRems = upgraded.reminderDao().getPendingActiveReminders("")
        assertEquals(1, migratedTasks.size)
        assertEquals("تسک نسخه ۲", migratedTasks.first().title)
        assertTrue(migratedTasks.first().syncId.startsWith("legacy-task-"))
        assertEquals(1L, migratedTasks.first().syncRevision)
        assertFalse(migratedTasks.first().hasSyncedRemotely)
        assertEquals(1, migratedNotes.size)
        assertTrue(migratedNotes.first().syncId.startsWith("legacy-note-"))
        assertEquals(1, migratedRems.size)
        assertEquals(987654321L, migratedRems.first().baseTriggerAtUtc)
        assertFalse(migratedRems.first().isSnoozed)
        assertFalse(migratedRems.first().disabledByTaskCompletion)
        upgraded.close()
    }

    @Test
    fun `BUG-01 BUG-03 BUG-04 BUG-06 owner isolation scopes prefs vault repos tombstones and guest import`() = runBlocking {
        val testKey = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val testCrypto = object : com.example.core.security.KeyVaultCrypto {
            override fun encrypt(plainText: String): String {
                val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, testKey)
                val iv = cipher.iv
                val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
                val combined = ByteArray(1 + iv.size + cipherBytes.size)
                combined[0] = iv.size.toByte()
                System.arraycopy(iv, 0, combined, 1, iv.size)
                System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
                return "AESGCM:" + android.util.Base64.encodeToString(combined, android.util.Base64.NO_WRAP)
            }

            override fun decrypt(stored: String): String {
                val combined = android.util.Base64.decode(stored.removePrefix("AESGCM:"), android.util.Base64.NO_WRAP)
                val ivLen = combined[0].toInt() and 0xFF
                val iv = combined.copyOfRange(1, 1 + ivLen)
                val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
                val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(javax.crypto.Cipher.DECRYPT_MODE, testKey, javax.crypto.spec.GCMParameterSpec(128, iv))
                return String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
            }
        }
        val vaultA = SecureKeyVault(context, "user_alpha", testCrypto)
        val vaultB = SecureKeyVault(context, "user_beta", testCrypto)
        vaultA.saveSecret(SecureKeyVault.KEY_OPENROUTER, "sk-alpha-123")
        vaultB.saveSecret(SecureKeyVault.KEY_OPENROUTER, "sk-beta-999")
        assertEquals("sk-alpha-123", vaultA.getSecret(SecureKeyVault.KEY_OPENROUTER))
        assertEquals("sk-beta-999", vaultB.getSecret(SecureKeyVault.KEY_OPENROUTER))

        val prefsGuest = UserPreferencesRepository(context, "")
        val prefsA = UserPreferencesRepository(context, "user_alpha")
        val prefsB = UserPreferencesRepository(context, "user_beta")
        prefsA.updatePreferOfflineDictation(true)
        assertTrue(prefsA.getSnapshot().preferOfflineDictation)
        assertFalse(prefsB.getSnapshot().preferOfflineDictation)

        val repoGuest = ZehnYarRepository(db, prefsGuest, ownerId = "")
        val repoA = ZehnYarRepository(db, prefsA, ownerId = "user_alpha")
        val repoB = ZehnYarRepository(db, prefsB, ownerId = "user_beta")

        repoGuest.createTask(TaskEntity(title = "کار مهمان محلی"))
        repoGuest.createNote(NoteEntity(title = "یادداشت مهمان", content = "محتوای مهمان"))
        repoB.createTask(TaskEntity(title = "کار محرمانه کاربر ب"))

        assertTrue(repoA.getActiveTasksOnce().isEmpty())
        assertTrue(repoA.hasGuestDataToImport())
        val imported = repoA.importGuestDataToCurrentUser()
        assertEquals(2, imported)
        assertFalse(repoA.hasGuestDataToImport())
        assertTrue(repoA.getActiveTasksOnce().any { it.title == "کار مهمان محلی" })
        assertTrue(repoA.searchNotes("").any { it.title == "یادداشت مهمان" })
        assertEquals(1, repoB.getActiveTasksOnce().size)
        assertFalse(repoB.getActiveTasksOnce().any { it.title == "کار مهمان محلی" })

        val taskA = repoA.getActiveTasksOnce().first()
        db.taskDao().updateTask(
            taskA.copy(
                isDeleted = true,
                syncState = SyncState.PENDING_DELETE.name,
                deletedAtUtc = 2000L
            )
        )
        repoA.applyCloudTasksSnapshot(
            listOf(
                FirestoreTaskRecord(id = taskA.syncId, userId = "user_alpha", title = "نباید زنده شود"),
                FirestoreTaskRecord(id = "cloud_task_new_1", userId = "user_alpha", title = "تسک ابری جدید")
            )
        )
        val tasksAfterSync = repoA.getActiveTasksOnce()
        assertFalse(tasksAfterSync.any { it.syncId == taskA.syncId })
        assertTrue(tasksAfterSync.any { it.title == "تسک ابری جدید" })

        val noteA = repoA.searchNotes("").first()
        db.noteDao().updateNote(
            noteA.copy(
                isDeleted = true,
                syncState = SyncState.PENDING_DELETE.name,
                deletedAtUtc = 2000L
            )
        )
        repoA.applyCloudNotesSnapshot(
            listOf(FirestoreNoteRecord(id = noteA.syncId, userId = "user_alpha", title = "یادداشت حذف‌شده"))
        )
        assertTrue(repoA.searchNotes("").isEmpty())
    }

    @Test
    fun `BUG-05 BUG-07 note CAS summary guard and duplicate list category strict checks`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "cas_owner")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "cas_owner")

        val noteId = repo.createNote(
            NoteEntity(title = "تیتر", content = "نسخه اول", summary = "خلاصه قبلی")
        )
        val loadedV1 = repo.getNoteById(noteId)!!
        // User edits note content while carrying old summary -> stale summary clears to ""
        repo.updateNote(loadedV1.copy(content = "نسخه ویرایش‌شده دوم"))
        val loadedV2 = repo.getNoteById(noteId)!!
        assertEquals("", loadedV2.summary)

        // Stale snapshot CAS must be rejected
        assertFalse(repo.updateNoteSummaryOnly(noteId, loadedV1.updatedAtUtc, "خلاصه کهنه"))
        // Fresh snapshot CAS succeeds
        assertTrue(repo.updateNoteSummaryOnly(noteId, loadedV2.updatedAtUtc, "خلاصه دقیق"))
        assertEquals("خلاصه دقیق", repo.getNoteById(noteId)!!.summary)

        assertTrue(repo.createCustomList("پروژه X", "", 0xFF2563EBL) > 0L)
        assertEquals(-1L, repo.createCustomList("پروژه x", "", 0xFF2563EBL))
        assertTrue(repo.createCategoryStrict("تحقیق", 0xFF10B981L))
        assertFalse(repo.createCategoryStrict("تحقیق", 0xFF10B981L))
    }

    @Test
    fun `BUG-12 BUG-13 BUG-14 BUG-15 task reminder save preserves inactive state independent reminders and exact start time`() {
        val owner = "rem_owner"
        val (store, vm) = createManagedViewModel(owner)
        try {
            val futureStart = System.currentTimeMillis() + 3 * 3_600_000L

            vm.saveTaskWithReminders(
                title = "جلسه مهم",
                description = "",
                listKey = TaskListType.PRIMARY_FOCUS.name,
                category = "عمومی",
                priority = TaskPriority.HIGH,
                estimatedMinutes = 45,
                scheduledAtUtc = futureStart,
                isFixedEvent = true,
                recurrenceRule = RecurrenceRule.NONE,
                recurrenceInterval = 1,
                nextStepHint = "",
                reminderDrafts = emptyList()
            )
            waitUntilMain { runBlocking(Dispatchers.IO) { vm.repo.getActiveTasksOnce().isNotEmpty() } }

            val task = runBlocking(Dispatchers.IO) {
                vm.repo.getActiveTasksOnce().first { it.title == "جلسه مهم" }
            }
            val defaultRems = runBlocking(Dispatchers.IO) { vm.repo.getRemindersForTask(task.id) }
            assertEquals(1, defaultRems.size)
            val defaultRem = defaultRems.first()
            assertEquals(futureStart, defaultRem.triggerAtUtc)
            assertEquals(0, defaultRem.offsetMinutesBeforeTask)
            assertEquals(ReminderLinkType.RELATIVE_TO_TASK.name, defaultRem.scheduleLinkType)

            // Pause linked reminder, add independent reminder, edit task title without changing time
            vm.toggleReminderActive(defaultRem)
            waitUntilMain {
                runBlocking(Dispatchers.IO) { vm.repo.getReminderById(defaultRem.id)?.isActive == false }
            }

            val independentTime = futureStart + 7_200_000L
            val pausedRem = runBlocking(Dispatchers.IO) { vm.repo.getReminderById(defaultRem.id)!! }
            vm.saveTaskWithReminders(
                existingTask = task,
                title = "جلسه مهم ویرایش‌شده",
                description = "جزئیات",
                listKey = task.listType,
                category = task.category,
                priority = TaskPriority.HIGH,
                estimatedMinutes = 45,
                scheduledAtUtc = futureStart,
                isFixedEvent = true,
                recurrenceRule = RecurrenceRule.NONE,
                recurrenceInterval = 1,
                nextStepHint = "",
                reminderDrafts = listOf(
                    ReminderDraft(
                        id = pausedRem.id,
                        title = "جلسه مهم ویرایش‌شده",
                        triggerAtUtc = pausedRem.triggerAtUtc,
                        offsetMinutesBeforeTask = pausedRem.offsetMinutesBeforeTask,
                        isActive = pausedRem.isActive,
                        isFired = pausedRem.isFired,
                        snoozeCount = pausedRem.snoozeCount,
                        baseTriggerAtUtc = pausedRem.baseTriggerAtUtc,
                        scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name
                    ),
                    ReminderDraft(
                        title = "یادآور مستقل",
                        triggerAtUtc = independentTime,
                        offsetMinutesBeforeTask = null,
                        scheduleLinkType = ReminderLinkType.INDEPENDENT.name
                    )
                )
            )
            waitUntilMain { runBlocking(Dispatchers.IO) { vm.repo.getRemindersForTask(task.id).size == 2 } }

            val updatedRems = runBlocking(Dispatchers.IO) { vm.repo.getRemindersForTask(task.id) }
            val preservedPaused = updatedRems.first { it.id == defaultRem.id }
            val preservedIndep = updatedRems.first { it.title.contains("مستقل") }
            assertFalse(preservedPaused.isActive)
            assertEquals(independentTime, preservedIndep.triggerAtUtc)
            assertEquals(ReminderLinkType.INDEPENDENT.name, preservedIndep.scheduleLinkType)

            // BUG-14: Re-activating expired non-recurring reminder refuses to re-enable in the past
            val pastNonRecurringId = runBlocking(Dispatchers.IO) {
                vm.repo.createReminder(
                    ReminderEntity(
                        title = "یادآور گذشته",
                        triggerAtUtc = System.currentTimeMillis() - 120_000L,
                        repeatRule = RecurrenceRule.NONE.name,
                        isActive = false
                    )
                )
            }
            val pastRem = runBlocking(Dispatchers.IO) { vm.repo.getReminderById(pastNonRecurringId)!! }
            vm.toggleReminderActive(pastRem)
            waitUntilMain {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                true
            }
            Thread.sleep(100)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertFalse(runBlocking(Dispatchers.IO) { vm.repo.getReminderById(pastNonRecurringId)!!.isActive })

            // BUG-14: Re-activating expired recurring reminder rolls forward cleanly
            val pastRecurringId = runBlocking(Dispatchers.IO) {
                vm.repo.createReminder(
                    ReminderEntity(
                        title = "یادآور تکراری منقضی",
                        triggerAtUtc = System.currentTimeMillis() - 2 * 3_600_000L,
                        baseTriggerAtUtc = System.currentTimeMillis() - 2 * 3_600_000L,
                        repeatRule = RecurrenceRule.DAILY.name,
                        repeatInterval = 1,
                        isActive = false
                    )
                )
            }
            val pastRec = runBlocking(Dispatchers.IO) { vm.repo.getReminderById(pastRecurringId)!! }
            vm.toggleReminderActive(pastRec)
            waitUntilMain {
                runBlocking(Dispatchers.IO) { vm.repo.getReminderById(pastRecurringId)?.isActive == true }
            }
            val rolled = runBlocking(Dispatchers.IO) { vm.repo.getReminderById(pastRecurringId)!! }
            assertTrue(rolled.triggerAtUtc > System.currentTimeMillis())
        } finally {
            store.clear()
        }
    }

    @Test
    fun `BUG-16 BUG-17 recurring reminder snooze keeps base cadence and catch-up respects quiet hours`() {
        val prefsRepo = UserPreferencesRepository(context, "")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "")
        val tehran = TimeZone.getTimeZone("Asia/Tehran")
        // Fixed 14:00 Tehran instant so quiet hours (0..23) deterministically match
        val fixed14Tehran = Calendar.getInstance(tehran).apply {
            set(2026, Calendar.DECEMBER, 10, 14, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        runBlocking(Dispatchers.IO) {
            prefsRepo.updateScheduleSettings(
                timeZoneId = "Asia/Tehran",
                workStartHour = 8,
                workEndHour = 21,
                maxDailyFocusMinutes = 240,
                preferredBreakMinutes = 15,
                usePersianDigits = true,
                ttsEnabled = false,
                autoSyncDeviceTimeZone = false
            )
            prefsRepo.updateAlertSettings(
                reminderAlertMode = ReminderAlertMode.SILENT_BANNER,
                reminderLeadMinutes = 0,
                quietHoursEnabled = true,
                quietHoursStart = 0,
                quietHoursEnd = 0,
                customReminderMessage = ""
            )
        }

        val now = System.currentTimeMillis()
        val origBase = now + 60_000L
        val recId = runBlocking(Dispatchers.IO) {
            repo.createReminder(
                ReminderEntity(
                    title = "یادآوری دارو",
                    message = "هر روز",
                    triggerAtUtc = origBase,
                    baseTriggerAtUtc = origBase,
                    repeatRule = RecurrenceRule.DAILY.name,
                    repeatInterval = 1,
                    isActive = true,
                    isFired = false
                )
            )
        }

        val (store, vm) = createManagedViewModel("")
        try {
            vm.snoozeReminder(recId, 15)
            waitUntilMain {
                !com.example.reminders.ReminderLockRegistry.mutexFor(recId).isLocked &&
                    runBlocking(Dispatchers.IO) { (vm.repo.getReminderById(recId)?.snoozeCount ?: 0) == 1 }
            }
            val snoozed = runBlocking(Dispatchers.IO) { vm.repo.getReminderById(recId)!! }
            assertEquals(origBase, snoozed.baseTriggerAtUtc)
            assertTrue(snoozed.triggerAtUtc > origBase)
        } finally {
            store.clear()
            waitUntilMain {
                !com.example.reminders.ReminderLockRegistry.mutexFor(recId).isLocked
            }
        }

        runBlocking(Dispatchers.IO) {
            prefsRepo.updateAlertSettings(
                reminderAlertMode = ReminderAlertMode.SILENT_BANNER,
                reminderLeadMinutes = 0,
                quietHoursEnabled = true,
                quietHoursStart = 0,
                quietHoursEnd = 23,
                customReminderMessage = ""
            )
            val lowMissedId = repo.createReminder(
                ReminderEntity(
                    title = "یادآور کم‌اولویت",
                    message = "تست ساعت سکوت",
                    triggerAtUtc = fixed14Tehran - 120_000L,
                    repeatRule = RecurrenceRule.NONE.name,
                    priority = TaskPriority.LOW.name,
                    isImportant = false,
                    isActive = true,
                    isFired = false,
                    scheduledTimeZoneId = "Asia/Tehran"
                )
            )
            ReminderReconciler.reconcileAll(
                context = context,
                deliverMissedNotifications = true,
                nowMillis = fixed14Tehran,
                targetOwnerId = "",
                enableCloudSync = false
            )
            val deferredLow = repo.getReminderById(lowMissedId)!!
            assertTrue(deferredLow.triggerAtUtc > fixed14Tehran)
            assertTrue(deferredLow.isActive)
        }
    }

    @Test
    fun `BUG-18 BUG-19 BUG-20 planner isolates today from future days preserves completed slots and respects shifted times`() {
        val tz = TimeZone.getTimeZone("Asia/Tehran")
        val nowAt10 = Calendar.getInstance(tz).apply {
            set(2026, Calendar.DECEMBER, 10, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val todayAt11 = JalaliCalendar.combineDayOffsetAndTime(nowAt10, 0, 11, 0, "Asia/Tehran")
        val tomorrowAt15 = JalaliCalendar.combineDayOffsetAndTime(nowAt10, 1, 15, 0, "Asia/Tehran")
        val tomorrowFlexible = JalaliCalendar.combineDayOffsetAndTime(nowAt10, 1, 9, 0, "Asia/Tehran")

        val doneToday = TaskEntity(
            id = 1,
            title = "کار انجام‌شده امروز",
            status = TaskStatus.DONE.name,
            priority = TaskPriority.HIGH.name,
            scheduledAtUtc = todayAt11,
            estimatedMinutes = 90,
            completedAtUtc = nowAt10 - 60_000L
        )
        val futureFixed = TaskEntity(
            id = 2,
            title = "قرار ثابت فردا",
            status = TaskStatus.TODO.name,
            isFixedEvent = true,
            scheduledAtUtc = tomorrowAt15,
            estimatedMinutes = 60
        )
        val futureFlex = TaskEntity(
            id = 3,
            title = "کار منعطف فردا",
            status = TaskStatus.TODO.name,
            isFixedEvent = false,
            scheduledAtUtc = tomorrowFlexible,
            estimatedMinutes = 30
        )
        val todayFlex = TaskEntity(
            id = 4,
            title = "کار فعال امروز",
            status = TaskStatus.TODO.name,
            priority = TaskPriority.MEDIUM.name,
            scheduledAtUtc = todayAt11,
            estimatedMinutes = 45
        )

        val engine = AdaptivePlannerEngine()
        val existingSlotForTodayFlex = DailyPlanSlotEntity(
            id = 99,
            jalaliDateKey = JalaliCalendar.fromUtcMillis(nowAt10, "Asia/Tehran").toKey(),
            taskId = 4L,
            title = "کار فعال امروز",
            startMinuteOfDay = 14 * 60 + 30,
            durationMinutes = 45,
            slotType = "TASK",
            isCompleted = false,
            isAdaptiveRescheduled = true,
            reasonFa = "جابه‌جایی تطبیقی"
        )

        val result = engine.buildAdaptivePlan(
            tasks = listOf(doneToday, futureFixed, futureFlex, todayFlex),
            prefs = UserPreferences(
                timeZoneId = "Asia/Tehran",
                workStartHour = 8,
                workEndHour = 21,
                maxDailyFocusMinutes = 60,
                currentEnergyLevel = EnergyLevel.MEDIUM
            ),
            nowUtc = nowAt10,
            existingSlots = listOf(existingSlotForTodayFlex)
        )

        assertFalse(result.slots.any { it.taskId == 2L || it.taskId == 3L })
        assertTrue(result.slots.any { it.taskId == 1L && it.isCompleted })
        val activeSlot = result.slots.firstOrNull { it.taskId == 4L }
        assertNotNull(activeSlot)
        assertEquals(14 * 60 + 30, activeSlot!!.startMinuteOfDay)
    }

    @Test
    fun `BUG-23 BUG-24 BUG-25 BUG-26 offline nlp weekday time bounds and honest failure when target missing`() = runBlocking {
        val nlp = OfflinePersianNlpEngine()
        val tehran = TimeZone.getTimeZone("Asia/Tehran")
        val saturdayUtc = Calendar.getInstance(tehran).apply {
            set(2026, Calendar.DECEMBER, 12, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val tuesdayCall = nlp.parseUtterance("سه‌شنبه ساعت ۱۱ با تیم جلسه دارم", nowUtc = saturdayUtc, timeZoneId = "Asia/Tehran").toolCalls.first()
        assertEquals(3, tuesdayCall.dayOffset)

        val nextTuesdayCall = nlp.parseUtterance("سه‌شنبه هفته بعد آزمایش دارم", nowUtc = saturdayUtc, timeZoneId = "Asia/Tehran").toolCalls.first()
        assertEquals(10, nextTuesdayCall.dayOffset)

        val midnightCall = nlp.parseUtterance("ساعت ۱۲ شب دارو بخورم یادم بنداز").toolCalls.first()
        assertEquals(0, midnightCall.hour24)
        assertEquals(0, midnightCall.minute)

        val noonCall = nlp.parseUtterance("ساعت ۱۲ ظهر تماس با مدیر").toolCalls.first()
        assertEquals(12, noonCall.hour24)

        val prefsRepo = UserPreferencesRepository(context, "")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "")
        val unrelatedId = repo.createTask(TaskEntity(title = "خرید نان"))
        val scheduler = ReminderScheduler(context)
        val planner = AdaptivePlannerEngine()
        val executor = AssistantToolExecutor(repo, scheduler, planner)
        val router = AiProviderRouter(context, repo)
        val coordinator = AgentCoordinator(repo, router, executor, scheduler, planner)

        val offlinePrefs = UserPreferences(
            activeProvider = AiProviderId.OFFLINE_NLP,
            autoFailoverEnabled = false,
            timeZoneId = "Asia/Tehran"
        )
        val expandMissingOutcome = coordinator.handleTextTurn("پروژه موشکی ناشناخته رو بسط بده", offlinePrefs)
        assertEquals(AgentExecutionState.FAILED, expandMissingOutcome.state)
        assertFalse(expandMissingOutcome.replyFa.contains("شکستم"))
        assertTrue(db.taskDao().getSubStepsOnce(unrelatedId).isEmpty())

        val deleteMissingOutcome = coordinator.handleTextTurn("پرواز فضایی ناموجود رو حذف کن", offlinePrefs)
        assertEquals(AgentExecutionState.FAILED, deleteMissingOutcome.state)
        assertNotNull(repo.getTaskById(unrelatedId))
    }

    @Test
    fun `BUG-28 BUG-29 memory deduplication cascade delete and voice release safety`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "mem_owner")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "mem_owner")

        val noteId = repo.createNote(NoteEntity(title = "لیست خرید", content = "شیر"))
        val id1 = repo.saveMemoryFact("لیست خرید", "شیر", "NOTE", noteId)
        val id2 = repo.saveMemoryFact("لیست خرید آپدیت", "شیر و نان", "NOTE", noteId)
        assertEquals(id1, id2)
        assertEquals(1, repo.getTopMemoryFacts().size)
        repo.deleteNoteById(noteId)
        assertTrue(repo.getTopMemoryFacts().isEmpty())

        val conv1 = repo.saveMemoryFact("هدف هفته", "ورزش ۳ روز", "CONVERSATION", null)
        val conv2 = repo.saveMemoryFact("هدف هفته", "ورزش ۴ روز", "CONVERSATION", null)
        assertEquals(conv1, conv2)
        assertEquals(1, repo.getTopMemoryFacts().size)

        val router = AiProviderRouter(context, repo)
        val voice = PersianVoiceManager(context, router)
        voice.stopSpeaking()
        voice.cancelVoiceInput()
        voice.release()
    }

    @Test
    fun `BUG-30 focus timer switches preset cleanly and logs completion once`() {
        var completedMinutes: Int? = null
        var showDialog by mutableStateOf(true)
        composeRule.setContent {
            ZehnYarTheme(isRtl = true) {
                if (showDialog) {
                    AdhdFocusTimerDialog(
                        taskTitle = "نوشتن گزارش",
                        initialMinutes = 5,
                        onDismiss = { showDialog = false },
                        onCompleteSession = { completedMinutes = it }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("مکث").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("۱۵ دقیقه").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("تمرکز آرام (۱۵ دقیقه‌ای)").assertIsDisplayed()
        composeRule.onNodeWithText("ثبت تمرکز").performClick()
        composeRule.waitForIdle()
        assertEquals(0, completedMinutes)
    }
}
