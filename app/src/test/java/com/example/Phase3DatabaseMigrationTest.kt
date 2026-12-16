package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.db.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase3DatabaseMigrationTest {

    private lateinit var context: Context

    @org.junit.Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `migration from schema v1 through v5 preserves all data`(): Unit = runBlocking {
        val dbName = "phase3_mig_v1_to_v5_${System.currentTimeMillis()}.db"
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

                sqDb.execSQL("INSERT INTO tasks (title, description, listType, priority, status, isFixedEvent, category, tagsCsv, recurrenceRule, nextStepHint, energyRequired, createdAtUtc, updatedAtUtc) VALUES ('تسک نسخه ۱', 'توضیح', 'PRIMARY_FOCUS', 'HIGH', 'TODO', 0, 'عمومی', '', 'NONE', '', 'MEDIUM', 1001, 1001)")
                sqDb.execSQL("INSERT INTO sub_steps (taskId, title, isDone, orderIndex) VALUES (1, 'زیرمرحله نسخه ۱', 0, 0)")
                sqDb.execSQL("INSERT INTO notes (title, content, category, tagsCsv, summary, isPinned, createdAtUtc, updatedAtUtc) VALUES ('یادداشت نسخه ۱', 'متن کامل', 'ایده', '', '', 0, 1001, 1001)")
                sqDb.execSQL("INSERT INTO reminders (taskId, title, message, triggerAtUtc, repeatRule, isImportant, snoozeCount, isActive, isFired, createdAtUtc) VALUES (1, 'یادآور نسخه ۱', 'متن', 5555555555, 'DAILY', 1, 0, 1, 0, 1001)")
                sqDb.execSQL("INSERT INTO daily_plan_slots (jalaliDateKey, taskId, title, startMinuteOfDay, durationMinutes, slotType, isCompleted, isAdaptiveRescheduled, reasonFa) VALUES ('1405-09-24', 1, 'اسلات نسخه ۱', 600, 30, 'TASK', 0, 0, '')")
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
        val notes = upgraded.noteDao().getAllNotesIncludingDeletedOnce("")
        val rems = upgraded.reminderDao().getAllRemindersOnce("")
        val steps = upgraded.taskDao().getSubStepsForOwnerOnce(1L, "")
        val slots = upgraded.dailyPlanDao().getPlanForDateOnce("", "1405-09-24")
        assertEquals(1, tasks.size)
        assertEquals(1L, tasks.first().id)
        assertEquals("تسک نسخه ۱", tasks.first().title)
        assertEquals("task_1", tasks.first().legacyRemoteDocId)
        assertEquals(1, notes.size)
        assertEquals("note_1", notes.first().legacyRemoteDocId)
        assertEquals(1, rems.size)
        assertEquals(5555555555L, rems.first().baseTriggerAtUtc)
        assertEquals(1, steps.size)
        assertEquals(1, slots.size)
        upgraded.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun `migration v4 to v5 preserves PENDING_UPSERT remotePresenceUnknown flags and deduplicates duplicate syncId losslessly`(): Unit = runBlocking {
        val dbName = "phase3_mig_v4_to_v5_${System.currentTimeMillis()}.db"
        val helper = object : SQLiteOpenHelper(context, dbName, null, 4) {
            override fun onCreate(sqDb: SQLiteDatabase) {
                sqDb.execSQL("CREATE TABLE custom_task_lists (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, ownerId TEXT NOT NULL DEFAULT '', listKey TEXT NOT NULL, title TEXT NOT NULL, subtitle TEXT NOT NULL, colorHex INTEGER NOT NULL, sortOrder INTEGER NOT NULL, isDefault INTEGER NOT NULL)")
                sqDb.execSQL("CREATE UNIQUE INDEX index_custom_task_lists_ownerId_listKey ON custom_task_lists(ownerId, listKey)")
                sqDb.execSQL("CREATE TABLE task_categories (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, ownerId TEXT NOT NULL DEFAULT '', name TEXT NOT NULL, colorHex INTEGER NOT NULL, sortOrder INTEGER NOT NULL)")
                sqDb.execSQL("CREATE UNIQUE INDEX index_task_categories_ownerId_name ON task_categories(ownerId, name)")

                sqDb.execSQL("CREATE TABLE tasks (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, description TEXT NOT NULL, listType TEXT NOT NULL, priority TEXT NOT NULL, status TEXT NOT NULL, scheduledAtUtc INTEGER, deadlineUtc INTEGER, estimatedMinutes INTEGER, isFixedEvent INTEGER NOT NULL, category TEXT NOT NULL, tagsCsv TEXT NOT NULL, parentTaskId INTEGER, dependsOnTaskId INTEGER, recurrenceRule TEXT NOT NULL, recurrenceInterval INTEGER NOT NULL DEFAULT 1, scheduledTimeZoneId TEXT NOT NULL DEFAULT '', nextStepHint TEXT NOT NULL, energyRequired TEXT NOT NULL, createdAtUtc INTEGER NOT NULL, updatedAtUtc INTEGER NOT NULL, completedAtUtc INTEGER, ownerId TEXT NOT NULL DEFAULT '', syncId TEXT NOT NULL DEFAULT '', syncState TEXT NOT NULL DEFAULT 'PENDING_UPSERT', syncRevision INTEGER NOT NULL DEFAULT 1, hasSyncedRemotely INTEGER NOT NULL DEFAULT 0, isDeleted INTEGER NOT NULL DEFAULT 0, deletedAtUtc INTEGER, generatedNextTaskId INTEGER)")
                sqDb.execSQL("CREATE INDEX index_tasks_ownerId_isDeleted ON tasks(ownerId, isDeleted)")
                sqDb.execSQL("CREATE INDEX index_tasks_ownerId_syncId ON tasks(ownerId, syncId)")

                sqDb.execSQL("CREATE TABLE sub_steps (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, ownerId TEXT NOT NULL DEFAULT '', taskId INTEGER NOT NULL, title TEXT NOT NULL, isDone INTEGER NOT NULL, orderIndex INTEGER NOT NULL, FOREIGN KEY(taskId) REFERENCES tasks(id) ON DELETE CASCADE)")
                sqDb.execSQL("CREATE INDEX index_sub_steps_taskId ON sub_steps(taskId)")
                sqDb.execSQL("CREATE INDEX index_sub_steps_ownerId ON sub_steps(ownerId)")

                sqDb.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, content TEXT NOT NULL, category TEXT NOT NULL, tagsCsv TEXT NOT NULL, linkedTaskId INTEGER, summary TEXT NOT NULL, isPinned INTEGER NOT NULL, createdAtUtc INTEGER NOT NULL, updatedAtUtc INTEGER NOT NULL, ownerId TEXT NOT NULL DEFAULT '', syncId TEXT NOT NULL DEFAULT '', syncState TEXT NOT NULL DEFAULT 'PENDING_UPSERT', syncRevision INTEGER NOT NULL DEFAULT 1, hasSyncedRemotely INTEGER NOT NULL DEFAULT 0, isDeleted INTEGER NOT NULL DEFAULT 0, deletedAtUtc INTEGER)")
                sqDb.execSQL("CREATE INDEX index_notes_ownerId_isDeleted ON notes(ownerId, isDeleted)")
                sqDb.execSQL("CREATE INDEX index_notes_ownerId_syncId ON notes(ownerId, syncId)")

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

                // Two duplicate (ownerId, syncId) tasks to test lossless disambiguation + PENDING_UPSERT preservation
                sqDb.execSQL("INSERT INTO tasks (ownerId, syncId, syncState, hasSyncedRemotely, title, description, listType, priority, status, isFixedEvent, category, tagsCsv, recurrenceRule, nextStepHint, energyRequired, createdAtUtc, updatedAtUtc) VALUES ('u1', 'dup_sync', 'PENDING_UPSERT', 0, 'رکورد ۱', '', 'PRIMARY_FOCUS', 'HIGH', 'TODO', 0, 'عمومی', '', 'NONE', '', 'MEDIUM', 1000, 1000)")
                sqDb.execSQL("INSERT INTO tasks (ownerId, syncId, syncState, hasSyncedRemotely, title, description, listType, priority, status, isFixedEvent, category, tagsCsv, recurrenceRule, nextStepHint, energyRequired, createdAtUtc, updatedAtUtc) VALUES ('u1', 'dup_sync', 'SYNCED', 1, 'رکورد ۲', '', 'PRIMARY_FOCUS', 'HIGH', 'TODO', 0, 'عمومی', '', 'NONE', '', 'MEDIUM', 2000, 2000)")
                sqDb.execSQL("INSERT INTO notes (ownerId, syncId, syncState, hasSyncedRemotely, title, content, category, tagsCsv, summary, isPinned, createdAtUtc, updatedAtUtc) VALUES ('u1', 'legacy-note-5-3000', 'PENDING_UPSERT', 0, 'یادداشت آفلاین', 'محتوا', 'ایده', '', '', 0, 3000, 3000)")
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        helper.writableDatabase.close()

        val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()

        val allTasks = upgraded.taskDao().getAllTasksIncludingDeletedOnce("u1")
        assertEquals(2, allTasks.size) // zero loss!
        assertNotEquals(allTasks[0].syncId, allTasks[1].syncId)
        val firstTask = allTasks.first { it.title == "رکورد ۱" }
        val secondTask = allTasks.first { it.title == "رکورد ۲" }
        assertTrue(firstTask.remotePresenceUnknown)
        assertFalse(secondTask.remotePresenceUnknown)

        val offlineNote = upgraded.noteDao().getAllNotesIncludingDeletedOnce("u1").first()
        assertTrue(offlineNote.remotePresenceUnknown)
        assertTrue(offlineNote.legacyRemoteDocId.startsWith("note_"))

        // Verify notification_delivery_logs table works post-migration
        upgraded.notificationDeliveryLogDao().insertLog("u1", 99L, 123456789L)
        assertEquals(1, upgraded.notificationDeliveryLogDao().countDeliveredSince("u1", 100000L))
        upgraded.close()
        context.deleteDatabase(dbName)
    }
}
