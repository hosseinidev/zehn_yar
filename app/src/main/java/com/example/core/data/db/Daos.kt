package com.example.core.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface CustomListDao {
    @Query("SELECT * FROM custom_task_lists ORDER BY sortOrder ASC, id ASC")
    fun observeAllLists(): Flow<List<CustomTaskListEntity>>

    @Query("SELECT * FROM custom_task_lists ORDER BY sortOrder ASC, id ASC")
    suspend fun getAllListsOnce(): List<CustomTaskListEntity>

    @Query("SELECT * FROM custom_task_lists WHERE listKey = :listKey LIMIT 1")
    suspend fun getListByKey(listKey: String): CustomTaskListEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertList(list: CustomTaskListEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLists(lists: List<CustomTaskListEntity>)

    @Update
    suspend fun updateList(list: CustomTaskListEntity)

    @Update
    suspend fun updateLists(lists: List<CustomTaskListEntity>)

    @Query("DELETE FROM custom_task_lists WHERE id = :id")
    suspend fun deleteListById(id: Long)
}

@Dao
interface TaskCategoryDao {
    @Query("SELECT * FROM task_categories ORDER BY sortOrder ASC, id ASC")
    fun observeAllCategories(): Flow<List<TaskCategoryEntity>>

    @Query("SELECT * FROM task_categories ORDER BY sortOrder ASC, id ASC")
    suspend fun getAllCategoriesOnce(): List<TaskCategoryEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCategory(category: TaskCategoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCategories(categories: List<TaskCategoryEntity>)

    @Update
    suspend fun updateCategory(category: TaskCategoryEntity)

    @Update
    suspend fun updateCategories(categories: List<TaskCategoryEntity>)

    @Query("DELETE FROM task_categories WHERE id = :id")
    suspend fun deleteCategoryById(id: Long)
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks ORDER BY CASE WHEN status = 'DONE' THEN 1 ELSE 0 END ASC, CASE priority WHEN 'URGENT' THEN 4 WHEN 'HIGH' THEN 3 WHEN 'MEDIUM' THEN 2 ELSE 1 END DESC, COALESCE(scheduledAtUtc, deadlineUtc, 9999999999999) ASC")
    fun observeAllTasks(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE status != 'DONE' ORDER BY CASE priority WHEN 'URGENT' THEN 4 WHEN 'HIGH' THEN 3 WHEN 'MEDIUM' THEN 2 ELSE 1 END DESC, COALESCE(scheduledAtUtc, deadlineUtc, 9999999999999) ASC")
    suspend fun getActiveTasksOnce(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id = :id LIMIT 1")
    suspend fun getTaskById(id: Long): TaskEntity?

    @Query("SELECT * FROM tasks WHERE title LIKE '%' || :query || '%' OR description LIKE '%' || :query || '%' OR category LIKE '%' || :query || '%' OR tagsCsv LIKE '%' || :query || '%' ORDER BY updatedAtUtc DESC")
    suspend fun searchTasks(query: String): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE status != 'DONE' AND ((scheduledAtUtc IS NOT NULL AND scheduledAtUtc < :nowUtc) OR (deadlineUtc IS NOT NULL AND deadlineUtc < :nowUtc))")
    suspend fun getOverdueTasks(nowUtc: Long): List<TaskEntity>

    @Query("UPDATE tasks SET listType = :newListKey WHERE listType = :oldListKey")
    suspend fun reassignTasksListKey(oldListKey: String, newListKey: String)

    @Query("UPDATE tasks SET category = :newCategory WHERE category = :oldCategory")
    suspend fun renameTasksCategory(oldCategory: String, newCategory: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: TaskEntity): Long

    @Update
    suspend fun updateTask(task: TaskEntity)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteTaskById(id: Long)

    @Query("SELECT * FROM sub_steps WHERE taskId = :taskId ORDER BY orderIndex ASC, id ASC")
    fun observeSubSteps(taskId: Long): Flow<List<SubStepEntity>>

    @Query("SELECT * FROM sub_steps ORDER BY taskId ASC, orderIndex ASC, id ASC")
    fun observeAllSubSteps(): Flow<List<SubStepEntity>>

    @Query("SELECT * FROM sub_steps WHERE taskId = :taskId ORDER BY orderIndex ASC")
    suspend fun getSubStepsOnce(taskId: Long): List<SubStepEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSubStep(step: SubStepEntity): Long

    @Update
    suspend fun updateSubStep(step: SubStepEntity)

    @Query("DELETE FROM sub_steps WHERE id = :id")
    suspend fun deleteSubStepById(id: Long)
}

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes ORDER BY isPinned DESC, updatedAtUtc DESC")
    fun observeAllNotes(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%' OR tagsCsv LIKE '%' || :query || '%' OR category LIKE '%' || :query || '%' ORDER BY updatedAtUtc DESC")
    suspend fun searchNotes(query: String): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE id = :id LIMIT 1")
    suspend fun getNoteById(id: Long): NoteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNote(note: NoteEntity): Long

    @Update
    suspend fun updateNote(note: NoteEntity)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteNoteById(id: Long)
}

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders ORDER BY isActive DESC, isImportant DESC, CASE priority WHEN 'URGENT' THEN 4 WHEN 'HIGH' THEN 3 WHEN 'MEDIUM' THEN 2 ELSE 1 END DESC, triggerAtUtc ASC")
    fun observeAllReminders(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE isActive = 1 AND isFired = 0 ORDER BY triggerAtUtc ASC")
    suspend fun getPendingActiveReminders(): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE taskId = :taskId ORDER BY triggerAtUtc ASC")
    suspend fun getRemindersForTask(taskId: Long): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE id = :id LIMIT 1")
    suspend fun getReminderById(id: Long): ReminderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReminder(reminder: ReminderEntity): Long

    @Update
    suspend fun updateReminder(reminder: ReminderEntity)

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun deleteReminderById(id: Long)

    @Query("DELETE FROM reminders WHERE taskId = :taskId")
    suspend fun deleteRemindersForTask(taskId: Long)
}

@Dao
interface DailyPlanDao {
    @Query("SELECT * FROM daily_plan_slots WHERE jalaliDateKey = :dateKey ORDER BY startMinuteOfDay ASC")
    fun observePlanForDate(dateKey: String): Flow<List<DailyPlanSlotEntity>>

    @Query("SELECT * FROM daily_plan_slots WHERE jalaliDateKey = :dateKey ORDER BY startMinuteOfDay ASC")
    suspend fun getPlanForDateOnce(dateKey: String): List<DailyPlanSlotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSlots(slots: List<DailyPlanSlotEntity>)

    @Update
    suspend fun updateSlot(slot: DailyPlanSlotEntity)

    @Query("DELETE FROM daily_plan_slots WHERE jalaliDateKey = :dateKey")
    suspend fun clearPlanForDate(dateKey: String)
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memory_facts ORDER BY lastAccessedUtc DESC LIMIT 50")
    fun observeRecentFacts(): Flow<List<MemoryFactEntity>>

    @Query("SELECT * FROM memory_facts WHERE factKey LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%' ORDER BY lastAccessedUtc DESC LIMIT 15")
    suspend fun searchFacts(query: String): List<MemoryFactEntity>

    @Query("SELECT * FROM memory_facts ORDER BY lastAccessedUtc DESC LIMIT 20")
    suspend fun getTopFactsOnce(): List<MemoryFactEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFact(fact: MemoryFactEntity): Long

    @Query("DELETE FROM memory_facts WHERE id = :id")
    suspend fun deleteFactById(id: Long)

    @Query("DELETE FROM memory_facts")
    suspend fun clearAllFacts()
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_messages ORDER BY timestampUtc ASC, id ASC")
    fun observeMessages(): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages ORDER BY timestampUtc DESC, id DESC LIMIT :limit")
    suspend fun getRecentMessagesDesc(limit: Int = 12): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query("DELETE FROM chat_messages")
    suspend fun clearHistory()
}

@Dao
interface TrackingDao {
    @Query("SELECT * FROM activity_logs ORDER BY timestampUtc DESC LIMIT 100")
    fun observeRecentLogs(): Flow<List<ActivityLogEntity>>

    @Query("SELECT * FROM activity_logs WHERE jalaliDateKey = :dateKey ORDER BY timestampUtc DESC")
    suspend fun getLogsForDate(dateKey: String): List<ActivityLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertActivity(log: ActivityLogEntity): Long

    @Query("SELECT * FROM ai_usage_logs ORDER BY timestampUtc DESC LIMIT 40")
    fun observeAiUsageLogs(): Flow<List<AiUsageLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAiUsage(log: AiUsageLogEntity): Long

    @Query("DELETE FROM activity_logs")
    suspend fun clearActivityLogs()

    @Query("DELETE FROM ai_usage_logs")
    suspend fun clearAiUsageLogs()
}
