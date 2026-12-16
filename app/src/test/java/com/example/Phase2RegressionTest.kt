package com.example

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiProviderRouter
import com.example.core.ai.AssistantToolExecutor
import com.example.core.ai.OfflinePersianNlpEngine
import com.example.core.ai.PersianTextNormalizer
import com.example.core.ai.agent.AgentCoordinator
import com.example.core.ai.agent.AgentExecutionState
import com.example.core.ai.agent.IntentUnderstandingAgent
import com.example.core.ai.agent.MemoryContextManager
import com.example.core.ai.agent.SchedulingAgent
import com.example.core.ai.agent.UserIntentType
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.DailyPlanSlotEntity
import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.ReminderLinkType
import com.example.core.data.db.SyncState
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.remote.AccountSyncMismatchException
import com.example.core.data.remote.CloudSyncWorker
import com.example.core.data.remote.FirestoreNoteRecord
import com.example.core.data.remote.FirestoreTaskRecord
import com.example.core.data.remote.RemoteSyncClient
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.ReminderConstants
import com.example.reminders.ReminderNotificationPresenter
import com.example.reminders.ReminderReceiver
import com.example.reminders.ReminderReconciler
import com.example.reminders.ReminderScheduler
import com.example.ui.MainUiState
import com.example.ui.MainViewModel
import com.example.ui.components.AdhdFocusTimerDialog
import com.example.ui.components.ReminderDraft
import com.example.ui.screens.AssistantScreen
import com.example.ui.theme.ZehnYarTheme
import com.example.voice.PersianVoiceManager
import com.example.voice.VoiceUiState
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.Date
import java.util.TimeZone

private class FakeRemoteSyncClient : RemoteSyncClient {
    val createdTaskSyncIds = mutableListOf<String>()
    val updatedTaskSyncIds = mutableListOf<String>()
    val deletedTaskSyncIds = mutableListOf<String>()
    val createdNoteSyncIds = mutableListOf<String>()
    val updatedNoteSyncIds = mutableListOf<String>()
    val deletedNoteSyncIds = mutableListOf<String>()

    var failCreateWith: Throwable? = null
    var failUpdateWith: Throwable? = null
    var failDeleteWith: Throwable? = null
    var beforeCreateSuccess: (suspend () -> Unit)? = null

    override suspend fun createTask(task: TaskEntity, expectedUid: String): Result<Unit> {
        failCreateWith?.let { return Result.failure(it) }
        beforeCreateSuccess?.invoke()
        createdTaskSyncIds.add(task.syncId)
        return Result.success(Unit)
    }

    override suspend fun updateTask(task: TaskEntity, expectedUid: String): Result<Unit> {
        failUpdateWith?.let { return Result.failure(it) }
        updatedTaskSyncIds.add(task.syncId)
        return Result.success(Unit)
    }

    override suspend fun deleteTask(docId: String, expectedUid: String): Result<Unit> {
        failDeleteWith?.let { return Result.failure(it) }
        deletedTaskSyncIds.add(docId)
        return Result.success(Unit)
    }

    override suspend fun createNote(note: NoteEntity, expectedUid: String): Result<Unit> {
        failCreateWith?.let { return Result.failure(it) }
        createdNoteSyncIds.add(note.syncId)
        return Result.success(Unit)
    }

    override suspend fun updateNote(note: NoteEntity, expectedUid: String): Result<Unit> {
        failUpdateWith?.let { return Result.failure(it) }
        updatedNoteSyncIds.add(note.syncId)
        return Result.success(Unit)
    }

