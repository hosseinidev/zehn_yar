package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.PendingAssistantActionEntity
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4DatabaseMigrationTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `migration v5 to v6 preserves all existing records, initializes defaults, and supports pending_assistant_actions CRUD`(): Unit = runBlocking {
        val dbName = "phase4_mig_v5_to_v6_${System.currentTimeMillis()}.db"
        val helper = object : SQLiteOpenHelper(context, dbName, null, 5) {
            override fun onCreate(sqDb: SQLiteDatabase) {
                sqDb.execSQL("CREATE TABLE custom_task_lists (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, ownerId TEXT NOT NULL DEFAULT '', listKey TEXT NOT NULL, title TEXT NOT NULL, subtitle TEXT NOT NULL, colorHex INTEGER NOT NULL, sortOrder INTEGER NOT NULL, isDefault INTEGER NOT NULL)")
                sqDb.execSQL("CREATE UNIQUE INDEX index_custom_task_lists_ownerId_listKey ON custom_task_lists(ownerId, listKey)")
                sqDb.execSQL("CREATE TABLE task_categories (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, ownerId TEXT NOT NULL DEFAULT '', name TEXT NOT NULL, colorHex INTEGER NOT NULL, sortOrder INTEGER NOT NULL)")
                sqDb.execSQL("CREATE UNIQUE INDEX index_task_categories_ownerId_name ON task_categories(ownerId, name)")

                sqDb.execSQL("CREATE TABLE tasks (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, description TEXT NOT NULL, listType TEXT NOT NULL, priority TEXT NOT NULL, status TEXT NOT NULL, scheduledAtUtc INTEGER, deadlineUtc INTEGER, estimatedMinutes INTEGER, isFixedEvent INTEGER NOT NULL, category TEXT NOT NULL, tagsCsv TEXT NOT NULL, parentTaskId INTEGER, dependsOnTaskId INTEGER, recurrenceRule TEXT NOT NULL, recurrenceInterval INTEGER NOT NULL DEFAULT 1, scheduledTimeZoneId TEXT NOT NULL DEFAULT '', nextStepHint TEXT NOT NULL, energyRequired TEXT NOT NULL, createdAtUtc INTEGER NOT NULL, updatedAtUtc INTEGER NOT NULL, completedAtUtc INTEGER, ownerId TEXT NOT NULL DEFAULT '', syncId TEXT NOT NULL DEFAULT '', syncState TEXT NOT NULL DEFAULT 'PENDING_UPSERT', syncRevision INTEGER NOT NULL DEFAULT 1, hasSyncedRemotely INTEGER NOT NULL DEFAULT 0, remotePresenceUnknown INTEGER NOT NULL DEFAULT 0, legacyRemoteDocId TEXT NOT NULL DEFAULT '', isDeleted INTEGER NOT NULL DEFAULT 0, deletedAtUtc INTEGER, generatedNextTaskId INTEGER)")
                sqDb.execSQL("CREATE INDEX index_tasks_ownerId_isDeleted ON tasks(ownerId, isDeleted)")
                sqDb.execSQL("CREATE UNIQUE INDEX index_tasks_ownerId_syncId ON tasks(ownerId, syncId)")

                sqDb.execSQL("CREATE TABLE sub_steps (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, ownerId TEXT NOT NULL DEFAULT '', taskId INTEGER NOT NULL, title TEXT NOT NULL, isDone INTEGER NOT NULL, orderIndex INTEGER NOT NULL, FOREIGN KEY(taskId) REFERENCES tasks(id) ON DELETE CASCADE)")
                sqDb.execSQL("CREATE INDEX index_sub_steps_taskId ON sub_steps(taskId)")
                sqDb.execSQL("CREATE INDEX index_sub_steps_ownerId ON sub_steps(ownerId)")

                sqDb.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, content TEXT NOT NULL, category TEXT NOT NULL, tagsCsv TEXT NOT NULL, linkedTaskId INTEGER, summary TEXT NOT NULL, isPinned INTEGER NOT NULL, createdAtUtc INTEGER NOT NULL, updatedAtUtc INTEGER NOT NULL, ownerId TEXT NOT NULL DEFAULT '', syncId TEXT NOT NULL DEFAULT '', syncState TEXT NOT NULL DEFAULT 'PENDING_UPSERT', syncRevision INTEGER NOT NULL DEFAULT 1, hasSyncedRemotely INTEGER NOT NULL DEFAULT 0, remotePresenceUnknown INTEGER NOT NULL DEFAULT 0, legacyRemoteDocId TEXT NOT NULL DEFAULT '', isDeleted INTEGER NOT NULL DEFAULT 0, deletedAtUtc INTEGER)")
                sqDb.execSQL("CREATE INDEX index_notes_ownerId_isDeleted ON notes(ownerId, isDeleted)")
                sqDb.execSQL("CREATE UNIQUE INDEX index_notes_ownerId_syncId ON notes(ownerId, syncId)")

                sqDb.execSQL("CREATE TABLE reminders (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, taskId INTEGER, title TEXT NOT NULL, message TEXT NOT NULL, triggerAtUtc INTEGER NOT NULL, repeatRule TEXT NOT NULL, repeatInterval INTEGER NOT NULL DEFAULT 1, priority TEXT NOT NULL DEFAULT 'HIGH', alertMode TEXT NOT NULL DEFAULT 'SOUND_AND_VIBRATE', offsetMinutesBeforeTask INTEGER, scheduledTimeZoneId TEXT NOT NULL DEFAULT '', isImportant INTEGER NOT NULL, snoozeCount INTEGER NOT NULL, isActive INTEGER NOT NULL, isFired INTEGER NOT NULL, disabledByTaskCompletion INTEGER NOT NULL DEFAULT 0, isSnoozed INTEGER NOT NULL DEFAULT 0, createdAtUtc INTEGER NOT NULL, ownerId TEXT NOT NULL DEFAULT '', baseTriggerAtUtc INTEGER NOT NULL DEFAULT 0, scheduleLinkType TEXT NOT NULL DEFAULT '')")
                sqDb.execSQL("CREATE INDEX index_reminders_ownerId_isActive_isFired ON reminders(ownerId, isActive, isFired)")
                sqDb.execSQL("CREATE INDEX index_reminders_taskId ON reminders(taskId)")

                sqDb.execSQL("CREATE TABLE daily_plan_slots (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, jalaliDateKey TEXT NOT NULL, taskId INTEGER, title TEXT NOT NULL, startMinuteOfDay INTEGER NOT NULL, durationMinutes INTEGER NOT NULL, slotType TEXT NOT NULL, isCompleted INTEGER NOT NULL, isAdaptiveRescheduled INTEGER NOT NULL, reasonFa TEXT NOT NULL, ownerId TEXT NOT NULL DEFAULT '')")
                sqDb.execSQL("CREATE INDEX index_daily_plan_slots_ownerId_jalaliDateKey ON daily_plan_slots(ownerId, jalaliDateKey)")
                sqDb.execSQL("CREATE TABLE memory_facts (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, factKey TEXT NOT NULL, content TEXT NOT NULL, sourceType TEXT NOT NULL, linkedEntityId INTEGER, createdAtUtc INTEGER NOT NULL, lastAccessedUtc INTEGER NOT NULL, ownerId TEXT NOT NULL DEFAULT '')")
                sqDb.execSQL("CREATE INDEX index_memory_facts_ownerId_sourceType_linkedEntityId ON memory_facts(ownerId, sourceType, linkedEntityId)")
                sqDb.execSQL("CREATE TABLE chat_messages (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, role TEXT NOT NULL, text TEXT NOT NULL, actionSummary TEXT NOT NULL, providerName TEXT NOT NULL, isOfflineFallback INTEGER NOT NULL, timestampUtc INTEGER NOT NULL, ownerId TEXT NOT NULL DEFAULT '')")
                sqDb.execSQL("CREATE INDEX index_chat_messages_ownerId_timestampUtc ON chat_messages(ownerId, timestampUtc)")
                sqDb.execSQL("CREATE TABLE activity_logs (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, actionType TEXT NOT NULL, title TEXT NOT NULL, entityId INTEGER, durationMinutes INTEGER NOT NULL, jalaliDateKey TEXT NOT NULL, timestampUtc INTEGER NOT NULL, ownerId TEXT NOT NULL DEFAULT '')")
                sqDb.execSQL("CREATE INDEX index_activity_logs_ownerId_jalaliDateKey ON activity_logs(ownerId, jalaliDateKey)")
                sqDb.execSQL("CREATE TABLE ai_usage_logs (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, providerId TEXT NOT NULL, modelId TEXT NOT NULL, inputChars INTEGER NOT NULL, outputChars INTEGER NOT NULL, latencyMs INTEGER NOT NULL, success INTEGER NOT NULL, errorSummary TEXT NOT NULL, timestampUtc INTEGER NOT NULL, ownerId TEXT NOT NULL DEFAULT '')")
                sqDb.execSQL("CREATE INDEX index_ai_usage_logs_ownerId_timestampUtc ON ai_usage_logs(ownerId, timestampUtc)")
                sqDb.execSQL("CREATE TABLE notification_delivery_logs (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, ownerId TEXT NOT NULL DEFAULT '', reminderId INTEGER NOT NULL, deliveredAtUtc INTEGER NOT NULL)")
                sqDb.execSQL("CREATE INDEX index_notification_delivery_logs_ownerId_deliveredAtUtc ON notification_delivery_logs(ownerId, deliveredAtUtc)")

                sqDb.execSQL("INSERT INTO tasks (ownerId, syncId, title, description, listType, priority, status, scheduledAtUtc, isFixedEvent, category, tagsCsv, recurrenceRule, nextStepHint, energyRequired, createdAtUtc, updatedAtUtc) VALUES ('u_mig', 't_mig_1', 'تسک نسخه ۵', 'توضیح اصلی', 'PRIMARY_FOCUS', 'HIGH', 'TODO', 999999999, 1, 'کار', '', 'NONE', '', 'MEDIUM', 5000, 5000)")
                sqDb.execSQL("INSERT INTO reminders (ownerId, taskId, title, message, triggerAtUtc, baseTriggerAtUtc, repeatRule, isImportant, snoozeCount, isActive, isFired, createdAtUtc, scheduleLinkType) VALUES ('u_mig', 1, 'یادآور نسخه ۵', 'پیام', 999999999, 999999999, 'NONE', 1, 0, 1, 0, 5000, 'RELATIVE_TO_TASK')")
                sqDb.execSQL("INSERT INTO notes (ownerId, syncId, title, content, category, tagsCsv, summary, isPinned, createdAtUtc, updatedAtUtc) VALUES ('u_mig', 'n_mig_1', 'یادداشت نسخه ۵', 'متن یادداشت', 'ایده', '', '', 1, 5000, 5000)")
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        helper.writableDatabase.close()

        val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()

        val task = upgraded.taskDao().getActiveTasksOnce("u_mig").single()
        assertEquals("تسک نسخه ۵", task.title)
        assertFalse(task.reminderDisabledByUser)

        val rem = upgraded.reminderDao().getAllRemindersOnce("u_mig").single()
        assertEquals("یادآور نسخه ۵", rem.title)
        assertFalse(rem.isTestReminder)
        assertEquals("", rem.operationKey)
        assertEquals("SCHEDULED", rem.schedulingState)
        assertNull(rem.lastScheduledAtUtc)
        assertEquals("", rem.lastScheduleError)

        val note = upgraded.noteDao().getAllNotesIncludingDeletedOnce("u_mig").single()
        assertEquals("یادداشت نسخه ۵", note.title)

        // Verify pending_assistant_actions works post-migration
        val paDao = upgraded.pendingAssistantActionDao()
        paDao.upsertAction(
            PendingAssistantActionEntity(
                actionId = "act_post_mig",
                ownerId = "u_mig",
                actionType = "CREATE_REMINDER",
                originalUserMessage = "یادم بنداز دارو",
                title = "دارو",
                createdAtUtc = 10_000L,
                expiresAtUtc = 20_000L,
                executionStatus = "NEEDS_MORE_INFO"
            )
        )
        assertNotNull(paDao.getLatestActiveForOwner("u_mig", 15_000L))
        paDao.updateStatus("act_post_mig", "u_mig", "CONFIRMED")
        assertNull(paDao.getLatestActiveForOwner("u_mig", 15_000L))
        assertEquals("CONFIRMED", paDao.getRecentActionsForOwner("u_mig").single().executionStatus)

        upgraded.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun `full chain v1 to v6 migration completes with zero data loss`(): Unit = runBlocking {
        val dbName = "phase4_mig_v1_to_v6_${System.currentTimeMillis()}.db"
        val helper = object : SQLiteOpenHelper(context, dbName, null, 1) {
            override fun onCreate(sqDb: SQLiteDatabase) {
                sqDb.execSQL("CREATE TABLE tasks (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, description TEXT NOT NULL, listType TEXT NOT NULL, priority TEXT NOT NULL, status TEXT NOT NULL, scheduledAtUtc INTEGER, deadlineUtc INTEGER, estimatedMinutes INTEGER, isFixedEvent INTEGER NOT NULL, category TEXT NOT NULL, tagsCsv TEXT NOT NULL, parentTaskId INTEGER, dependsOnTaskId INTEGER, recurrenceRule TEXT NOT NULL, nextStepHint TEXT NOT NULL, energyRequired TEXT NOT NULL, createdAtUtc INTEGER NOT NULL, updatedAtUtc INTEGER NOT NULL, completedAtUtc INTEGER)")
                sqDb.execSQL("CREATE TABLE sub_steps (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, taskId INTEGER NOT NULL, title TEXT NOT NULL, isDone INTEGER NOT NULL, orderIndex INTEGER NOT NULL, FOREIGN KEY(taskId) REFERENCES tasks(id) ON DELETE CASCADE)")
                sqDb.execSQL("CREATE INDEX index_sub_steps_taskId ON sub_steps(taskId)")
                sqDb.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, content TEXT NOT NULL, category TEXT NOT NULL, tagsCsv TEXT NOT NULL, linkedTaskId INTEGER, summary TEXT NOT NULL, isPinned INTEGER NOT NULL, createdAtUtc INTEGER NOT NULL, updatedAtUtc INTEGER NOT NULL)")
                sqDb.execSQL("CREATE TABLE reminders (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, taskId INTEGER, title TEXT NOT NULL, message TEXT NOT NULL, triggerAtUtc INTEGER NOT NULL, repeatRule TEXT NOT NULL, isImportant INTEGER NOT NULL, snoozeCount INTEGER NOT NULL, isActive INTEGER NOT NULL, isFired INTEGER NOT NULL, createdAtUtc INTEGER NOT NULL)")
                sqDb.execSQL("CREATE TABLE daily_plan_slots (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, jalaliDateKey TEXT NOT NULL, taskId INTEGER, title TEXT NOT NULL, startMinuteOfDay INTEGER NOT NULL, durationMinutes INTEGER NOT NULL, slotType TEXT NOT NULL, isCompleted INTEGER NOT NULL, isAdaptiveRescheduled INTEGER NOT NULL, reasonFa TEXT NOT NULL)")
                sqDb.execSQL("CREATE TABLE memory_facts (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, factKey TEXT NOT NULL, content TEXT NOT NULL, sourceType TEXT NOT NULL, linkedEntityId INTEGER, createdAtUtc INTEGER NOT NULL, lastAccessedUtc INTEGER NOT NULL)")
                sqDb.execSQL("CREATE TABLE chat_messages (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, role TEXT NOT NULL, text TEXT NOT NULL, actionSummary TEXT NOT NULL, providerName TEXT NOT NULL, isOfflineFallback INTEGER NOT NULL, timestampUtc INTEGER NOT NULL)")
                sqDb.execSQL("CREATE TABLE activity_logs (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, actionType TEXT NOT NULL, title TEXT NOT NULL, entityId INTEGER, durationMinutes INTEGER NOT NULL, jalaliDateKey TEXT NOT NULL, timestampUtc INTEGER NOT NULL)")
                sqDb.execSQL("CREATE TABLE ai_usage_logs (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, providerId TEXT NOT NULL, modelId TEXT NOT NULL, inputChars INTEGER NOT NULL, outputChars INTEGER NOT NULL, latencyMs INTEGER NOT NULL, success INTEGER NOT NULL, errorSummary TEXT NOT NULL, timestampUtc INTEGER NOT NULL)")

                sqDb.execSQL("INSERT INTO tasks (title, description, listType, priority, status, isFixedEvent, category, tagsCsv, recurrenceRule, nextStepHint, energyRequired, createdAtUtc, updatedAtUtc) VALUES ('تسک قدیمی ۱', '', 'PRIMARY_FOCUS', 'HIGH', 'TODO', 0, 'عمومی', '', 'NONE', '', 'MEDIUM', 1001, 1001)")
                sqDb.execSQL("INSERT INTO reminders (taskId, title, message, triggerAtUtc, repeatRule, isImportant, snoozeCount, isActive, isFired, createdAtUtc) VALUES (1, 'یادآور قدیمی ۱', 'متن', 5555555555, 'DAILY', 1, 0, 1, 0, 1001)")
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        helper.writableDatabase.close()

        val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(
                AppDatabase.MIGRATION_1_2,
                AppDatabase.MIGRATION_2_3,
                AppDatabase.MIGRATION_3_4,
                AppDatabase.MIGRATION_4_5,
                AppDatabase.MIGRATION_5_6
            )
            .allowMainThreadQueries()
            .build()

        val tasks = upgraded.taskDao().getActiveTasksOnce("")
        val rems = upgraded.reminderDao().getAllRemindersOnce("")
        assertEquals(1, tasks.size)
        assertFalse(tasks.single().reminderDisabledByUser)
        assertEquals(1, rems.size)
        assertFalse(rems.single().isTestReminder)
        assertEquals("SCHEDULED", rems.single().schedulingState)

        upgraded.close()
        context.deleteDatabase(dbName)
    }
}
