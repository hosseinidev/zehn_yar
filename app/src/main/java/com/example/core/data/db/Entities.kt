package com.example.core.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.core.time.JalaliCalendar

import java.util.UUID

enum class TaskListType {
    PRIMARY_FOCUS, // فهرست اول: کارهای اصلی و قابل اقدام
    BACKLOG_LIFE   // فهرست دوم: کارهای بعدی، پروژه‌ها و امور زندگی
}

enum class TaskPriority(val weight: Int, val labelFa: String) {
    URGENT(4, "فوری"),
    HIGH(3, "بالا"),
    MEDIUM(2, "متوسط"),
    LOW(1, "کم")
}

enum class TaskStatus(val labelFa: String) {
    TODO("در انتظار"),
    IN_PROGRESS("در حال انجام"),
    DONE("انجام شده"),
    POSTPONED("منتقل شده")
}

enum class RecurrenceRule(val labelFa: String) {
    NONE("بدون تکرار"),
    DAILY("روزانه"),
    WEEKLY("هفتگی"),
    MONTHLY("ماهانه"),
    CUSTOM_HOURS("ساعتی سفارشی"),
    CUSTOM_DAYS("روزانه سفارشی"),
    CUSTOM_WEEKS("هفتگی سفارشی");

    fun formatFa(interval: Int = 1, usePersianDigits: Boolean = true): String {
        val safe = interval.coerceAtLeast(1)
        val raw = when (this) {
            NONE -> "بدون تکرار"
            DAILY -> if (safe == 1) "روزانه" else "هر $safe روز"
            WEEKLY -> if (safe == 1) "هفتگی" else "هر $safe هفته"
            MONTHLY -> if (safe == 1) "ماهانه" else "هر $safe ماه"
            CUSTOM_HOURS -> "هر $safe ساعت"
            CUSTOM_DAYS -> "هر $safe روز"
            CUSTOM_WEEKS -> "هر $safe هفته"
        }
        return if (usePersianDigits) JalaliCalendar.toPersianDigits(raw) else raw
    }
}

enum class EnergyLevel(val labelFa: String) {
    LOW("کم‌انرژی"),
    MEDIUM("متعادل"),
    HIGH("پرانرژی")
}

enum class SyncState {
    PENDING_UPSERT,
    SYNCED,
    PENDING_DELETE
}

enum class ReminderLinkType {
    RELATIVE_TO_TASK,
    INDEPENDENT
}

@Entity(
    tableName = "custom_task_lists",
    indices = [Index(value = ["ownerId", "listKey"], unique = true)]
)
data class CustomTaskListEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val listKey: String,
    val title: String,
    val subtitle: String = "",
    val colorHex: Long = 0xFF2563EBL,
    val sortOrder: Int = 0,
    val isDefault: Boolean = false,
    val ownerId: String = ""
)

@Entity(
    tableName = "task_categories",
    indices = [Index(value = ["ownerId", "name"], unique = true)]
)
data class TaskCategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val colorHex: Long = 0xFF2563EBL,
    val sortOrder: Int = 0,
    val ownerId: String = ""
)

