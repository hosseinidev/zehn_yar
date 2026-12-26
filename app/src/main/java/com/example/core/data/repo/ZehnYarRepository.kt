package com.example.core.data.repo

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.example.core.data.db.ActivityLogEntity
import com.example.core.data.db.AiUsageLogEntity
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.ChatMessageEntity
import com.example.core.data.db.CustomTaskListEntity
import com.example.core.data.db.DailyPlanSlotEntity
import com.example.core.data.db.MemoryFactEntity
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.PendingAssistantActionEntity
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.ReminderLinkType
import com.example.core.data.db.SubStepEntity
import com.example.core.data.db.SyncState
import com.example.core.data.db.TaskCategoryEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.remote.AccountSyncMismatchException
import com.example.core.data.remote.CloudSyncWorker
import com.example.core.data.remote.FirestoreNoteRecord
import com.example.core.data.remote.FirestoreSyncRepository
import com.example.core.data.remote.FirestoreTaskRecord
import com.example.core.data.remote.RemoteSyncClient
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.planner.DailyPlanBuildResult
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object SyncLockRegistry {
    private val mutexes = ConcurrentHashMap<String, Mutex>()
    fun mutexFor(ownerId: String): Mutex = mutexes.computeIfAbsent(ownerId) { Mutex() }
}

data class TaskCompletionOutcome(
    val completedTask: TaskEntity,
    val nextRecurringTask: TaskEntity? = null,
    val canceledReminderIds: List<Long> = emptyList(),
    val createdReminders: List<ReminderEntity> = emptyList()
)

data class ReminderDraftSpec(
    val id: Long = 0L,
    val title: String,
    val message: String,
    val triggerAtUtc: Long,
    val repeatRule: RecurrenceRule,
    val repeatInterval: Int,
    val priority: TaskPriority,
    val alertMode: ReminderAlertMode,
    val isImportant: Boolean,
    val offsetMinutesBeforeTask: Int? = null,
    val isActive: Boolean = true,
    val isFired: Boolean = false,
    val snoozeCount: Int = 0,
    val baseTriggerAtUtc: Long = 0L,
    val scheduleLinkType: String = "",
    val isSnoozed: Boolean = false
)

data class SavedTaskRemindersOutcome(
    val taskId: Long,
    val isNewTask: Boolean,
    val canceledReminderIds: List<Long>,
    val remindersToSchedule: List<ReminderEntity>
)

