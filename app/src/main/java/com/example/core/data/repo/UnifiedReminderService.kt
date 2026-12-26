package com.example.core.data.repo

import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.ReminderLinkType
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.time.JalaliCalendar
import com.example.reminders.NotificationChannelHealth
import com.example.reminders.NotificationDispatchOutcome
import com.example.reminders.ReminderConstants
import com.example.reminders.ReminderLockRegistry
import com.example.reminders.ReminderNotificationPresenter
import com.example.reminders.ReminderReceiver
import com.example.reminders.ReminderScheduleOutcome
import com.example.reminders.ReminderScheduler
import com.example.ui.components.ReminderDraft
import kotlinx.coroutines.sync.withLock

data class FullScreenAlarmTestResult(
    val reminder: ReminderEntity,
    val dispatchOutcome: NotificationDispatchOutcome?
)

data class ReminderHealthReport(
    val postNotificationsGranted: Boolean = true,
    val appNotificationsEnabled: Boolean = true,
    val exactAlarmsAllowed: Boolean = true,
    val batteryOptimizationIgnored: Boolean = true,
    val fullScreenIntentAllowed: Boolean = true,
    val notificationPolicyAccessGranted: Boolean = true,
    val isInQuietHoursNow: Boolean = false,
    val quietHoursRangeFa: String = "",
    val channelStatuses: List<NotificationChannelHealth> = emptyList(),
    val lastReminderScheduledAtUtc: Long? = null,
    val lastReminderScheduleError: String = "",
    val lastReminderScheduleExact: Boolean = true,
    val lastReminderTriggeredAtUtc: Long? = null,
    val lastNotificationRequestedAtUtc: Long? = null,
    val lastNotificationChannelId: String = "",
    val lastNotificationSkipReasonFa: String = "",
    val fsiUsed: Boolean = false,
    val fsiDeniedReason: String = "",
    val activeUserReminderCount: Int = 0,
    val failedReminderScheduleCount: Int = 0,
    val nextUpcomingReminderAtUtc: Long? = null,
    val nextUpcomingReminderTitle: String = "",
    val activeTestReminderCount: Int = 0
)

/**
 * Single source of truth for atomic Room + AlarmManager reminder mutations, telemetry,
 * 60-second real test alarms, and 14-point reminder health diagnostics (`BUG-P4-04`).
 */