@Entity(
    tableName = "tasks",
    indices = [
        Index(value = ["ownerId", "isDeleted"]),
        Index(value = ["ownerId", "syncId"], unique = true)
    ]
)
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val description: String = "",
    val listType: String = TaskListType.PRIMARY_FOCUS.name,
    val priority: String = TaskPriority.MEDIUM.name,
    val status: String = TaskStatus.TODO.name,
    val scheduledAtUtc: Long? = null,
    val deadlineUtc: Long? = null,
    val estimatedMinutes: Int? = null,
    val isFixedEvent: Boolean = false,
    val category: String = "عمومی",
    val tagsCsv: String = "",
    val parentTaskId: Long? = null,
    val dependsOnTaskId: Long? = null,
    val recurrenceRule: String = RecurrenceRule.NONE.name,
    val recurrenceInterval: Int = 1,
    val scheduledTimeZoneId: String = "",
    val nextStepHint: String = "",
    val energyRequired: String = EnergyLevel.MEDIUM.name,
    val createdAtUtc: Long = System.currentTimeMillis(),
    val updatedAtUtc: Long = System.currentTimeMillis(),
    val completedAtUtc: Long? = null,
    val ownerId: String = "",
    val syncId: String = "t_${UUID.randomUUID()}",
    val syncState: String = SyncState.PENDING_UPSERT.name,
    val syncRevision: Long = 1L,
    val hasSyncedRemotely: Boolean = false,
    val remotePresenceUnknown: Boolean = false,
    val legacyRemoteDocId: String = "",
    val isDeleted: Boolean = false,
    val deletedAtUtc: Long? = null,
    val generatedNextTaskId: Long? = null,
    val reminderDisabledByUser: Boolean = false
)

@Entity(
    tableName = "sub_steps",
    foreignKeys = [
        ForeignKey(
            entity = TaskEntity::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("taskId"), Index("ownerId")]
)
data class SubStepEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: Long,
    val title: String,
    val isDone: Boolean = false,
    val orderIndex: Int = 0,
    val ownerId: String = ""
)

@Entity(
    tableName = "notes",
    indices = [
        Index(value = ["ownerId", "isDeleted"]),
        Index(value = ["ownerId", "syncId"], unique = true)
    ]
)
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val content: String,
    val category: String = "ایده",
    val tagsCsv: String = "",
    val linkedTaskId: Long? = null,
    val summary: String = "",
    val isPinned: Boolean = false,
    val createdAtUtc: Long = System.currentTimeMillis(),
    val updatedAtUtc: Long = System.currentTimeMillis(),
    val ownerId: String = "",
    val syncId: String = "n_${UUID.randomUUID()}",
    val syncState: String = SyncState.PENDING_UPSERT.name,
    val syncRevision: Long = 1L,
    val hasSyncedRemotely: Boolean = false,
    val remotePresenceUnknown: Boolean = false,
    val legacyRemoteDocId: String = "",
    val isDeleted: Boolean = false,
    val deletedAtUtc: Long? = null
)

@Entity(
    tableName = "reminders",
    indices = [
        Index(value = ["ownerId", "isActive", "isFired"]),
        Index(value = ["taskId"]),
        Index(value = ["ownerId", "operationKey"])
    ]
)
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: Long? = null,
    val title: String,
    val message: String = "",
    val triggerAtUtc: Long,
    val repeatRule: String = RecurrenceRule.NONE.name,
    val repeatInterval: Int = 1,
    val priority: String = TaskPriority.HIGH.name,
    val alertMode: String = "SOUND_AND_VIBRATE",
    val offsetMinutesBeforeTask: Int? = null,
    val scheduledTimeZoneId: String = "",
    val isImportant: Boolean = false,
    val snoozeCount: Int = 0,
    val isActive: Boolean = true,
    val isFired: Boolean = false,
    val disabledByTaskCompletion: Boolean = false,
    val isSnoozed: Boolean = false,
    val createdAtUtc: Long = System.currentTimeMillis(),
    val ownerId: String = "",
    val baseTriggerAtUtc: Long = 0L,
    val scheduleLinkType: String = "",
    val isTestReminder: Boolean = false,
    val operationKey: String = "",
    val schedulingState: String = "SCHEDULED",
    val lastScheduledAtUtc: Long? = null,
    val lastScheduleError: String = ""
) {
    fun effectiveBaseTriggerAtUtc(): Long = if (baseTriggerAtUtc > 0L) baseTriggerAtUtc else triggerAtUtc

    fun isLinkedToTaskSchedule(): Boolean = when (scheduleLinkType) {
        ReminderLinkType.RELATIVE_TO_TASK.name -> true
        ReminderLinkType.INDEPENDENT.name -> false
        else -> offsetMinutesBeforeTask != null && offsetMinutesBeforeTask >= 0
    }
}