class ZehnYarRepository(
    private val db: AppDatabase,
    private val prefsRepo: UserPreferencesRepository,
    private val firestoreSync: FirestoreSyncRepository? = null,
    val ownerId: String = prefsRepo.ownerId,
    private val appContext: Context? = null,
    private val remoteSync: RemoteSyncClient? = firestoreSync,
    private val autoTriggerBackgroundSync: Boolean = true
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
    private val pendingAssistantActionDao = db.pendingAssistantActionDao()

    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bgSyncLock = Any()
    private var backgroundSyncJob: Job? = null
    private val pendingBackgroundResync = AtomicBoolean(false)
    private val syncMutex: Mutex get() = SyncLockRegistry.mutexFor(ownerId)
    private val completionMutex = Mutex()
    private val memoryMutex = Mutex()
    private val memoryEpoch = AtomicLong(0L)

    val allCustomLists: Flow<List<CustomTaskListEntity>> = customListDao.observeAllLists(ownerId)
    val allCategories: Flow<List<TaskCategoryEntity>> = categoryDao.observeAllCategories(ownerId)
    val allTasks: Flow<List<TaskEntity>> = taskDao.observeAllTasks(ownerId)
    val allSubSteps: Flow<List<SubStepEntity>> = taskDao.observeAllSubSteps(ownerId)
    val allNotes: Flow<List<NoteEntity>> = noteDao.observeAllNotes(ownerId)
    val allReminders: Flow<List<ReminderEntity>> = reminderDao.observeAllReminders(ownerId)
    val recentMemoryFacts: Flow<List<MemoryFactEntity>> = memoryDao.observeRecentFacts(ownerId)
    val chatMessages: Flow<List<ChatMessageEntity>> = chatDao.observeMessages(ownerId)
    val recentActivityLogs: Flow<List<ActivityLogEntity>> = trackingDao.observeRecentLogs(ownerId)
    val aiUsageLogs: Flow<List<AiUsageLogEntity>> = trackingDao.observeAiUsageLogs(ownerId)
    val totalFocusMinutes: Flow<Int> = trackingDao.observeTotalFocusMinutes(ownerId)

    suspend fun ensureDefaultListsAndCategoriesSeeded(prefs: UserPreferences) {
        if (customListDao.getAllListsOnce(ownerId).isEmpty()) {
            customListDao.insertLists(
                listOf(
                    CustomTaskListEntity(
                        ownerId = ownerId,
                        listKey = TaskListType.PRIMARY_FOCUS.name,
                        title = prefs.listOneTitle.ifBlank { "فهرست امروز و تمرکز" },
                        subtitle = prefs.listOneSubtitle.ifBlank { "کارهای فوری، قرارها و اقدام بعدی" },
                        colorHex = 0xFF2563EBL,
                        sortOrder = 0,
                        isDefault = true
                    ),
                    CustomTaskListEntity(
                        ownerId = ownerId,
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
        if (categoryDao.getAllCategoriesOnce(ownerId).isEmpty()) {
            categoryDao.insertCategories(
                listOf(
                    TaskCategoryEntity(ownerId = ownerId, name = "عمومی", colorHex = 0xFF64748BL, sortOrder = 0),
                    TaskCategoryEntity(ownerId = ownerId, name = "کار و تحصیل", colorHex = 0xFF2563EBL, sortOrder = 1),
                    TaskCategoryEntity(ownerId = ownerId, name = "سلامت", colorHex = 0xFF10B981L, sortOrder = 2),
                    TaskCategoryEntity(ownerId = ownerId, name = "امور مالی و خرید", colorHex = 0xFFF59E0BL, sortOrder = 3),
                    TaskCategoryEntity(ownerId = ownerId, name = "ارتباطات", colorHex = 0xFF8B5CF6L, sortOrder = 4),
                    TaskCategoryEntity(ownerId = ownerId, name = "شخصی", colorHex = 0xFFEC4899L, sortOrder = 5),
                    TaskCategoryEntity(ownerId = ownerId, name = "یادآوری", colorHex = 0xFF06B6D4L, sortOrder = 6)
                )
            )
        }
    }

    suspend fun createCustomList(title: String, subtitle: String, colorHex: Long): Long {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return -1L
        val current = customListDao.getAllListsOnce(ownerId)
        val duplicate = current.firstOrNull { it.title.equals(cleanTitle, ignoreCase = true) }
        if (duplicate != null) return -1L
        val key = "CUSTOM_${System.currentTimeMillis()}"
        return customListDao.insertList(
            CustomTaskListEntity(
                ownerId = ownerId,
                listKey = key,
                title = cleanTitle,
                subtitle = subtitle.trim(),
                colorHex = colorHex,
                sortOrder = (current.maxOfOrNull { it.sortOrder } ?: 0) + 1,
                isDefault = false
            )
        )
    }

    suspend fun updateCustomList(list: CustomTaskListEntity): Boolean {
        val existing = customListDao.getListByIdForOwner(list.id, ownerId) ?: return false
        val cleanTitle = list.title.trim()
        if (cleanTitle.isBlank()) return false
        val current = customListDao.getAllListsOnce(ownerId)
        if (current.any { it.id != existing.id && it.title.equals(cleanTitle, ignoreCase = true) }) {
            return false
        }
        customListDao.updateList(
            existing.copy(
                title = cleanTitle,
                subtitle = list.subtitle.trim(),
                colorHex = list.colorHex,
                sortOrder = list.sortOrder
            )
        )
        if (existing.listKey == TaskListType.PRIMARY_FOCUS.name) {
            val all = customListDao.getAllListsOnce(ownerId)
            val second = all.firstOrNull { it.listKey == TaskListType.BACKLOG_LIFE.name }
            prefsRepo.updateDualListNames(
                cleanTitle, list.subtitle.trim(),
                second?.title ?: "", second?.subtitle ?: ""
            )
        } else if (existing.listKey == TaskListType.BACKLOG_LIFE.name) {
            val all = customListDao.getAllListsOnce(ownerId)
            val first = all.firstOrNull { it.listKey == TaskListType.PRIMARY_FOCUS.name }
            prefsRepo.updateDualListNames(
                first?.title ?: "", first?.subtitle ?: "",
                cleanTitle, list.subtitle.trim()
            )
        }
        return true
    }

    suspend fun updateDualListTitlesSynced(
        listOneTitle: String,
        listOneSubtitle: String? = null,
        listTwoTitle: String,
        listTwoSubtitle: String? = null
    ) {
        val currentSnap = prefsRepo.getSnapshot()
        val finalOneTitle = listOneTitle.trim().ifBlank { currentSnap.listOneTitle }
        val finalTwoTitle = listTwoTitle.trim().ifBlank { currentSnap.listTwoTitle }
        val finalOneSub = listOneSubtitle?.trim()?.ifBlank { currentSnap.listOneSubtitle } ?: currentSnap.listOneSubtitle
        val finalTwoSub = listTwoSubtitle?.trim()?.ifBlank { currentSnap.listTwoSubtitle } ?: currentSnap.listTwoSubtitle

        prefsRepo.updateDualListNames(finalOneTitle, finalOneSub, finalTwoTitle, finalTwoSub)
        db.withTransaction {
            val list1 = customListDao.getListByKey(ownerId, TaskListType.PRIMARY_FOCUS.name)
            if (list1 != null) {
                customListDao.updateList(list1.copy(title = finalOneTitle, subtitle = finalOneSub))
            }
            val list2 = customListDao.getListByKey(ownerId, TaskListType.BACKLOG_LIFE.name)
            if (list2 != null) {
                customListDao.updateList(list2.copy(title = finalTwoTitle, subtitle = finalTwoSub))
            }
        }
    }

    suspend fun moveCustomListOrder(listId: Long, delta: Int) {
        val sorted = customListDao.getAllListsOnce(ownerId).sortedBy { it.sortOrder }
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
        val now = System.currentTimeMillis()
        db.withTransaction {
            taskDao.reassignTasksListKey(ownerId, list.listKey, TaskListType.PRIMARY_FOCUS.name, now)
            customListDao.deleteListByIdForOwner(list.id, ownerId)
        }
        triggerBackgroundCloudSync()
    }

    suspend fun createCategory(name: String, colorHex: Long): Long {
        val cleanName = name.trim()
        if (cleanName.isBlank()) return -1L
        val current = categoryDao.getAllCategoriesOnce(ownerId)
        val existing = current.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }
        if (existing != null) {
            categoryDao.updateCategory(existing.copy(colorHex = colorHex))
            return existing.id
        }
        return try {
            categoryDao.insertCategory(
                TaskCategoryEntity(
                    ownerId = ownerId,
                    name = cleanName,
                    colorHex = colorHex,
                    sortOrder = (current.maxOfOrNull { it.sortOrder } ?: 0) + 1
                )
            )
        } catch (_: SQLiteConstraintException) {
            categoryDao.getAllCategoriesOnce(ownerId)
                .firstOrNull { it.name.equals(cleanName, ignoreCase = true) }?.id ?: -1L
        }
    }

    suspend fun createCategoryStrict(name: String, colorHex: Long): Boolean {
        val cleanName = name.trim()
        if (cleanName.isBlank()) return false
        val current = categoryDao.getAllCategoriesOnce(ownerId)
        if (current.any { it.name.equals(cleanName, ignoreCase = true) }) {
            return false
        }
        return createCategory(cleanName, colorHex) > 0L
    }

    suspend fun updateCategory(oldCategory: TaskCategoryEntity, newName: String, newColorHex: Long): Boolean {
        val clean = newName.trim()
        if (clean.isBlank()) return false
        val current = categoryDao.getAllCategoriesOnce(ownerId)
        val ownedExisting = current.firstOrNull { it.id == oldCategory.id } ?: return false
        val collision = current.firstOrNull { it.id != ownedExisting.id && it.name.equals(clean, ignoreCase = true) }
        if (collision != null) return false

        val now = System.currentTimeMillis()
        return try {
            db.withTransaction {
                categoryDao.updateCategory(ownedExisting.copy(name = clean, colorHex = newColorHex))
                if (clean != ownedExisting.name) {
                    taskDao.renameTasksCategory(ownerId, ownedExisting.name, clean, now)
                }
            }
            if (clean != ownedExisting.name) triggerBackgroundCloudSync()
            true
        } catch (_: SQLiteConstraintException) {
            false
        }
    }

    suspend fun moveCategoryOrder(categoryId: Long, delta: Int) {
        val sorted = categoryDao.getAllCategoriesOnce(ownerId).sortedBy { it.sortOrder }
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
        val now = System.currentTimeMillis()
        db.withTransaction {
            taskDao.renameTasksCategory(ownerId, category.name, "عمومی", now)
            categoryDao.deleteCategoryByIdForOwner(category.id, ownerId)
        }
        triggerBackgroundCloudSync()
    }

    suspend fun getAllListsOnce(): List<CustomTaskListEntity> = customListDao.getAllListsOnce(ownerId)
    suspend fun getAllCategoriesOnce(): List<TaskCategoryEntity> = categoryDao.getAllCategoriesOnce(ownerId)

    fun observePlanForDate(dateKey: String): Flow<List<DailyPlanSlotEntity>> =
        planDao.observePlanForDate(ownerId, dateKey)

    suspend fun getPlanForDateOnce(dateKey: String): List<DailyPlanSlotEntity> =
        planDao.getPlanForDateOnce(ownerId, dateKey)

    suspend fun replacePlanForDate(dateKey: String, slots: List<DailyPlanSlotEntity>) {
        db.withTransaction {
            planDao.clearPlanForDate(ownerId, dateKey)
            if (slots.isNotEmpty()) {
                planDao.insertSlots(slots.map { it.copy(ownerId = ownerId) })
            }
        }
    }

    suspend fun rebuildTodayAdaptivePlan(
        plannerEngine: AdaptivePlannerEngine,
        nowUtc: Long = System.currentTimeMillis(),
        overridePrefs: UserPreferences? = null
    ): DailyPlanBuildResult {
        val prefs = overridePrefs ?: prefsRepo.getSnapshot()
        val allTasks = getAllTasksOnce()
        val dateKey = JalaliCalendar.fromUtcMillis(nowUtc, prefs.timeZoneId).toKey()
        val existingSlots = getPlanForDateOnce(dateKey)
        val result = plannerEngine.buildAdaptivePlan(
            tasks = allTasks,
            prefs = prefs,
            nowUtc = nowUtc,
            existingSlots = existingSlots
        )
        replacePlanForDate(result.jalaliDateKey, result.slots)
        return result
    }

    suspend fun updatePlanSlot(slot: DailyPlanSlotEntity) {
        val existing = planDao.getSlotByIdForOwner(slot.id, ownerId) ?: return
        planDao.updateSlot(slot.copy(id = existing.id, ownerId = ownerId))
    }

    suspend fun togglePlanSlotCompleted(slot: DailyPlanSlotEntity): TaskCompletionOutcome? {
        val existing = planDao.getSlotByIdForOwner(slot.id, ownerId) ?: return null
        val updated = existing.copy(isCompleted = !existing.isCompleted)
        planDao.updateSlot(updated)
        val taskId = updated.taskId ?: return null
        return if (updated.isCompleted) {
            completeTaskByIdDetailed(taskId)
        } else {
            val task = taskDao.getTaskByIdForOwner(taskId, ownerId)
            if (task != null && task.status == TaskStatus.DONE.name) {
                val reactivated = reopenTaskById(task)
                TaskCompletionOutcome(
                    completedTask = task.copy(status = TaskStatus.TODO.name),
                    createdReminders = reactivated
                )
            } else {
                null
            }
        }
    }

    suspend fun createTask(task: TaskEntity): Long {
        val now = System.currentTimeMillis()
        val tz = task.scheduledTimeZoneId.ifBlank { prefsRepo.getSnapshot().timeZoneId }
        val toSave = task.copy(
            ownerId = ownerId,
            syncId = task.syncId.ifBlank { "t_${UUID.randomUUID()}" },
            syncState = SyncState.PENDING_UPSERT.name,
            syncRevision = 1L,
            hasSyncedRemotely = false,
            isDeleted = false,
            deletedAtUtc = null,
            scheduledTimeZoneId = if (task.scheduledAtUtc != null) tz else task.scheduledTimeZoneId,
            createdAtUtc = now,
            updatedAtUtc = now
        )
        val id = taskDao.insertTask(toSave)

        val dateKey = JalaliCalendar.fromUtcMillis(now, tz).toKey()
        trackingDao.insertActivity(
            ActivityLogEntity(
                ownerId = ownerId,
                actionType = "TASK_CREATED",
                title = task.title,
                entityId = id,
                jalaliDateKey = dateKey,
                timestampUtc = now
            )
        )
        triggerBackgroundCloudSync()
        return id
    }

    suspend fun updateTask(task: TaskEntity) {
        val tz = prefsRepo.getSnapshot().timeZoneId
        val existing = taskDao.getTaskByIdIncludingDeletedForOwner(task.id, ownerId) ?: return
        if (existing.isDeleted) return
        val nextRev = maxOf(task.syncRevision, existing.syncRevision) + 1L
        val updated = task.copy(
            ownerId = ownerId,
            syncId = existing.syncId.ifBlank { task.syncId.ifBlank { "t_${UUID.randomUUID()}" } },
            syncState = SyncState.PENDING_UPSERT.name,
            syncRevision = nextRev,
            hasSyncedRemotely = task.hasSyncedRemotely || existing.hasSyncedRemotely,
            remotePresenceUnknown = existing.remotePresenceUnknown,
            legacyRemoteDocId = existing.legacyRemoteDocId,
            isDeleted = false,
            scheduledTimeZoneId = if (task.scheduledAtUtc != null) {
                task.scheduledTimeZoneId.ifBlank { tz }
            } else {
                ""
            },
            updatedAtUtc = System.currentTimeMillis()
        )
        taskDao.updateTask(updated)
        triggerBackgroundCloudSync()
    }

    suspend fun saveTaskAndRemindersInTransaction(
        existingTask: TaskEntity?,
        taskDraft: TaskEntity,
        reminderDrafts: List<ReminderDraftSpec>,
        prefs: UserPreferences
    ): SavedTaskRemindersOutcome {
        val now = System.currentTimeMillis()
        val tz = prefs.timeZoneId
        val outcome = db.withTransaction {
            val taskId: Long
            val effectiveTaskStatus: String
            if (existingTask == null) {
                val toSave = taskDraft.copy(
                    ownerId = ownerId,
                    syncId = taskDraft.syncId.ifBlank { "t_${UUID.randomUUID()}" },
                    syncState = SyncState.PENDING_UPSERT.name,
                    syncRevision = 1L,
                    hasSyncedRemotely = false,
                    isDeleted = false,
                    deletedAtUtc = null,
                    scheduledTimeZoneId = if (taskDraft.scheduledAtUtc != null) tz else "",
                    createdAtUtc = now,
                    updatedAtUtc = now
                )
                taskId = taskDao.insertTask(toSave)
                effectiveTaskStatus = toSave.status
                val dateKey = JalaliCalendar.fromUtcMillis(now, tz).toKey()
                trackingDao.insertActivity(
                    ActivityLogEntity(
                        ownerId = ownerId,
                        actionType = "TASK_CREATED",
                        title = toSave.title,
                        entityId = taskId,
                        jalaliDateKey = dateKey,
                        timestampUtc = now
                    )
                )
            } else {
                taskId = existingTask.id
                val dbCurrent = taskDao.getTaskByIdIncludingDeletedForOwner(taskId, ownerId)
                if (dbCurrent == null || dbCurrent.isDeleted) {
                    return@withTransaction SavedTaskRemindersOutcome(
                        taskId = 0L,
                        isNewTask = false,
                        canceledReminderIds = emptyList(),
                        remindersToSchedule = emptyList()
                    )
                }
                val statusExplicitlyChanged = taskDraft.status != existingTask.status
                effectiveTaskStatus = if (statusExplicitlyChanged) taskDraft.status else dbCurrent.status
                val effectiveCompletedAt = if (statusExplicitlyChanged) {
                    taskDraft.completedAtUtc
                } else {
                    dbCurrent.completedAtUtc
                }
                val nextRev = maxOf(existingTask.syncRevision, dbCurrent.syncRevision) + 1L
                val updatedTask = dbCurrent.copy(
                    title = taskDraft.title,
                    description = taskDraft.description,
                    listType = taskDraft.listType.ifBlank { dbCurrent.listType },
                    priority = taskDraft.priority,
                    status = effectiveTaskStatus,
                    scheduledAtUtc = taskDraft.scheduledAtUtc,
                    deadlineUtc = taskDraft.deadlineUtc ?: dbCurrent.deadlineUtc,
                    estimatedMinutes = taskDraft.estimatedMinutes,
                    isFixedEvent = taskDraft.isFixedEvent,
                    category = taskDraft.category.ifBlank { dbCurrent.category },
                    tagsCsv = taskDraft.tagsCsv.ifBlank { dbCurrent.tagsCsv },
                    parentTaskId = taskDraft.parentTaskId ?: dbCurrent.parentTaskId,
                    dependsOnTaskId = taskDraft.dependsOnTaskId ?: dbCurrent.dependsOnTaskId,
                    recurrenceRule = taskDraft.recurrenceRule,
                    recurrenceInterval = taskDraft.recurrenceInterval.coerceAtLeast(1),
                    nextStepHint = taskDraft.nextStepHint,
                    energyRequired = if (taskDraft.energyRequired != existingTask.energyRequired) {
                        taskDraft.energyRequired
                    } else {
                        dbCurrent.energyRequired
                    },
                    completedAtUtc = effectiveCompletedAt,
                    ownerId = ownerId,
                    syncId = dbCurrent.syncId.ifBlank { existingTask.syncId.ifBlank { "t_${UUID.randomUUID()}" } },
                    syncState = SyncState.PENDING_UPSERT.name,
                    syncRevision = nextRev,
                    hasSyncedRemotely = existingTask.hasSyncedRemotely || dbCurrent.hasSyncedRemotely,
                    remotePresenceUnknown = dbCurrent.remotePresenceUnknown,
                    legacyRemoteDocId = dbCurrent.legacyRemoteDocId,
                    isDeleted = false,
                    deletedAtUtc = dbCurrent.deletedAtUtc,
                    generatedNextTaskId = dbCurrent.generatedNextTaskId ?: existingTask.generatedNextTaskId,
                    reminderDisabledByUser = taskDraft.reminderDisabledByUser,
                    scheduledTimeZoneId = if (taskDraft.scheduledAtUtc != null) tz else "",
                    createdAtUtc = dbCurrent.createdAtUtc,
                    updatedAtUtc = now
                )
                taskDao.updateTask(updatedTask)
            }

            val previousRems = reminderDao.getRemindersForTaskForOwner(taskId, ownerId)
            val previousById = previousRems.associateBy { it.id }
            val retainedIds = mutableSetOf<Long>()
            val canceledReminderIds = mutableListOf<Long>()
            val toSchedule = mutableListOf<ReminderEntity>()
            val isTaskDone = effectiveTaskStatus == TaskStatus.DONE.name

            reminderDrafts.forEach { d ->
                val resolvedLinkType = d.scheduleLinkType.ifBlank {
                    if (d.offsetMinutesBeforeTask != null) {
                        ReminderLinkType.RELATIVE_TO_TASK.name
                    } else {
                        ReminderLinkType.INDEPENDENT.name
                    }
                }
                val existingRem = d.id.takeIf { it > 0L }?.let { previousById[it] }
                if (existingRem != null) {
                    retainedIds.add(existingRem.id)
                    val newRuleName = d.repeatRule.name
                    val newInterval = d.repeatInterval.coerceAtLeast(1)
                    val scheduleChanged = existingRem.triggerAtUtc != d.triggerAtUtc ||
                        existingRem.repeatRule != newRuleName ||
                        existingRem.repeatInterval != newInterval ||
                        existingRem.scheduledTimeZoneId != tz
                    // Strictly honor draft's isActive flag when not DONE (allows turning active reminder OFF on edit)
                    val preservedActive = if (isTaskDone) false else d.isActive
                    val reEnabled = !existingRem.isActive && preservedActive
                    val updatedEntity = existingRem.copy(
                        ownerId = ownerId,
                        title = d.title.ifBlank { taskDraft.title }.trim().let {
                            if (it.startsWith("یادآوری:")) it else "یادآوری: $it"
                        },
                        message = d.message.ifBlank { prefs.customReminderMessage },
                        triggerAtUtc = d.triggerAtUtc,
                        baseTriggerAtUtc = if (scheduleChanged) d.triggerAtUtc else existingRem.effectiveBaseTriggerAtUtc(),
                        repeatRule = newRuleName,
                        repeatInterval = newInterval,
                        priority = d.priority.name,
                        alertMode = d.alertMode.name,
                        offsetMinutesBeforeTask = d.offsetMinutesBeforeTask,
                        scheduleLinkType = resolvedLinkType,
                        scheduledTimeZoneId = tz,
                        isImportant = d.isImportant,
                        isActive = preservedActive,
                        isFired = if (isTaskDone) true else if ((scheduleChanged || reEnabled) && preservedActive) false else existingRem.isFired,
                        isSnoozed = if (scheduleChanged || isTaskDone || !preservedActive) false else existingRem.isSnoozed,
                        disabledByTaskCompletion = if (isTaskDone) {
                            existingRem.disabledByTaskCompletion || existingRem.isActive || d.isActive
                        } else if (preservedActive) {
                            false
                        } else {
                            existingRem.disabledByTaskCompletion
                        }
                    )
                    canceledReminderIds.add(existingRem.id)
                    reminderDao.updateReminder(updatedEntity)
                    if (!isTaskDone && updatedEntity.isActive && !updatedEntity.isFired) {
                        toSchedule.add(updatedEntity)
                    }
                } else {
                    val effectiveActive = !isTaskDone && d.isActive
                    val remEntity = ReminderEntity(
                        ownerId = ownerId,
                        taskId = taskId,
                        title = d.title.ifBlank { taskDraft.title }.trim().let {
                            if (it.startsWith("یادآوری:")) it else "یادآوری: $it"
                        },
                        message = d.message.ifBlank { prefs.customReminderMessage },
                        triggerAtUtc = d.triggerAtUtc,
                        baseTriggerAtUtc = if (d.baseTriggerAtUtc > 0L) d.baseTriggerAtUtc else d.triggerAtUtc,
                        repeatRule = d.repeatRule.name,
                        repeatInterval = d.repeatInterval.coerceAtLeast(1),
                        priority = d.priority.name,
                        alertMode = d.alertMode.name,
                        offsetMinutesBeforeTask = d.offsetMinutesBeforeTask,
                        scheduleLinkType = resolvedLinkType,
                        scheduledTimeZoneId = tz,
                        isImportant = d.isImportant,
                        isActive = effectiveActive,
                        isFired = if (isTaskDone) true else d.isFired,
                        snoozeCount = d.snoozeCount,
                        isSnoozed = if (isTaskDone) false else d.isSnoozed,
                        disabledByTaskCompletion = isTaskDone && d.isActive
                    )
                    val newRemId = reminderDao.insertReminder(remEntity)
                    retainedIds.add(newRemId)
                    val savedRem = remEntity.copy(id = newRemId)
                    if (!isTaskDone && savedRem.isActive && !savedRem.isFired) {
                        toSchedule.add(savedRem)
                    }
                }
            }

            previousRems.filter { it.id !in retainedIds }.forEach { removed ->
                canceledReminderIds.add(removed.id)
                reminderDao.deleteReminderByIdForOwner(removed.id, ownerId)
            }

            SavedTaskRemindersOutcome(
                taskId = taskId,
                isNewTask = existingTask == null,
                canceledReminderIds = canceledReminderIds.distinct(),
                remindersToSchedule = toSchedule
            )
        }
        if (outcome.taskId != 0L) {
            triggerBackgroundCloudSync()
        }
        return outcome
    }

    suspend fun completeTaskById(taskId: Long): TaskEntity? =
        completeTaskByIdDetailed(taskId)?.completedTask

    suspend fun completeTaskByIdDetailed(taskId: Long): TaskCompletionOutcome? = completionMutex.withLock {
        val prefs = prefsRepo.getSnapshot()
        val outcome = db.withTransaction {
            val existing = taskDao.getTaskById(taskId) ?: return@withTransaction null
            if (existing.ownerId != ownerId) return@withTransaction null
            if (existing.status == TaskStatus.DONE.name) return@withTransaction null

            val now = System.currentTimeMillis()
            val tz = existing.scheduledTimeZoneId.ifBlank { prefs.timeZoneId }
            val dateKey = JalaliCalendar.fromUtcMillis(now, tz).toKey()

            val existingReminders = reminderDao.getRemindersForTask(taskId).filter { it.ownerId == ownerId }
            val canceledReminderIds = mutableListOf<Long>()
            for (rem in existingReminders) {
                if (rem.isActive) {
                    reminderDao.updateReminder(
                        rem.copy(
                            isActive = false,
                            isFired = true,
                            disabledByTaskCompletion = true
                        )
                    )
                    canceledReminderIds.add(rem.id)
                }
            }

            val rule = runCatching { RecurrenceRule.valueOf(existing.recurrenceRule) }
                .getOrDefault(RecurrenceRule.NONE)
            var nextSavedTask: TaskEntity? = null
            val createdReminders = mutableListOf<ReminderEntity>()
            var generatedNextId: Long? = existing.generatedNextTaskId

            if (rule != RecurrenceRule.NONE && existing.generatedNextTaskId == null) {
                val baseTime = existing.scheduledAtUtc ?: now
                val safeInterval = existing.recurrenceInterval.coerceAtLeast(1)
                val firstStep = JalaliCalendar.addRecurrenceUtc(
                    baseUtcMillis = baseTime,
                    ruleName = rule.name,
                    interval = safeInterval,
                    timeZoneId = tz
                )
                val nextSchedule = JalaliCalendar.advanceRecurrenceToFutureUtc(
                    baseUtcMillis = firstStep,
                    ruleName = rule.name,
                    interval = safeInterval,
                    afterUtcMillis = now + 5_000L,
                    timeZoneId = tz
                )

                val nextEntity = existing.copy(
                    id = 0,
                    ownerId = ownerId,
                    syncId = "t_${UUID.randomUUID()}",
                    syncState = SyncState.PENDING_UPSERT.name,
                    syncRevision = 1L,
                    hasSyncedRemotely = false,
                    isDeleted = false,
                    deletedAtUtc = null,
                    generatedNextTaskId = null,
                    status = TaskStatus.TODO.name,
                    scheduledAtUtc = nextSchedule,
                    scheduledTimeZoneId = tz,
                    completedAtUtc = null,
                    createdAtUtc = now,
                    updatedAtUtc = now
                )
                val nextId = taskDao.insertTask(nextEntity)
                generatedNextId = nextId
                nextSavedTask = nextEntity.copy(id = nextId)

                val existingSteps = taskDao.getSubStepsForOwnerOnce(existing.id, ownerId)
                for (step in existingSteps) {
                    taskDao.insertSubStep(
                        step.copy(
                            id = 0,
                            taskId = nextId,
                            ownerId = ownerId,
                            isDone = false
                        )
                    )
                }

                for (templateRem in existingReminders) {
                    val remTz = templateRem.scheduledTimeZoneId.ifBlank { tz }
                    val remRepeatRule = runCatching { RecurrenceRule.valueOf(templateRem.repeatRule) }
                        .getOrDefault(RecurrenceRule.NONE)
                    val effectiveRule = if (remRepeatRule != RecurrenceRule.NONE) remRepeatRule else rule
                    val effectiveInterval = if (remRepeatRule != RecurrenceRule.NONE) {
                        templateRem.repeatInterval.coerceAtLeast(1)
                    } else {
                        safeInterval
                    }
                    val nextTrigger = if (templateRem.isLinkedToTaskSchedule()) {
                        val offsetMs = (templateRem.offsetMinutesBeforeTask ?: 0).coerceAtLeast(0) * 60_000L
                        nextSchedule - offsetMs
                    } else {
                        val baseCandidate = JalaliCalendar.addRecurrenceUtc(
                            baseUtcMillis = templateRem.effectiveBaseTriggerAtUtc(),
                            ruleName = effectiveRule.name,
                            interval = effectiveInterval,
                            timeZoneId = remTz
                        )
                        JalaliCalendar.advanceRecurrenceToFutureUtc(
                            baseUtcMillis = baseCandidate,
                            ruleName = effectiveRule.name,
                            interval = effectiveInterval,
                            afterUtcMillis = now + 5_000L,
                            timeZoneId = remTz
                        )
                    }
                    // Keep user's explicit pause decision if the reminder was already inactive before task completion
                    val shouldBeActive = (templateRem.id in canceledReminderIds) || templateRem.isActive
                    val nextRem = templateRem.copy(
                        id = 0,
                        ownerId = ownerId,
                        taskId = nextId,
                        triggerAtUtc = nextTrigger,
                        baseTriggerAtUtc = nextTrigger,
                        scheduleLinkType = if (templateRem.isLinkedToTaskSchedule()) {
                            ReminderLinkType.RELATIVE_TO_TASK.name
                        } else {
                            ReminderLinkType.INDEPENDENT.name
                        },
                        repeatRule = effectiveRule.name,
                        repeatInterval = effectiveInterval,
                        scheduledTimeZoneId = tz,
                        snoozeCount = 0,
                        isSnoozed = false,
                        disabledByTaskCompletion = false,
                        isActive = shouldBeActive,
                        isFired = false,
                        createdAtUtc = now
                    )
                    val newRemId = reminderDao.insertReminder(nextRem)
                    val savedRem = nextRem.copy(id = newRemId)
                    if (shouldBeActive) {
                        createdReminders.add(savedRem)
                    }
                }
            }

            val updatedCompleted = existing.copy(
                status = TaskStatus.DONE.name,
                completedAtUtc = now,
                updatedAtUtc = now,
                generatedNextTaskId = generatedNextId,
                syncState = SyncState.PENDING_UPSERT.name,
                syncRevision = existing.syncRevision + 1L
            )
            taskDao.updateTask(updatedCompleted)

            if (trackingDao.countActivityForEntity(ownerId, "TASK_COMPLETED", existing.id) == 0) {
                trackingDao.insertActivity(
                    ActivityLogEntity(
                        ownerId = ownerId,
                        actionType = "TASK_COMPLETED",
                        title = existing.title,
                        entityId = existing.id,
                        durationMinutes = existing.estimatedMinutes ?: 15,
                        jalaliDateKey = dateKey,
                        timestampUtc = now
                    )
                )
            }

            TaskCompletionOutcome(
                completedTask = updatedCompleted,
                nextRecurringTask = nextSavedTask,
                canceledReminderIds = canceledReminderIds,
                createdReminders = createdReminders
            )
        }
        if (outcome != null) {
            triggerBackgroundCloudSync()
        }
        outcome
    }

    suspend fun reopenTaskById(task: TaskEntity): List<ReminderEntity> = completionMutex.withLock {
        val now = System.currentTimeMillis()
        val reactivated = db.withTransaction {
            val current = taskDao.getTaskById(task.id) ?: return@withTransaction emptyList()
            if (current.ownerId != ownerId || current.status != TaskStatus.DONE.name) {
                return@withTransaction emptyList()
            }
            val reopened = current.copy(
                ownerId = ownerId,
                status = TaskStatus.TODO.name,
                completedAtUtc = null,
                updatedAtUtc = now,
                syncState = SyncState.PENDING_UPSERT.name,
                syncRevision = current.syncRevision + 1L
            )
            taskDao.updateTask(reopened)
            trackingDao.deleteActivityForEntity(ownerId, "TASK_COMPLETED", current.id)

            val list = mutableListOf<ReminderEntity>()
            val rems = reminderDao.getRemindersForTask(current.id).filter { it.ownerId == ownerId }
            for (rem in rems) {
                // Only reactivate reminders that were disabled by task completion; never re-enable user-paused ones
                if (!rem.isActive && rem.disabledByTaskCompletion && rem.triggerAtUtc > now + 30_000L) {
                    val activeRem = rem.copy(
                        isActive = true,
                        isFired = false,
                        disabledByTaskCompletion = false
                    )
                    reminderDao.updateReminder(activeRem)
                    list.add(activeRem)
                }
            }
            list
        }
        triggerBackgroundCloudSync()
        reactivated
    }

    suspend fun toggleTaskDone(task: TaskEntity) {
        if (task.status == TaskStatus.DONE.name) {
            reopenTaskById(task)
        } else {
            completeTaskByIdDetailed(task.id)
        }
    }

    suspend fun deleteTaskById(taskId: Long) {
        val now = System.currentTimeMillis()
        db.withTransaction {
            val existing = taskDao.getTaskByIdIncludingDeleted(taskId)?.takeIf { it.ownerId == ownerId }
                ?: return@withTransaction
            reminderDao.deleteRemindersForTaskForOwner(taskId, ownerId)
            taskDao.deleteSubStepsForTaskForOwner(taskId, ownerId)
            noteDao.clearLinkedTaskIdForOwner(taskId, ownerId)
            memoryDao.deleteBySourceAndEntity(ownerId, "TASK", taskId)
            if (remoteSync != null && ownerId.isNotBlank()) {
                taskDao.updateTask(
                    existing.copy(
                        isDeleted = true,
                        deletedAtUtc = now,
                        updatedAtUtc = now,
                        syncState = SyncState.PENDING_DELETE.name,
                        syncRevision = existing.syncRevision + 1L
                    )
                )
            } else {
                taskDao.deleteTaskByIdForOwner(taskId, ownerId)
            }
        }
        triggerBackgroundCloudSync()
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
        val now = System.currentTimeMillis()
        var mutatedTask = false
        val activeTasks = taskDao.getActiveTasksOnce(ownerId)
        for (task in activeTasks) {
            if (task.scheduledAtUtc == null) continue
            val effectiveOldZone = task.scheduledTimeZoneId.ifBlank { fallbackOldZoneId }
            val isFixedAbsoluteEvent = task.isFixedEvent && task.recurrenceRule == RecurrenceRule.NONE.name

            if (isFixedAbsoluteEvent) {
                if (task.scheduledTimeZoneId != newZoneId) {
                    taskDao.updateTask(
                        task.copy(
                            scheduledTimeZoneId = newZoneId,
                            updatedAtUtc = now,
                            syncState = SyncState.PENDING_UPSERT.name,
                            syncRevision = task.syncRevision + 1L
                        )
                    )
                    mutatedTask = true
                }
            } else if (effectiveOldZone.isNotBlank() && effectiveOldZone != newZoneId) {
                val remapped = JalaliCalendar.remapWallClockTime(task.scheduledAtUtc, effectiveOldZone, newZoneId)
                taskDao.updateTask(
                    task.copy(
                        scheduledAtUtc = remapped,
                        scheduledTimeZoneId = newZoneId,
                        updatedAtUtc = now,
                        syncState = SyncState.PENDING_UPSERT.name,
                        syncRevision = task.syncRevision + 1L
                    )
                )
                mutatedTask = true
            } else if (task.scheduledTimeZoneId.isBlank()) {
                taskDao.updateTask(
                    task.copy(
                        scheduledTimeZoneId = newZoneId,
                        updatedAtUtc = now,
                        syncState = SyncState.PENDING_UPSERT.name,
                        syncRevision = task.syncRevision + 1L
                    )
                )
                mutatedTask = true
            }
        }
        if (mutatedTask) triggerBackgroundCloudSync()

        val activeReminders = reminderDao.getPendingActiveReminders(ownerId)
        val updatedReminders = mutableListOf<ReminderEntity>()
        for (rem in activeReminders) {
            if (rem.isSnoozed) continue
            val linkedTask = rem.taskId?.let { taskDao.getTaskByIdForOwner(it, ownerId) }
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
                    val remappedBase = JalaliCalendar.remapWallClockTime(rem.effectiveBaseTriggerAtUtc(), effectiveOldZone, newZoneId)
                    val updated = rem.copy(
                        triggerAtUtc = remapped,
                        baseTriggerAtUtc = remappedBase,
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

    suspend fun getAllTasksOnce(): List<TaskEntity> = taskDao.getAllTasksOnce(ownerId)
    suspend fun getActiveTasksOnce(): List<TaskEntity> = taskDao.getActiveTasksOnce(ownerId)
    suspend fun getTaskById(id: Long): TaskEntity? =
        taskDao.getTaskByIdForOwner(id, ownerId)
    suspend fun searchTasks(query: String): List<TaskEntity> = taskDao.searchTasks(ownerId, query)
    suspend fun getOverdueTasks(nowUtc: Long = System.currentTimeMillis()): List<TaskEntity> =
        taskDao.getOverdueTasks(ownerId, nowUtc)

    suspend fun getSubStepsOnce(taskId: Long): List<SubStepEntity> =
        taskDao.getSubStepsForOwnerOnce(taskId, ownerId)

    suspend fun addSubStep(taskId: Long, title: String): Long {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return 0L
        taskDao.getTaskByIdForOwner(taskId, ownerId) ?: return 0L
        val current = taskDao.getSubStepsForOwnerOnce(taskId, ownerId)
        return taskDao.insertSubStep(
            SubStepEntity(
                ownerId = ownerId,
                taskId = taskId,
                title = cleanTitle,
                orderIndex = current.size
            )
        )
    }

    suspend fun toggleSubStep(step: SubStepEntity) {
        val existing = taskDao.getSubStepByIdForOwner(step.id, ownerId) ?: return
        taskDao.updateSubStep(existing.copy(isDone = !existing.isDone))
    }

    suspend fun deleteSubStep(stepId: Long) {
        taskDao.deleteSubStepByIdForOwner(stepId, ownerId)
    }

    suspend fun createNote(note: NoteEntity): Long {
        val now = System.currentTimeMillis()
        val id = noteDao.insertNote(
            note.copy(
                ownerId = ownerId,
                syncId = note.syncId.ifBlank { "n_${UUID.randomUUID()}" },
                syncState = SyncState.PENDING_UPSERT.name,
                syncRevision = 1L,
                hasSyncedRemotely = false,
                isDeleted = false,
                deletedAtUtc = null,
                createdAtUtc = now,
                updatedAtUtc = now
            )
        )
        triggerBackgroundCloudSync()
        return id
    }

    suspend fun updateNote(note: NoteEntity) {
        val now = System.currentTimeMillis()
        val previous = noteDao.getNoteByIdForOwner(note.id, ownerId) ?: return
        val contentOrTitleChanged =
            previous.title.trim() != note.title.trim() || previous.content.trim() != note.content.trim()
        val resolvedSummary = if (contentOrTitleChanged && note.summary == previous.summary) {
            ""
        } else {
            note.summary
        }
        val nextRev = maxOf(note.syncRevision, previous.syncRevision) + 1L
        val updated = previous.copy(
            title = note.title,
            content = note.content,
            category = note.category,
            tagsCsv = note.tagsCsv,
            linkedTaskId = note.linkedTaskId,
            isPinned = note.isPinned,
            ownerId = ownerId,
            syncId = previous.syncId.ifBlank { note.syncId.ifBlank { "n_${UUID.randomUUID()}" } },
            syncState = SyncState.PENDING_UPSERT.name,
            syncRevision = nextRev,
            hasSyncedRemotely = note.hasSyncedRemotely || previous.hasSyncedRemotely,
            isDeleted = false,
            summary = resolvedSummary,
            updatedAtUtc = now
        )
        noteDao.updateNote(updated)
        if (contentOrTitleChanged) {
            val linkedFact = memoryDao.findBySourceAndEntity(ownerId, "NOTE", previous.id)
            if (linkedFact != null) {
                memoryDao.updateFact(
                    linkedFact.copy(
                        factKey = note.title.trim(),
                        content = note.content.trim().take(200),
                        lastAccessedUtc = now
                    )
                )
            }
        }
        triggerBackgroundCloudSync()
    }

    suspend fun updateNoteSummaryOnly(
        noteId: Long,
        expectedUpdatedAtUtc: Long,
        summary: String
    ): Boolean {
        val cleanSummary = summary.trim()
        if (cleanSummary.isBlank()) return false
        val rows = noteDao.updateSummaryIfUnchanged(
            id = noteId,
            ownerId = ownerId,
            summary = cleanSummary,
            expectedUpdatedAt = expectedUpdatedAtUtc,
            newUpdatedAt = System.currentTimeMillis()
        )
        if (rows > 0) {
            triggerBackgroundCloudSync()
            return true
        }
        return false
    }

    suspend fun deleteNoteById(id: Long) {
        val now = System.currentTimeMillis()
        db.withTransaction {
            val existing = noteDao.getNoteById(id)?.takeIf { it.ownerId == ownerId } ?: return@withTransaction
            memoryDao.deleteBySourceAndEntity(ownerId, "NOTE", id)
            if (remoteSync != null && ownerId.isNotBlank()) {
                noteDao.updateNote(
                    existing.copy(
                        isDeleted = true,
                        deletedAtUtc = now,
                        updatedAtUtc = now,
                        syncState = SyncState.PENDING_DELETE.name,
                        syncRevision = existing.syncRevision + 1L
                    )
                )
            } else {
                noteDao.deleteNoteByIdForOwner(id, ownerId)
            }
        }
        triggerBackgroundCloudSync()
    }

    suspend fun searchNotes(query: String): List<NoteEntity> = noteDao.searchNotes(ownerId, query)
    suspend fun getNoteById(id: Long): NoteEntity? =
        noteDao.getNoteById(id)?.takeIf { it.ownerId == ownerId }

    suspend fun createReminder(reminder: ReminderEntity): Long {
        if (reminder.operationKey.isNotBlank()) {
            reminderDao.getByOperationKey(ownerId, reminder.operationKey)?.let { existing ->
                return existing.id
            }
        }
        val tz = reminder.scheduledTimeZoneId.ifBlank { prefsRepo.getSnapshot().timeZoneId }
        val resolvedBase = if (reminder.baseTriggerAtUtc > 0L) reminder.baseTriggerAtUtc else reminder.triggerAtUtc
        val resolvedLinkType = reminder.scheduleLinkType.ifBlank {
            if (reminder.taskId != null && reminder.offsetMinutesBeforeTask != null) {
                ReminderLinkType.RELATIVE_TO_TASK.name
            } else {
                ReminderLinkType.INDEPENDENT.name
            }
        }
        return reminderDao.insertReminder(
            reminder.copy(
                ownerId = ownerId,
                baseTriggerAtUtc = resolvedBase,
                scheduleLinkType = resolvedLinkType,
                scheduledTimeZoneId = tz
            )
        )
    }

    suspend fun updateReminder(reminder: ReminderEntity) {
        val existing = reminderDao.getReminderByIdForOwner(reminder.id, ownerId) ?: return
        val resolvedBase = if (reminder.baseTriggerAtUtc > 0L) reminder.baseTriggerAtUtc else reminder.triggerAtUtc
        reminderDao.updateReminder(
            reminder.copy(
                id = existing.id,
                ownerId = ownerId,
                baseTriggerAtUtc = resolvedBase
            )
        )
    }

    suspend fun getPendingReminders(): List<ReminderEntity> =
        reminderDao.getPendingActiveReminders(ownerId)

    suspend fun getAllRemindersOnce(): List<ReminderEntity> =
        reminderDao.getAllRemindersOnce(ownerId)

    suspend fun getActiveRemindersForOtherOwners(): List<ReminderEntity> =
        reminderDao.getActiveRemindersForOtherOwners(ownerId)

    suspend fun getAllRemindersForOtherOwners(): List<ReminderEntity> =
        reminderDao.getAllRemindersForOtherOwners(ownerId)

    suspend fun getRemindersForTask(taskId: Long): List<ReminderEntity> =
        reminderDao.getRemindersForTaskForOwner(taskId, ownerId)

    suspend fun getReminderById(id: Long): ReminderEntity? =
        reminderDao.getReminderByIdForOwner(id, ownerId)

    suspend fun deleteReminderById(id: Long) =
        reminderDao.deleteReminderByIdForOwner(id, ownerId)

    suspend fun deleteRemindersForTask(taskId: Long) =
        reminderDao.deleteRemindersForTaskForOwner(taskId, ownerId)

    fun observeTestReminders(): Flow<List<ReminderEntity>> =
        reminderDao.observeTestReminders(ownerId)

    suspend fun getTestReminders(): List<ReminderEntity> =
        reminderDao.getTestReminders(ownerId)

    suspend fun deleteTestReminders() {
        reminderDao.deleteTestReminders(ownerId)
    }

    suspend fun getNextUpcomingUserReminder(nowUtc: Long = System.currentTimeMillis()): ReminderEntity? =
        reminderDao.getNextUpcomingUserReminder(ownerId, nowUtc)

    suspend fun countActiveUserReminders(): Int =
        reminderDao.countActiveUserReminders(ownerId)

    suspend fun countFailedActiveReminders(): Int =
        reminderDao.countFailedActiveReminders(ownerId)

    suspend fun getRecentActiveUnfiredReminders(
        sinceUtc: Long,
        untilUtc: Long
    ): List<ReminderEntity> =
        reminderDao.getRecentActiveUnfiredReminders(ownerId, sinceUtc, untilUtc)

    suspend fun updateReminderSchedulingStatus(
        reminderId: Long,
        state: String,
        scheduledAtUtc: Long?,
        error: String = ""
    ) {
        reminderDao.updateSchedulingStatus(
            id = reminderId,
            ownerId = ownerId,
            state = state,
            scheduledAtUtc = scheduledAtUtc,
            error = error
        )
    }

    suspend fun getLatestActivePendingAction(
        conversationId: String = "default",
        nowUtc: Long = System.currentTimeMillis()
    ): PendingAssistantActionEntity? {
        pendingAssistantActionDao.expireBefore(nowUtc)
        return pendingAssistantActionDao.getLatestActiveForOwner(ownerId, nowUtc, conversationId)
    }

    suspend fun upsertPendingAssistantAction(action: PendingAssistantActionEntity) {
        pendingAssistantActionDao.upsertAction(action.copy(ownerId = ownerId))
    }

    suspend fun updatePendingAssistantActionStatus(actionId: String, status: String) {
        pendingAssistantActionDao.updateStatus(actionId, ownerId, status)
    }

    suspend fun cancelActivePendingAssistantActions() {
        pendingAssistantActionDao.cancelActiveForOwner(ownerId)
    }

    suspend fun getRecentPendingAssistantActions(): List<PendingAssistantActionEntity> =
        pendingAssistantActionDao.getRecentActionsForOwner(ownerId)

    fun currentMemoryEpoch(): Long = memoryEpoch.get()

    suspend fun saveMemoryFact(
        key: String,
        content: String,
        sourceType: String = "CONVERSATION",
        linkedEntityId: Long? = null,
        expectedEpoch: Long? = null
    ): Long {
        val cleanKey = key.trim()
        val cleanContent = content.trim()
        if (cleanKey.isBlank() || cleanContent.isBlank()) return 0L
        return memoryMutex.withLock {
            if (expectedEpoch != null && expectedEpoch != memoryEpoch.get()) {
                return@withLock 0L
            }
            val now = System.currentTimeMillis()
            val existing = if (linkedEntityId != null) {
                memoryDao.findBySourceAndEntity(ownerId, sourceType, linkedEntityId)
            } else {
                memoryDao.findByKeyAndSource(ownerId, cleanKey, sourceType)
            }
            if (existing != null) {
                memoryDao.updateFact(
                    existing.copy(
                        factKey = cleanKey,
                        content = cleanContent,
                        lastAccessedUtc = now
                    )
                )
                existing.id
            } else {
                memoryDao.insertFact(
                    MemoryFactEntity(
                        ownerId = ownerId,
                        factKey = cleanKey,
                        content = cleanContent,
                        sourceType = sourceType,
                        linkedEntityId = linkedEntityId,
                        createdAtUtc = now,
                        lastAccessedUtc = now
                    )
                )
            }
        }
    }

    suspend fun searchMemoryFacts(query: String): List<MemoryFactEntity> =
        memoryDao.searchFacts(ownerId, query)

    suspend fun getTopMemoryFacts(): List<MemoryFactEntity> =
        memoryDao.getTopFactsOnce(ownerId)

    suspend fun deleteMemoryFact(id: Long) = memoryDao.deleteFactById(id, ownerId)

    suspend fun addChatMessage(message: ChatMessageEntity): Long =
        chatDao.insertMessage(message.copy(ownerId = ownerId))

    suspend fun getRecentChatMessages(limit: Int = 10): List<ChatMessageEntity> =
        chatDao.getRecentMessagesDesc(ownerId, limit).reversed()

    suspend fun clearChatHistory(clearConversationMemories: Boolean = true) {
        if (clearConversationMemories) {
            memoryEpoch.incrementAndGet()
        }
        memoryMutex.withLock {
            db.withTransaction {
                chatDao.clearHistory(ownerId)
                pendingAssistantActionDao.cancelActiveForOwner(ownerId)
                if (clearConversationMemories) {
                    memoryDao.deleteBySourceType(ownerId, "CONVERSATION")
                }
            }
        }
    }

    suspend fun clearAssistantHistoryAndAllMemory() {
        memoryEpoch.incrementAndGet()
        memoryMutex.withLock {
            db.withTransaction {
                chatDao.clearHistory(ownerId)
                pendingAssistantActionDao.clearForOwner(ownerId)
                memoryDao.clearAllFacts(ownerId)
            }
        }
    }

    suspend fun logFocusMinutes(title: String, minutes: Int) {
        if (minutes <= 0) return
        val now = System.currentTimeMillis()
        val tz = prefsRepo.getSnapshot().timeZoneId
        val dateKey = JalaliCalendar.fromUtcMillis(now, tz).toKey()
        trackingDao.insertActivity(
            ActivityLogEntity(
                ownerId = ownerId,
                actionType = "FOCUS_MINUTES",
                title = title,
                durationMinutes = minutes,
                jalaliDateKey = dateKey,
                timestampUtc = now
            )
        )
    }

    suspend fun logAiUsage(log: AiUsageLogEntity) {
        trackingDao.insertAiUsage(log.copy(ownerId = ownerId))
    }

    fun triggerBackgroundCloudSync() {
        if (!autoTriggerBackgroundSync || remoteSync == null || ownerId.isBlank() || !syncScope.isActive) return
        appContext?.let { CloudSyncWorker.enqueue(it, ownerId) }
        pendingBackgroundResync.set(true)
        synchronized(bgSyncLock) {
            if (backgroundSyncJob?.isActive == true) return
            backgroundSyncJob = syncScope.launch {
                while (isActive && pendingBackgroundResync.getAndSet(false)) {
                    flushPendingCloudSync()
                }
            }
        }
    }

    fun close() {
        pendingBackgroundResync.set(false)
        syncScope.cancel()
    }

    suspend fun flushPendingCloudSync(): Boolean = syncMutex.withLock {
        pendingBackgroundResync.set(false)
        flushPendingCloudSyncLocked()
    }

    private fun isRemoteNotFound(throwable: Throwable?): Boolean =
        (throwable as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.NOT_FOUND

    private fun isOwnerMismatch(throwable: Throwable?): Boolean =
        throwable is AccountSyncMismatchException

    private suspend fun flushPendingCloudSyncLocked(): Boolean {
        val remote = remoteSync ?: return true
        if (ownerId.isBlank()) return true
        var allSucceeded = true

        val pendingTasks = taskDao.getPendingSyncTasks(ownerId)
        for (task in pendingTasks) {
            if (task.ownerId != ownerId) continue
            if (task.isDeleted || task.syncState == SyncState.PENDING_DELETE.name) {
                val res = remote.deleteTask(task.syncId, ownerId)
                if (isOwnerMismatch(res.exceptionOrNull())) return false
                val legacyRes = if (task.legacyRemoteDocId.isNotBlank()) {
                    remote.deleteTask(task.legacyRemoteDocId, ownerId).also {
                        if (isOwnerMismatch(it.exceptionOrNull())) return false
                    }
                } else {
                    Result.success(Unit)
                }
                if (res.isSuccess && legacyRes.isSuccess) {
                    db.withTransaction {
                        val deletedRows = taskDao.deleteTaskTombstoneIfRevisionMatches(
                            id = task.id,
                            ownerId = ownerId,
                            expectedRevision = task.syncRevision
                        )
                        if (deletedRows > 0) {
                            reminderDao.deleteRemindersForTaskForOwner(task.id, ownerId)
                        }
                    }
                } else {
                    allSucceeded = false
                }
            } else {
                var effectiveTask = task
                if (!effectiveTask.hasSyncedRemotely && effectiveTask.remotePresenceUnknown) {
                    val primaryExistsRes = remote.taskExists(effectiveTask.syncId, ownerId)
                    if (isOwnerMismatch(primaryExistsRes.exceptionOrNull())) return false
                    if (primaryExistsRes.isFailure) {
                        allSucceeded = false
                        continue
                    }
                    val legacyExists = if (primaryExistsRes.getOrNull() == false && effectiveTask.legacyRemoteDocId.isNotBlank()) {
                        val legacyCheck = remote.taskExists(effectiveTask.legacyRemoteDocId, ownerId)
                        if (isOwnerMismatch(legacyCheck.exceptionOrNull())) return false
                        if (legacyCheck.isFailure) {
                            allSucceeded = false
                            continue
                        }
                        legacyCheck.getOrNull() == true
                    } else {
                        false
                    }
                    if (primaryExistsRes.getOrNull() == true) {
                        taskDao.markTaskRemoteExists(effectiveTask.id, ownerId, effectiveTask.syncId)
                        effectiveTask = effectiveTask.copy(hasSyncedRemotely = true, remotePresenceUnknown = false)
                    } else if (legacyExists && effectiveTask.legacyRemoteDocId.isNotBlank()) {
                        // Promote existing legacy doc ID safely without losing data
                        val promoted = effectiveTask.copy(
                            syncId = effectiveTask.legacyRemoteDocId,
                            hasSyncedRemotely = true,
                            remotePresenceUnknown = false
                        )
                        taskDao.updateTask(promoted)
                        effectiveTask = promoted
                    }
                }

                val res = if (!effectiveTask.hasSyncedRemotely) {
                    remote.createTask(effectiveTask, ownerId)
                } else {
                    remote.updateTask(effectiveTask, ownerId)
                }
                val err = res.exceptionOrNull()
                if (isOwnerMismatch(err)) return false

                if (res.isSuccess) {
                    val casRows = taskDao.markTaskSyncedIfRevisionMatches(
                        id = effectiveTask.id,
                        ownerId = ownerId,
                        syncId = effectiveTask.syncId,
                        expectedRevision = effectiveTask.syncRevision
                    )
                    if (casRows == 0 && !effectiveTask.hasSyncedRemotely) {
                        taskDao.markTaskRemoteExists(effectiveTask.id, ownerId, effectiveTask.syncId)
                    }
                } else if (effectiveTask.hasSyncedRemotely && isRemoteNotFound(err)) {
                    db.withTransaction {
                        val deletedRows = taskDao.deleteTaskIfRevisionMatches(
                            id = effectiveTask.id,
                            ownerId = ownerId,
                            expectedRevision = effectiveTask.syncRevision
                        )
                        if (deletedRows > 0) {
                            reminderDao.deleteRemindersForTaskForOwner(effectiveTask.id, ownerId)
                            memoryDao.deleteBySourceAndEntity(ownerId, "TASK", effectiveTask.id)
                        }
                    }
                } else {
                    allSucceeded = false
                }
            }
        }

        val pendingNotes = noteDao.getPendingSyncNotes(ownerId)
        for (note in pendingNotes) {
            if (note.ownerId != ownerId) continue
            if (note.isDeleted || note.syncState == SyncState.PENDING_DELETE.name) {
                val res = remote.deleteNote(note.syncId, ownerId)
                if (isOwnerMismatch(res.exceptionOrNull())) return false
                val legacyRes = if (note.legacyRemoteDocId.isNotBlank()) {
                    remote.deleteNote(note.legacyRemoteDocId, ownerId).also {
                        if (isOwnerMismatch(it.exceptionOrNull())) return false
                    }
                } else {
                    Result.success(Unit)
                }
                if (res.isSuccess && legacyRes.isSuccess) {
                    noteDao.deleteNoteTombstoneIfRevisionMatches(
                        id = note.id,
                        ownerId = ownerId,
                        expectedRevision = note.syncRevision
                    )
                } else {
                    allSucceeded = false
                }
            } else {
                var effectiveNote = note
                if (!effectiveNote.hasSyncedRemotely && effectiveNote.remotePresenceUnknown) {
                    val primaryExistsRes = remote.noteExists(effectiveNote.syncId, ownerId)
                    if (isOwnerMismatch(primaryExistsRes.exceptionOrNull())) return false
                    if (primaryExistsRes.isFailure) {
                        allSucceeded = false
                        continue
                    }
                    val legacyExists = if (primaryExistsRes.getOrNull() == false && effectiveNote.legacyRemoteDocId.isNotBlank()) {
                        val legacyCheck = remote.noteExists(effectiveNote.legacyRemoteDocId, ownerId)
                        if (isOwnerMismatch(legacyCheck.exceptionOrNull())) return false
                        if (legacyCheck.isFailure) {
                            allSucceeded = false
                            continue
                        }
                        legacyCheck.getOrNull() == true
                    } else {
                        false
                    }
                    if (primaryExistsRes.getOrNull() == true) {
                        noteDao.markNoteRemoteExists(effectiveNote.id, ownerId, effectiveNote.syncId)
                        effectiveNote = effectiveNote.copy(hasSyncedRemotely = true, remotePresenceUnknown = false)
                    } else if (legacyExists && effectiveNote.legacyRemoteDocId.isNotBlank()) {
                        val promoted = effectiveNote.copy(
                            syncId = effectiveNote.legacyRemoteDocId,
                            hasSyncedRemotely = true,
                            remotePresenceUnknown = false
                        )
                        noteDao.updateNote(promoted)
                        effectiveNote = promoted
                    }
                }

                val res = if (!effectiveNote.hasSyncedRemotely) {
                    remote.createNote(effectiveNote, ownerId)
                } else {
                    remote.updateNote(effectiveNote, ownerId)
                }
                val err = res.exceptionOrNull()
                if (isOwnerMismatch(err)) return false

                if (res.isSuccess) {
                    val casRows = noteDao.markNoteSyncedIfRevisionMatches(
                        id = effectiveNote.id,
                        ownerId = ownerId,
                        syncId = effectiveNote.syncId,
                        expectedRevision = effectiveNote.syncRevision
                    )
                    if (casRows == 0 && !effectiveNote.hasSyncedRemotely) {
                        noteDao.markNoteRemoteExists(effectiveNote.id, ownerId, effectiveNote.syncId)
                    }
                } else if (effectiveNote.hasSyncedRemotely && isRemoteNotFound(err)) {
                    db.withTransaction {
                        val deletedRows = noteDao.deleteNoteIfRevisionMatches(
                            id = effectiveNote.id,
                            ownerId = ownerId,
                            expectedRevision = effectiveNote.syncRevision
                        )
                        if (deletedRows > 0) {
                            memoryDao.deleteBySourceAndEntity(ownerId, "NOTE", effectiveNote.id)
                        }
                    }
                } else {
                    allSucceeded = false
                }
            }
        }

        return allSucceeded
    }

    suspend fun applyCloudTasksSnapshot(records: List<FirestoreTaskRecord>): List<Long> =
        applyCloudTasksSnapshot(records = records, isFromCache = false, hasPendingWrites = false)

    suspend fun applyCloudTasksSnapshot(
        records: List<FirestoreTaskRecord>,
        isFromCache: Boolean,
        hasPendingWrites: Boolean
    ): List<Long> = syncMutex.withLock {
        val canceledReminderIds = mutableListOf<Long>()
        val remindersToSchedule = mutableListOf<ReminderEntity>()
        val remoteIds = records.map { it.id }.toSet()
        val now = System.currentTimeMillis()

        db.withTransaction {
            for (record in records) {
                if (record.id.isBlank()) continue
                if (record.userId.isNotBlank() && record.userId != ownerId) continue

                val existing = taskDao.getTaskBySyncIdIncludingDeleted(ownerId, record.id)
                    ?: taskDao.getTaskByLegacyRemoteDocId(ownerId, record.id)

                val remoteUpdated = record.updatedAt?.toDate()?.time ?: now
                val remoteCreated = record.createdAt?.toDate()?.time ?: remoteUpdated

                if (record.isDeleted) {
                    if (existing != null && !existing.isDeleted &&
                        (existing.syncState == SyncState.SYNCED.name || (!isFromCache && !hasPendingWrites && record.syncRevision > existing.syncRevision))
                    ) {
                        val rems = reminderDao.getRemindersForTaskForOwner(existing.id, ownerId)
                        rems.forEach { canceledReminderIds.add(it.id) }
                        reminderDao.deleteRemindersForTaskForOwner(existing.id, ownerId)
                        taskDao.deleteSubStepsForTaskForOwner(existing.id, ownerId)
                        noteDao.clearLinkedTaskIdForOwner(existing.id, ownerId)
                        memoryDao.deleteBySourceAndEntity(ownerId, "TASK", existing.id)
                        taskDao.deleteTaskByIdForOwner(existing.id, ownerId)
                    }
                    continue
                }

                if (existing == null) {
                    val insertedTaskId = taskDao.insertTask(
                        TaskEntity(
                            ownerId = ownerId,
                            syncId = record.id,
                            syncState = SyncState.SYNCED.name,
                            syncRevision = record.syncRevision.coerceAtLeast(1L),
                            hasSyncedRemotely = true,
                            remotePresenceUnknown = false,
                            isDeleted = false,
                            title = record.title,
                            description = record.description,
                            listType = record.listType,
                            priority = record.priority,
                            status = record.status,
                            scheduledAtUtc = record.scheduledAtUtc,
                            completedAtUtc = record.completedAtUtc,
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
                    if (!isFromCache && !hasPendingWrites &&
                        record.status != TaskStatus.DONE.name &&
                        record.scheduledAtUtc != null &&
                        record.scheduledAtUtc > now + 30_000L
                    ) {
                        val newRem = ReminderEntity(
                            ownerId = ownerId,
                            taskId = insertedTaskId,
                            title = record.title.ifBlank { "کار زمان‌بندی‌شده" }.trim().let {
                                if (it.startsWith("یادآوری:")) it else "یادآوری: $it"
                            },
                            message = record.nextStepHint.ifBlank { record.description.take(160) },
                            triggerAtUtc = record.scheduledAtUtc,
                            baseTriggerAtUtc = record.scheduledAtUtc,
                            scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name,
                            offsetMinutesBeforeTask = 0,
                            priority = record.priority,
                            repeatRule = record.recurrenceRule,
                            repeatInterval = record.recurrenceInterval.coerceAtLeast(1),
                            scheduledTimeZoneId = record.scheduledTimeZoneId,
                            isImportant = record.priority == TaskPriority.URGENT.name || record.priority == TaskPriority.HIGH.name,
                            isActive = true,
                            isFired = false,
                            createdAtUtc = now
                        )
                        val newRemId = reminderDao.insertReminder(newRem)
                        remindersToSchedule.add(newRem.copy(id = newRemId))
                    }
                } else if (existing.isDeleted || existing.syncState == SyncState.PENDING_DELETE.name) {
                    // Keep tombstone so offline local deletion is never resurrected
                    continue
                } else if (
                    (existing.syncState == SyncState.SYNCED.name && (!existing.hasSyncedRemotely || existing.syncId != record.id || remoteUpdated >= existing.updatedAtUtc)) ||
                    (!isFromCache && !hasPendingWrites && existing.syncState == SyncState.PENDING_UPSERT.name && remoteUpdated > existing.updatedAtUtc + 5_000L && record.syncRevision > existing.syncRevision)
                ) {
                    val preservedDescription = if (
                        ((existing.description.length > 2000 && record.description.length == 2000) ||
                            (existing.description.length > 100_000 && record.description.length == 100_000)) &&
                            existing.description.startsWith(record.description)
                    ) {
                        existing.description
                    } else {
                        record.description
                    }
                    val preservedNextStep = if (
                        ((existing.nextStepHint.length > 500 && record.nextStepHint.length == 500) ||
                            (existing.nextStepHint.length > 100_000 && record.nextStepHint.length == 100_000)) &&
                            existing.nextStepHint.startsWith(record.nextStepHint)
                    ) {
                        existing.nextStepHint
                    } else {
                        record.nextStepHint
                    }
                    taskDao.updateTask(
                        existing.copy(
                            syncId = record.id,
                            syncState = SyncState.SYNCED.name,
                            syncRevision = maxOf(existing.syncRevision + 1L, record.syncRevision),
                            hasSyncedRemotely = true,
                            remotePresenceUnknown = false,
                            title = record.title,
                            description = preservedDescription,
                            listType = record.listType,
                            priority = record.priority,
                            status = record.status,
                            scheduledAtUtc = record.scheduledAtUtc,
                            completedAtUtc = record.completedAtUtc,
                            estimatedMinutes = record.estimatedMinutes,
                            isFixedEvent = record.fixedEvent,
                            category = record.category,
                            recurrenceRule = record.recurrenceRule,
                            recurrenceInterval = record.recurrenceInterval.coerceAtLeast(1),
                            scheduledTimeZoneId = record.scheduledTimeZoneId.ifBlank { existing.scheduledTimeZoneId },
                            nextStepHint = preservedNextStep,
                            reminderDisabledByUser = existing.reminderDisabledByUser,
                            updatedAtUtc = remoteUpdated
                        )
                    )
                }
            }

            // Only propagate implicit remote absence deletion from authoritative server-confirmed snapshots
            if (!isFromCache && !hasPendingWrites) {
                val localAll = taskDao.getAllTasksIncludingDeletedOnce(ownerId)
                for (local in localAll) {
                    if (!local.isDeleted && local.syncState == SyncState.SYNCED.name) {
                        val presentRemotely = local.syncId in remoteIds ||
                            (local.legacyRemoteDocId.isNotBlank() && local.legacyRemoteDocId in remoteIds)
                        if (!presentRemotely) {
                            val deleted = taskDao.deleteSyncedTaskIfRevisionMatches(
                                id = local.id,
                                ownerId = ownerId,
                                expectedRevision = local.syncRevision
                            )
                            if (deleted > 0) {
                                val rems = reminderDao.getRemindersForTaskForOwner(local.id, ownerId)
                                rems.forEach { canceledReminderIds.add(it.id) }
                                reminderDao.deleteRemindersForTaskForOwner(local.id, ownerId)
                                taskDao.deleteSubStepsForTaskForOwner(local.id, ownerId)
                                noteDao.clearLinkedTaskIdForOwner(local.id, ownerId)
                                memoryDao.deleteBySourceAndEntity(ownerId, "TASK", local.id)
                            }
                        }
                    }
                }
            }
        }

        if (remindersToSchedule.isNotEmpty() && appContext != null) {
            val prefs = prefsRepo.getSnapshot()
            val scheduler = com.example.reminders.ReminderScheduler(appContext)
            remindersToSchedule.forEach { rem ->
                val out = scheduler.scheduleReminder(rem, prefs.reminderAlertMode)
                reminderDao.updateSchedulingStatus(rem.id, ownerId, out.stateCode, out.scheduledForUtc, out.errorMessageFa)
            }
        }

        if (remoteSync != null && !isFromCache && !hasPendingWrites &&
            (taskDao.countPendingSyncTasks(ownerId) > 0 || noteDao.countPendingSyncNotes(ownerId) > 0)
        ) {
            flushPendingCloudSyncLocked()
        }
        canceledReminderIds
    }

    suspend fun applyCloudNotesSnapshot(records: List<FirestoreNoteRecord>) =
        applyCloudNotesSnapshot(records = records, isFromCache = false, hasPendingWrites = false)

    suspend fun applyCloudNotesSnapshot(
        records: List<FirestoreNoteRecord>,
        isFromCache: Boolean,
        hasPendingWrites: Boolean
    ) = syncMutex.withLock {
        val remoteIds = records.map { it.id }.toSet()

        db.withTransaction {
            for (record in records) {
                if (record.id.isBlank()) continue
                if (record.userId.isNotBlank() && record.userId != ownerId) continue

                val existing = noteDao.getNoteBySyncIdIncludingDeleted(ownerId, record.id)
                    ?: noteDao.getNoteByLegacyRemoteDocId(ownerId, record.id)

                val remoteUpdated = record.updatedAt?.toDate()?.time ?: System.currentTimeMillis()
                val remoteCreated = record.createdAt?.toDate()?.time ?: remoteUpdated

                if (record.isDeleted) {
                    if (existing != null && !existing.isDeleted &&
                        (existing.syncState == SyncState.SYNCED.name || (!isFromCache && !hasPendingWrites && record.syncRevision > existing.syncRevision))
                    ) {
                        memoryDao.deleteBySourceAndEntity(ownerId, "NOTE", existing.id)
                        noteDao.deleteNoteByIdForOwner(existing.id, ownerId)
                    }
                    continue
                }

                if (existing == null) {
                    noteDao.insertNote(
                        NoteEntity(
                            ownerId = ownerId,
                            syncId = record.id,
                            syncState = SyncState.SYNCED.name,
                            syncRevision = record.syncRevision.coerceAtLeast(1L),
                            hasSyncedRemotely = true,
                            remotePresenceUnknown = false,
                            isDeleted = false,
                            title = record.title,
                            content = record.content,
                            category = record.category,
                            summary = record.summary,
                            createdAtUtc = remoteCreated,
                            updatedAtUtc = remoteUpdated
                        )
                    )
                } else if (existing.isDeleted || existing.syncState == SyncState.PENDING_DELETE.name) {
                    continue
                } else if (
                    (existing.syncState == SyncState.SYNCED.name && (!existing.hasSyncedRemotely || existing.syncId != record.id || remoteUpdated >= existing.updatedAtUtc)) ||
                    (!isFromCache && !hasPendingWrites && existing.syncState == SyncState.PENDING_UPSERT.name && remoteUpdated > existing.updatedAtUtc + 5_000L && record.syncRevision > existing.syncRevision)
                ) {
                    val preservedContent = if (
                        ((existing.content.length > 5000 && record.content.length == 5000) ||
                            (existing.content.length > 100_000 && record.content.length == 100_000)) &&
                            existing.content.startsWith(record.content)
                    ) {
                        existing.content
                    } else {
                        record.content
                    }
                    val preservedSummary = if (
                        ((existing.summary.length > 1000 && record.summary.length == 1000) ||
                            (existing.summary.length > 100_000 && record.summary.length == 100_000)) &&
                            existing.summary.startsWith(record.summary)
                    ) {
                        existing.summary
                    } else {
                        record.summary
                    }
                    val updatedNote = existing.copy(
                        syncId = record.id,
                        syncState = SyncState.SYNCED.name,
                        syncRevision = maxOf(existing.syncRevision + 1L, record.syncRevision),
                        hasSyncedRemotely = true,
                        remotePresenceUnknown = false,
                        title = record.title,
                        content = preservedContent,
                        category = record.category,
                        summary = preservedSummary,
                        updatedAtUtc = remoteUpdated
                    )
                    noteDao.updateNote(updatedNote)
                    val linkedFact = memoryDao.findBySourceAndEntity(ownerId, "NOTE", existing.id)
                    if (linkedFact != null) {
                        memoryDao.updateFact(
                            linkedFact.copy(
                                factKey = record.title.trim(),
                                content = record.content.trim().take(200),
                                lastAccessedUtc = System.currentTimeMillis()
                            )
                        )
                    }
                }
            }

            if (!isFromCache && !hasPendingWrites) {
                val localAll = noteDao.getAllNotesIncludingDeletedOnce(ownerId)
                for (local in localAll) {
                    if (!local.isDeleted && local.syncState == SyncState.SYNCED.name) {
                        val presentRemotely = local.syncId in remoteIds ||
                            (local.legacyRemoteDocId.isNotBlank() && local.legacyRemoteDocId in remoteIds)
                        if (!presentRemotely) {
                            val deleted = noteDao.deleteSyncedNoteIfRevisionMatches(
                                id = local.id,
                                ownerId = ownerId,
                                expectedRevision = local.syncRevision
                            )
                            if (deleted > 0) {
                                memoryDao.deleteBySourceAndEntity(ownerId, "NOTE", local.id)
                            }
                        }
                    }
                }
            }
        }

        if (remoteSync != null && !isFromCache && !hasPendingWrites &&
            (taskDao.countPendingSyncTasks(ownerId) > 0 || noteDao.countPendingSyncNotes(ownerId) > 0)
        ) {
            flushPendingCloudSyncLocked()
        }
    }

    suspend fun hasGuestDataToImport(): Boolean {
        if (ownerId.isBlank()) return false
        return taskDao.countGuestTasks() > 0 ||
            noteDao.countGuestNotes() > 0 ||
            reminderDao.countGuestStandaloneReminders() > 0 ||
            customListDao.countGuestCustomLists() > 0
    }

    suspend fun importGuestDataToCurrentUser(): Int {
        if (ownerId.isBlank()) return 0
        var importedCount = 0
        db.withTransaction {
            importedCount = taskDao.countGuestTasks() +
                noteDao.countGuestNotes() +
                reminderDao.countGuestStandaloneReminders() +
                customListDao.countGuestCustomLists()
            if (importedCount == 0) return@withTransaction

            customListDao.reassignNonConflictingGuestLists(ownerId)
            categoryDao.reassignNonConflictingGuestCategories(ownerId)
            taskDao.reassignGuestTasksToOwner(ownerId)
            taskDao.reassignGuestSubStepsToOwner(ownerId)
            noteDao.reassignGuestNotesToOwner(ownerId)
            reminderDao.reassignGuestRemindersToOwner(ownerId)
            memoryDao.reassignGuestFactsToOwner(ownerId)
            trackingDao.reassignGuestActivityToOwner(ownerId)
        }
        if (importedCount > 0) {
            if (appContext != null) {
                val prefs = prefsRepo.getSnapshot()
                val scheduler = com.example.reminders.ReminderScheduler(appContext)
                reminderDao.getPendingActiveReminders(ownerId).forEach { rem ->
                    val out = scheduler.scheduleReminder(rem, prefs.reminderAlertMode)
                    reminderDao.updateSchedulingStatus(rem.id, ownerId, out.stateCode, out.scheduledForUtc, out.errorMessageFa)
                }
            }
            triggerBackgroundCloudSync()
        }
        return importedCount
    }

    suspend fun clearAllUserData() {
        chatDao.clearHistory(ownerId)
        pendingAssistantActionDao.clearForOwner(ownerId)
        memoryDao.clearAllFacts(ownerId)
        trackingDao.clearActivityLogs(ownerId)
        trackingDao.clearAiUsageLogs(ownerId)
    }
}
