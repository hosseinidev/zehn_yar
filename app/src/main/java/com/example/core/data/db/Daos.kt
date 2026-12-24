package com.example.core.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface CustomListDao {
    @Query("SELECT * FROM custom_task_lists WHERE ownerId = :ownerId ORDER BY sortOrder ASC, id ASC")
    fun observeAllLists(ownerId: String): Flow<List<CustomTaskListEntity>>

    @Query("SELECT * FROM custom_task_lists WHERE ownerId = :ownerId ORDER BY sortOrder ASC, id ASC")
    suspend fun getAllListsOnce(ownerId: String): List<CustomTaskListEntity>

    suspend fun getAllListsOnce(): List<CustomTaskListEntity> = getAllListsOnce("")

    @Query("SELECT * FROM custom_task_lists WHERE ownerId = :ownerId AND listKey = :listKey LIMIT 1")
    suspend fun getListByKey(ownerId: String, listKey: String): CustomTaskListEntity?

    @Query("SELECT * FROM custom_task_lists WHERE id = :id AND ownerId = :ownerId LIMIT 1")
    suspend fun getListByIdForOwner(id: Long, ownerId: String): CustomTaskListEntity?

    @Query("SELECT COUNT(*) FROM custom_task_lists WHERE ownerId = '' AND isDefault = 0")
    suspend fun countGuestCustomLists(): Int

    @Query("UPDATE custom_task_lists SET ownerId = :newOwnerId WHERE ownerId = '' AND isDefault = 0 AND listKey NOT IN (SELECT listKey FROM custom_task_lists WHERE ownerId = :newOwnerId)")
    suspend fun reassignNonConflictingGuestLists(newOwnerId: String)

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

    @Query("DELETE FROM custom_task_lists WHERE id = :id AND ownerId = :ownerId")
    suspend fun deleteListByIdForOwner(id: Long, ownerId: String)
}

@Dao
interface TaskCategoryDao {
    @Query("SELECT * FROM task_categories WHERE ownerId = :ownerId ORDER BY sortOrder ASC, id ASC")
    fun observeAllCategories(ownerId: String): Flow<List<TaskCategoryEntity>>

    @Query("SELECT * FROM task_categories WHERE ownerId = :ownerId ORDER BY sortOrder ASC, id ASC")
    suspend fun getAllCategoriesOnce(ownerId: String): List<TaskCategoryEntity>

    suspend fun getAllCategoriesOnce(): List<TaskCategoryEntity> = getAllCategoriesOnce("")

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

    @Query("DELETE FROM task_categories WHERE id = :id AND ownerId = :ownerId")
    suspend fun deleteCategoryByIdForOwner(id: Long, ownerId: String)

    @Query("UPDATE task_categories SET ownerId = :newOwnerId WHERE ownerId = '' AND name NOT IN (SELECT name FROM task_categories WHERE ownerId = :newOwnerId)")
    suspend fun reassignNonConflictingGuestCategories(newOwnerId: String)
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks WHERE ownerId = :ownerId AND isDeleted = 0 ORDER BY CASE WHEN status = 'DONE' THEN 1 ELSE 0 END ASC, CASE priority WHEN 'URGENT' THEN 4 WHEN 'HIGH' THEN 3 WHEN 'MEDIUM' THEN 2 ELSE 1 END DESC, COALESCE(scheduledAtUtc, deadlineUtc, 9999999999999) ASC")
    fun observeAllTasks(ownerId: String): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE ownerId = :ownerId AND isDeleted = 0 ORDER BY updatedAtUtc DESC")
    suspend fun getAllTasksOnce(ownerId: String): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE ownerId = :ownerId AND isDeleted = 0 AND status != 'DONE' ORDER BY CASE priority WHEN 'URGENT' THEN 4 WHEN 'HIGH' THEN 3 WHEN 'MEDIUM' THEN 2 ELSE 1 END DESC, COALESCE(scheduledAtUtc, deadlineUtc, 9999999999999) ASC")
    suspend fun getActiveTasksOnce(ownerId: String): List<TaskEntity>