    override suspend fun deleteNote(docId: String, expectedUid: String): Result<Unit> {
        failDeleteWith?.let { return Result.failure(it) }
        deletedNoteSyncIds.add(docId)
        return Result.success(Unit)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase2RegressionTest {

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
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancelAll()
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
    fun `FIX-01 FIX-02 FIX-03 cloud snapshot metadata CAS revision mismatch and not-found delete guard`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "sync_u1")
        val remote = FakeRemoteSyncClient()
        val repo = ZehnYarRepository(
            db = db,
            prefsRepo = prefsRepo,
            firestoreSync = null,
            ownerId = "sync_u1",
            appContext = context,
            remoteSync = remote,
            autoTriggerBackgroundSync = false
        )

        // 1. Offline local task edit must NOT be overwritten/marked SYNCED by cached/pendingWrites snapshot
        remote.failCreateWith = java.io.IOException("offline")
        val localId = repo.createTask(TaskEntity(title = "نسخه محلی جدیدتر"))
        assertFalse(repo.flushPendingCloudSync())
        val created = repo.getTaskById(localId)!!
        assertEquals(SyncState.PENDING_UPSERT.name, created.syncState)
        assertFalse(created.hasSyncedRemotely)

        val remoteRecord = FirestoreTaskRecord(
            id = created.syncId,
            userId = "sync_u1",
            title = "نسخه قدیمی کش",
            createdAt = Timestamp(Date(created.createdAtUtc)),
            updatedAt = Timestamp(Date(created.updatedAtUtc + 10_000L))
        )
        repo.applyCloudTasksSnapshot(listOf(remoteRecord), isFromCache = true, hasPendingWrites = true)
        val afterCache = repo.getTaskById(localId)!!
        assertEquals("نسخه محلی جدیدتر", afterCache.title)
        assertEquals(SyncState.PENDING_UPSERT.name, afterCache.syncState)

        // Cached empty snapshot must not delete an already-synced task
        val syncedId = repo.createTask(TaskEntity(title = "کار سینک‌شده"))
        assertFalse(repo.flushPendingCloudSync())
        val syncedTask = repo.getTaskById(syncedId)!!
        db.taskDao().updateTask(syncedTask.copy(syncState = SyncState.SYNCED.name, hasSyncedRemotely = true))
        repo.applyCloudTasksSnapshot(emptyList(), isFromCache = true, hasPendingWrites = false)
        assertNotNull(repo.getTaskById(syncedId))
        remote.failCreateWith = null

        // 2. Concurrent local edit while createTask is in-flight increments revision so stale CAS won't mark SYNCED
        remote.failCreateWith = java.io.IOException("paused")
        val casTaskId = repo.createTask(TaskEntity(title = "عنوان اولیه"))
        assertFalse(repo.flushPendingCloudSync())
        val initialRev = repo.getTaskById(casTaskId)!!.syncRevision
        remote.failCreateWith = null
        remote.beforeCreateSuccess = {
            val current = repo.getTaskById(casTaskId)!!
            db.taskDao().updateTask(
                current.copy(
                    title = "عنوان ویرایش هم‌زمان",
                    syncRevision = current.syncRevision + 1L,
                    syncState = SyncState.PENDING_UPSERT.name,
                    updatedAtUtc = System.currentTimeMillis()
                )
            )
        }
        assertTrue(repo.flushPendingCloudSync())
        val afterRace = repo.getTaskById(casTaskId)!!
        assertEquals("عنوان ویرایش هم‌زمان", afterRace.title)
        assertTrue(afterRace.syncRevision > initialRev)
        assertTrue(afterRace.hasSyncedRemotely)
        assertEquals(SyncState.PENDING_UPSERT.name, afterRace.syncState)
        remote.beforeCreateSuccess = null

        // Flush second pass updates the modified doc cleanly
        assertTrue(repo.flushPendingCloudSync())
        val afterSecondFlush = repo.getTaskById(casTaskId)!!
        assertEquals(SyncState.SYNCED.name, afterSecondFlush.syncState)
        assertTrue(remote.updatedTaskSyncIds.contains(afterSecondFlush.syncId))

        // 3. NOT_FOUND on update of previously synced task deletes locally instead of resurrecting remotely
        remote.failCreateWith = java.io.IOException("paused")
        val ghostId = repo.createTask(TaskEntity(title = "حذف‌شده در دستگاه دیگر"))
        assertFalse(repo.flushPendingCloudSync())
        val ghost = repo.getTaskById(ghostId)!!
        db.taskDao().updateTask(
            ghost.copy(
                syncState = SyncState.PENDING_UPSERT.name,
                hasSyncedRemotely = true
            )
        )
        remote.failCreateWith = null
        remote.createdTaskSyncIds.clear()
        remote.failUpdateWith = FirebaseFirestoreException("missing", FirebaseFirestoreException.Code.NOT_FOUND)
        assertTrue(repo.flushPendingCloudSync())
        assertNull(db.taskDao().getTaskByIdIncludingDeleted(ghostId))
        assertTrue(remote.createdTaskSyncIds.isEmpty())
        remote.failUpdateWith = null

        // 4. Account mismatch never marks tasks as synced and fails flush cleanly
        remote.failCreateWith = AccountSyncMismatchException("account switched")
        val mismatchId = repo.createTask(TaskEntity(title = "منتظر همگام‌سازی"))
        assertFalse(repo.flushPendingCloudSync())
        val afterMismatch = repo.getTaskById(mismatchId)!!
        assertEquals(SyncState.PENDING_UPSERT.name, afterMismatch.syncState)
        assertFalse(CloudSyncWorker.shouldSyncForOwner("sync_u1", "sync_u2"))
        assertFalse(CloudSyncWorker.shouldSyncForOwner("sync_u1", ""))
        assertTrue(CloudSyncWorker.shouldSyncForOwner("sync_u1", "sync_u1"))
    }

    @Test
    fun `FIX-04 FIX-05 atomic task+reminder transaction and selective reopen preservation`() = runBlocking {
        val futureTrigger = System.currentTimeMillis() + 3_600_000L
        val prefsRepo = UserPreferencesRepository(context, "atom_u1")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "atom_u1")
        val prefs = UserPreferences(timeZoneId = "Asia/Tehran")

        // Create task with one active reminder and one paused reminder in one transaction
        val saveOutcome = repo.saveTaskAndRemindersInTransaction(
            existingTask = null,
            taskDraft = TaskEntity(
                title = "جلسه تیمی",
                scheduledAtUtc = futureTrigger + 600_000L,
                scheduledTimeZoneId = "Asia/Tehran"
            ),
            reminderDrafts = listOf(
                com.example.core.data.repo.ReminderDraftSpec(
                    title = "یادآوری اول",
                    message = "آماده شو",
                    triggerAtUtc = futureTrigger,
                    repeatRule = RecurrenceRule.NONE,
                    repeatInterval = 1,
                    priority = TaskPriority.HIGH,
                    alertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
                    isImportant = true,
                    offsetMinutesBeforeTask = 10,
                    isActive = true,
                    scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name
                ),
                com.example.core.data.repo.ReminderDraftSpec(
                    title = "یادآوری خاموش قبلی",
                    message = "اختیاری",
                    triggerAtUtc = futureTrigger + 300_000L,
                    repeatRule = RecurrenceRule.NONE,
                    repeatInterval = 1,
                    priority = TaskPriority.MEDIUM,
                    alertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
                    isImportant = false,
                    isActive = false,
                    scheduleLinkType = ReminderLinkType.INDEPENDENT.name
                )
            ),
            prefs = prefs
        )

