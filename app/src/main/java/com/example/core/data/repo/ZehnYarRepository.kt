package com.example.core.data.repo

import com.example.core.data.db.ActivityLogEntity
import com.example.core.data.db.AiUsageLogEntity
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.ChatMessageEntity
import com.example.core.data.db.DailyPlanSlotEntity
import com.example.core.data.db.MemoryFactEntity
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.SubStepEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.time.JalaliCalendar
import kotlinx.coroutines.flow.Flow

class ZehnYarRepository(
    private val db: AppDatabase,
    private val prefsRepo: UserPreferencesRepository
) {
    private val taskDao = db.taskDao()
    private val noteDao = db.noteDao()
    private val reminderDao = db.reminderDao()
    private val planDao = db.dailyPlanDao()
    private val memoryDao = db.memoryDao()
    private val chatDao = db.chatDao()
    private val trackingDao = db.trackingDao()

    val allTasks: Flow<List<TaskEntity>> = taskDao.observeAllTasks()
    val allSubSteps: Flow<List<SubStepEntity>> = taskDao.observeAllSubSteps()
    val allNotes: Flow<List<NoteEntity>> = noteDao.observeAllNotes()
    val allReminders: Flow<List<ReminderEntity>> = reminderDao.observeAllReminders()
    val recentMemoryFacts: Flow<List<MemoryFactEntity>> = memoryDao.observeRecentFacts()
    val chatMessages: Flow<List<ChatMessageEntity>> = chatDao.observeMessages()
    val recentActivityLogs: Flow<List<ActivityLogEntity>> = trackingDao.observeRecentLogs()
    val aiUsageLogs: Flow<List<AiUsageLogEntity>> = trackingDao.observeAiUsageLogs()

    fun observePlanForDate(dateKey: String): Flow<List<DailyPlanSlotEntity>> =
        planDao.observePlanForDate(dateKey)

    suspend fun getPlanForDateOnce(dateKey: String): List<DailyPlanSlotEntity> =
        planDao.getPlanForDateOnce(dateKey)

    suspend fun replacePlanForDate(dateKey: String, slots: List<DailyPlanSlotEntity>) {
        planDao.clearPlanForDate(dateKey)
        if (slots.isNotEmpty()) {
            planDao.insertSlots(slots)
        }
    }

    suspend fun togglePlanSlotCompleted(slot: DailyPlanSlotEntity) {
        val updated = slot.copy(isCompleted = !slot.isCompleted)
        planDao.updateSlot(updated)
        if (updated.isCompleted && updated.taskId != null) {
            completeTaskById(updated.taskId)
        }
    }

    suspend fun createTask(task: TaskEntity): Long {
        val now = System.currentTimeMillis()
        val id = taskDao.insertTask(task.copy(createdAtUtc = now, updatedAtUtc = now))
        val tz = prefsRepo.getSnapshot().timeZoneId
        val dateKey = JalaliCalendar.fromUtcMillis(now, tz).toKey()
        trackingDao.insertActivity(
            ActivityLogEntity(
                actionType = "TASK_CREATED",
                title = task.title,
                entityId = id,
                jalaliDateKey = dateKey,
                timestampUtc = now
            )
        )
        return id
    }

    suspend fun updateTask(task: TaskEntity) {
        taskDao.updateTask(task.copy(updatedAtUtc = System.currentTimeMillis()))
    }

    suspend fun completeTaskById(taskId: Long): TaskEntity? {
        val existing = taskDao.getTaskById(taskId) ?: return null
        val now = System.currentTimeMillis()
        val updated = existing.copy(
            status = TaskStatus.DONE.name,
            completedAtUtc = now,
            updatedAtUtc = now
        )
        taskDao.updateTask(updated)
        val tz = prefsRepo.getSnapshot().timeZoneId
        val dateKey = JalaliCalendar.fromUtcMillis(now, tz).toKey()
        trackingDao.insertActivity(
            ActivityLogEntity(
                actionType = "TASK_COMPLETED",
                title = existing.title,
                entityId = existing.id,
                durationMinutes = existing.estimatedMinutes ?: 15,
                jalaliDateKey = dateKey,
                timestampUtc = now
            )
        )
        // Handle recurring task next instance gently
        val rule = runCatching { RecurrenceRule.valueOf(existing.recurrenceRule) }
            .getOrDefault(RecurrenceRule.NONE)
        if (rule != RecurrenceRule.NONE) {
            val offsetDays = when (rule) {
                RecurrenceRule.DAILY -> 1
                RecurrenceRule.WEEKLY -> 7
                RecurrenceRule.MONTHLY -> 30
                RecurrenceRule.NONE -> 0
            }
            val nextSchedule = (existing.scheduledAtUtc ?: now) + offsetDays * 86_400_000L
            taskDao.insertTask(
                existing.copy(
                    id = 0,
                    status = TaskStatus.TODO.name,
                    scheduledAtUtc = nextSchedule,
                    completedAtUtc = null,
                    createdAtUtc = now,
                    updatedAtUtc = now
                )
            )
        }
        return updated
    }

    suspend fun toggleTaskDone(task: TaskEntity) {
        if (task.status == TaskStatus.DONE.name) {
            taskDao.updateTask(
                task.copy(
                    status = TaskStatus.TODO.name,
                    completedAtUtc = null,
                    updatedAtUtc = System.currentTimeMillis()
                )
            )
        } else {
            completeTaskById(task.id)
        }
    }

    suspend fun deleteTaskById(taskId: Long) {
        taskDao.deleteTaskById(taskId)
    }

    suspend fun getActiveTasksOnce(): List<TaskEntity> = taskDao.getActiveTasksOnce()
    suspend fun getTaskById(id: Long): TaskEntity? = taskDao.getTaskById(id)
    suspend fun searchTasks(query: String): List<TaskEntity> = taskDao.searchTasks(query)
    suspend fun getOverdueTasks(nowUtc: Long = System.currentTimeMillis()): List<TaskEntity> =
        taskDao.getOverdueTasks(nowUtc)

    suspend fun addSubStep(taskId: Long, title: String): Long {
        val current = taskDao.getSubStepsOnce(taskId)
        return taskDao.insertSubStep(
            SubStepEntity(
                taskId = taskId,
                title = title.trim(),
                orderIndex = current.size
            )
        )
    }

    suspend fun toggleSubStep(step: SubStepEntity) {
        taskDao.updateSubStep(step.copy(isDone = !step.isDone))
    }

    suspend fun deleteSubStep(stepId: Long) {
        taskDao.deleteSubStepById(stepId)
    }

    suspend fun createNote(note: NoteEntity): Long {
        val now = System.currentTimeMillis()
        return noteDao.insertNote(note.copy(createdAtUtc = now, updatedAtUtc = now))
    }

    suspend fun updateNote(note: NoteEntity) {
        noteDao.updateNote(note.copy(updatedAtUtc = System.currentTimeMillis()))
    }

    suspend fun deleteNoteById(id: Long) = noteDao.deleteNoteById(id)
    suspend fun searchNotes(query: String): List<NoteEntity> = noteDao.searchNotes(query)
    suspend fun getNoteById(id: Long): NoteEntity? = noteDao.getNoteById(id)

    suspend fun createReminder(reminder: ReminderEntity): Long =
        reminderDao.insertReminder(reminder)

    suspend fun updateReminder(reminder: ReminderEntity) =
        reminderDao.updateReminder(reminder)

    suspend fun getPendingReminders(): List<ReminderEntity> =
        reminderDao.getPendingActiveReminders()

    suspend fun getReminderById(id: Long): ReminderEntity? =
        reminderDao.getReminderById(id)

    suspend fun deleteReminderById(id: Long) =
        reminderDao.deleteReminderById(id)

    suspend fun saveMemoryFact(
        key: String,
        content: String,
        sourceType: String = "CONVERSATION",
        linkedEntityId: Long? = null
    ): Long {
        val now = System.currentTimeMillis()
        return memoryDao.insertFact(
            MemoryFactEntity(
                factKey = key.trim(),
                content = content.trim(),
                sourceType = sourceType,
                linkedEntityId = linkedEntityId,
                createdAtUtc = now,
                lastAccessedUtc = now
            )
        )
    }

    suspend fun searchMemoryFacts(query: String): List<MemoryFactEntity> =
        memoryDao.searchFacts(query)

    suspend fun getTopMemoryFacts(): List<MemoryFactEntity> =
        memoryDao.getTopFactsOnce()

    suspend fun deleteMemoryFact(id: Long) = memoryDao.deleteFactById(id)

    suspend fun addChatMessage(message: ChatMessageEntity): Long =
        chatDao.insertMessage(message)

    suspend fun getRecentChatMessages(limit: Int = 10): List<ChatMessageEntity> =
        chatDao.getRecentMessagesDesc(limit).reversed()

    suspend fun clearChatHistory() = chatDao.clearHistory()

    suspend fun logFocusMinutes(title: String, minutes: Int) {
        val now = System.currentTimeMillis()
        val tz = prefsRepo.getSnapshot().timeZoneId
        val dateKey = JalaliCalendar.fromUtcMillis(now, tz).toKey()
        trackingDao.insertActivity(
            ActivityLogEntity(
                actionType = "FOCUS_MINUTES",
                title = title,
                durationMinutes = minutes,
                jalaliDateKey = dateKey,
                timestampUtc = now
            )
        )
    }

    suspend fun logAiUsage(log: AiUsageLogEntity) {
        trackingDao.insertAiUsage(log)
    }

    suspend fun clearAllUserData() {
        chatDao.clearHistory()
        memoryDao.clearAllFacts()
        trackingDao.clearActivityLogs()
        trackingDao.clearAiUsageLogs()
    }
}
