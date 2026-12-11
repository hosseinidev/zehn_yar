package com.example.core.data.repo

import androidx.room.withTransaction
import com.example.core.data.db.ActivityLogEntity
import com.example.core.data.db.AiUsageLogEntity
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.ChatMessageEntity
import com.example.core.data.db.CustomTaskListEntity
import com.example.core.data.db.DailyPlanSlotEntity
import com.example.core.data.db.MemoryFactEntity
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.SubStepEntity
import com.example.core.data.db.TaskCategoryEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.remote.FirestoreNoteRecord
import com.example.core.data.remote.FirestoreSyncRepository
import com.example.core.data.remote.FirestoreTaskRecord
import com.example.core.time.JalaliCalendar
import kotlinx.coroutines.flow.Flow

data class TaskCompletionOutcome(
    val completedTask: TaskEntity,
    val nextRecurringTask: TaskEntity? = null,
    val canceledReminderIds: List<Long> = emptyList(),
    val createdReminders: List<ReminderEntity> = emptyList()
)

class ZehnYarRepository(
    private val db: AppDatabase,
    private val prefsRepo: UserPreferencesRepository,
    private val firestoreSync: FirestoreSyncRepository? = null
) {
    private val customListDao = db.customListDao()
    private val categoryDao = db.taskCategoryDao()
    private val taskDao = db.taskDao()
    private val noteDao = db.noteDao()
    private val reminderDao = db.reminderDao()
    private val planDao = db.dailyPlanDao()
    private val memoryDao = db.memoryDao()
    private val chatDao = db.chatDao()
    private val trackingDao = db.trackingDao()

    val allCustomLists: Flow<List<CustomTaskListEntity>> = customListDao.observeAllLists()
    val allCategories: Flow<List<TaskCategoryEntity>> = categoryDao.observeAllCategories()
    val allTasks: Flow<List<TaskEntity>> = taskDao.observeAllTasks()
    val allSubSteps: Flow<List<SubStepEntity>> = taskDao.observeAllSubSteps()
    val allNotes: Flow<List<NoteEntity>> = noteDao.observeAllNotes()
    val allReminders: Flow<List<ReminderEntity>> = reminderDao.observeAllReminders()
    val recentMemoryFacts: Flow<List<MemoryFactEntity>> = memoryDao.observeRecentFacts()
    val chatMessages: Flow<List<ChatMessageEntity>> = chatDao.observeMessages()
    val recentActivityLogs: Flow<List<ActivityLogEntity>> = trackingDao.observeRecentLogs()
    val aiUsageLogs: Flow<List<AiUsageLogEntity>> = trackingDao.observeAiUsageLogs()

    suspend fun ensureDefaultListsAndCategoriesSeeded(prefs: UserPreferences) {
        if (customListDao.getAllListsOnce().isEmpty()) {
            customListDao.insertLists(
                listOf(
                    CustomTaskListEntity(
                        listKey = TaskListType.PRIMARY_FOCUS.name,
                        title = prefs.listOneTitle.ifBlank { "فهرست امروز و تمرکز" },
                        subtitle = prefs.listOneSubtitle.ifBlank { "کارهای فوری، قرارها و اقدام بعدی" },
                        colorHex = 0xFF2563EBL,
                        sortOrder = 0,
                        isDefault = true
                    ),
                    CustomTaskListEntity(
                        listKey = TaskListType.BACKLOG_LIFE.name,
                        title = prefs.listTwoTitle.ifBlank { "فهرست کارهای بعدی و زندگی" },
                        subtitle = prefs.listTwoSubtitle.ifBlank { "برنامه‌های آتی، خریدها و ایده‌های قابل اجرا" },
                        colorHex = 0xFF0D9488L,
                        sortOrder = 1,
                        isDefault = true
                    )
                )
            )
        }
        if (categoryDao.getAllCategoriesOnce().isEmpty()) {
            categoryDao.insertCategories(
                listOf(
                    TaskCategoryEntity(name = "عمومی", colorHex = 0xFF64748BL, sortOrder = 0),
                    TaskCategoryEntity(name = "کار و تحصیل", colorHex = 0xFF2563EBL, sortOrder = 1),
                    TaskCategoryEntity(name = "سلامت", colorHex = 0xFF10B981L, sortOrder = 2),
                    TaskCategoryEntity(name = "امور مالی و خرید", colorHex = 0xFFF59E0BL, sortOrder = 3),
                    TaskCategoryEntity(name = "ارتباطات", colorHex = 0xFF8B5CF6L, sortOrder = 4),
                    TaskCategoryEntity(name = "شخصی", colorHex = 0xFFEC4899L, sortOrder = 5),
                    TaskCategoryEntity(name = "یادآوری", colorHex = 0xFF06B6D4L, sortOrder = 6)
                )
            )
        }
    }

    suspend fun createCustomList(title: String, subtitle: String, colorHex: Long): Long {
        val current = customListDao.getAllListsOnce()
        val key = "CUSTOM_${System.currentTimeMillis()}"
        return customListDao.insertList(
            CustomTaskListEntity(
                listKey = key,
                title = title.trim(),
                subtitle = subtitle.trim(),
                colorHex = colorHex,
                sortOrder = (current.maxOfOrNull { it.sortOrder } ?: 0) + 1,
                isDefault = false
            )
        )
    }

    suspend fun updateCustomList(list: CustomTaskListEntity) {
        customListDao.updateList(list)
        if (list.listKey == TaskListType.PRIMARY_FOCUS.name) {
            val all = customListDao.getAllListsOnce()
            val second = all.firstOrNull { it.listKey == TaskListType.BACKLOG_LIFE.name }
            prefsRepo.updateDualListNames(
                list.title, list.subtitle,
                second?.title ?: "", second?.subtitle ?: ""
            )
        } else if (list.listKey == TaskListType.BACKLOG_LIFE.name) {
            val all = customListDao.getAllListsOnce()
            val first = all.firstOrNull { it.listKey == TaskListType.PRIMARY_FOCUS.name }
            prefsRepo.updateDualListNames(
                first?.title ?: "", first?.subtitle ?: "",
                list.title, list.subtitle
            )
        }
    }

    suspend fun moveCustomListOrder(listId: Long, delta: Int) {
        val sorted = customListDao.getAllListsOnce().sortedBy { it.sortOrder }
        val idx = sorted.indexOfFirst { it.id == listId }
        if (idx < 0) return
        val targetIdx = (idx + delta).coerceIn(0, sorted.lastIndex)
        if (idx == targetIdx) return
        val mutable = sorted.toMutableList()
        val moved = mutable.removeAt(idx)
        mutable.add(targetIdx, moved)
        val renumbered = mutable.mapIndexed { i, item -> item.copy(sortOrder = i) }
        customListDao.updateLists(renumbered)
    }

    suspend fun deleteCustomList(list: CustomTaskListEntity) {
        if (list.isDefault) return
        db.withTransaction {
            taskDao.reassignTasksListKey(list.listKey, TaskListType.PRIMARY_FOCUS.name)
            customListDao.deleteListById(list.id)
        }
    }

    suspend fun createCategory(name: String, colorHex: Long): Long {
        val cleanName = name.trim()
        val current = categoryDao.getAllCategoriesOnce()
        val existing = current.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }
        if (existing != null) {
            categoryDao.updateCategory(existing.copy(colorHex = colorHex))
            return existing.id
        }
        return categoryDao.insertCategory(
            TaskCategoryEntity(
                name = cleanName,
                colorHex = colorHex,
                sortOrder = (current.maxOfOrNull { it.sortOrder } ?: 0) + 1
            )
        )
    }

    suspend fun updateCategory(oldCategory: TaskCategoryEntity, newName: String, newColorHex: Long) {
        val clean = newName.trim().ifBlank { oldCategory.name }
        db.withTransaction {
            categoryDao.updateCategory(oldCategory.copy(name = clean, colorHex = newColorHex))
            if (clean != oldCategory.name) {
                taskDao.renameTasksCategory(oldCategory.name, clean)
            }
        }
    }

    suspend fun moveCategoryOrder(categoryId: Long, delta: Int) {
        val sorted = categoryDao.getAllCategoriesOnce().sortedBy { it.sortOrder }
        val idx = sorted.indexOfFirst { it.id == categoryId }
        if (idx < 0) return
        val targetIdx = (idx + delta).coerceIn(0, sorted.lastIndex)
        if (idx == targetIdx) return
        val mutable = sorted.toMutableList()
        val moved = mutable.removeAt(idx)
        mutable.add(targetIdx, moved)
        categoryDao.updateCategories(mutable.mapIndexed { i, item -> item.copy(sortOrder = i) })
    }

    suspend fun deleteCategory(category: TaskCategoryEntity) {
        if (category.name == "عمومی") return
        db.withTransaction {
            taskDao.renameTasksCategory(category.name, "عمومی")
            categoryDao.deleteCategoryById(category.id)
        }
    }

    suspend fun getAllListsOnce(): List<CustomTaskListEntity> = customListDao.getAllListsOnce()
    suspend fun getAllCategoriesOnce(): List<TaskCategoryEntity> = categoryDao.getAllCategoriesOnce()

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

    suspend fun updatePlanSlot(slot: DailyPlanSlotEntity) {
        planDao.updateSlot(slot)
    }

    suspend fun togglePlanSlotCompleted(slot: DailyPlanSlotEntity): TaskCompletionOutcome? {
        val updated = slot.copy(isCompleted = !slot.isCompleted)
        planDao.updateSlot(updated)
        return if (updated.isCompleted && updated.taskId != null) {
            completeTaskByIdDetailed(updated.taskId)
        } else {
            null
        }
    }

    suspend fun createTask(task: TaskEntity): Long {
        val now = System.currentTimeMillis()
        val tz = task.scheduledTimeZoneId.ifBlank { prefsRepo.getSnapshot().timeZoneId }
        val toSave = task.copy(
            scheduledTimeZoneId = if (task.scheduledAtUtc != null) tz else task.scheduledTimeZoneId,
            createdAtUtc = now,
            updatedAtUtc = now
        )
        val id = taskDao.insertTask(toSave)
        val saved = toSave.copy(id = id)
        firestoreSync?.createTask(saved)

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
        val tz = prefsRepo.getSnapshot().timeZoneId
        val updated = task.copy(
            scheduledTimeZoneId = if (task.scheduledAtUtc != null) {
                task.scheduledTimeZoneId.ifBlank { tz }
            } else "",
            updatedAtUtc = System.currentTimeMillis()
        )
        taskDao.updateTask(updated)
        firestoreSync?.updateTask(updated)
    }

    suspend fun completeTaskById(taskId: Long): TaskEntity? =
        completeTaskByIdDetailed(taskId)?.completedTask

    suspend fun completeTaskByIdDetailed(taskId: Long): TaskCompletionOutcome? {
        val existing = taskDao.getTaskById(taskId) ?: return null
        val now = System.currentTimeMillis()
        val updated = existing.copy(
            status = TaskStatus.DONE.name,
            completedAtUtc = now,
            updatedAtUtc = now
        )
        taskDao.updateTask(updated)
        firestoreSync?.updateTask(updated)

        val tz = existing.scheduledTimeZoneId.ifBlank { prefsRepo.getSnapshot().timeZoneId }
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

        // Cancel & deactivate any active reminders belonging to the completed task
        val existingReminders = reminderDao.getRemindersForTask(taskId)
        val canceledReminderIds = mutableListOf<Long>()
        for (rem in existingReminders) {
            if (rem.isActive) {
                reminderDao.updateReminder(rem.copy(isActive = false, isFired = true))
                canceledReminderIds.add(rem.id)
            }
        }

        val rule = runCatching { RecurrenceRule.valueOf(existing.recurrenceRule) }
            .getOrDefault(RecurrenceRule.NONE)
        var nextSavedTask: TaskEntity? = null
        val createdReminders = mutableListOf<ReminderEntity>()

        if (rule != RecurrenceRule.NONE) {
            val baseTime = existing.scheduledAtUtc ?: now
            val safeInterval = existing.recurrenceInterval.coerceAtLeast(1)
            val nextSchedule = JalaliCalendar.addRecurrenceUtc(
                baseUtcMillis = baseTime,
                ruleName = rule.name,
                interval = safeInterval,
                timeZoneId = tz
            )
            val nextEntity = existing.copy(
                id = 0,
                status = TaskStatus.TODO.name,
                scheduledAtUtc = nextSchedule,
                scheduledTimeZoneId = tz,
                completedAtUtc = null,
                createdAtUtc = now,
                updatedAtUtc = now
            )
            val nextId = taskDao.insertTask(nextEntity)
            val savedNext = nextEntity.copy(id = nextId)
            nextSavedTask = savedNext
            firestoreSync?.createTask(savedNext)

            // Carry forward task reminders to the next recurring occurrence
            for (templateRem in existingReminders) {
                val nextTrigger = if (templateRem.offsetMinutesBeforeTask != null && templateRem.offsetMinutesBeforeTask >= 0) {
                    nextSchedule - templateRem.offsetMinutesBeforeTask * 60_000L
                } else {
                    JalaliCalendar.addRecurrenceUtc(
                        baseUtcMillis = templateRem.triggerAtUtc,
                        ruleName = rule.name,
                        interval = safeInterval,
                        timeZoneId = templateRem.scheduledTimeZoneId.ifBlank { tz }
                    )
                }
                val nextRem = templateRem.copy(
                    id = 0,
                    taskId = nextId,
                    triggerAtUtc = nextTrigger,
                    repeatRule = rule.name,
                    repeatInterval = safeInterval,
                    scheduledTimeZoneId = tz,
                    snoozeCount = 0,
                    isActive = true,
                    isFired = false,
                    createdAtUtc = now
                )
                val newRemId = reminderDao.insertReminder(nextRem)
                createdReminders.add(nextRem.copy(id = newRemId))
            }
        }

        return TaskCompletionOutcome(
            completedTask = updated,
            nextRecurringTask = nextSavedTask,
            canceledReminderIds = canceledReminderIds,
            createdReminders = createdReminders
        )
    }

    suspend fun reopenTaskById(task: TaskEntity): List<ReminderEntity> {
        val now = System.currentTimeMillis()
        val reopened = task.copy(
            status = TaskStatus.TODO.name,
            completedAtUtc = null,
            updatedAtUtc = now
        )
        taskDao.updateTask(reopened)
        firestoreSync?.updateTask(reopened)

        val reactivated = mutableListOf<ReminderEntity>()
        val rems = reminderDao.getRemindersForTask(task.id)
        for (rem in rems) {
            if (!rem.isActive && rem.triggerAtUtc > now + 30_000L) {
                val activeRem = rem.copy(isActive = true, isFired = false)
                reminderDao.updateReminder(activeRem)
                reactivated.add(activeRem)
            }
        }
        return reactivated
    }

    suspend fun toggleTaskDone(task: TaskEntity) {
        if (task.status == TaskStatus.DONE.name) {
            reopenTaskById(task)
        } else {
            completeTaskByIdDetailed(task.id)
        }
    }

    suspend fun deleteTaskById(taskId: Long) {
        db.withTransaction {
            reminderDao.deleteRemindersForTask(taskId)
            taskDao.deleteTaskById(taskId)
        }
        firestoreSync?.deleteTask(taskId)
    }

    /**
     * Re-anchors scheduled tasks and active reminders when the device timezone changes:
     * - Fixed unrepeated events (appointments/meetings) keep their exact UTC instant and update zone metadata.
     * - Flexible or recurring local routines keep their local wall-clock hour in the new timezone across DST/region shifts.
     */
    suspend fun reanchorSchedulesForTimeZoneChange(
        newZoneId: String,
        fallbackOldZoneId: String = ""
    ): List<ReminderEntity> {
        val activeTasks = taskDao.getActiveTasksOnce()
        for (task in activeTasks) {
            if (task.scheduledAtUtc == null) continue
            val effectiveOldZone = task.scheduledTimeZoneId.ifBlank { fallbackOldZoneId }
            val isFixedAbsoluteEvent = task.isFixedEvent && task.recurrenceRule == RecurrenceRule.NONE.name

            if (isFixedAbsoluteEvent) {
                if (task.scheduledTimeZoneId != newZoneId) {
                    taskDao.updateTask(
                        task.copy(
                            scheduledTimeZoneId = newZoneId,
                            updatedAtUtc = System.currentTimeMillis()
                        )
                    )
                }
            } else if (effectiveOldZone.isNotBlank() && effectiveOldZone != newZoneId) {
                val remapped = JalaliCalendar.remapWallClockTime(task.scheduledAtUtc, effectiveOldZone, newZoneId)
                taskDao.updateTask(
                    task.copy(
                        scheduledAtUtc = remapped,
                        scheduledTimeZoneId = newZoneId,
                        updatedAtUtc = System.currentTimeMillis()
                    )
                )
            } else if (task.scheduledTimeZoneId.isBlank()) {
                taskDao.updateTask(
                    task.copy(
                        scheduledTimeZoneId = newZoneId,
                        updatedAtUtc = System.currentTimeMillis()
                    )
                )
            }
        }

        val activeReminders = reminderDao.getPendingActiveReminders()
        val updatedReminders = mutableListOf<ReminderEntity>()
        for (rem in activeReminders) {
            val linkedTask = rem.taskId?.let { taskDao.getTaskById(it) }
            val isFixedAbsoluteReminder = linkedTask != null &&
                linkedTask.isFixedEvent &&
                linkedTask.recurrenceRule == RecurrenceRule.NONE.name &&
                rem.repeatRule == RecurrenceRule.NONE.name
            val effectiveOldZone = rem.scheduledTimeZoneId.ifBlank { fallbackOldZoneId }

            when {
                isFixedAbsoluteReminder -> {
                    if (rem.scheduledTimeZoneId != newZoneId) {
                        val updated = rem.copy(scheduledTimeZoneId = newZoneId)
                        reminderDao.updateReminder(updated)
                        updatedReminders.add(updated)
                    } else {
                        updatedReminders.add(rem)
                    }
                }
                effectiveOldZone.isNotBlank() && effectiveOldZone != newZoneId -> {
                    val remapped = JalaliCalendar.remapWallClockTime(rem.triggerAtUtc, effectiveOldZone, newZoneId)
                    val updated = rem.copy(
                        triggerAtUtc = remapped,
                        scheduledTimeZoneId = newZoneId
                    )
                    reminderDao.updateReminder(updated)
                    updatedReminders.add(updated)
                }
                rem.scheduledTimeZoneId.isBlank() -> {
                    val updated = rem.copy(scheduledTimeZoneId = newZoneId)
                    reminderDao.updateReminder(updated)
                    updatedReminders.add(updated)
                }
                else -> updatedReminders.add(rem)
            }
        }
        return updatedReminders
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
        val id = noteDao.insertNote(note.copy(createdAtUtc = now, updatedAtUtc = now))
        firestoreSync?.createNote(note.copy(id = id, createdAtUtc = now, updatedAtUtc = now))
        return id
    }

    suspend fun updateNote(note: NoteEntity) {
        val updated = note.copy(updatedAtUtc = System.currentTimeMillis())
        noteDao.updateNote(updated)
        firestoreSync?.updateNote(updated)
    }

    suspend fun deleteNoteById(id: Long) {
        noteDao.deleteNoteById(id)
        firestoreSync?.deleteNote(id)
    }

    suspend fun searchNotes(query: String): List<NoteEntity> = noteDao.searchNotes(query)
    suspend fun getNoteById(id: Long): NoteEntity? = noteDao.getNoteById(id)

    suspend fun createReminder(reminder: ReminderEntity): Long {
        val tz = reminder.scheduledTimeZoneId.ifBlank { prefsRepo.getSnapshot().timeZoneId }
        return reminderDao.insertReminder(reminder.copy(scheduledTimeZoneId = tz))
    }

    suspend fun updateReminder(reminder: ReminderEntity) =
        reminderDao.updateReminder(reminder)

    suspend fun getPendingReminders(): List<ReminderEntity> =
        reminderDao.getPendingActiveReminders()

    suspend fun getRemindersForTask(taskId: Long): List<ReminderEntity> =
        reminderDao.getRemindersForTask(taskId)

    suspend fun getReminderById(id: Long): ReminderEntity? =
        reminderDao.getReminderById(id)

    suspend fun deleteReminderById(id: Long) =
        reminderDao.deleteReminderById(id)

    suspend fun deleteRemindersForTask(taskId: Long) =
        reminderDao.deleteRemindersForTask(taskId)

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

    suspend fun applyCloudTasksSnapshot(records: List<FirestoreTaskRecord>) {
        val remoteIds = mutableSetOf<Long>()
        for (record in records) {
            val localId = FirestoreSyncRepository.parseLocalIdFromDocId(record.id, "task_") ?: continue
            remoteIds.add(localId)
            val existing = taskDao.getTaskById(localId)
            val remoteUpdated = record.updatedAt?.toDate()?.time ?: System.currentTimeMillis()
            val remoteCreated = record.createdAt?.toDate()?.time ?: remoteUpdated
            if (existing == null) {
                taskDao.insertTask(
                    TaskEntity(
                        id = localId,
                        title = record.title,
                        description = record.description,
                        listType = record.listType,
                        priority = record.priority,
                        status = record.status,
                        scheduledAtUtc = record.scheduledAtUtc,
                        estimatedMinutes = record.estimatedMinutes,
                        isFixedEvent = record.fixedEvent,
                        category = record.category,
                        recurrenceRule = record.recurrenceRule,
                        recurrenceInterval = record.recurrenceInterval.coerceAtLeast(1),
                        scheduledTimeZoneId = record.scheduledTimeZoneId,
                        nextStepHint = record.nextStepHint,
                        createdAtUtc = remoteCreated,
                        updatedAtUtc = remoteUpdated
                    )
                )
            } else if (remoteUpdated > existing.updatedAtUtc + 2_000L) {
                taskDao.updateTask(
                    existing.copy(
                        title = record.title,
                        description = record.description,
                        listType = record.listType,
                        priority = record.priority,
                        status = record.status,
                        scheduledAtUtc = record.scheduledAtUtc,
                        estimatedMinutes = record.estimatedMinutes,
                        isFixedEvent = record.fixedEvent,
                        category = record.category,
                        recurrenceRule = record.recurrenceRule,
                        recurrenceInterval = record.recurrenceInterval.coerceAtLeast(1),
                        scheduledTimeZoneId = record.scheduledTimeZoneId.ifBlank { existing.scheduledTimeZoneId },
                        nextStepHint = record.nextStepHint,
                        updatedAtUtc = remoteUpdated
                    )
                )
            }
        }
        if (firestoreSync != null) {
            val localTasks = taskDao.getActiveTasksOnce()
            for (local in localTasks) {
                if (local.id !in remoteIds) {
                    firestoreSync.createTask(local)
                }
            }
        }
    }

    suspend fun applyCloudNotesSnapshot(records: List<FirestoreNoteRecord>) {
        val remoteIds = mutableSetOf<Long>()
        for (record in records) {
            val localId = FirestoreSyncRepository.parseLocalIdFromDocId(record.id, "note_") ?: continue
            remoteIds.add(localId)
            val existing = noteDao.getNoteById(localId)
            val remoteUpdated = record.updatedAt?.toDate()?.time ?: System.currentTimeMillis()
            val remoteCreated = record.createdAt?.toDate()?.time ?: remoteUpdated
            if (existing == null) {
                noteDao.insertNote(
                    NoteEntity(
                        id = localId,
                        title = record.title,
                        content = record.content,
                        category = record.category,
                        summary = record.summary,
                        createdAtUtc = remoteCreated,
                        updatedAtUtc = remoteUpdated
                    )
                )
            } else if (remoteUpdated > existing.updatedAtUtc + 2_000L) {
                noteDao.updateNote(
                    existing.copy(
                        title = record.title,
                        content = record.content,
                        category = record.category,
                        summary = record.summary,
                        updatedAtUtc = remoteUpdated
                    )
                )
            }
        }
        if (firestoreSync != null) {
            val localNotes = noteDao.searchNotes("")
            for (local in localNotes) {
                if (local.id !in remoteIds) {
                    firestoreSync.createNote(local)
                }
            }
        }
    }

    suspend fun clearAllUserData() {
        chatDao.clearHistory()
        memoryDao.clearAllFacts()
        trackingDao.clearActivityLogs()
        trackingDao.clearAiUsageLogs()
    }
}