        val rems = repo.getRemindersForTask(saveOutcome.taskId)
        assertEquals(2, rems.size)
        val activeRem = rems.first { it.title.contains("اول") }
        val pausedRem = rems.first { it.title.contains("خاموش") }
        assertTrue(activeRem.isActive)
        assertFalse(pausedRem.isActive)

        // Complete task: active reminder becomes disabledByTaskCompletion=true; pre-paused stays false
        repo.completeTaskByIdDetailed(saveOutcome.taskId)
        val afterCompleteRems = repo.getRemindersForTask(saveOutcome.taskId).associateBy { it.id }
        assertFalse(afterCompleteRems[activeRem.id]!!.isActive)
        assertTrue(afterCompleteRems[activeRem.id]!!.disabledByTaskCompletion)
        assertFalse(afterCompleteRems[pausedRem.id]!!.isActive)
        assertFalse(afterCompleteRems[pausedRem.id]!!.disabledByTaskCompletion)

        // Reopen task: ONLY disabledByTaskCompletion active future reminder re-activates; pre-paused stays OFF
        val taskToReopen = repo.getTaskById(saveOutcome.taskId)!!
        val reactivated = repo.reopenTaskById(taskToReopen)
        assertEquals(listOf(activeRem.id), reactivated.map { it.id })
        val afterReopen = repo.getRemindersForTask(saveOutcome.taskId).associateBy { it.id }
        assertTrue(afterReopen[activeRem.id]!!.isActive)
        assertFalse(afterReopen[activeRem.id]!!.disabledByTaskCompletion)
        assertFalse(afterReopen[pausedRem.id]!!.isActive)