class UnifiedReminderService(
    private val context: Context,
    private val repo: ZehnYarRepository,
    private val prefsRepo: UserPreferencesRepository,
    private val scheduler: ReminderScheduler
) {
    suspend fun saveTaskWithReminders(
        existingTask: TaskEntity?,
        title: String,
        description: String,
        listKey: String,
        category: String,
        priority: TaskPriority,
        estimatedMinutes: Int?,
        scheduledAtUtc: Long?,
        isFixedEvent: Boolean,
        recurrenceRule: RecurrenceRule,
        recurrenceInterval: Int,
        nextStepHint: String,
        reminderDrafts: List<ReminderDraft>,
        explicitlyRemovedAllReminders: Boolean = false
    ): SavedTaskRemindersOutcome = saveTaskWithRemindersDetailed(
        existingTask = existingTask,
        title = title,
        description = description,
        listKey = listKey,
        category = category,
        priority = priority,
        estimatedMinutes = estimatedMinutes,
        scheduledAtUtc = scheduledAtUtc,
        isFixedEvent = isFixedEvent,
        recurrenceRule = recurrenceRule,
        recurrenceInterval = recurrenceInterval,
        nextStepHint = nextStepHint,
        reminderDrafts = reminderDrafts,
        explicitlyRemovedAllReminders = explicitlyRemovedAllReminders
    ).first

    suspend fun saveTaskWithRemindersDetailed(
        existingTask: TaskEntity?,
        title: String,
        description: String,
        listKey: String,
        category: String,
        priority: TaskPriority,
        estimatedMinutes: Int?,
        scheduledAtUtc: Long?,
        isFixedEvent: Boolean,
        recurrenceRule: RecurrenceRule,
        recurrenceInterval: Int,
        nextStepHint: String,
        reminderDrafts: List<ReminderDraft>,
        explicitlyRemovedAllReminders: Boolean = false
    ): Pair<SavedTaskRemindersOutcome, List<ReminderScheduleOutcome>> {
        val prefs = prefsRepo.getSnapshot()
        val cleanTitle = title.trim()
        val tz = prefs.timeZoneId
        val now = System.currentTimeMillis()
        val latestExisting = existingTask?.let { repo.getTaskById(it.id) ?: it }
        val previousReminders = latestExisting?.let {
            repo.getRemindersForTask(it.id).filter { r -> !r.isTestReminder }
        }.orEmpty()

        val userExplicitlyDisabledReminders = when {
            reminderDrafts.isNotEmpty() -> false
            explicitlyRemovedAllReminders -> true
            latestExisting != null && previousReminders.isNotEmpty() -> true
            else -> latestExisting?.reminderDisabledByUser ?: false
        }

        val shouldAutoCreateReminder = reminderDrafts.isEmpty() &&
            scheduledAtUtc != null &&
            scheduledAtUtc > now + 30_000L &&
            !userExplicitlyDisabledReminders &&
            (latestExisting == null || (latestExisting.scheduledAtUtc == null && previousReminders.isEmpty()))

        val draftsToPersist = if (reminderDrafts.isNotEmpty()) {
            reminderDrafts
        } else if (shouldAutoCreateReminder && scheduledAtUtc != null) {
            val leadMin = prefs.reminderLeadMinutes.coerceIn(0, 120)
            val leadMs = leadMin * 60_000L
            val candidate = scheduledAtUtc - leadMs
            val (trigger, resolvedOffset) = if (candidate > now + 45_000L) {
                candidate to leadMin
            } else {
                scheduledAtUtc to 0
            }
            listOf(
                ReminderDraft(
                    title = cleanTitle,
                    message = prefs.customReminderMessage,
                    triggerAtUtc = trigger,
                    priority = priority,
                    alertMode = prefs.reminderAlertMode,
                    repeatRule = recurrenceRule,
                    repeatInterval = recurrenceInterval.coerceAtLeast(1),
                    isImportant = priority == TaskPriority.URGENT || priority == TaskPriority.HIGH,
                    offsetMinutesBeforeTask = resolvedOffset,
                    scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name
                )
            )
        } else {
            emptyList()
        }

        val taskDraft = if (latestExisting != null) {
            latestExisting.copy(
                ownerId = repo.ownerId,
                title = cleanTitle,
                description = description.trim(),
                listType = listKey.ifBlank { latestExisting.listType },
                priority = priority.name,
                scheduledAtUtc = scheduledAtUtc,
                estimatedMinutes = estimatedMinutes,
                isFixedEvent = isFixedEvent && scheduledAtUtc != null,
                category = category.ifBlank { latestExisting.category.ifBlank { "عمومی" } },
                recurrenceRule = recurrenceRule.name,
                recurrenceInterval = recurrenceInterval.coerceAtLeast(1),
                scheduledTimeZoneId = if (scheduledAtUtc != null) tz else "",
                nextStepHint = nextStepHint.trim(),
                reminderDisabledByUser = userExplicitlyDisabledReminders
            )
        } else {
            TaskEntity(
                ownerId = repo.ownerId,
                title = cleanTitle,
                description = description.trim(),
                listType = listKey.ifBlank { com.example.core.data.db.TaskListType.PRIMARY_FOCUS.name },
                priority = priority.name,
                status = TaskStatus.TODO.name,
                scheduledAtUtc = scheduledAtUtc,
                estimatedMinutes = estimatedMinutes,
                isFixedEvent = isFixedEvent && scheduledAtUtc != null,
                category = category.ifBlank { "عمومی" },
                recurrenceRule = recurrenceRule.name,
                recurrenceInterval = recurrenceInterval.coerceAtLeast(1),
                scheduledTimeZoneId = if (scheduledAtUtc != null) tz else "",
                nextStepHint = nextStepHint.trim(),
                reminderDisabledByUser = userExplicitlyDisabledReminders
            )
        }

        val specs = draftsToPersist.map { d ->
            ReminderDraftSpec(
                id = d.id,
                title = d.title,
                message = d.message,
                triggerAtUtc = d.triggerAtUtc,
                repeatRule = d.repeatRule,
                repeatInterval = d.repeatInterval.coerceAtLeast(1),
                priority = d.priority,
                alertMode = d.alertMode,
                isImportant = d.isImportant,
                offsetMinutesBeforeTask = d.offsetMinutesBeforeTask,
                isActive = d.isActive,
                isFired = d.isFired,
                snoozeCount = d.snoozeCount,
                baseTriggerAtUtc = d.baseTriggerAtUtc,
                scheduleLinkType = d.scheduleLinkType,
                isSnoozed = d.isSnoozed
            )
        }

        val outcome = repo.saveTaskAndRemindersInTransaction(
            existingTask = latestExisting,
            taskDraft = taskDraft,
            reminderDrafts = specs,
            prefs = prefs
        )
        outcome.canceledReminderIds.forEach { scheduler.cancelReminder(it) }
        val scheduleOutcomes = outcome.remindersToSchedule.map { savedRem ->
            scheduleAndRecordTelemetry(savedRem, prefs.reminderAlertMode)
        }
        return outcome to scheduleOutcomes
    }

    suspend fun saveReminder(
        existing: ReminderEntity? = null,
        draft: ReminderDraft,
        linkedTaskId: Long?
    ): String {
        val prefs = prefsRepo.getSnapshot()
        val tz = prefs.timeZoneId
        val now = System.currentTimeMillis()
        val cleanTitle = draft.title.trim()
        val formattedTitle = if (cleanTitle.startsWith("یادآوری:")) cleanTitle else "یادآوری: $cleanTitle"
        val resolvedLinkType = if (linkedTaskId != null && draft.offsetMinutesBeforeTask != null) {
            ReminderLinkType.RELATIVE_TO_TASK.name
        } else {
            ReminderLinkType.INDEPENDENT.name
        }

        val executeSave: suspend () -> String = {
            val current = existing?.let { repo.getReminderById(it.id) ?: it }
            val newInterval = draft.repeatInterval.coerceAtLeast(1)
            val scheduleChanged = current == null ||
                current.triggerAtUtc != draft.triggerAtUtc ||
                current.repeatRule != draft.repeatRule.name ||
                current.repeatInterval != newInterval ||
                current.scheduledTimeZoneId != tz

            val expiredNonRecurring = draft.repeatRule == RecurrenceRule.NONE &&
                draft.triggerAtUtc <= now - 30_000L
            val tryingToReEnableExpired = current != null && !current.isActive && draft.isActive && expiredNonRecurring
            val resolvedActive = if (tryingToReEnableExpired) false else draft.isActive
            val resolvedFired = if (scheduleChanged || (resolvedActive && current != null && !current.isActive)) {
                false
            } else {
                current?.isFired ?: draft.isFired
            }
            val resolvedBase = if (scheduleChanged || current == null) {
                draft.triggerAtUtc
            } else {
                current.effectiveBaseTriggerAtUtc()
            }
            val resolvedSnoozed = if (scheduleChanged) false else (current?.isSnoozed ?: draft.isSnoozed)
            val resolvedDisabledByDone = if (resolvedActive) false else (current?.disabledByTaskCompletion ?: false)

            val entity = if (current != null) {
                current.copy(
                    taskId = linkedTaskId,
                    title = formattedTitle,
                    message = draft.message.ifBlank { prefs.customReminderMessage },
                    triggerAtUtc = draft.triggerAtUtc,
                    baseTriggerAtUtc = resolvedBase,
                    repeatRule = draft.repeatRule.name,
                    repeatInterval = newInterval,
                    priority = draft.priority.name,
                    alertMode = draft.alertMode.name,
                    offsetMinutesBeforeTask = draft.offsetMinutesBeforeTask,
                    scheduleLinkType = resolvedLinkType,
                    scheduledTimeZoneId = tz,
                    isImportant = draft.isImportant,
                    isActive = resolvedActive,
                    isFired = resolvedFired,
                    isSnoozed = resolvedSnoozed,
                    disabledByTaskCompletion = resolvedDisabledByDone
                )
            } else {
                ReminderEntity(
                    taskId = linkedTaskId,
                    title = formattedTitle,
                    message = draft.message.ifBlank { prefs.customReminderMessage },
                    triggerAtUtc = draft.triggerAtUtc,
                    baseTriggerAtUtc = draft.triggerAtUtc,
                    repeatRule = draft.repeatRule.name,
                    repeatInterval = newInterval,
                    priority = draft.priority.name,
                    alertMode = draft.alertMode.name,
                    offsetMinutesBeforeTask = draft.offsetMinutesBeforeTask,
                    scheduleLinkType = resolvedLinkType,
                    scheduledTimeZoneId = tz,
                    isImportant = draft.isImportant,
                    isActive = resolvedActive,
                    isFired = resolvedFired,
                    isSnoozed = false,
                    disabledByTaskCompletion = false
                )
            }

            val savedId = if (current != null) {
                scheduler.cancelReminder(current.id)
                repo.updateReminder(entity)
                current.id
            } else {
                repo.createReminder(entity)
            }
            if (linkedTaskId != null && resolvedActive) {
                repo.getTaskById(linkedTaskId)?.let { linked ->
                    if (linked.reminderDisabledByUser) {
                        repo.updateTask(linked.copy(reminderDisabledByUser = false))
                    }
                }
            }
            val savedEntity = repo.getReminderById(savedId)
            val schedOutcome = if (savedEntity != null && savedEntity.isActive && !savedEntity.isFired) {
                scheduleAndRecordTelemetry(savedEntity, draft.alertMode)
            } else {
                null
            }
            val fsiAllowed = scheduler.canUseFullScreenIntent()
            when {
                tryingToReEnableExpired -> "زمان این یادآور گذشته است؛ برای فعال‌سازی تاریخ و ساعت جدید انتخاب کن."
                schedOutcome?.securityExceptionOccurred == true ->
                    "هشدار SecurityException: یادآور در حالت تقریبی تنظیم شد (${schedOutcome.errorMessageFa})."
                schedOutcome != null && !schedOutcome.isExact ->
                    "هشدار: مجوز آلارم دقیق فعال نیست؛ یادآور در حالت تقریبی ثبت شد."
                schedOutcome?.scheduled == true && !fsiAllowed ->
                    "هشدار: یادآور ذخیره شد اما مجوز نمایش تمام‌صفحه روی صفحه قفل غیرفعال است."
                current != null -> "یادآور با زنگ دقیق ویرایش و تنظیم شد."
                else -> "یادآور با زنگ دقیق تنظیم شد."
            }
        }

        return if (existing != null) {
            ReminderLockRegistry.mutexFor(existing.id).withLock { executeSave() }
        } else {
            executeSave()
        }
    }

    suspend fun toggleReminderActive(reminder: ReminderEntity): String? {
        return ReminderLockRegistry.mutexFor(reminder.id).withLock {
            val current = repo.getReminderById(reminder.id) ?: return@withLock null
            val nextActive = !current.isActive
            if (!nextActive) {
                repo.updateReminder(
                    current.copy(
                        isActive = false,
                        disabledByTaskCompletion = false
                    )
                )
                scheduler.cancelReminder(current.id)
                return@withLock null
            }

            val prefs = prefsRepo.getSnapshot()
            val now = System.currentTimeMillis()
            val rule = runCatching { RecurrenceRule.valueOf(current.repeatRule) }
                .getOrDefault(RecurrenceRule.NONE)
            val tzId = current.scheduledTimeZoneId.ifBlank { prefs.timeZoneId }

            if (rule == RecurrenceRule.NONE && current.triggerAtUtc <= now - 30_000L) {
                return@withLock "زمان این یادآور گذشته است؛ برای فعال‌سازی تاریخ و ساعت جدید انتخاب کن."
            }

            var targetTrigger = current.triggerAtUtc
            var targetBase = current.effectiveBaseTriggerAtUtc()
            if (rule != RecurrenceRule.NONE && targetTrigger <= now + 10_000L) {
                val advanced = JalaliCalendar.advanceRecurrenceToFutureUtc(
                    baseUtcMillis = targetBase,
                    ruleName = rule.name,
                    interval = current.repeatInterval.coerceAtLeast(1),
                    afterUtcMillis = now + 10_000L,
                    timeZoneId = tzId
                )
                targetTrigger = advanced
                targetBase = advanced
            }

            val updated = current.copy(
                triggerAtUtc = targetTrigger,
                baseTriggerAtUtc = targetBase,
                isActive = true,
                isFired = false,
                isSnoozed = false,
                disabledByTaskCompletion = false
            )
            repo.updateReminder(updated)
            val schedOutcome = scheduleAndRecordTelemetry(updated, prefs.reminderAlertMode)
            when {
                schedOutcome.securityExceptionOccurred ->
                    "هشدار SecurityException: یادآور با زمان‌بندی تقریبی فعال شد."
                !schedOutcome.isExact ->
                    "هشدار: یادآور با زمان‌بندی تقریبی فعال شد (مجوز زنگ دقیق غیرفعال است)."
                else -> null
            }
        }
    }

    suspend fun rescheduleTaskRemindersForNewTime(
        taskId: Long,
        newTaskUtc: Long,
        prefs: UserPreferences
    ) {
        val attached = repo.getRemindersForTask(taskId).filter { !it.isTestReminder }
        for (rem in attached) {
            if (!rem.isLinkedToTaskSchedule()) continue
            ReminderLockRegistry.mutexFor(rem.id).withLock {
                val current = repo.getReminderById(rem.id) ?: return@withLock
                val offsetMs = (current.offsetMinutesBeforeTask ?: 0).coerceAtLeast(0) * 60_000L
                val nextTrigger = newTaskUtc - offsetMs
                val updated = current.copy(
                    triggerAtUtc = nextTrigger,
                    baseTriggerAtUtc = nextTrigger,
                    scheduledTimeZoneId = prefs.timeZoneId,
                    isActive = current.isActive,
                    isFired = if (current.isActive) false else current.isFired,
                    isSnoozed = false
                )
                repo.updateReminder(updated)
                scheduler.cancelReminder(updated.id)
                if (updated.isActive) {
                    scheduleAndRecordTelemetry(updated, prefs.reminderAlertMode)
                }
            }
        }
    }

    suspend fun snoozeReminder(reminderId: Long, minutes: Int): ReminderEntity? {
        val safeMinutes = minutes.coerceIn(1, 240)
        return ReminderLockRegistry.mutexFor(reminderId).withLock {
            val current = repo.getReminderById(reminderId) ?: return@withLock null
            val prefs = prefsRepo.getSnapshot()
            val snoozedUtc = System.currentTimeMillis() + safeMinutes * 60_000L
            val updated = current.copy(
                triggerAtUtc = snoozedUtc,
                baseTriggerAtUtc = current.effectiveBaseTriggerAtUtc(),
                snoozeCount = current.snoozeCount + 1,
                isSnoozed = true,
                isFired = false,
                isActive = true
            )
            scheduler.cancelReminder(current.id)
            repo.updateReminder(updated)
            scheduleAndRecordTelemetry(updated, prefs.reminderAlertMode)
            updated
        }
    }

    suspend fun deleteReminder(reminderId: Long) {
        val existing = repo.getReminderById(reminderId)
        scheduler.cancelReminder(reminderId)
        repo.deleteReminderById(reminderId)
        val taskId = existing?.taskId
        if (taskId != null && !existing.isTestReminder) {
            val remaining = repo.getRemindersForTask(taskId).filter { !it.isTestReminder }
            if (remaining.isEmpty()) {
                repo.getTaskById(taskId)?.let { task ->
                    if (!task.reminderDisabledByUser) {
                        repo.updateTask(task.copy(reminderDisabledByUser = true))
                    }
                }
            }
        }
    }

    suspend fun scheduleRealTestReminder60s(): Pair<ReminderEntity, ReminderScheduleOutcome> {
        val prefs = prefsRepo.getSnapshot()
        val now = System.currentTimeMillis()
        val triggerUtc = now + 60_000L
        val entity = ReminderEntity(
            ownerId = repo.ownerId,
            taskId = null,
            title = "آزمایش واقعی آلارم زمان‌بندی‌شده (۶۰ ثانیه)",
            message = "این یک آزمایش واقعی با دیتابیس Room و AlarmManager است؛ پس از زنگ زدن می‌توانید آن را پاک کنید.",
            triggerAtUtc = triggerUtc,
            baseTriggerAtUtc = triggerUtc,
            repeatRule = RecurrenceRule.NONE.name,
            repeatInterval = 1,
            priority = TaskPriority.HIGH.name,
            alertMode = prefs.reminderAlertMode.name,
            scheduledTimeZoneId = prefs.timeZoneId,
            isImportant = true,
            isActive = true,
            isFired = false,
            isTestReminder = true,
            operationKey = "test_rem_${now}"
        )
        val savedId = repo.createReminder(entity)
        val saved = repo.getReminderById(savedId) ?: entity.copy(id = savedId)
        val outcome = scheduleAndRecordTelemetry(saved, prefs.reminderAlertMode)
        val latest = repo.getReminderById(savedId) ?: saved
        return latest to outcome
    }

    suspend fun triggerFullScreenTestAlarmThroughReceiver(): FullScreenAlarmTestResult {
        val prefs = prefsRepo.getSnapshot()
        val now = System.currentTimeMillis()
        val testMode = if (prefs.reminderAlertMode == ReminderAlertMode.SILENT_BANNER) {
            ReminderAlertMode.PERSISTENT_URGENT
        } else {
            prefs.reminderAlertMode
        }
        val entity = ReminderEntity(
            ownerId = repo.ownerId,
            taskId = null,
            title = "تست آلارم تمام‌صفحه ذهن‌یار",
            message = "آزمایش مستقیم مسیر ReminderReceiver با فعال‌سازی تمام‌صفحه روی صفحه قفل.",
            triggerAtUtc = now,
            baseTriggerAtUtc = now,
            repeatRule = RecurrenceRule.NONE.name,
            repeatInterval = 1,
            priority = TaskPriority.URGENT.name,
            alertMode = testMode.name,
            scheduledTimeZoneId = prefs.timeZoneId,
            isImportant = true,
            isActive = true,
            isFired = false,
            isTestReminder = true,
            operationKey = "fsi_test_$now"
        )
        val savedId = repo.createReminder(entity)
        val triggerIntent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderConstants.ACTION_TRIGGER
            putExtra(ReminderConstants.EXTRA_REMINDER_ID, savedId)
            putExtra(ReminderConstants.EXTRA_ALLOW_FSI_FOR_TEST, true)
        }
        val dispatchOutcome = ReminderReceiver().executeTriggerThroughReceiver(context, triggerIntent)
        val latest = repo.getReminderById(savedId) ?: entity.copy(id = savedId)
        return FullScreenAlarmTestResult(reminder = latest, dispatchOutcome = dispatchOutcome)
    }

    suspend fun cleanupTestReminders(): Int {
        val existing = repo.getTestReminders()
        existing.forEach { scheduler.cancelReminder(it.id) }
        repo.deleteTestReminders()
        return existing.size
    }

    suspend fun scheduleAndRecordTelemetry(
        reminder: ReminderEntity,
        defaultMode: ReminderAlertMode
    ): ReminderScheduleOutcome {
        val mode = runCatching { ReminderAlertMode.valueOf(reminder.alertMode) }
            .getOrDefault(defaultMode)
        val outcome = scheduler.scheduleReminder(reminder, mode)
        repo.updateReminderSchedulingStatus(
            reminderId = reminder.id,
            state = outcome.stateCode,
            scheduledAtUtc = outcome.scheduledForUtc,
            error = outcome.errorMessageFa
        )
        prefsRepo.recordReminderSchedulingTelemetry(
            scheduledAtUtc = System.currentTimeMillis(),
            isExact = outcome.isExact,
            errorFa = outcome.errorMessageFa
        )
        return outcome
    }

    suspend fun inspectHealthReport(): ReminderHealthReport {
        val now = System.currentTimeMillis()
        val prefs = prefsRepo.getSnapshot()
        val caps = scheduler.checkCapabilities()
        val appEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val channels = scheduler.inspectChannelStatuses()
        val inQuiet = prefs.quietHoursEnabled &&
            com.example.reminders.ReminderQuietHoursPolicy.isInQuietHours(
                nowMillis = now,
                tzId = prefs.timeZoneId,
                quietStart = prefs.quietHoursStart,
                quietEnd = prefs.quietHoursEnd
            )
        val quietRange = if (prefs.quietHoursEnabled) {
            val startStr = "%02d:00".format(prefs.quietHoursStart.coerceIn(0, 23))
            val endStr = "%02d:00".format(prefs.quietHoursEnd.coerceIn(0, 23))
            val raw = "$startStr تا $endStr"
            if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(raw) else raw
        } else {
            "غیرفعال"
        }
        val activeUserCount = repo.countActiveUserReminders()
        val failedScheduleCount = repo.countFailedActiveReminders()
        val nextUserRem = repo.getNextUpcomingUserReminder(now)
        val testRems = repo.getTestReminders()

        val activeResolvedChannelId = ReminderConstants.resolvedChannelIdFor(context, prefs.reminderAlertMode)
        val activeModeChannelHealth = channels.firstOrNull {
            it.channelId == activeResolvedChannelId
        }
        val effectiveSkipReason = when {
            !caps.postNotificationsGranted -> "مجوز ارسال اعلان هنوز فعال نشده است."
            !appEnabled -> "اعلان‌های برنامه در تنظیمات گوشی مسدود شده است."
            activeModeChannelHealth?.isBlocked == true -> "کانال اعلان «${activeModeChannelHealth.nameFa}» بی‌صدا/مسدود است."
            !caps.fullScreenIntentAllowed -> "مجوز نمایش تمام‌صفحه روی صفحه قفل غیرفعال است؛ فعلاً اعلان با اولویت بالا نمایش داده می‌شود."
            else -> prefs.lastNotificationSkipReasonFa
        }

        return ReminderHealthReport(
            postNotificationsGranted = caps.postNotificationsGranted,
            appNotificationsEnabled = appEnabled,
            exactAlarmsAllowed = caps.exactAlarmsAllowed,
            batteryOptimizationIgnored = caps.batteryOptimizationIgnored,
            fullScreenIntentAllowed = caps.fullScreenIntentAllowed,
            notificationPolicyAccessGranted = caps.notificationPolicyAccessGranted,
            isInQuietHoursNow = inQuiet,
            quietHoursRangeFa = quietRange,
            channelStatuses = channels,
            lastReminderScheduledAtUtc = prefs.lastReminderScheduledAtUtc,
            lastReminderScheduleError = prefs.lastReminderScheduleError,
            lastReminderScheduleExact = prefs.lastReminderScheduleExact,
            lastReminderTriggeredAtUtc = prefs.lastReminderTriggeredAtUtc,
            lastNotificationRequestedAtUtc = prefs.lastNotificationRequestedAtUtc,
            lastNotificationChannelId = prefs.lastNotificationChannelId,
            lastNotificationSkipReasonFa = effectiveSkipReason,
            fsiUsed = prefs.lastReminderFsiUsed,
            fsiDeniedReason = prefs.lastReminderFsiDeniedReason,
            activeUserReminderCount = activeUserCount,
            failedReminderScheduleCount = failedScheduleCount,
            nextUpcomingReminderAtUtc = nextUserRem?.triggerAtUtc,
            nextUpcomingReminderTitle = nextUserRem?.title.orEmpty(),
            activeTestReminderCount = testRems.count { it.isActive }
        )
    }
}