@Entity(
    tableName = "daily_plan_slots",
    indices = [Index(value = ["ownerId", "jalaliDateKey"])]
)
data class DailyPlanSlotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val jalaliDateKey: String,
    val taskId: Long? = null,
    val title: String,
    val startMinuteOfDay: Int,
    val durationMinutes: Int,
    val slotType: String = "TASK", // TASK, FIXED_EVENT, BREAK, BUFFER
    val isCompleted: Boolean = false,
    val isAdaptiveRescheduled: Boolean = false,
    val reasonFa: String = "",
    val ownerId: String = ""
)

@Entity(
    tableName = "memory_facts",
    indices = [Index(value = ["ownerId", "sourceType", "linkedEntityId"])]
)
data class MemoryFactEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val factKey: String,
    val content: String,
    val sourceType: String = "CONVERSATION", // CONVERSATION, TASK, NOTE, PREFERENCE
    val linkedEntityId: Long? = null,
    val createdAtUtc: Long = System.currentTimeMillis(),
    val lastAccessedUtc: Long = System.currentTimeMillis(),
    val ownerId: String = ""
)

@Entity(
    tableName = "chat_messages",
    indices = [Index(value = ["ownerId", "timestampUtc"])]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String, // USER, ASSISTANT, ACTION
    val text: String,
    val actionSummary: String = "",
    val providerName: String = "",
    val isOfflineFallback: Boolean = false,
    val timestampUtc: Long = System.currentTimeMillis(),
    val ownerId: String = ""
)

@Entity(
    tableName = "activity_logs",
    indices = [Index(value = ["ownerId", "jalaliDateKey"])]
)
data class ActivityLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val actionType: String, // TASK_COMPLETED, TASK_CREATED, HABIT_CHECK, FOCUS_MINUTES
    val title: String,
    val entityId: Long? = null,
    val durationMinutes: Int = 0,
    val jalaliDateKey: String,
    val timestampUtc: Long = System.currentTimeMillis(),
    val ownerId: String = ""
)

@Entity(
    tableName = "ai_usage_logs",
    indices = [Index(value = ["ownerId", "timestampUtc"])]
)
data class AiUsageLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val providerId: String,
    val modelId: String,
    val inputChars: Int,
    val outputChars: Int,
    val latencyMs: Long,
    val success: Boolean,
    val errorSummary: String = "",
    val timestampUtc: Long = System.currentTimeMillis(),
    val ownerId: String = ""
)

@Entity(
    tableName = "notification_delivery_logs",
    indices = [Index(value = ["ownerId", "deliveredAtUtc"])]
)
data class NotificationDeliveryLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ownerId: String = "",
    val reminderId: Long,
    val deliveredAtUtc: Long
)

@Entity(
    tableName = "pending_assistant_actions",
    indices = [
        Index(value = ["ownerId", "conversationId", "executionStatus"]),
        Index(value = ["ownerId", "expiresAtUtc"])
    ]
)
data class PendingAssistantActionEntity(
    @PrimaryKey val actionId: String,
    val ownerId: String = "",
    val conversationId: String = "default",
    val actionType: String,
    val targetTaskId: Long? = null,
    val targetReminderId: Long? = null,
    val originalUserMessage: String,
    val title: String = "",
    val description: String = "",
    val parsedDateKey: String = "",
    val dayOffset: Int? = null,
    val parsedHour24: Int? = null,
    val parsedMinute: Int? = null,
    val durationMinutes: Int? = null,
    val recurrenceRule: String = RecurrenceRule.NONE.name,
    val recurrenceInterval: Int = 1,
    val timeZoneId: String = "",
    val missingFieldsCsv: String = "",
    val clarificationQuestion: String = "",
    val createdAtUtc: Long = System.currentTimeMillis(),
    val expiresAtUtc: Long = System.currentTimeMillis() + 30 * 60_000L,
    val executionStatus: String = "NEEDS_MORE_INFO"
)