        // Editing a completed task leaves reminders inactive
        val completedTask = repo.getTaskById(saveOutcome.taskId)!!.copy(status = TaskStatus.DONE.name)
        db.taskDao().updateTask(completedTask)
        val editDoneOutcome = repo.saveTaskAndRemindersInTransaction(
            existingTask = completedTask,
            taskDraft = completedTask.copy(title = "جلسه تیمی ویرایش‌شده"),
            reminderDrafts = listOf(
                com.example.core.data.repo.ReminderDraftSpec(
                    id = activeRem.id,
                    title = activeRem.title,
                    message = activeRem.message,
                    triggerAtUtc = futureTrigger + 900_000L,
                    repeatRule = RecurrenceRule.NONE,
                    repeatInterval = 1,
                    priority = TaskPriority.HIGH,
                    alertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
                    isImportant = true,
                    isActive = true
                )
            ),
            prefs = prefs
        )
        assertTrue(editDoneOutcome.remindersToSchedule.isEmpty())
        assertFalse(repo.getReminderById(activeRem.id)!!.isActive)
    }

    @Test
    fun `FIX-06 migration 3 to 4 preserves all user data non-destructively`() = runBlocking {
        val dbName = "mig_v3_v4_${System.currentTimeMillis()}.db"
        val sqliteHelper = object : android.database.sqlite.SQLiteOpenHelper(context, dbName, null, 3) {
            override fun onCreate(sqDb: android.database.sqlite.SQLiteDatabase) {
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `custom_task_lists` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ownerId` TEXT NOT NULL DEFAULT '', `listKey` TEXT NOT NULL, `title` TEXT NOT NULL, `subtitle` TEXT NOT NULL, `colorHex` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, `isDefault` INTEGER NOT NULL)")
                sqDb.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_custom_task_lists_ownerId_listKey` ON `custom_task_lists` (`ownerId`, `listKey`)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `task_categories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ownerId` TEXT NOT NULL DEFAULT '', `name` TEXT NOT NULL, `colorHex` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL)")
                sqDb.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_task_categories_ownerId_name` ON `task_categories` (`ownerId`, `name`)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `tasks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ownerId` TEXT NOT NULL DEFAULT '', `syncId` TEXT NOT NULL DEFAULT '', `syncState` TEXT NOT NULL DEFAULT 'PENDING_UPSERT', `isDeleted` INTEGER NOT NULL DEFAULT 0, `deletedAtUtc` INTEGER, `title` TEXT NOT NULL, `description` TEXT NOT NULL, `listType` TEXT NOT NULL, `priority` TEXT NOT NULL, `status` TEXT NOT NULL, `scheduledAtUtc` INTEGER, `deadlineUtc` INTEGER, `estimatedMinutes` INTEGER, `isFixedEvent` INTEGER NOT NULL, `category` TEXT NOT NULL, `tagsCsv` TEXT NOT NULL, `parentTaskId` INTEGER, `dependsOnTaskId` INTEGER, `generatedNextTaskId` INTEGER, `recurrenceRule` TEXT NOT NULL, `recurrenceInterval` INTEGER NOT NULL DEFAULT 1, `scheduledTimeZoneId` TEXT NOT NULL DEFAULT '', `nextStepHint` TEXT NOT NULL, `energyRequired` TEXT NOT NULL, `createdAtUtc` INTEGER NOT NULL, `updatedAtUtc` INTEGER NOT NULL, `completedAtUtc` INTEGER)")
                sqDb.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_ownerId_isDeleted` ON `tasks` (`ownerId`, `isDeleted`)")
                sqDb.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_ownerId_syncId` ON `tasks` (`ownerId`, `syncId`)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `reminders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ownerId` TEXT NOT NULL DEFAULT '', `taskId` INTEGER, `title` TEXT NOT NULL, `message` TEXT NOT NULL, `triggerAtUtc` INTEGER NOT NULL, `baseTriggerAtUtc` INTEGER NOT NULL DEFAULT 0, `repeatRule` TEXT NOT NULL, `repeatInterval` INTEGER NOT NULL DEFAULT 1, `isImportant` INTEGER NOT NULL, `priority` TEXT NOT NULL DEFAULT 'HIGH', `alertMode` TEXT NOT NULL DEFAULT 'SOUND_AND_VIBRATE', `offsetMinutesBeforeTask` INTEGER, `scheduleLinkType` TEXT NOT NULL DEFAULT '', `scheduledTimeZoneId` TEXT NOT NULL DEFAULT '', `snoozeCount` INTEGER NOT NULL, `isActive` INTEGER NOT NULL, `isFired` INTEGER NOT NULL, `createdAtUtc` INTEGER NOT NULL)")
                sqDb.execSQL("CREATE INDEX IF NOT EXISTS `index_reminders_ownerId_isActive_isFired` ON `reminders` (`ownerId`, `isActive`, `isFired`)")
                sqDb.execSQL("CREATE INDEX IF NOT EXISTS `index_reminders_taskId` ON `reminders` (`taskId`)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `sub_steps` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ownerId` TEXT NOT NULL DEFAULT '', `taskId` INTEGER NOT NULL, `title` TEXT NOT NULL, `isDone` INTEGER NOT NULL, `orderIndex` INTEGER NOT NULL, FOREIGN KEY(`taskId`) REFERENCES `tasks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                sqDb.execSQL("CREATE INDEX IF NOT EXISTS `index_sub_steps_taskId` ON `sub_steps` (`taskId`)")
                sqDb.execSQL("CREATE INDEX IF NOT EXISTS `index_sub_steps_ownerId` ON `sub_steps` (`ownerId`)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `notes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ownerId` TEXT NOT NULL DEFAULT '', `syncId` TEXT NOT NULL DEFAULT '', `syncState` TEXT NOT NULL DEFAULT 'PENDING_UPSERT', `isDeleted` INTEGER NOT NULL DEFAULT 0, `deletedAtUtc` INTEGER, `title` TEXT NOT NULL, `content` TEXT NOT NULL, `category` TEXT NOT NULL, `tagsCsv` TEXT NOT NULL, `linkedTaskId` INTEGER, `summary` TEXT NOT NULL, `isPinned` INTEGER NOT NULL, `createdAtUtc` INTEGER NOT NULL, `updatedAtUtc` INTEGER NOT NULL)")
                sqDb.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_ownerId_isDeleted` ON `notes` (`ownerId`, `isDeleted`)")
                sqDb.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_ownerId_syncId` ON `notes` (`ownerId`, `syncId`)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `daily_plan_slots` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ownerId` TEXT NOT NULL DEFAULT '', `jalaliDateKey` TEXT NOT NULL, `taskId` INTEGER, `title` TEXT NOT NULL, `startMinuteOfDay` INTEGER NOT NULL, `durationMinutes` INTEGER NOT NULL, `slotType` TEXT NOT NULL, `isCompleted` INTEGER NOT NULL, `isAdaptiveRescheduled` INTEGER NOT NULL, `reasonFa` TEXT NOT NULL)")
                sqDb.execSQL("CREATE INDEX IF NOT EXISTS `index_daily_plan_slots_ownerId_jalaliDateKey` ON `daily_plan_slots` (`ownerId`, `jalaliDateKey`)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `memory_facts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ownerId` TEXT NOT NULL DEFAULT '', `factKey` TEXT NOT NULL, `content` TEXT NOT NULL, `sourceType` TEXT NOT NULL, `linkedEntityId` INTEGER, `createdAtUtc` INTEGER NOT NULL, `lastAccessedUtc` INTEGER NOT NULL)")
                sqDb.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_facts_ownerId_sourceType_linkedEntityId` ON `memory_facts` (`ownerId`, `sourceType`, `linkedEntityId`)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `chat_messages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ownerId` TEXT NOT NULL DEFAULT '', `role` TEXT NOT NULL, `text` TEXT NOT NULL, `actionSummary` TEXT NOT NULL, `providerName` TEXT NOT NULL, `isOfflineFallback` INTEGER NOT NULL, `timestampUtc` INTEGER NOT NULL)")
                sqDb.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_ownerId_timestampUtc` ON `chat_messages` (`ownerId`, `timestampUtc`)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `activity_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ownerId` TEXT NOT NULL DEFAULT '', `actionType` TEXT NOT NULL, `title` TEXT NOT NULL, `entityId` INTEGER, `durationMinutes` INTEGER NOT NULL, `jalaliDateKey` TEXT NOT NULL, `timestampUtc` INTEGER NOT NULL)")
                sqDb.execSQL("CREATE INDEX IF NOT EXISTS `index_activity_logs_ownerId_jalaliDateKey` ON `activity_logs` (`ownerId`, `jalaliDateKey`)")
                sqDb.execSQL("CREATE TABLE IF NOT EXISTS `ai_usage_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ownerId` TEXT NOT NULL DEFAULT '', `providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `inputChars` INTEGER NOT NULL, `outputChars` INTEGER NOT NULL, `latencyMs` INTEGER NOT NULL, `success` INTEGER NOT NULL, `errorSummary` TEXT NOT NULL, `timestampUtc` INTEGER NOT NULL)")
                sqDb.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_usage_logs_ownerId_timestampUtc` ON `ai_usage_logs` (`ownerId`, `timestampUtc`)")

                sqDb.execSQL("INSERT INTO tasks (ownerId, syncId, syncState, isDeleted, title, description, listType, priority, status, isFixedEvent, category, tagsCsv, recurrenceRule, recurrenceInterval, scheduledTimeZoneId, nextStepHint, energyRequired, createdAtUtc, updatedAtUtc) VALUES ('u_v3', 'sync-t1', 'SYNCED', 0, 'گزارش نسخه ۳', '', 'PRIMARY_FOCUS', 'HIGH', 'TODO', 0, 'کار', '', 'NONE', 1, 'Asia/Tehran', '', 'MEDIUM', 5000, 5000)")
                sqDb.execSQL("INSERT INTO notes (ownerId, syncId, syncState, isDeleted, title, content, category, tagsCsv, summary, isPinned, createdAtUtc, updatedAtUtc) VALUES ('u_v3', 'sync-n1', 'PENDING_UPSERT', 0, 'یادداشت ۳', 'محتوای ۳', 'ایده', '', '', 0, 5000, 5000)")
                sqDb.execSQL("INSERT INTO reminders (ownerId, taskId, title, message, triggerAtUtc, baseTriggerAtUtc, repeatRule, repeatInterval, isImportant, priority, alertMode, scheduledTimeZoneId, snoozeCount, isActive, isFired, createdAtUtc) VALUES ('u_v3', 1, 'یادآور ۳', 'متن', 999999, 999999, 'DAILY', 1, 1, 'HIGH', 'SOUND_AND_VIBRATE', 'Asia/Tehran', 0, 1, 0, 5000)")
            }

            override fun onUpgrade(db: android.database.sqlite.SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        sqliteHelper.writableDatabase.close()

        val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()
        val tasks = upgraded.taskDao().getActiveTasksOnce("u_v3")
        val notes = upgraded.noteDao().getAllNotesIncludingDeletedOnce("u_v3")
        val rems = upgraded.reminderDao().getPendingActiveReminders("u_v3")
        assertEquals(1, tasks.size)
        assertEquals("گزارش نسخه ۳", tasks.first().title)
        assertEquals(1L, tasks.first().syncRevision)
        assertTrue(tasks.first().hasSyncedRemotely)
        assertEquals(1, notes.size)
        assertEquals(1L, notes.first().syncRevision)
        assertFalse(notes.first().hasSyncedRemotely)
        assertEquals(1, rems.size)
        assertFalse(rems.first().disabledByTaskCompletion)
        assertFalse(rems.first().isSnoozed)
        assertEquals("INDEPENDENT", rems.first().scheduleLinkType)
        upgraded.close()
    }

    @Test
    fun `FIX-07 FIX-08 O1 recurrence jump DST preservation snooze cadence separation and blocked permission catch-up`() = runBlocking {
        // 1. O(1) recurrence advance over 3 years across DST preserving local wall clock 09:30
        val laTz = TimeZone.getTimeZone("America/Los_Angeles")
        val baseUtc = Calendar.getInstance(laTz).apply {
            set(2023, Calendar.JANUARY, 15, 9, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val afterUtc = Calendar.getInstance(laTz).apply {
            set(2026, Calendar.JULY, 10, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val nextDaily = JalaliCalendar.advanceRecurrenceToFutureUtc(
            baseUtcMillis = baseUtc,
            ruleName = RecurrenceRule.DAILY.name,
            interval = 1,
            afterUtcMillis = afterUtc,
            timeZoneId = "America/Los_Angeles"
        )
        assertTrue(nextDaily > afterUtc)
        assertEquals(9 to 30, JalaliCalendar.getLocalTimeParts(nextDaily, "America/Los_Angeles"))

        val nextMonthly = JalaliCalendar.advanceRecurrenceToFutureUtc(
            baseUtcMillis = baseUtc,
            ruleName = RecurrenceRule.MONTHLY.name,
            interval = 1,
            afterUtcMillis = afterUtc,
            timeZoneId = "America/Los_Angeles"
        )
        assertTrue(nextMonthly > afterUtc)
        assertEquals(9 to 30, JalaliCalendar.getLocalTimeParts(nextMonthly, "America/Los_Angeles"))

        // 2. Snoozing a DAILY reminder must keep baseTriggerAtUtc and restore base cadence when fired
        val prefsRepo = UserPreferencesRepository(context, "rem_u1")
        prefsRepo.updateAlertSettings(
            reminderAlertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
            reminderLeadMinutes = 0,
            quietHoursEnabled = false,
            quietHoursStart = 23,
            quietHoursEnd = 7,
            customReminderMessage = ""
        )
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "rem_u1")

        val baseMorningUtc = Calendar.getInstance(TimeZone.getTimeZone("Asia/Tehran")).apply {
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 8)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val snoozedNow = baseMorningUtc + 12 * 3_600_000L // past morning, but imagine snooze fired after

        val dailyRemId = repo.createReminder(
            ReminderEntity(
                title = "داروی صبح",
                message = "قرص را بخور",
                triggerAtUtc = baseMorningUtc + 30 * 60_000L, // snoozed to 08:30
                baseTriggerAtUtc = baseMorningUtc,            // original cadence 08:00
                repeatRule = RecurrenceRule.DAILY.name,
                repeatInterval = 1,
                scheduledTimeZoneId = "Asia/Tehran",
                isActive = true,
                isFired = false,
                isSnoozed = true
            )
        )

        // Grant notification permission & verify Reconciler advances from baseTriggerAtUtc (08:00), NOT 08:30
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        ReminderScheduler(context).ensureNotificationChannel(ReminderAlertMode.SOUND_AND_VIBRATE)

        ReminderReconciler.reconcileAll(
            context = context,
            deliverMissedNotifications = true,
            nowMillis = snoozedNow,
            targetOwnerId = "rem_u1",
            enableCloudSync = false
        )
        val afterRec = repo.getReminderById(dailyRemId)!!
        assertFalse(afterRec.isSnoozed)
        assertEquals(8 to 0, JalaliCalendar.getLocalTimeParts(afterRec.triggerAtUtc, "Asia/Tehran"))

        // 3. Blocked notifications prevent false "isFired = true" loss on non-recurring catch-up
        Shadows.shadowOf(app).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(ReminderNotificationPresenter.canDisplayNotification(context, ReminderAlertMode.SOUND_AND_VIBRATE))

        val oneTimePastUtc = System.currentTimeMillis() - 120_000L
        val blockedId = repo.createReminder(
            ReminderEntity(
                title = "کار معوق با مجوز بسته",
                message = "حتما نمایش بده",
                triggerAtUtc = oneTimePastUtc,
                baseTriggerAtUtc = oneTimePastUtc,
                repeatRule = RecurrenceRule.NONE.name,
                isActive = true,
                isFired = false
            )
        )
        ReminderReconciler.reconcileAll(
            context = context,
            deliverMissedNotifications = true,
            nowMillis = System.currentTimeMillis(),
            targetOwnerId = "rem_u1",
            enableCloudSync = false
        )
        val blockedAfter = repo.getReminderById(blockedId)!!
        assertTrue(blockedAfter.isActive)
        assertFalse(blockedAfter.isFired)
    }

    @Test
    fun `FIX-09 FIX-10 TodayScreen excludes future tasks counts today completions and unifies planner sources`() = runBlocking {
        val tehran = TimeZone.getTimeZone("Asia/Tehran")
        val nowAt10 = Calendar.getInstance(tehran).apply {
            set(2026, Calendar.DECEMBER, 14, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val yesterdayDoneUtc = nowAt10 - 24 * 3_600_000L
        val todayDoneUtc = nowAt10 - 3_600_000L
        val nextWeekUtc = nowAt10 + 7L * 86_400_000L

        val tasks = listOf(
            TaskEntity(id = 1L, title = "کار دیروز انجام‌شده", status = TaskStatus.DONE.name, completedAtUtc = yesterdayDoneUtc),
            TaskEntity(id = 2L, title = "کار امروز انجام‌شده", status = TaskStatus.DONE.name, completedAtUtc = todayDoneUtc),
            TaskEntity(id = 3L, title = "پرواز هفته آینده", priority = TaskPriority.URGENT.name, status = TaskStatus.TODO.name, scheduledAtUtc = nextWeekUtc),
            TaskEntity(id = 4L, title = "تماس امروز", priority = TaskPriority.MEDIUM.name, status = TaskStatus.TODO.name, scheduledAtUtc = nowAt10 + 3_600_000L)
        )

        val candidates = AdaptivePlannerEngine.selectTodayFocusCandidates(
            tasks = tasks,
            nowUtc = nowAt10,
            timeZoneId = "Asia/Tehran",
            prioritizeUrgentFirst = true
        )
        assertEquals(listOf(4L), candidates.map { it.id })
        assertEquals(1, AdaptivePlannerEngine.countCompletedToday(tasks, nowAt10, "Asia/Tehran"))

        // Unified planner preservation across SchedulingAgent and AssistantToolExecutor
        val prefsRepo = UserPreferencesRepository(context, "plan_u1")
        prefsRepo.updateEnergyLevel(EnergyLevel.MEDIUM)
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "plan_u1")
        val doneId = repo.createTask(
            TaskEntity(
                title = "مرور صبح",
                status = TaskStatus.DONE.name,
                scheduledAtUtc = nowAt10 - 3_600_000L,
                completedAtUtc = nowAt10 - 1_800_000L
            )
        )
        val flexId = repo.createTask(TaskEntity(title = "کار انعطاف‌پذیر", status = TaskStatus.TODO.name, estimatedMinutes = 25))
        val dateKey = JalaliCalendar.fromUtcMillis(nowAt10, "Asia/Tehran").toKey()
        repo.replacePlanForDate(
            dateKey,
            listOf(
                DailyPlanSlotEntity(
                    jalaliDateKey = dateKey,
                    taskId = flexId,
                    title = "کار انعطاف‌پذیر",
                    startMinuteOfDay = 15 * 60,
                    durationMinutes = 25,
                    slotType = "TASK",
                    isAdaptiveRescheduled = true,
                    reasonFa = "جابه‌جایی کاربر"
                )
            )
        )

        val planner = AdaptivePlannerEngine()
        val schedulingAgent = SchedulingAgent(repo, planner)
        val prefs = UserPreferences(timeZoneId = "Asia/Tehran", workStartHour = 8, workEndHour = 21, maxDailyFocusMinutes = 120)
        val agentResult = schedulingAgent.refreshTodayAdaptivePlan(prefs, nowAt10)
        assertTrue(agentResult.slots.any { it.taskId == doneId && it.isCompleted })
        assertEquals(15 * 60, agentResult.slots.first { it.taskId == flexId }.startMinuteOfDay)

        val executor = AssistantToolExecutor(repo, ReminderScheduler(context), planner)
        executor.executeTools(listOf(com.example.core.ai.AiToolCall(toolName = "generate_daily_plan")), prefs, nowAt10)
        val slotsAfterTool = db.dailyPlanDao().getPlanForDateOnce("plan_u1", dateKey)
        assertTrue(slotsAfterTool.any { it.taskId == doneId && it.isCompleted })
        assertEquals(15 * 60, slotsAfterTool.first { it.taskId == flexId }.startMinuteOfDay)
    }

    @Test
    fun `FIX-11 FIX-12 FIX-13 normalization tonight midnight invalid times negations numeric suffixes and ambiguous targets`() = runBlocking {
        // Normalization of Arabic chars + digits
        assertEquals("یادداشت کن دکتر کاظمی 12", PersianTextNormalizer.normalizeForParsing("يادداشت كن دكتر كاظمي ١٢"))

        val tehran = TimeZone.getTimeZone("Asia/Tehran")
        val now2Pm = Calendar.getInstance(tehran).apply {
            set(2026, Calendar.DECEMBER, 14, 14, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val nlp = OfflinePersianNlpEngine()
        val midnightTonightReply = nlp.parseUtterance("امشب ساعت ۱۲ شب دارو بخورم یادم بنداز", nowUtc = now2Pm, timeZoneId = "Asia/Tehran")
        val midnightCall = midnightTonightReply.toolCalls.first()
        assertEquals(1, midnightCall.dayOffset)
        assertEquals(0, midnightCall.hour24)
        assertEquals(0, midnightCall.minute)

        // Reject invalid times without creating anything
        val invalidHour = nlp.parseUtterance("ساعت ۲۵ به علی زنگ بزن", nowUtc = now2Pm, timeZoneId = "Asia/Tehran")
        assertTrue(invalidHour.toolCalls.isEmpty())
        assertTrue(invalidHour.assistantReplyFa.contains("معتبر نیست"))

        val invalidMin = nlp.parseUtterance("قرار فردا ساعت ۱۰:۷۵", nowUtc = now2Pm, timeZoneId = "Asia/Tehran")
        assertTrue(invalidMin.toolCalls.isEmpty())
        assertTrue(invalidMin.assistantReplyFa.contains("معتبر نیست"))

        // Full pipeline tests for midnight, negations, numeric suffix disambiguation, and ambiguous targets
        val prefsRepo = UserPreferencesRepository(context, "nlp_u1")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "nlp_u1")
        val scheduler = ReminderScheduler(context)
        val planner = AdaptivePlannerEngine()
        val executor = AssistantToolExecutor(repo, scheduler, planner)
        val router = AiProviderRouter(context, repo)
        val coordinator = AgentCoordinator(repo, router, executor, scheduler, planner)
        val offlinePrefs = UserPreferences(activeProvider = AiProviderId.OFFLINE_NLP, autoFailoverEnabled = false, timeZoneId = "Asia/Tehran")

        // Verify tonight midnight reminder is scheduled for tomorrow 00:00 (not today past)
        val medOutcome = coordinator.handleTextTurn("امشب ساعت ۱۲ شب دارو بخورم یادم بنداز", offlinePrefs, now2Pm)
        assertEquals(AgentExecutionState.SUCCEEDED, medOutcome.state)
        val createdMedTask = repo.getActiveTasksOnce().first()
        assertTrue((createdMedTask.scheduledAtUtc ?: 0L) > now2Pm)
        val createdMedRem = repo.getRemindersForTask(createdMedTask.id).first()
        assertTrue(createdMedRem.isActive)
        assertTrue(createdMedRem.triggerAtUtc > now2Pm)

        // Negations never mutate or create spurious tasks
        val beforeTaskCount = repo.getActiveTasksOnce().size
        val negOutcome = coordinator.handleTextTurn("دارو رو انجام ندادم و حذف نکن", offlinePrefs, now2Pm)
        assertEquals(AgentExecutionState.SUCCEEDED, negOutcome.state)
        assertEquals(beforeTaskCount, repo.getActiveTasksOnce().size)
        assertEquals(TaskStatus.TODO.name, repo.getTaskById(createdMedTask.id)!!.status)

        // Numeric distinction: "پروژه ۱" vs "پروژه ۲"
        val p1Id = repo.createTask(TaskEntity(title = "پروژه ۱", description = "پروژه ۲ در توضیحات نیست اما گزارش دارد"))
        val p2Id = repo.createTask(TaskEntity(title = "پروژه ۲"))
        val completeP2 = coordinator.handleTextTurn("پروژه ۲ رو انجام دادم", offlinePrefs, now2Pm)
        assertEquals(AgentExecutionState.SUCCEEDED, completeP2.state)
        assertEquals(TaskStatus.TODO.name, repo.getTaskById(p1Id)!!.status)
        assertEquals(TaskStatus.DONE.name, repo.getTaskById(p2Id)!!.status)

        // Ambiguous target guard + title-only resolution
        val rep1 = repo.createTask(TaskEntity(title = "گزارش هفتگی"))
        val rep2 = repo.createTask(TaskEntity(title = "گزارش مالی"))
        val workout = repo.createTask(TaskEntity(title = "تمرین ورزشی", description = "یادداشت ویژه سه‌ماهه"))

        val ambiguousDel = coordinator.handleTextTurn("گزارش رو حذف کن", offlinePrefs, now2Pm)
        assertEquals(AgentExecutionState.FAILED, ambiguousDel.state)
        assertNull(ambiguousDel.pendingDeletion)
        assertTrue(ambiguousDel.replyFa.contains("مشابه"))
        assertNotNull(repo.getTaskById(rep1))
        assertNotNull(repo.getTaskById(rep2))

        // Must NOT match "تمرین ورزشی" solely because its description contains "سه‌ماهه"
        val descOnlyAttempt = coordinator.handleTextTurn("سه‌ماهه رو انجام دادم", offlinePrefs, now2Pm)
        assertEquals(AgentExecutionState.FAILED, descOnlyAttempt.state)
        assertEquals(TaskStatus.TODO.name, repo.getTaskById(workout)!!.status)

        // IntentUnderstandingAgent parity
        val intentAgent = IntentUnderstandingAgent()
        val memCtx = MemoryContextManager(repo)
        assertEquals(UserIntentType.TASK_MODIFICATION, intentAgent.classify("پروژه ۲ رو انجام دادم", memCtx).intent)
        assertEquals(UserIntentType.TASK_MODIFICATION, intentAgent.classify("گزارش رو حذف نکن", memCtx).intent)
    }

    @Test
    fun `FIX-14 voice ListeningDictation loading flag does not pollute Assistant input text`() {
        val prefs = UserPreferences()
        var voiceState by mutableStateOf<VoiceUiState>(VoiceUiState.ListeningDictation(partialText = "", isLoading = true))
        composeRule.setContent {
            ZehnYarTheme(isRtl = true) {
                AssistantScreen(
                    uiState = MainUiState(prefs = prefs, voiceState = voiceState),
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
                    onConfirmProposedPlan = {},
                    onRejectProposedPlan = {},
                    onClearChat = {},
                    onOpenSettings = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("assistant_text_input")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        composeRule.onNodeWithText("در حال بارگذاری مدل فارسی آفلاین...").assertIsDisplayed()

        val dummyRouter = AiProviderRouter(context, ZehnYarRepository(db, UserPreferencesRepository(context, ""), ownerId = ""))
        val vm = PersianVoiceManager(context, dummyRouter)
        vm.cancelVoiceInput()
        assertEquals(VoiceUiState.Idle, vm.voiceState.value)
        vm.release()
    }

    @Test
    fun `FIX-15 full assistant memory clear removes all memory types and blocks stale in-flight saveMemoryFact`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context, "wipe_u1")
        val repo = ZehnYarRepository(db, prefsRepo, ownerId = "wipe_u1")
        val taskId = repo.createTask(TaskEntity(title = "کار کاربر باقی‌مانده"))
        val noteId = repo.createNote(NoteEntity(title = "یادداشت باقی‌مانده", content = "متن مهم"))

        repo.saveMemoryFact("نکته گفت‌وگو", "عصرها تمرکز دارم", "CONVERSATION", null)
        repo.saveMemoryFact("نکته یادداشت", "متن مهم", "NOTE", noteId)
        repo.saveMemoryFact("نکته تسک", "جزئیات", "TASK", taskId)
        repo.addChatMessage(com.example.core.data.db.ChatMessageEntity(role = "USER", text = "سلام"))

        val staleEpoch = repo.currentMemoryEpoch()
        repo.clearAssistantHistoryAndAllMemory()

        assertTrue(repo.getTopMemoryFacts().isEmpty())
        assertTrue(repo.getRecentChatMessages().isEmpty())
        assertNotNull(repo.getTaskById(taskId))
        assertTrue(repo.searchNotes("").any { it.id == noteId })

        // Simulated in-flight AI turn finishing after wipe must be dropped by memoryEpoch guard
        val ignoredId = repo.saveMemoryFact(
            key = "حافظه قدیمی",
            content = "نباید برگردد",
            sourceType = "CONVERSATION",
            linkedEntityId = null,
            expectedEpoch = staleEpoch
        )
        assertEquals(0L, ignoredId)
        assertTrue(repo.getTopMemoryFacts().isEmpty())
    }

    @Test
    fun `FIX-16 focus timer excludes pause duration prevents double submit and rejects zero-minute log`() {
        var fakeNowMs = 10_000L
        var callbackCount = 0
        var lastLoggedMinutes: Int? = null
        var canceledCallback = false
        var dialogMode by mutableStateOf(1) // 1 = active submit test, 2 = cancel test, 0 = closed

        composeRule.setContent {
            ZehnYarTheme(isRtl = true) {
                when (dialogMode) {
                    1 -> AdhdFocusTimerDialog(
                        taskTitle = "تمرکز واقعی",
                        initialMinutes = 25,
                        clockMillis = { fakeNowMs },
                        onDismiss = { dialogMode = 0 },
                        onCompleteSession = { mins ->
                            callbackCount++
                            lastLoggedMinutes = mins
                        }
                    )
                    2 -> AdhdFocusTimerDialog(
                        taskTitle = "لغو تمرکز",
                        initialMinutes = 15,
                        clockMillis = { fakeNowMs },
                        onDismiss = { dialogMode = 0 },
                        onCompleteSession = { canceledCallback = true }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Work 3 minutes, pause for 10 minutes, resume and work 2 minutes -> exact total = 5 minutes
        fakeNowMs += 3 * 60_000L
        composeRule.onNodeWithText("مکث").performClick()
        composeRule.waitForIdle()
        fakeNowMs += 10 * 60_000L
        composeRule.onNodeWithText("ادامه").performClick()
        composeRule.waitForIdle()
        fakeNowMs += 2 * 60_000L
        composeRule.onNodeWithText("ثبت تمرکز").performClick()
        composeRule.waitForIdle()

        assertEquals(1, callbackCount)
        assertEquals(5, lastLoggedMinutes)
        assertEquals(0, dialogMode)

        // Cancel button never calls onCompleteSession
        dialogMode = 2
        composeRule.waitForIdle()
        fakeNowMs += 4 * 60_000L
        composeRule.onNodeWithText("بستن").performClick()
        composeRule.waitForIdle()
        assertFalse(canceledCallback)
        assertEquals(0, dialogMode)

        // ViewModel & repository ignore 0-minute log
        val (store, vm) = createManagedViewModel("focus_u1")
        val subJob = kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            vm.uiState.collect {}
        }
        try {
            vm.logQuickFocusSession("تست صفر دقیقه", 0)
            waitUntilMain { vm.uiState.value.statusBannerFa?.contains("حداقل ۱ دقیقه") == true }
            val logs = runBlocking(Dispatchers.IO) { db.trackingDao().observeRecentLogs("focus_u1").first() }
            assertEquals(0, logs.size)
        } finally {
            subJob.cancel()
            store.clear()
        }
    }
}