    suspend fun getActiveTasksOnce(): List<TaskEntity> = getActiveTasksOnce("")

    @Query("SELECT * FROM tasks WHERE ownerId = :ownerId AND syncState != 'SYNCED'")
    suspend fun getPendingSyncTasks(ownerId: String): List<TaskEntity>

    @Query("SELECT COUNT(*) FROM tasks WHERE ownerId = :ownerId AND syncState != 'SYNCED'")
    suspend fun countPendingSyncTasks(ownerId: String): Int

    @Query("SELECT * FROM tasks WHERE ownerId = :ownerId")
    suspend fun getAllTasksIncludingDeletedOnce(ownerId: String): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id = :id AND isDeleted = 0 LIMIT 1")
    suspend fun getTaskById(id: Long): TaskEntity?

    @Query("SELECT * FROM tasks WHERE id = :id AND ownerId = :ownerId AND isDeleted = 0 LIMIT 1")
    suspend fun getTaskByIdForOwner(id: Long, ownerId: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE id = :id LIMIT 1")
    suspend fun getTaskByIdIncludingDeleted(id: Long): TaskEntity?

    @Query("SELECT * FROM tasks WHERE id = :id AND ownerId = :ownerId LIMIT 1")
    suspend fun getTaskByIdIncludingDeletedForOwner(id: Long, ownerId: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE ownerId = :ownerId AND syncId = :syncId LIMIT 1")
    suspend fun getTaskBySyncIdIncludingDeleted(ownerId: String, syncId: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE ownerId = :ownerId AND legacyRemoteDocId = :legacyDocId LIMIT 1")
    suspend fun getTaskByLegacyRemoteDocId(ownerId: String, legacyDocId: String): TaskEntity?

    @Query("SELECT COUNT(*) FROM tasks WHERE ownerId = '' AND isDeleted = 0")
    suspend fun countGuestTasks(): Int

    @Query("UPDATE tasks SET ownerId = :newOwnerId, syncState = 'PENDING_UPSERT', syncRevision = syncRevision + 1 WHERE ownerId = ''")
    suspend fun reassignGuestTasksToOwner(newOwnerId: String)

    @Query("UPDATE sub_steps SET ownerId = :newOwnerId WHERE ownerId = ''")
    suspend fun reassignGuestSubStepsToOwner(newOwnerId: String)

    @Query("SELECT * FROM tasks WHERE ownerId = :ownerId AND isDeleted = 0 AND (title LIKE '%' || :query || '%' OR description LIKE '%' || :query || '%' OR category LIKE '%' || :query || '%' OR tagsCsv LIKE '%' || :query || '%') ORDER BY updatedAtUtc DESC")
    suspend fun searchTasks(ownerId: String, query: String): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE ownerId = :ownerId AND isDeleted = 0 AND status != 'DONE' AND ((scheduledAtUtc IS NOT NULL AND scheduledAtUtc < :nowUtc) OR (deadlineUtc IS NOT NULL AND deadlineUtc < :nowUtc))")
    suspend fun getOverdueTasks(ownerId: String, nowUtc: Long): List<TaskEntity>

    @Query("UPDATE tasks SET listType = :newListKey, syncState = 'PENDING_UPSERT', syncRevision = syncRevision + 1, updatedAtUtc = :updatedAt WHERE ownerId = :ownerId AND listType = :oldListKey AND isDeleted = 0")
    suspend fun reassignTasksListKey(ownerId: String, oldListKey: String, newListKey: String, updatedAt: Long)

    @Query("UPDATE tasks SET category = :newCategory, syncState = 'PENDING_UPSERT', syncRevision = syncRevision + 1, updatedAtUtc = :updatedAt WHERE ownerId = :ownerId AND category = :oldCategory AND isDeleted = 0")
    suspend fun renameTasksCategory(ownerId: String, oldCategory: String, newCategory: String, updatedAt: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: TaskEntity): Long

    @Update
    suspend fun updateTask(task: TaskEntity)

    @Query("UPDATE tasks SET syncState = :syncState WHERE id = :id")
    suspend fun updateSyncState(id: Long, syncState: String)

    @Query("UPDATE tasks SET hasSyncedRemotely = 1, remotePresenceUnknown = 0 WHERE id = :id AND ownerId = :ownerId AND syncId = :syncId")
    suspend fun markTaskRemoteExists(id: Long, ownerId: String, syncId: String): Int

    @Query("UPDATE tasks SET syncState = 'SYNCED', hasSyncedRemotely = 1, remotePresenceUnknown = 0 WHERE id = :id AND ownerId = :ownerId AND syncId = :syncId AND syncRevision = :expectedRevision AND isDeleted = 0")
    suspend fun markTaskSyncedIfRevisionMatches(
        id: Long,
        ownerId: String,
        syncId: String,
        expectedRevision: Long
    ): Int

    @Query("DELETE FROM tasks WHERE id = :id AND ownerId = :ownerId AND syncRevision = :expectedRevision AND isDeleted = 1")
    suspend fun deleteTaskTombstoneIfRevisionMatches(
        id: Long,
        ownerId: String,
        expectedRevision: Long
    ): Int

    @Query("DELETE FROM tasks WHERE id = :id AND ownerId = :ownerId AND syncRevision = :expectedRevision AND isDeleted = 0")
    suspend fun deleteTaskIfRevisionMatches(
        id: Long,
        ownerId: String,
        expectedRevision: Long
    ): Int

    @Query("DELETE FROM tasks WHERE id = :id AND ownerId = :ownerId AND syncRevision = :expectedRevision AND syncState = 'SYNCED' AND isDeleted = 0")
    suspend fun deleteSyncedTaskIfRevisionMatches(
        id: Long,
        ownerId: String,
        expectedRevision: Long
    ): Int

    @Query("DELETE FROM tasks WHERE id = :id AND ownerId = :ownerId")
    suspend fun deleteTaskByIdForOwner(id: Long, ownerId: String)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteTaskById(id: Long)

    @Query("SELECT * FROM sub_steps WHERE ownerId = :ownerId AND taskId = :taskId ORDER BY orderIndex ASC, id ASC")
    fun observeSubSteps(ownerId: String, taskId: Long): Flow<List<SubStepEntity>>

    @Query("SELECT * FROM sub_steps WHERE ownerId = :ownerId ORDER BY taskId ASC, orderIndex ASC, id ASC")
    fun observeAllSubSteps(ownerId: String): Flow<List<SubStepEntity>>

    @Query("SELECT * FROM sub_steps WHERE taskId = :taskId ORDER BY orderIndex ASC")
    suspend fun getSubStepsOnce(taskId: Long): List<SubStepEntity>

    @Query("SELECT * FROM sub_steps WHERE taskId = :taskId AND ownerId = :ownerId ORDER BY orderIndex ASC, id ASC")
    suspend fun getSubStepsForOwnerOnce(taskId: Long, ownerId: String): List<SubStepEntity>

    @Query("SELECT * FROM sub_steps WHERE id = :id AND ownerId = :ownerId LIMIT 1")
    suspend fun getSubStepByIdForOwner(id: Long, ownerId: String): SubStepEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSubStep(step: SubStepEntity): Long

    @Update
    suspend fun updateSubStep(step: SubStepEntity)

    @Query("DELETE FROM sub_steps WHERE id = :id AND ownerId = :ownerId")
    suspend fun deleteSubStepByIdForOwner(id: Long, ownerId: String)

    @Query("DELETE FROM sub_steps WHERE id = :id")
    suspend fun deleteSubStepById(id: Long)

    @Query("DELETE FROM sub_steps WHERE taskId = :taskId AND ownerId = :ownerId")
    suspend fun deleteSubStepsForTaskForOwner(taskId: Long, ownerId: String)
}

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes WHERE ownerId = :ownerId AND isDeleted = 0 ORDER BY isPinned DESC, updatedAtUtc DESC")
    fun observeAllNotes(ownerId: String): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE ownerId = :ownerId AND isDeleted = 0 AND (title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%' OR tagsCsv LIKE '%' || :query || '%' OR category LIKE '%' || :query || '%') ORDER BY updatedAtUtc DESC")
    suspend fun searchNotes(ownerId: String, query: String): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE ownerId = :ownerId")
    suspend fun getAllNotesIncludingDeletedOnce(ownerId: String): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE ownerId = :ownerId AND syncState != 'SYNCED'")
    suspend fun getPendingSyncNotes(ownerId: String): List<NoteEntity>

    @Query("SELECT COUNT(*) FROM notes WHERE ownerId = :ownerId AND syncState != 'SYNCED'")
    suspend fun countPendingSyncNotes(ownerId: String): Int

    @Query("SELECT * FROM notes WHERE id = :id AND isDeleted = 0 LIMIT 1")
    suspend fun getNoteById(id: Long): NoteEntity?

    @Query("SELECT * FROM notes WHERE id = :id AND ownerId = :ownerId AND isDeleted = 0 LIMIT 1")
    suspend fun getNoteByIdForOwner(id: Long, ownerId: String): NoteEntity?

    @Query("SELECT * FROM notes WHERE ownerId = :ownerId AND syncId = :syncId LIMIT 1")
    suspend fun getNoteBySyncIdIncludingDeleted(ownerId: String, syncId: String): NoteEntity?

    @Query("SELECT * FROM notes WHERE ownerId = :ownerId AND legacyRemoteDocId = :legacyDocId LIMIT 1")
    suspend fun getNoteByLegacyRemoteDocId(ownerId: String, legacyDocId: String): NoteEntity?

    @Query("SELECT COUNT(*) FROM notes WHERE ownerId = '' AND isDeleted = 0")
    suspend fun countGuestNotes(): Int

    @Query("UPDATE notes SET ownerId = :newOwnerId, syncState = 'PENDING_UPSERT', syncRevision = syncRevision + 1 WHERE ownerId = ''")
    suspend fun reassignGuestNotesToOwner(newOwnerId: String)

    @Query("UPDATE notes SET summary = :summary, syncState = 'PENDING_UPSERT', syncRevision = syncRevision + 1, updatedAtUtc = :newUpdatedAt WHERE id = :id AND ownerId = :ownerId AND isDeleted = 0 AND updatedAtUtc = :expectedUpdatedAt")
    suspend fun updateSummaryIfUnchanged(
        id: Long,
        ownerId: String,
        summary: String,
        expectedUpdatedAt: Long,
        newUpdatedAt: Long
    ): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNote(note: NoteEntity): Long

    @Update
    suspend fun updateNote(note: NoteEntity)

    @Query("UPDATE notes SET syncState = :syncState WHERE id = :id")
    suspend fun updateSyncState(id: Long, syncState: String)

    @Query("UPDATE notes SET hasSyncedRemotely = 1, remotePresenceUnknown = 0 WHERE id = :id AND ownerId = :ownerId AND syncId = :syncId")
    suspend fun markNoteRemoteExists(id: Long, ownerId: String, syncId: String): Int

    @Query("UPDATE notes SET syncState = 'SYNCED', hasSyncedRemotely = 1, remotePresenceUnknown = 0 WHERE id = :id AND ownerId = :ownerId AND syncId = :syncId AND syncRevision = :expectedRevision AND isDeleted = 0")
    suspend fun markNoteSyncedIfRevisionMatches(
        id: Long,
        ownerId: String,
        syncId: String,
        expectedRevision: Long
    ): Int

    @Query("DELETE FROM notes WHERE id = :id AND ownerId = :ownerId AND syncRevision = :expectedRevision AND isDeleted = 1")
    suspend fun deleteNoteTombstoneIfRevisionMatches(
        id: Long,
        ownerId: String,
        expectedRevision: Long
    ): Int

    @Query("DELETE FROM notes WHERE id = :id AND ownerId = :ownerId AND syncRevision = :expectedRevision AND isDeleted = 0")
    suspend fun deleteNoteIfRevisionMatches(
        id: Long,
        ownerId: String,
        expectedRevision: Long
    ): Int

    @Query("DELETE FROM notes WHERE id = :id AND ownerId = :ownerId AND syncRevision = :expectedRevision AND syncState = 'SYNCED' AND isDeleted = 0")
    suspend fun deleteSyncedNoteIfRevisionMatches(
        id: Long,
        ownerId: String,
        expectedRevision: Long
    ): Int

    @Query("DELETE FROM notes WHERE id = :id AND ownerId = :ownerId")
    suspend fun deleteNoteByIdForOwner(id: Long, ownerId: String)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteNoteById(id: Long)

    @Query("UPDATE notes SET linkedTaskId = NULL WHERE linkedTaskId = :taskId AND ownerId = :ownerId")
    suspend fun clearLinkedTaskIdForOwner(taskId: Long, ownerId: String)
}

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders WHERE ownerId = :ownerId ORDER BY isActive DESC, isImportant DESC, CASE priority WHEN 'URGENT' THEN 4 WHEN 'HIGH' THEN 3 WHEN 'MEDIUM' THEN 2 ELSE 1 END DESC, triggerAtUtc ASC")
    fun observeAllReminders(ownerId: String): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE ownerId = :ownerId")
    suspend fun getAllRemindersOnce(ownerId: String): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE ownerId = :ownerId AND isActive = 1 AND isFired = 0 ORDER BY triggerAtUtc ASC")
    suspend fun getPendingActiveReminders(ownerId: String): List<ReminderEntity>

    suspend fun getPendingActiveReminders(): List<ReminderEntity> = getPendingActiveReminders("")

    @Query("SELECT * FROM reminders WHERE ownerId != :activeOwnerId AND isActive = 1")
    suspend fun getActiveRemindersForOtherOwners(activeOwnerId: String): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE ownerId != :activeOwnerId")
    suspend fun getAllRemindersForOtherOwners(activeOwnerId: String): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE taskId = :taskId ORDER BY triggerAtUtc ASC")
    suspend fun getRemindersForTask(taskId: Long): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE taskId = :taskId AND ownerId = :ownerId ORDER BY triggerAtUtc ASC")
    suspend fun getRemindersForTaskForOwner(taskId: Long, ownerId: String): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE id = :id LIMIT 1")
    suspend fun getReminderById(id: Long): ReminderEntity?

    @Query("SELECT * FROM reminders WHERE id = :id AND ownerId = :ownerId LIMIT 1")
    suspend fun getReminderByIdForOwner(id: Long, ownerId: String): ReminderEntity?

    @Query("SELECT COUNT(*) FROM reminders WHERE ownerId = '' AND isTestReminder = 0")
    suspend fun countGuestStandaloneReminders(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReminder(reminder: ReminderEntity): Long

    @Update
    suspend fun updateReminder(reminder: ReminderEntity)

    @Query("DELETE FROM reminders WHERE id = :id AND ownerId = :ownerId")
    suspend fun deleteReminderByIdForOwner(id: Long, ownerId: String)

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun deleteReminderById(id: Long)

    @Query("DELETE FROM reminders WHERE taskId = :taskId AND ownerId = :ownerId")
    suspend fun deleteRemindersForTaskForOwner(taskId: Long, ownerId: String)

    @Query("DELETE FROM reminders WHERE taskId = :taskId")
    suspend fun deleteRemindersForTask(taskId: Long)

    @Query("UPDATE reminders SET ownerId = :newOwnerId WHERE ownerId = ''")
    suspend fun reassignGuestRemindersToOwner(newOwnerId: String)

    @Query("SELECT * FROM reminders WHERE ownerId = :ownerId AND operationKey = :operationKey AND :operationKey != '' LIMIT 1")
    suspend fun getByOperationKey(ownerId: String, operationKey: String): ReminderEntity?

    @Query("SELECT * FROM reminders WHERE ownerId = :ownerId AND isTestReminder = 1 ORDER BY createdAtUtc DESC")
    fun observeTestReminders(ownerId: String): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE ownerId = :ownerId AND isTestReminder = 1 ORDER BY createdAtUtc DESC")
    suspend fun getTestReminders(ownerId: String): List<ReminderEntity>

    @Query("DELETE FROM reminders WHERE ownerId = :ownerId AND isTestReminder = 1")
    suspend fun deleteTestReminders(ownerId: String)

    @Query("SELECT * FROM reminders WHERE ownerId = :ownerId AND isActive = 1 AND isFired = 0 AND isTestReminder = 0 AND triggerAtUtc >= :nowUtc ORDER BY triggerAtUtc ASC LIMIT 1")
    suspend fun getNextUpcomingUserReminder(ownerId: String, nowUtc: Long): ReminderEntity?

    @Query("SELECT COUNT(*) FROM reminders WHERE ownerId = :ownerId AND isActive = 1 AND isFired = 0 AND isTestReminder = 0")
    suspend fun countActiveUserReminders(ownerId: String): Int

    @Query("SELECT COUNT(*) FROM reminders WHERE ownerId = :ownerId AND isActive = 1 AND isFired = 0 AND isTestReminder = 0 AND schedulingState = 'FAILED'")
    suspend fun countFailedActiveReminders(ownerId: String): Int

    @Query("SELECT * FROM reminders WHERE ownerId = :ownerId AND isActive = 1 AND isFired = 0 AND isTestReminder = 0 AND triggerAtUtc >= :sinceUtc AND triggerAtUtc <= :untilUtc ORDER BY triggerAtUtc ASC")
    suspend fun getRecentActiveUnfiredReminders(ownerId: String, sinceUtc: Long, untilUtc: Long): List<ReminderEntity>

    @Query("UPDATE reminders SET schedulingState = :state, lastScheduledAtUtc = :scheduledAtUtc, lastScheduleError = :error WHERE id = :id AND ownerId = :ownerId")
    suspend fun updateSchedulingStatus(id: Long, ownerId: String, state: String, scheduledAtUtc: Long?, error: String)
}

@Dao
interface DailyPlanDao {
    @Query("SELECT * FROM daily_plan_slots WHERE ownerId = :ownerId AND jalaliDateKey = :dateKey ORDER BY startMinuteOfDay ASC")
    fun observePlanForDate(ownerId: String, dateKey: String): Flow<List<DailyPlanSlotEntity>>

    @Query("SELECT * FROM daily_plan_slots WHERE ownerId = :ownerId AND jalaliDateKey = :dateKey ORDER BY startMinuteOfDay ASC")
    suspend fun getPlanForDateOnce(ownerId: String, dateKey: String): List<DailyPlanSlotEntity>

    @Query("SELECT * FROM daily_plan_slots WHERE id = :id AND ownerId = :ownerId LIMIT 1")
    suspend fun getSlotByIdForOwner(id: Long, ownerId: String): DailyPlanSlotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSlots(slots: List<DailyPlanSlotEntity>)

    @Update
    suspend fun updateSlot(slot: DailyPlanSlotEntity)

    @Query("DELETE FROM daily_plan_slots WHERE ownerId = :ownerId AND jalaliDateKey = :dateKey")
    suspend fun clearPlanForDate(ownerId: String, dateKey: String)
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memory_facts WHERE ownerId = :ownerId ORDER BY lastAccessedUtc DESC LIMIT 50")
    fun observeRecentFacts(ownerId: String): Flow<List<MemoryFactEntity>>

    @Query("SELECT * FROM memory_facts WHERE ownerId = :ownerId AND (factKey LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%') ORDER BY lastAccessedUtc DESC LIMIT 15")
    suspend fun searchFacts(ownerId: String, query: String): List<MemoryFactEntity>

    @Query("SELECT * FROM memory_facts WHERE ownerId = :ownerId ORDER BY lastAccessedUtc DESC LIMIT 20")
    suspend fun getTopFactsOnce(ownerId: String): List<MemoryFactEntity>

    @Query("SELECT * FROM memory_facts WHERE ownerId = :ownerId AND sourceType = :sourceType AND linkedEntityId = :linkedEntityId LIMIT 1")
    suspend fun findBySourceAndEntity(ownerId: String, sourceType: String, linkedEntityId: Long): MemoryFactEntity?

    @Query("SELECT * FROM memory_facts WHERE ownerId = :ownerId AND sourceType = :sourceType AND LOWER(TRIM(factKey)) = LOWER(TRIM(:factKey)) LIMIT 1")
    suspend fun findByKeyAndSource(ownerId: String, factKey: String, sourceType: String): MemoryFactEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFact(fact: MemoryFactEntity): Long

    @Update
    suspend fun updateFact(fact: MemoryFactEntity)

    @Query("DELETE FROM memory_facts WHERE id = :id AND ownerId = :ownerId")
    suspend fun deleteFactById(id: Long, ownerId: String)

    @Query("DELETE FROM memory_facts WHERE ownerId = :ownerId AND sourceType = :sourceType AND linkedEntityId = :linkedEntityId")
    suspend fun deleteBySourceAndEntity(ownerId: String, sourceType: String, linkedEntityId: Long)

    @Query("DELETE FROM memory_facts WHERE ownerId = :ownerId AND sourceType = :sourceType")
    suspend fun deleteBySourceType(ownerId: String, sourceType: String)

    @Query("DELETE FROM memory_facts WHERE ownerId = :ownerId")
    suspend fun clearAllFacts(ownerId: String)

    @Query("UPDATE memory_facts SET ownerId = :newOwnerId WHERE ownerId = ''")
    suspend fun reassignGuestFactsToOwner(newOwnerId: String)
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_messages WHERE ownerId = :ownerId ORDER BY timestampUtc ASC, id ASC")
    fun observeMessages(ownerId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE ownerId = :ownerId ORDER BY timestampUtc DESC, id DESC LIMIT :limit")
    suspend fun getRecentMessagesDesc(ownerId: String, limit: Int = 12): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query("DELETE FROM chat_messages WHERE ownerId = :ownerId")
    suspend fun clearHistory(ownerId: String)
}

@Dao
interface TrackingDao {
    @Query("SELECT * FROM activity_logs WHERE ownerId = :ownerId ORDER BY timestampUtc DESC LIMIT 100")
    fun observeRecentLogs(ownerId: String): Flow<List<ActivityLogEntity>>

    @Query("SELECT * FROM activity_logs WHERE ownerId = :ownerId AND jalaliDateKey = :dateKey ORDER BY timestampUtc DESC")
    suspend fun getLogsForDate(ownerId: String, dateKey: String): List<ActivityLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertActivity(log: ActivityLogEntity): Long

    @Query("SELECT * FROM ai_usage_logs WHERE ownerId = :ownerId ORDER BY timestampUtc DESC LIMIT 40")
    fun observeAiUsageLogs(ownerId: String): Flow<List<AiUsageLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAiUsage(log: AiUsageLogEntity): Long

    @Query("DELETE FROM activity_logs WHERE ownerId = :ownerId")
    suspend fun clearActivityLogs(ownerId: String)

    @Query("DELETE FROM ai_usage_logs WHERE ownerId = :ownerId")
    suspend fun clearAiUsageLogs(ownerId: String)

    @Query("UPDATE activity_logs SET ownerId = :newOwnerId WHERE ownerId = ''")
    suspend fun reassignGuestActivityToOwner(newOwnerId: String)

    @Query("SELECT COALESCE(SUM(durationMinutes), 0) FROM activity_logs WHERE ownerId = :ownerId AND actionType = 'FOCUS_MINUTES'")
    fun observeTotalFocusMinutes(ownerId: String): Flow<Int>

    @Query("SELECT COALESCE(SUM(durationMinutes), 0) FROM activity_logs WHERE ownerId = :ownerId AND actionType = 'FOCUS_MINUTES'")
    suspend fun getTotalFocusMinutesOnce(ownerId: String): Int

    @Query("SELECT COUNT(*) FROM activity_logs WHERE ownerId = :ownerId AND actionType = :actionType AND entityId = :entityId")
    suspend fun countActivityForEntity(ownerId: String, actionType: String, entityId: Long): Int

    @Query("DELETE FROM activity_logs WHERE ownerId = :ownerId AND actionType = :actionType AND entityId = :entityId")
    suspend fun deleteActivityForEntity(ownerId: String, actionType: String, entityId: Long)
}

@Dao
interface NotificationDeliveryLogDao {
    @Query("SELECT COUNT(*) FROM notification_delivery_logs WHERE ownerId = :ownerId AND deliveredAtUtc >= :sinceUtc")
    suspend fun countDeliveredSince(ownerId: String, sinceUtc: Long): Int

    @Query("INSERT INTO notification_delivery_logs (ownerId, reminderId, deliveredAtUtc) VALUES (:ownerId, :reminderId, :deliveredAtUtc)")
    suspend fun insertLog(ownerId: String, reminderId: Long, deliveredAtUtc: Long)

    @Query("DELETE FROM notification_delivery_logs WHERE deliveredAtUtc < :beforeUtc")
    suspend fun pruneOlderThan(beforeUtc: Long)

    @Query("DELETE FROM notification_delivery_logs WHERE ownerId = :ownerId")
    suspend fun clearForOwner(ownerId: String)
}

@Dao
interface PendingAssistantActionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAction(action: PendingAssistantActionEntity)

    @Query(
        """
        SELECT * FROM pending_assistant_actions
        WHERE ownerId = :ownerId
          AND conversationId = :conversationId
          AND executionStatus IN ('NEEDS_MORE_INFO', 'AWAITING_CONFIRMATION')
          AND expiresAtUtc > :nowUtc
        ORDER BY createdAtUtc DESC
        LIMIT 1
        """
    )
    suspend fun getLatestActiveForOwner(
        ownerId: String,
        nowUtc: Long,
        conversationId: String = "default"
    ): PendingAssistantActionEntity?

    @Query("SELECT * FROM pending_assistant_actions WHERE ownerId = :ownerId ORDER BY createdAtUtc DESC LIMIT 10")
    suspend fun getRecentActionsForOwner(ownerId: String): List<PendingAssistantActionEntity>

    @Query("SELECT * FROM pending_assistant_actions WHERE actionId = :actionId AND ownerId = :ownerId LIMIT 1")
    suspend fun getActionByIdForOwner(actionId: String, ownerId: String): PendingAssistantActionEntity?

    @Query("UPDATE pending_assistant_actions SET executionStatus = :status WHERE actionId = :actionId AND ownerId = :ownerId")
    suspend fun updateStatus(actionId: String, ownerId: String, status: String)

    @Query(
        """
        UPDATE pending_assistant_actions
        SET executionStatus = 'EXPIRED'
        WHERE expiresAtUtc <= :nowUtc
          AND executionStatus IN ('NEEDS_MORE_INFO', 'AWAITING_CONFIRMATION')
        """
    )
    suspend fun expireBefore(nowUtc: Long)

    @Query(
        """
        UPDATE pending_assistant_actions
        SET executionStatus = 'CANCELLED'
        WHERE ownerId = :ownerId
          AND executionStatus IN ('NEEDS_MORE_INFO', 'AWAITING_CONFIRMATION')
        """
    )
    suspend fun cancelActiveForOwner(ownerId: String)

    @Query("DELETE FROM pending_assistant_actions WHERE ownerId = :ownerId")
    suspend fun clearForOwner(ownerId: String)
}
